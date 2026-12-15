package com.example.widget.cache

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Base64
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import com.caverock.androidsvg.SVG
import com.example.R
import com.example.config.DaraeiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class AssetIconRequest(
    val id: String,
    val symbol: String = "",
    val name: String? = null,
    val category: String? = null,
    val iconUrl: String? = null,
)

data class LivePwaIconsSyncResult(
    val iconsChanged: Boolean,
    val liveLabelsById: Map<String, Pair<String, String>>,
)

/**
 * 100% Live-PWA-Driven Icon Engine for Daraei Man widgets and pickers.
 *
 * Source-of-truth priority (NEVER hardcodes or invents crypto logos like BTC/USDT):
 * 1. **Live PWA-Synced Icons (`widget_icons_v3/`)**:
 *    - Live `<img>` URLs & inline `<svg>` markup captured verbatim from the running PWA WebView
 *      via `DaraeiBridge` (`syncPwaIcons`), OR
 *    - Live `icon`/`iconUrl`/`logo` fields from `/api/prices`, OR
 *    - Live icon URLs from `/api/crypto-icons` & `/logos/crypto/<id>.(svg|png)` & `/flags/<code>.svg`
 *      on `DaraeiConfig.BASE_URL`, revalidated via URL fingerprint, HTTP `ETag`, and short TTL so
 *      any icon change in the PWA propagates automatically to Android widgets.
 * 2. **Offline-only emergency fallback (ONLY before first sync / while completely offline)**:
 *    - Fiat currencies: bundled flag SVG until live PWA syncs.
 *    - Gold/silver/coins: metal SVG until live PWA DOM `<svg>` or `/api/prices` icon syncs.
 *    - Cryptocurrencies: clean minimal monogram badge (`BTC`, `USDT`) until live PWA icon downloads
 *      (zero hardcoded crypto PNGs and zero hardcoded Tether SVG).
 */
object WidgetIconCache {

    private const val ICON_DIR_NAME = "widget_icons_v5"
    private const val MAP_FILE_NAME = "crypto_icons_map.json"
    private const val MAP_TTL_MS = 2L * 60L * 60L * 1000L // 2 hours
    private const val ICON_REVALIDATE_TTL_MS = 6L * 60L * 60L * 1000L // 6 hours
    private const val ICON_SIZE_PX = 108
    private const val DOM_PREFIX = "dom:"

    @Volatile
    private var legacyCachesPurged = false

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36 ${DaraeiConfig.APP_USER_AGENT_MARKER}",
                    )
                    .header("Accept", "image/avif,image/webp,image/png,image/svg+xml,application/json,*/*")
                    .header("Referer", DaraeiConfig.BASE_URL)
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    private const val CRYPTO_MEMORY_CACHE_MAX_KB = 3 * 1024 // 3 MB bounded LRU
    private const val SITE_ICON_CACHE_MAX_KB = 2 * 1024 // 2 MB bounded LRU

    private val memoryCache = object : LruCache<String, Bitmap>(CRYPTO_MEMORY_CACHE_MAX_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private val renderedSiteIconCache = object : LruCache<String, Bitmap>(SITE_ICON_CACHE_MAX_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    @Volatile
    private var cachedIconUrls: Map<String, String>? = null

    @Volatile
    private var cachedIconUrlsFetchedAt: Long = 0L

    internal fun memoryCacheSizeKb(): Int = memoryCache.size() + renderedSiteIconCache.size()

    internal fun memoryCacheMaxKb(): Int = CRYPTO_MEMORY_CACHE_MAX_KB + SITE_ICON_CACHE_MAX_KB

    internal fun clearMemoryCaches() {
        memoryCache.evictAll()
        renderedSiteIconCache.evictAll()
    }

    private val COUNTRY_FLAGS: Map<String, String> = mapOf(
        "usd" to "us", "dollar" to "us",
        "eur" to "eu", "euro" to "eu",
        "gbp" to "gb", "pound" to "gb",
        "aed" to "ae", "dirham" to "ae",
        "try" to "tr", "lira" to "tr",
        "cny" to "cn", "yuan" to "cn", "rmb" to "cn",
        "cad" to "ca",
        "aud" to "au",
        "chf" to "ch",
        "sar" to "sa",
        "qar" to "qa",
        "kwd" to "kw",
        "omr" to "om",
        "iqd" to "iq",
        "afn" to "af",
        "rub" to "ru",
        "inr" to "in",
        "jpy" to "jp", "yen" to "jp",
        "irr" to "ir", "irt" to "ir", "toman" to "ir", "rial" to "ir",
        "bhd" to "bh",
        "myr" to "my",
        "sgd" to "sg",
        "thb" to "th",
        "krw" to "kr",
        "sek" to "se",
        "nok" to "no",
        "dkk" to "dk",
        "nzd" to "nz",
        "hkd" to "hk",
        "brl" to "br",
        "azn" to "az",
        "amd" to "am",
        "gel" to "ge",
        "kzt" to "kz",
        "uzs" to "uz",
        "tmt" to "tm",
        "tjs" to "tj",
        "kgs" to "kg",
    )

    private val BUNDLED_FLAG_CODES: Set<String> = COUNTRY_FLAGS.values.toSet()

    private data class IconMeta(
        val fingerprint: String,
        val fetchedAtMs: Long,
        val etag: String?,
    )

    private fun iconDir(context: Context): File {
        val cacheRoot = context.applicationContext.cacheDir
        if (!legacyCachesPurged) {
            legacyCachesPurged = true
            listOf("widget_icons_v2", "widget_icons_v3", "widget_icons_v4").forEach { legacy ->
                val oldDir = File(cacheRoot, legacy)
                if (oldDir.exists()) {
                    runCatching { oldDir.deleteRecursively() }
                }
            }
        }
        return File(cacheRoot, ICON_DIR_NAME).apply { mkdirs() }
    }

    private fun safeKey(raw: String): String {
        return raw.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "")
    }

    private fun normalizeCryptoName(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
    }

    private fun sha256Short(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun resolveFlagCountryCode(id: String?, symbol: String?): String? {
        val candidates = listOfNotNull(id, symbol).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        for (key in candidates) {
            COUNTRY_FLAGS[key]?.let { return it }
            val stripped = key.replace(Regex("(?:_irr_free|_irr|-irr)$"), "")
            COUNTRY_FLAGS[stripped]?.let { return it }
            if (stripped.length == 2 && stripped in BUNDLED_FLAG_CODES) return stripped
        }
        return null
    }

    private fun isMetalAsset(id: String, category: String?): Boolean {
        val cat = category?.trim()?.lowercase().orEmpty()
        return cat == "gold" ||
            id.contains("gold") ||
            id.contains("coin") ||
            id == "gram" ||
            id.contains("silver") ||
            id == "bahar" ||
            id == "quarter" ||
            id == "quartercoin" ||
            id == "rob" ||
            id == "mesghal"
    }

    /**
     * Synchronous bitmap resolver used by Glance widgets and initial Compose frames.
     *
     * Priority:
     * 1) Live PWA-synced icon on disk/memory (from live WebView DOM, `/api/prices` `icon`,
     *    `/api/crypto-icons`, `/logos/crypto/...`, or `/flags/...`) — ALWAYS wins for ALL categories.
     * 2) Offline-only fallback (metal SVG / bundled flag SVG / clean monogram badge) ONLY when no
     *    live PWA icon has been synced yet.
     */
    fun resolveSiteIconBitmap(
        context: Context,
        id: String?,
        symbol: String? = null,
        name: String? = null,
        category: String? = null,
        sizePx: Int = ICON_SIZE_PX,
    ): Bitmap {
        val cleanId = id?.trim()?.lowercase().orEmpty()
        val cleanSym = symbol?.trim()?.lowercase().orEmpty()

        // 1. ALWAYS prefer live PWA-synced icon across EVERY asset category (crypto, fiat, gold, coins)
        getLiveSyncedBitmap(context, cleanId, cleanSym, name)?.let { live ->
            if (live.width == sizePx && live.height == sizePx) return live
            val scaledKey = "live_${safeKey(cleanId).ifEmpty { safeKey(cleanSym) }}_$sizePx"
            renderedSiteIconCache.get(scaledKey)?.let { if (!it.isRecycled) return it }
            val scaled = Bitmap.createScaledBitmap(live, sizePx, sizePx, true)
            renderedSiteIconCache.put(scaledKey, scaled)
            return scaled
        }

        // 2. Offline-only fallback for Gold/Silver/Coins before first live PWA sync
        if (isMetalAsset(cleanId, category)) {
            val metalKey = "metal_${cleanId}_$sizePx"
            renderedSiteIconCache.get(metalKey)?.let { if (!it.isRecycled) return it }
            val bmp = renderMetalIconBitmap(context, cleanId, sizePx)
            renderedSiteIconCache.put(metalKey, bmp)
            return bmp
        }

        // 3. Offline-only fallback for Fiat country flags before first live PWA sync
        val flagCode = resolveFlagCountryCode(cleanId, cleanSym)
        if (flagCode != null) {
            val flagKey = "flag_${flagCode}_$sizePx"
            renderedSiteIconCache.get(flagKey)?.let { if (!it.isRecycled) return it }
            val rendered = renderBundledFlagSvg(context, flagCode, sizePx)
            if (rendered != null) {
                renderedSiteIconCache.put(flagKey, rendered)
                return rendered
            }
        }

        // 4. Clean monogram badge fallback while awaiting live PWA download (ZERO invented crypto logos)
        val label = (symbol?.takeIf { it.isNotBlank() } ?: id ?: name ?: "?")
            .trim()
            .take(3)
            .uppercase()
        val fallbackKey = "fallback_${label}_$sizePx"
        renderedSiteIconCache.get(fallbackKey)?.let { if (!it.isRecycled) return it }
        val fallback = renderLetterFallbackBitmap(context, label, sizePx)
        renderedSiteIconCache.put(fallbackKey, fallback)
        return fallback
    }

    /**
     * Reads ONLY genuinely live-synced PWA icons from memory or `widget_icons_v3/` on disk.
     * Never returns bundled or hardcoded assets.
     */
    fun getLiveSyncedBitmap(
        context: Context,
        id: String?,
        symbol: String?,
        name: String? = null,
    ): Bitmap? {
        val candidates = buildCandidateKeys(id, symbol, name)
        for (key in candidates) {
            memoryCache.get(key)?.let { if (!it.isRecycled) return it }
            val file = File(iconDir(context), "$key.png")
            if (file.exists() && file.length() > 0L) {
                val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
                if (decoded != null) {
                    memoryCache.put(key, decoded)
                    return decoded
                }
            }
        }
        return null
    }

    /**
     * Backward-compatible alias for callers checking cached live bitmaps.
     */
    fun getCachedBitmap(
        context: Context,
        id: String?,
        symbol: String?,
        name: String? = null,
    ): Bitmap? = getLiveSyncedBitmap(context, id, symbol, name)

    /**
     * Ingests live icons & optional live display labels captured verbatim from the running PWA
     * WebView DOM (`<img>` `currentSrc` and inline `<svg>` markup) over the trusted `DaraeiBridge`.
     *
     * Any changed icon immediately overwrites the disk cache and evicts stale memory entries so
     * widgets reflect PWA icon updates automatically without an Android app update.
     */
    suspend fun ingestLivePwaIcons(
        context: Context,
        payloadJson: String,
    ): LivePwaIconsSyncResult = withContext(Dispatchers.IO) {
        val root = runCatching { JSONObject(payloadJson) }.getOrNull()
            ?: return@withContext LivePwaIconsSyncResult(false, emptyMap())
        val iconsArr = root.optJSONArray("icons")
            ?: return@withContext LivePwaIconsSyncResult(false, emptyMap())

        var anyChanged = false
        val labels = LinkedHashMap<String, Pair<String, String>>()

        for (i in 0 until iconsArr.length()) {
            val entry = iconsArr.optJSONObject(i) ?: continue
            val rawId = entry.optString("id", "").trim().lowercase()
            val rawSym = entry.optString("symbol", "").trim()
            val rawName = entry.optString("name", "").trim()
            val imgUrl = entry.optString("imgUrl", "").trim()
            val inlineSvg = entry.optString("svg", "").trim()

            val primaryKey = safeKey(rawId).ifEmpty { safeKey(rawSym) }
            if (primaryKey.isEmpty()) continue

            if (rawName.isNotEmpty() || rawSym.isNotEmpty()) {
                labels[primaryKey] = rawName to rawSym
            }

            val isCircularFlag = resolveFlagCountryCode(rawId, rawSym) != null
            val existingMeta = readIconMeta(context, primaryKey)
            val existingFile = File(iconDir(context), "$primaryKey.png")

            when {
                inlineSvg.startsWith("<svg") || inlineSvg.startsWith("<?xml") -> {
                    val fp = "${DOM_PREFIX}svg:${sha256Short(inlineSvg)}"
                    if (existingFile.exists() && existingFile.length() > 0L && existingMeta?.fingerprint == fp) {
                        continue
                    }
                    val rendered = renderSvgStringToBitmap(inlineSvg, ICON_SIZE_PX) ?: continue
                    val prepared = if (isCircularFlag) {
                        toCircularBitmap(rendered, ICON_SIZE_PX).also { if (it !== rendered) rendered.recycle() }
                    } else {
                        prepareCryptoBitmap(rendered, ICON_SIZE_PX).also { if (it !== rendered) rendered.recycle() }
                    }
                    saveLiveIconToDiskAndMemory(context, primaryKey, prepared, fp, etag = null)
                    anyChanged = true
                }

                imgUrl.isNotEmpty() -> {
                    val resolvedUrl = resolveIconUrl(imgUrl)
                    val fp = when {
                        imgUrl.startsWith("data:") -> "${DOM_PREFIX}data:${sha256Short(imgUrl)}"
                        resolvedUrl != null -> "${DOM_PREFIX}url:$resolvedUrl"
                        else -> continue
                    }
                    val isFreshSameSource = existingFile.exists() &&
                        existingFile.length() > 0L &&
                        existingMeta?.fingerprint == fp &&
                        (System.currentTimeMillis() - existingMeta.fetchedAtMs) < ICON_REVALIDATE_TTL_MS
                    if (isFreshSameSource) continue

                    val synced = syncIconFromSource(
                        context = context,
                        key = primaryKey,
                        rawSource = imgUrl,
                        circularCrop = isCircularFlag,
                        forceRefresh = existingMeta?.fingerprint != fp,
                        fingerprintPrefix = DOM_PREFIX,
                    )
                    if (synced) {
                        anyChanged = true
                    }
                }
            }
        }

        LivePwaIconsSyncResult(
            iconsChanged = anyChanged,
            liveLabelsById = labels,
        )
    }

    /**
     * Backward-compatible overload for simple `(id, symbol)` pairs.
     */
    suspend fun prefetchIcons(
        context: Context,
        assets: Collection<Pair<String, String>>,
        forceRefresh: Boolean = false,
    ) {
        val requests = assets.map { (id, sym) -> AssetIconRequest(id = id, symbol = sym) }
        prefetchAssetIcons(context, requests, forceRefresh = forceRefresh)
    }

    /**
     * Synchronizes live icons directly from the PWA (`/api/prices` `icon`, `/api/crypto-icons`,
     * `/logos/crypto/...`, `/flags/...`) with ETag/TTL/URL-change revalidation so PWA updates
     * automatically propagate to Android widgets.
     */
    suspend fun prefetchAssetIcons(
        context: Context,
        assets: Collection<AssetIconRequest>,
        forceRefresh: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        if (assets.isEmpty()) return@withContext false
        val urlMap = loadOrFetchIconMap(context, forceRefresh = forceRefresh)
        var anyChanged = false

        for (asset in assets) {
            val cleanId = asset.id.trim().lowercase()
            val primaryKey = safeKey(cleanId).ifEmpty { safeKey(asset.symbol) }
            if (primaryKey.isEmpty()) continue

            val flagCode = resolveFlagCountryCode(cleanId, asset.symbol)
            val isCircularFlag = flagCode != null
            val existingFile = File(iconDir(context), "$primaryKey.png")
            val existingMeta = readIconMeta(context, primaryKey)

            // 0. PROTECT LIVE PWA DOM-CAPTURED ICONS:
            //    Icons captured verbatim from the running Daraei website DOM (prefix `dom:`) are
            //    the highest-authority source of truth and MUST NEVER be overwritten by fallback
            //    external URLs from `/api/crypto-icons`. If it is a `dom:url:` icon, revalidate
            //    THAT exact live-site URL via ETag/TTL; if it is an inline `dom:svg:`/`dom:data:`
            //    icon, keep it intact (the WebView observer updates it automatically on any change).
            if (existingFile.exists() && existingFile.length() > 0L && existingMeta?.fingerprint?.startsWith(DOM_PREFIX) == true) {
                val domFp = existingMeta.fingerprint
                if (domFp.startsWith("${DOM_PREFIX}url:")) {
                    val exactDomUrl = domFp.removePrefix("${DOM_PREFIX}url:")
                    if (syncIconFromSource(
                            context = context,
                            key = primaryKey,
                            rawSource = exactDomUrl,
                            circularCrop = isCircularFlag,
                            forceRefresh = forceRefresh,
                            fingerprintPrefix = DOM_PREFIX,
                        )
                    ) {
                        anyChanged = true
                    }
                }
                continue
            }

            // 1. Direct icon URL/SVG provided by `/api/prices` item (works for ANY asset type)
            val directPriceIcon = asset.iconUrl?.trim().orEmpty()
            if (directPriceIcon.isNotEmpty()) {
                if (syncIconFromSource(context, primaryKey, directPriceIcon, circularCrop = isCircularFlag, forceRefresh = forceRefresh)) {
                    anyChanged = true
                }
                continue
            }

            // 2. Fiat flags: fetch live PWA `/flags/<code>.svg` directly from the website
            if (flagCode != null) {
                val liveFlagPath = "/flags/$flagCode.svg"
                if (syncIconFromSource(context, primaryKey, liveFlagPath, circularCrop = true, forceRefresh = forceRefresh)) {
                    anyChanged = true
                }
                continue
            }

            // 3. Direct live website `/logos/crypto/<key>.(svg|png|webp)` FIRST (matches the site's
            //    own curated logos for BTC, ETH, SOL, USDT, etc. BEFORE falling back to external
            //    `/api/crypto-icons` map URLs)
            if (!isMetalAsset(cleanId, asset.category)) {
                val logoKeys = linkedSetOf(primaryKey)
                val symKey = safeKey(asset.symbol)
                if (symKey.isNotEmpty()) logoKeys.add(symKey)

                var syncedFromSiteLogo = false
                for (lk in logoKeys) {
                    for (ext in listOf("svg", "png", "webp")) {
                        val candidatePath = "/logos/crypto/$lk.$ext"
                        if (syncIconFromSource(
                                context = context,
                                key = primaryKey,
                                rawSource = candidatePath,
                                circularCrop = false,
                                forceRefresh = forceRefresh,
                            )
                        ) {
                            anyChanged = true
                            syncedFromSiteLogo = true
                            break
                        }
                        // Also recognize if this exact site logo was already cached & fresh (returned false for 304/fresh)
                        val refreshedMeta = readIconMeta(context, primaryKey)
                        val expectedFp = "url:${DaraeiConfig.BASE_URL.trimEnd('/')}$candidatePath"
                        if (existingFile.exists() && existingFile.length() > 0L && refreshedMeta?.fingerprint == expectedFp) {
                            syncedFromSiteLogo = true
                            break
                        }
                    }
                    if (syncedFromSiteLogo) break
                }
                if (syncedFromSiteLogo) continue
            }

            // 4. Fallback to live `/api/crypto-icons` map from the Daraei Cloudflare Worker
            val candidates = buildCandidateKeys(asset.id, asset.symbol, asset.name)
            val matchedKey = candidates.firstOrNull { urlMap.containsKey(it) }
            if (matchedKey != null) {
                val rawUrl = urlMap[matchedKey]
                if (!rawUrl.isNullOrBlank()) {
                    val synced = syncIconFromSource(
                        context = context,
                        key = primaryKey,
                        rawSource = rawUrl,
                        circularCrop = false,
                        forceRefresh = forceRefresh,
                    )
                    if (synced) anyChanged = true
                    continue
                }
            }
        }

        anyChanged
    }

    /**
     * Loads or fetches a single asset's LIVE icon from the PWA (used by Compose asset pickers).
     * Never stops at a bundled/hardcoded fallback when online!
     */
    suspend fun loadOrFetchBitmap(
        context: Context,
        id: String?,
        symbol: String?,
        name: String? = null,
        category: String? = null,
        iconUrl: String? = null,
    ): Bitmap {
        val cleanId = id?.trim()?.lowercase().orEmpty()
        val primaryKey = safeKey(cleanId).ifEmpty { safeKey(symbol.orEmpty()) }

        // If we already have a fresh live PWA icon on disk, return it immediately
        if (primaryKey.isNotEmpty()) {
            val meta = readIconMeta(context, primaryKey)
            val isFresh = meta != null && (System.currentTimeMillis() - meta.fetchedAtMs) < ICON_REVALIDATE_TTL_MS
            if (isFresh) {
                getLiveSyncedBitmap(context, id, symbol, name)?.let { return it }
            }
        }

        if (primaryKey.isNotEmpty()) {
            runCatching {
                prefetchAssetIcons(
                    context = context,
                    assets = listOf(
                        AssetIconRequest(
                            id = cleanId.ifEmpty { primaryKey },
                            symbol = symbol.orEmpty(),
                            name = name,
                            category = category,
                            iconUrl = iconUrl,
                        ),
                    ),
                    forceRefresh = false,
                )
            }
        }

        return resolveSiteIconBitmap(context, id, symbol, name, category)
    }

    /**
     * Exact key priority matching `getCryptoIcon()` in `src/index.html`:
     * 1) asset.id
     * 2) normalized name / id
     * 3) stripped multiplier prefixes (`1000...`, `1m...`, `ok...`)
     * 4) asset.symbol
     */
    private fun buildCandidateKeys(id: String?, symbol: String?, name: String?): List<String> {
        val out = LinkedHashSet<String>()
        val idKey = id?.let(::safeKey).orEmpty()
        val symKey = symbol?.let(::safeKey).orEmpty()
        val nameNorm = normalizeCryptoName(name)
        val idNorm = normalizeCryptoName(id)

        if (idKey.isNotEmpty()) out.add(idKey)
        if (nameNorm.isNotEmpty()) out.add(nameNorm)
        if (idNorm.isNotEmpty()) out.add(idNorm)

        val refKey = idKey.ifEmpty { symKey }
        if (refKey.isNotEmpty()) {
            val stripped = refKey.replace(Regex("^(?:1000+|1m)"), "")
            if (stripped.isNotEmpty() && stripped != refKey) out.add(stripped)
            if (refKey.startsWith("ok") && refKey.length > 3) out.add(refKey.substring(2))
        }
        if (symKey.isNotEmpty()) out.add(symKey)
        return out.toList()
    }

    private fun loadOrFetchIconMap(
        context: Context,
        forceRefresh: Boolean = false,
    ): Map<String, String> {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            cachedIconUrls?.let { cached ->
                if (cached.isNotEmpty() && (now - cachedIconUrlsFetchedAt) < MAP_TTL_MS) {
                    return cached
                }
            }
        }

        val mapFile = File(iconDir(context), MAP_FILE_NAME)
        val diskFresh = !forceRefresh &&
            mapFile.exists() &&
            mapFile.length() > 16L &&
            (now - mapFile.lastModified()) < MAP_TTL_MS

        if (diskFresh) {
            val parsed = parseIconMap(runCatching { mapFile.readText() }.getOrNull())
            if (parsed.isNotEmpty()) {
                cachedIconUrls = parsed
                cachedIconUrlsFetchedAt = mapFile.lastModified()
                return parsed
            }
        }

        val url = DaraeiConfig.resolveSafeAppUrl(DaraeiConfig.CRYPTO_ICONS_ENDPOINT)
        val fetched = runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull()

        if (!fetched.isNullOrBlank()) {
            val parsed = parseIconMap(fetched)
            if (parsed.isNotEmpty()) {
                runCatching { mapFile.writeText(fetched) }
                cachedIconUrls = parsed
                cachedIconUrlsFetchedAt = now
                return parsed
            }
        }

        if (mapFile.exists()) {
            val parsed = parseIconMap(runCatching { mapFile.readText() }.getOrNull())
            if (parsed.isNotEmpty()) {
                cachedIconUrls = parsed
                cachedIconUrlsFetchedAt = mapFile.lastModified()
                return parsed
            }
        }
        return emptyMap()
    }

    private fun parseIconMap(rawJson: String?): Map<String, String> {
        if (rawJson.isNullOrBlank()) return emptyMap()
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyMap()
        val iconsObj = root.optJSONObject("icons") ?: root
        val result = HashMap<String, String>(iconsObj.length())
        val keys = iconsObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = iconsObj.optString(k, "").trim()
            if (v.isNotEmpty()) {
                result[safeKey(k)] = v
            }
        }
        return result
    }

    private fun resolveIconUrl(rawSource: String): String? {
        val trimmed = rawSource.trim()
        return when {
            trimmed.startsWith("https://") || trimmed.startsWith("http://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> DaraeiConfig.BASE_URL.trimEnd('/') + trimmed
            else -> null
        }
    }

    /**
     * Syncs a single icon from an inline SVG, `data:image/...` URI, or HTTP/HTTPS URL with ETag
     * and TTL revalidation. Returns `true` if a new/updated bitmap was written to disk.
     */
    private fun syncIconFromSource(
        context: Context,
        key: String,
        rawSource: String,
        circularCrop: Boolean,
        forceRefresh: Boolean,
        fingerprintPrefix: String = "",
    ): Boolean {
        val trimmed = rawSource.trim()
        if (trimmed.isEmpty()) return false

        val outFile = File(iconDir(context), "$key.png")
        val existingMeta = readIconMeta(context, key)
        val now = System.currentTimeMillis()

        // Inline SVG directly in JSON
        if (trimmed.startsWith("<svg") || trimmed.startsWith("<?xml")) {
            val fp = "${fingerprintPrefix}svg:${sha256Short(trimmed)}"
            if (!forceRefresh && outFile.exists() && outFile.length() > 0L && existingMeta?.fingerprint == fp) {
                return false
            }
            val rendered = renderSvgStringToBitmap(trimmed, ICON_SIZE_PX) ?: return false
            val prepared = finalizeLiveBitmap(rendered, circularCrop)
            saveLiveIconToDiskAndMemory(context, key, prepared, fp, etag = null)
            return true
        }

        // Data URI (`data:image/svg+xml;...` or `data:image/png;base64,...`)
        if (trimmed.startsWith("data:image/")) {
            val fp = "${fingerprintPrefix}data:${sha256Short(trimmed)}"
            if (!forceRefresh && outFile.exists() && outFile.length() > 0L && existingMeta?.fingerprint == fp) {
                return false
            }
            val decoded = decodeDataUriToBitmap(trimmed, ICON_SIZE_PX) ?: return false
            val prepared = finalizeLiveBitmap(decoded, circularCrop)
            saveLiveIconToDiskAndMemory(context, key, prepared, fp, etag = null)
            return true
        }

        val resolvedUrl = resolveIconUrl(trimmed) ?: return false
        val fp = "${fingerprintPrefix}url:$resolvedUrl"
        val sameSource = existingMeta?.fingerprint == fp
        val stillFresh = !forceRefresh &&
            sameSource &&
            outFile.exists() &&
            outFile.length() > 0L &&
            (now - existingMeta.fetchedAtMs) < ICON_REVALIDATE_TTL_MS
        if (stillFresh) return false

        val reqBuilder = Request.Builder()
            .url(resolvedUrl)
            .header("Cache-Control", "no-cache")
            .get()
        if (sameSource && !existingMeta?.etag.isNullOrBlank() && outFile.exists() && outFile.length() > 0L) {
            reqBuilder.header("If-None-Match", existingMeta!!.etag!!)
        }

        var responseEtag: String? = null
        var notModified = false
        val bytes = runCatching {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 304) {
                    notModified = true
                    responseEtag = resp.header("ETag") ?: existingMeta?.etag
                    return@use null
                }
                if (!resp.isSuccessful) return@use null
                val contentType = resp.header("Content-Type")?.lowercase().orEmpty()
                if (contentType.contains("text/html") || contentType.contains("application/json")) {
                    return@use null
                }
                responseEtag = resp.header("ETag")
                resp.body?.bytes()
            }
        }.getOrNull()

        if (notModified) {
            writeIconMeta(context, key, IconMeta(fp, now, responseEtag))
            return false
        }
        if (bytes == null || bytes.isEmpty()) return false

        val source = decodeImageOrSvg(bytes, ICON_SIZE_PX) ?: return false
        val prepared = finalizeLiveBitmap(source, circularCrop)
        saveLiveIconToDiskAndMemory(context, key, prepared, fp, responseEtag)
        return true
    }

    private fun finalizeLiveBitmap(source: Bitmap, circularCrop: Boolean): Bitmap {
        val prepared = if (circularCrop) {
            toCircularBitmap(source, ICON_SIZE_PX)
        } else {
            prepareCryptoBitmap(source, ICON_SIZE_PX)
        }
        if (prepared !== source) {
            source.recycle()
        }
        return prepared
    }

    private fun saveLiveIconToDiskAndMemory(
        context: Context,
        key: String,
        bitmap: Bitmap,
        fingerprint: String,
        etag: String?,
    ) {
        val outFile = File(iconDir(context), "$key.png")
        runCatching {
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        }
        writeIconMeta(context, key, IconMeta(fingerprint, System.currentTimeMillis(), etag))
        memoryCache.put(key, bitmap)
        // Evict derived size-cached bitmaps so widgets immediately pick up the new PWA icon
        renderedSiteIconCache.evictAll()
    }

    private fun readIconMeta(context: Context, key: String): IconMeta? {
        val file = File(iconDir(context), "$key.src")
        if (!file.exists()) return null
        val raw = runCatching { file.readText() }.getOrNull()?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val parts = raw.split("|", limit = 3)
        if (parts.size < 2) return null
        val ts = parts[1].toLongOrNull() ?: 0L
        val etag = parts.getOrNull(2)?.takeIf { it.isNotBlank() }
        return IconMeta(parts[0], ts, etag)
    }

    private fun writeIconMeta(context: Context, key: String, meta: IconMeta) {
        val file = File(iconDir(context), "$key.src")
        runCatching {
            file.writeText("${meta.fingerprint}|${meta.fetchedAtMs}|${meta.etag.orEmpty()}")
        }
    }

    private fun decodeDataUriToBitmap(dataUri: String, sizePx: Int): Bitmap? {
        val commaIdx = dataUri.indexOf(',')
        if (commaIdx <= 0 || commaIdx >= dataUri.lastIndex) return null
        val header = dataUri.substring(0, commaIdx).lowercase()
        val payload = dataUri.substring(commaIdx + 1)
        return runCatching {
            if (header.contains("image/svg+xml")) {
                val svgText = if (header.contains(";base64")) {
                    String(Base64.decode(payload, Base64.DEFAULT), Charsets.UTF_8)
                } else {
                    URLDecoder.decode(payload, "UTF-8")
                }
                renderSvgStringToBitmap(svgText, sizePx)
            } else if (header.contains(";base64")) {
                val bytes = Base64.decode(payload, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } else {
                null
            }
        }.getOrNull()
    }

    private fun decodeImageOrSvg(bytes: ByteArray, sizePx: Int): Bitmap? {
        val head = String(bytes.take(64).toByteArray()).trimStart()
        if (head.startsWith("<svg") || head.startsWith("<?xml")) {
            return renderSvgStringToBitmap(String(bytes, Charsets.UTF_8), sizePx)
        }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
    }

    private fun renderBundledFlagSvg(context: Context, code: String, sizePx: Int): Bitmap? {
        return runCatching {
            context.applicationContext.assets.open("widget_icons/flags/$code.svg").use { stream ->
                val svg = SVG.getFromInputStream(stream)
                renderSvgToCircularBitmap(svg, sizePx)
            }
        }.getOrNull()
    }

    private fun renderSvgStringToBitmap(svgMarkup: String, sizePx: Int): Bitmap? {
        return runCatching {
            val svg = SVG.getFromString(svgMarkup)
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            svg.setDocumentWidth(sizePx.toFloat())
            svg.setDocumentHeight(sizePx.toFloat())
            svg.renderToCanvas(canvas)
            bitmap
        }.getOrNull()
    }

    private fun renderSvgToCircularBitmap(svg: SVG, sizePx: Int): Bitmap {
        val raw = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(raw)
        svg.setDocumentWidth(sizePx.toFloat())
        svg.setDocumentHeight(sizePx.toFloat())
        svg.renderToCanvas(canvas)
        val circular = toCircularBitmap(raw, sizePx)
        if (circular !== raw) raw.recycle()
        return circular
    }

    /**
     * Offline-only emergency fallback for gold/silver/coin assets BEFORE the live PWA syncs its
     * rendered `<svg>` or `/api/prices` icon. Overridden immediately once live PWA sync completes.
     */
    private fun renderMetalIconBitmap(context: Context, id: String, sizePx: Int): Bitmap {
        val isCoin = id == "coin" || id == "bahar" || id == "halfcoin" ||
            id == "quartercoin" || id == "quarter" || id == "rob" || id == "gramcoin"

        val coinBadge = when (id) {
            "halfcoin" -> "½"
            "quartercoin", "quarter", "rob" -> "¼"
            "gramcoin" -> "1g"
            else -> ""
        }
        val isSilver = id == "silver999" || id.contains("silver")
        val barLabel = when {
            isSilver -> "999"
            id == "gold18" -> "18K"
            id == "gold24" -> "24K"
            id == "mesghal" || id == "gram" -> "مثقال"
            else -> "999.9"
        }

        val svgMarkup = if (isCoin) {
            buildFallbackGoldCoinSvg(hasBadge = coinBadge.isNotEmpty())
        } else {
            buildFallbackGoldBarSvg(isSilver = isSilver)
        }

        val bitmap = renderSvgStringToBitmap(svgMarkup, sizePx)
            ?: Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val blackFont = runCatching {
            ResourcesCompat.getFont(context, R.font.vazirmatn_black)
        }.getOrNull() ?: Typeface.DEFAULT_BOLD

        if (isCoin && coinBadge.isNotEmpty()) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = blackFont
                color = 0xFF78350F.toInt()
                textAlign = Paint.Align.CENTER
                textSize = sizePx * (if (coinBadge.length > 2) 7f else 9f) / 36f
            }
            canvas.drawText(coinBadge, sizePx * 0.5f, sizePx * (21.5f / 36f), paint)
        } else if (!isCoin) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = blackFont
                color = if (isSilver) 0xFF475569.toInt() else 0xFF854D0E.toInt()
                textAlign = Paint.Align.CENTER
                textSize = sizePx * (if (barLabel.length > 3) 2.5f else 3.0f) / 36f
            }
            canvas.drawText(barLabel, sizePx * 0.5f, sizePx * (16.7f / 36f), paint)
        }
        return bitmap
    }

    private fun buildFallbackGoldCoinSvg(hasBadge: Boolean): String {
        val centerOrnament = if (hasBadge) {
            ""
        } else {
            """
            <path d="M18 11.5v13M11.5 18h13M13.4 13.4l9.2 9.2M13.4 22.6l9.2-9.2" stroke="#78350f" stroke-width="0.85" stroke-linecap="round" opacity="0.45"/>
            <circle cx="18" cy="18" r="2.8" fill="#fef08a" stroke="#854d0e" stroke-width="0.7"/>
            """.trimIndent()
        }
        return """
            <svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 36 36" fill="none">
              <defs>
                <linearGradient id="gc_rim" x1="3" y1="3" x2="33" y2="33" gradientUnits="userSpaceOnUse">
                  <stop offset="0%" stop-color="#fef9c3"/>
                  <stop offset="40%" stop-color="#eab308"/>
                  <stop offset="100%" stop-color="#854d0e"/>
                </linearGradient>
                <linearGradient id="gc_face" x1="5" y1="5" x2="31" y2="31" gradientUnits="userSpaceOnUse">
                  <stop offset="0%" stop-color="#fef08a"/>
                  <stop offset="30%" stop-color="#eab308"/>
                  <stop offset="70%" stop-color="#ca8a04"/>
                  <stop offset="100%" stop-color="#a16207"/>
                </linearGradient>
              </defs>
              <circle cx="18" cy="18.5" r="15" fill="#000000" opacity="0.12"/>
              <circle cx="18" cy="18" r="15" fill="url(#gc_rim)"/>
              <circle cx="18" cy="18" r="13.5" stroke="#ffffff" stroke-width="0.7" stroke-dasharray="1 1.5" opacity="0.6"/>
              <circle cx="18" cy="18" r="12.5" fill="url(#gc_face)"/>
              <circle cx="18" cy="18" r="9.5" stroke="#78350f" stroke-width="0.7" stroke-dasharray="0.6 1.2" opacity="0.55"/>
              $centerOrnament
              <path d="M8 14A12 12 0 0 1 18 6" stroke="#ffffff" stroke-width="1" stroke-linecap="round" opacity="0.7"/>
            </svg>
        """.trimIndent()
    }

    private fun buildFallbackGoldBarSvg(isSilver: Boolean): String {
        val g1 = if (isSilver) "#ffffff" else "#fffbeb"
        val g2 = if (isSilver) "#e2e8f0" else "#fde047"
        val g3 = if (isSilver) "#94a3b8" else "#eab308"
        val f1 = if (isSilver) "#94a3b8" else "#ca8a04"
        val f2 = if (isSilver) "#475569" else "#854d0e"
        return """
            <svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 36 36" fill="none">
              <defs>
                <linearGradient id="gb_t" x1="8" y1="9" x2="28" y2="20" gradientUnits="userSpaceOnUse">
                  <stop offset="0%" stop-color="$g1"/>
                  <stop offset="40%" stop-color="$g2"/>
                  <stop offset="100%" stop-color="$g3"/>
                </linearGradient>
                <linearGradient id="gb_f" x1="4" y1="19" x2="32" y2="28" gradientUnits="userSpaceOnUse">
                  <stop offset="0%" stop-color="$g3"/>
                  <stop offset="60%" stop-color="$f1"/>
                  <stop offset="100%" stop-color="$f2"/>
                </linearGradient>
                <linearGradient id="gb_s" x1="4" y1="16" x2="9" y2="28" gradientUnits="userSpaceOnUse">
                  <stop offset="0%" stop-color="$f1"/>
                  <stop offset="100%" stop-color="$f2"/>
                </linearGradient>
              </defs>
              <ellipse cx="18" cy="28" rx="13" ry="3" fill="#000000" opacity="0.12"/>
              <polygon points="4,20 32,20 29,27 7,27" fill="url(#gb_f)"/>
              <polygon points="4,20 7,27 7,16 9,12" fill="url(#gb_s)"/>
              <polygon points="9,11 27,11 32,20 4,20" fill="url(#gb_t)"/>
              <line x1="9" y1="11" x2="27" y2="11" stroke="#ffffff" stroke-width="1" stroke-linecap="round" opacity="0.75"/>
              <line x1="4" y1="20" x2="32" y2="20" stroke="#ffffff" stroke-width="0.8" opacity="0.55"/>
              <rect x="13.5" y="13.5" width="9" height="4" rx="1" fill="$f1" opacity="0.35"/>
            </svg>
        """.trimIndent()
    }

    private fun renderLetterFallbackBitmap(context: Context, label: String, sizePx: Int): Bitmap {
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val radius = sizePx / 2f
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF334155.toInt()
        }
        canvas.drawCircle(radius, radius, radius, bgPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = sizePx * 0.04f
            color = 0x44FFFFFF
        }
        canvas.drawCircle(radius, radius, radius - borderPaint.strokeWidth / 2f, borderPaint)

        val font = runCatching {
            ResourcesCompat.getFont(context, R.font.vazirmatn_bold)
        }.getOrNull() ?: Typeface.DEFAULT_BOLD
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = font
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = sizePx * if (label.length >= 3) 0.30f else 0.38f
        }
        val fm = textPaint.fontMetrics
        val baseline = radius - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, radius, baseline, textPaint)
        return output
    }

    /**
     * Normalizes a live PWA icon onto a transparent square canvas so ALL icons match the live
     * Daraei website's uniform circular & equal-size visual style:
     * 1. Strips opaque white square mattes on all 4 corners while keeping interior white symbols.
     * 2. If the icon still has an opaque square background on all 4 corners (such as Solana's
     *    dark/gradient square logo), applies the same circular `border-radius: 50%` crop used by
     *    the website so square logos never clash with circular logos.
     * 3. For genuinely transparent-corner icons (e.g., Tether diamond, Gold bar, circular SVGs),
     *    preserves their natural silhouette and trims excessive empty outer margin so every asset
     *    renders with uniform visual size.
     */
    internal fun prepareCryptoBitmap(source: Bitmap, sizePx: Int): Bitmap {
        val cleaned = stripOpaqueWhiteMatteIfNeeded(source)
        val tightBounds = findContentBounds(cleaned)

        // Opaque square OR rounded-square logos (e.g. Solana dark square, even with outer margin)
        // -> crop to tight content bounds and apply uniform circular `border-radius: 50%` crop
        if (hasOpaqueSquareBackground(cleaned, tightBounds)) {
            val circular = toCircularBitmap(cleaned, sizePx, tightBounds)
            if (cleaned !== source) {
                cleaned.recycle()
            }
            return circular
        }

        // Trim excessive transparent margin on high-res live icons so all logos share equal visual size
        val contentRect = findTrimmedContentRect(cleaned, tightBounds)
        if (contentRect == null && cleaned.width == sizePx && cleaned.height == sizePx) {
            return if (cleaned === source) {
                source.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                cleaned
            }
        }

        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val srcRect = contentRect ?: Rect(0, 0, cleaned.width, cleaned.height)
        val targetSpan = if (contentRect != null) sizePx * 0.94f else sizePx.toFloat()
        val srcW = srcRect.width().coerceAtLeast(1).toFloat()
        val srcH = srcRect.height().coerceAtLeast(1).toFloat()
        val scale = minOf(targetSpan / srcW, targetSpan / srcH)
        val dstW = srcW * scale
        val dstH = srcH * scale
        val left = (sizePx - dstW) / 2f
        val top = (sizePx - dstH) / 2f
        val dstRect = RectF(left, top, left + dstW, top + dstH)
        canvas.drawBitmap(cleaned, srcRect, dstRect, paint)
        if (cleaned !== source) {
            cleaned.recycle()
        }
        return output
    }

    /**
     * Detects both sharp-square and rounded-square (including padded square) opaque icons by
     * sampling the 4 diagonal points at 10% inset inside the tight content bounding box.
     * For any inscribed circle, diamond (USDT/ETH), or horizontal bar (Gold 18K), those 4 points
     * lie strictly outside the shape (distance 0.566 > radius 0.50) and remain transparent.
     */
    internal fun hasOpaqueSquareBackground(bitmap: Bitmap, bounds: Rect? = findContentBounds(bitmap)): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return false
        val rect = bounds ?: Rect(0, 0, w, h)
        val cw = rect.width()
        val ch = rect.height()
        if (cw < 8 || ch < 8) return false

        val insetX = (cw * 0.10f).toInt().coerceAtLeast(1)
        val insetY = (ch * 0.10f).toInt().coerceAtLeast(1)
        val leftX = (rect.left + insetX).coerceIn(0, w - 1)
        val rightX = (rect.right - 1 - insetX).coerceIn(0, w - 1)
        val topY = (rect.top + insetY).coerceIn(0, h - 1)
        val bottomY = (rect.bottom - 1 - insetY).coerceIn(0, h - 1)

        val corners = arrayOf(
            leftX to topY,
            rightX to topY,
            leftX to bottomY,
            rightX to bottomY,
        )
        return corners.all { (x, y) -> Color.alpha(bitmap.getPixel(x, y)) >= 200 }
    }

    private fun findContentBounds(bitmap: Bitmap): Rect? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return null
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                if (Color.alpha(pixels[rowOffset + x]) > 20) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX <= minX || maxY <= minY) return null
        return Rect(minX, minY, maxX + 1, maxY + 1)
    }

    private fun findTrimmedContentRect(bitmap: Bitmap, bounds: Rect?): Rect? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 32 || h < 32 || bounds == null) return null
        val maxSpanRatio = maxOf(
            bounds.width().toFloat() / w.toFloat(),
            bounds.height().toFloat() / h.toFloat(),
        )
        // Only trim when excessive transparent outer margin shrinks the visible icon below 84%
        if (maxSpanRatio >= 0.84f) return null
        return bounds
    }

    internal fun stripOpaqueWhiteMatteIfNeeded(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 4 || h < 4) return source

        fun isOpaqueWhite(px: Int): Boolean {
            val a = Color.alpha(px)
            val r = Color.red(px)
            val g = Color.green(px)
            val b = Color.blue(px)
            return a >= 245 && r >= 240 && g >= 240 && b >= 240
        }

        val c0 = source.getPixel(0, 0)
        val c1 = source.getPixel(w - 1, 0)
        val c2 = source.getPixel(0, h - 1)
        val c3 = source.getPixel(w - 1, h - 1)
        if (!isOpaqueWhite(c0) || !isOpaqueWhite(c1) || !isOpaqueWhite(c2) || !isOpaqueWhite(c3)) {
            return source
        }

        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val visited = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0

        fun enqueueIfNearWhite(x: Int, y: Int) {
            val idx = y * w + x
            if (visited[idx]) return
            val px = pixels[idx]
            val a = Color.alpha(px)
            val r = Color.red(px)
            val g = Color.green(px)
            val b = Color.blue(px)
            if (a >= 200 && r >= 228 && g >= 228 && b >= 228) {
                visited[idx] = true
                queue[tail++] = idx
            }
        }

        enqueueIfNearWhite(0, 0)
        enqueueIfNearWhite(w - 1, 0)
        enqueueIfNearWhite(0, h - 1)
        enqueueIfNearWhite(w - 1, h - 1)

        while (head < tail) {
            val idx = queue[head++]
            pixels[idx] = Color.TRANSPARENT
            val x = idx % w
            val y = idx / w
            if (x > 0) enqueueIfNearWhite(x - 1, y)
            if (x + 1 < w) enqueueIfNearWhite(x + 1, y)
            if (y > 0) enqueueIfNearWhite(x, y - 1)
            if (y + 1 < h) enqueueIfNearWhite(x, y + 1)
        }

        val mutable = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        mutable.setPixels(pixels, 0, w, 0, 0, w, h)
        return mutable
    }

    private fun toCircularBitmap(source: Bitmap, sizePx: Int, cropBounds: Rect? = null): Bitmap {
        val outSize = sizePx.coerceAtLeast(1)
        val srcW = source.width.coerceAtLeast(1)
        val srcH = source.height.coerceAtLeast(1)
        val bounds = cropBounds ?: Rect(0, 0, srcW, srcH)
        // Center-crop (`object-fit: cover`) so rectangular flags or icons never stretch into ovals
        val minSide = minOf(bounds.width(), bounds.height()).coerceAtLeast(1).toFloat()
        val cropLeft = bounds.exactCenterX() - minSide / 2f
        val cropTop = bounds.exactCenterY() - minSide / 2f

        val srcPixels = IntArray(srcW * srcH)
        source.getPixels(srcPixels, 0, srcW, 0, 0, srcW, srcH)
        val dstPixels = IntArray(outSize * outSize)

        val center = (outSize - 1) / 2f
        val radius = outSize / 2f
        val maxDist = radius + 0.5f
        val scale = minSide / outSize.toFloat()

        for (y in 0 until outSize) {
            val dy = y - center
            val rowOffset = y * outSize
            val sy = (cropTop + (y + 0.5f) * scale - 0.5f).coerceIn(0f, (srcH - 1).toFloat())
            val y0 = sy.toInt()
            val y1 = (y0 + 1).coerceAtMost(srcH - 1)
            val wy = sy - y0
            val wyInv = 1f - wy

            for (x in 0 until outSize) {
                val dx = x - center
                val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist >= maxDist) {
                    dstPixels[rowOffset + x] = Color.TRANSPARENT
                    continue
                }
                val edgeAlpha = (maxDist - dist).coerceIn(0f, 1f)

                val sx = (cropLeft + (x + 0.5f) * scale - 0.5f).coerceIn(0f, (srcW - 1).toFloat())
                val x0 = sx.toInt()
                val x1 = (x0 + 1).coerceAtMost(srcW - 1)
                val wx = sx - x0
                val wxInv = 1f - wx

                val p00 = srcPixels[y0 * srcW + x0]
                val p10 = srcPixels[y0 * srcW + x1]
                val p01 = srcPixels[y1 * srcW + x0]
                val p11 = srcPixels[y1 * srcW + x1]

                val w00 = wxInv * wyInv
                val w10 = wx * wyInv
                val w01 = wxInv * wy
                val w11 = wx * wy

                val a = ((Color.alpha(p00) * w00 + Color.alpha(p10) * w10 + Color.alpha(p01) * w01 + Color.alpha(p11) * w11) * edgeAlpha)
                    .toInt().coerceIn(0, 255)
                val r = (Color.red(p00) * w00 + Color.red(p10) * w10 + Color.red(p01) * w01 + Color.red(p11) * w11)
                    .toInt().coerceIn(0, 255)
                val g = (Color.green(p00) * w00 + Color.green(p10) * w10 + Color.green(p01) * w01 + Color.green(p11) * w11)
                    .toInt().coerceIn(0, 255)
                val b = (Color.blue(p00) * w00 + Color.blue(p10) * w10 + Color.blue(p01) * w01 + Color.blue(p11) * w11)
                    .toInt().coerceIn(0, 255)

                dstPixels[rowOffset + x] = Color.argb(a, r, g, b)
            }
        }

        val output = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
        output.setPixels(dstPixels, 0, outSize, 0, 0, outSize, outSize)
        return output
    }
}
