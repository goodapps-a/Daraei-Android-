package com.example.widget.cache

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.caverock.androidsvg.SVG
import com.example.R
import com.example.config.DaraeiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Exact Android implementation of the Daraei website's icon pipeline (`src/index.html` —
 * `assetIcon()`, `goldCoinSvg()`, `goldBarSvg()`, `COUNTRY_FLAGS`, and `getCryptoIcon()`):
 *
 * 1. Gold bars & coins (`gold18`, `gold24`, `coin`, `bahar`, `halfcoin`, `quartercoin`,
 *    `gramcoin`, `silver999`, `gram`/`mesghal`): rendered from the exact site SVG markup via
 *    AndroidSVG + Vazirmatn Black badge overlay.
 * 2. Fiat currencies (all 38 `COUNTRY_FLAGS` codes): rendered from the exact bundled repository
 *    SVGs in `assets/widget_icons/flags/<code>.svg` via AndroidSVG.
 * 3. Cryptocurrencies: loaded from bundled `assets/widget_icons/crypto/<key>.png` -> on-disk
 *    cache -> live `/api/crypto-icons?v=7` + `/logos/crypto/<id>.png` using browser-grade headers
 *    (preventing Cloudflare WAF 403 responses) and following exact `getCryptoIcon()` key priority.
 */
object WidgetIconCache {

    private const val ICON_DIR_NAME = "widget_icons_v2"
    private const val MAP_FILE_NAME = "crypto_icons_map.json"
    private const val MAP_TTL_MS = 24L * 60L * 60L * 1000L
    private const val ICON_SIZE_PX = 108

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

    internal fun memoryCacheSizeKb(): Int = memoryCache.size() + renderedSiteIconCache.size()

    internal fun memoryCacheMaxKb(): Int = CRYPTO_MEMORY_CACHE_MAX_KB + SITE_ICON_CACHE_MAX_KB

    internal fun clearMemoryCaches() {
        memoryCache.evictAll()
        renderedSiteIconCache.evictAll()
    }

    /**
     * Exact 38-country `COUNTRY_FLAGS` map verbatim from `src/index.html`.
     */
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

    private fun iconDir(context: Context): File {
        return File(context.applicationContext.cacheDir, ICON_DIR_NAME).apply { mkdirs() }
    }

    private fun safeKey(raw: String): String {
        return raw.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "")
    }

    private fun normalizeCryptoName(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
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
     * Synchronous, guaranteed non-null site-faithful bitmap resolver for widgets and Compose pickers.
     * Matches `assetIcon(a)` from `src/index.html` exactly:
     * 1) Gold bars / Silver bars / Gold coins (exact SVG + Vazirmatn Black badge)
     * 2) Fiat flags (exact bundled repo SVG from `assets/widget_icons/flags/<code>.svg`)
     * 3) Crypto logos (bundled repo PNG -> disk cache PNG -> clean circular monogram fallback)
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

        // 1. Gold Bars & Gold Coins — exact site SVGs
        if (isMetalAsset(cleanId, category)) {
            val metalKey = "metal_${cleanId}_$sizePx"
            renderedSiteIconCache.get(metalKey)?.let { if (!it.isRecycled) return it }
            val bmp = renderMetalIconBitmap(context, cleanId, sizePx)
            renderedSiteIconCache.put(metalKey, bmp)
            return bmp
        }

        // 2. Fiat country flags — exact bundled repo SVGs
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

        // 2b. Tether (USDT): exact borderless teal shield SVG with transparent background (no circle behind it, matching site)
        if (cleanId == "usdt" || cleanSym == "usdt") {
            val usdtKey = "crypto_usdt_svg_$sizePx"
            renderedSiteIconCache.get(usdtKey)?.let { if (!it.isRecycled) return it }
            val rendered = renderSvgStringToBitmap(buildExactTetherSvg(), sizePx)
            if (rendered != null) {
                renderedSiteIconCache.put(usdtKey, rendered)
                return rendered
            }
        }

        // 3. Crypto icon — bundled repo PNG or cached live PNG (natural shape, NO forced circle backdrop)
        getCachedBitmap(context, cleanId, cleanSym, name)?.let { cached ->
            if (cached.width == sizePx && cached.height == sizePx) return cached
            return Bitmap.createScaledBitmap(cached, sizePx, sizePx, true)
        }

        // 4. Clean circular letter badge fallback (matching `handleFlagImgError` in `src/index.html`)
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
     * Synchronous fast-path read for crypto PNG bitmaps:
     * checks in-memory cache -> bundled repo `assets/widget_icons/crypto/<key>.png` -> disk cache.
     */
    fun getCachedBitmap(
        context: Context,
        id: String?,
        symbol: String?,
        name: String? = null,
    ): Bitmap? {
        val candidates = buildCandidateKeys(id, symbol, name)
        for (key in candidates) {
            memoryCache.get(key)?.let { if (!it.isRecycled) return it }

            // Check bundled GitHub repo PNG in assets/widget_icons/crypto/
            val bundled = runCatching {
                context.applicationContext.assets.open("widget_icons/crypto/$key.png").use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()
            if (bundled != null) {
                val clean = prepareCryptoBitmap(bundled, ICON_SIZE_PX)
                if (clean !== bundled) bundled.recycle()
                memoryCache.put(key, clean)
                return clean
            }

            // Check on-disk cache downloaded from live Worker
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
     * Prefetches missing crypto icons from `/api/crypto-icons?v=7` and `/logos/crypto/<id>.png`.
     */
    suspend fun prefetchIcons(
        context: Context,
        assets: Collection<Pair<String, String>>,
    ) = withContext(Dispatchers.IO) {
        if (assets.isEmpty()) return@withContext
        val urlMap = loadOrFetchIconMap(context)

        for ((rawId, rawSymbol) in assets) {
            val cleanId = rawId.trim().lowercase()
            if (isMetalAsset(cleanId, null) || resolveFlagCountryCode(cleanId, rawSymbol) != null) {
                continue
            }
            if (getCachedBitmap(context, rawId, rawSymbol) != null) continue

            val candidates = buildCandidateKeys(rawId, rawSymbol, null)
            val matchedKey = candidates.firstOrNull { urlMap.containsKey(it) }
            if (matchedKey != null) {
                val rawUrl = urlMap[matchedKey]
                if (!rawUrl.isNullOrBlank()) {
                    val bmp = downloadAndCacheIcon(context, safeKey(rawId).ifEmpty { matchedKey }, rawUrl)
                    if (bmp != null) continue
                }
            }

            // Direct site fallback: https://darayi.clearworks.workers.dev/logos/crypto/<id>.png
            val directKey = safeKey(rawId).ifEmpty { safeKey(rawSymbol) }
            if (directKey.isNotEmpty()) {
                downloadAndCacheIcon(
                    context = context,
                    key = directKey,
                    rawUrl = "/logos/crypto/$directKey.png",
                )
            }
        }
    }

    /**
     * Loads or fetches a single asset icon asynchronously (used by Compose asset pickers).
     */
    suspend fun loadOrFetchBitmap(
        context: Context,
        id: String?,
        symbol: String?,
        name: String? = null,
        category: String? = null,
    ): Bitmap {
        val cleanId = id?.trim()?.lowercase().orEmpty()
        if (isMetalAsset(cleanId, category) || resolveFlagCountryCode(cleanId, symbol) != null) {
            return resolveSiteIconBitmap(context, id, symbol, name, category)
        }
        getCachedBitmap(context, id, symbol, name)?.let { return it }

        withContext(Dispatchers.IO) {
            val urlMap = loadOrFetchIconMap(context)
            val candidates = buildCandidateKeys(id, symbol, name)
            val matchedKey = candidates.firstOrNull { urlMap.containsKey(it) }
            val storeKey = safeKey(id.orEmpty()).ifEmpty { matchedKey ?: safeKey(symbol.orEmpty()) }
            if (matchedKey != null && storeKey.isNotEmpty()) {
                val rawUrl = urlMap[matchedKey]
                if (!rawUrl.isNullOrBlank()) {
                    val downloaded = downloadAndCacheIcon(context, storeKey, rawUrl)
                    if (downloaded != null) return@withContext
                }
            }
            if (storeKey.isNotEmpty()) {
                downloadAndCacheIcon(context, storeKey, "/logos/crypto/$storeKey.png")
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

    private fun loadOrFetchIconMap(context: Context): Map<String, String> {
        cachedIconUrls?.let { if (it.isNotEmpty()) return it }

        val mapFile = File(iconDir(context), MAP_FILE_NAME)
        val isFresh = mapFile.exists() &&
            mapFile.length() > 16L &&
            (System.currentTimeMillis() - mapFile.lastModified()) < MAP_TTL_MS

        if (isFresh) {
            val parsed = parseIconMap(runCatching { mapFile.readText() }.getOrNull())
            if (parsed.isNotEmpty()) {
                cachedIconUrls = parsed
                return parsed
            }
        }

        val url = DaraeiConfig.resolveSafeAppUrl(DaraeiConfig.CRYPTO_ICONS_ENDPOINT)
        val fetched = runCatching {
            val req = Request.Builder().url(url).get().build()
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
                return parsed
            }
        }

        if (mapFile.exists()) {
            val parsed = parseIconMap(runCatching { mapFile.readText() }.getOrNull())
            if (parsed.isNotEmpty()) {
                cachedIconUrls = parsed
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

    private fun downloadAndCacheIcon(
        context: Context,
        key: String,
        rawUrl: String,
    ): Bitmap? {
        val resolvedUrl = when {
            rawUrl.startsWith("https://") || rawUrl.startsWith("http://") -> rawUrl
            rawUrl.startsWith("/") -> DaraeiConfig.BASE_URL.trimEnd('/') + rawUrl
            else -> return null
        }
        val bytes = runCatching {
            val req = Request.Builder().url(resolvedUrl).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.bytes()
            }
        }.getOrNull() ?: return null

        val source = decodeImageOrSvg(bytes, ICON_SIZE_PX) ?: return null
        val prepared = prepareCryptoBitmap(source, ICON_SIZE_PX)
        if (prepared !== source) {
            source.recycle()
        }

        val outFile = File(iconDir(context), "$key.png")
        runCatching {
            FileOutputStream(outFile).use { fos ->
                prepared.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        }
        memoryCache.put(key, prepared)
        return prepared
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
     * Renders the EXACT `goldCoinSvg` and `goldBarSvg` from `src/index.html` via AndroidSVG,
     * then draws any badge text (`18K`, `24K`, `999`, `½`, `¼`, `1g`, `مثقال`) with authentic
     * Vazirmatn Black (900) so Persian & numeric labels match the live site 1:1.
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
            buildExactGoldCoinSvg(hasBadge = coinBadge.isNotEmpty())
        } else {
            buildExactGoldBarSvg(isSilver = isSilver)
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

    private fun buildExactGoldCoinSvg(hasBadge: Boolean): String {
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

    private fun buildExactGoldBarSvg(isSilver: Boolean): String {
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
     * Exact Tether (USDT) diamond shield logo with transparent background and ZERO backdrop circle,
     * matching how Tether is rendered on the live Daraei website.
     */
    private fun buildExactTetherSvg(): String = """
        <svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 36 36" fill="none">
          <path d="M8.6 4.8 C7.3 4.8 6.2 5.5 5.6 6.7 L1.7 14.3 C1.2 15.3 1.4 16.5 2.1 17.3 L16.2 31.8 C17.2 32.8 18.8 32.8 19.8 31.8 L33.9 17.3 C34.6 16.5 34.8 15.3 34.3 14.3 L30.4 6.7 C29.8 5.5 28.7 4.8 27.4 4.8 Z" fill="#009393"/>
          <path fill-rule="evenodd" clip-rule="evenodd" d="M10.4 9.5 H25.6 V12.8 H19.8 V15.3 C23.6 15.5 26.5 16.5 26.5 17.7 C26.5 19.0 23.6 20.0 19.8 20.2 V26.3 H16.2 V20.2 C12.4 20.0 9.5 19.0 9.5 17.7 C9.5 16.5 12.4 15.5 16.2 15.3 V12.8 H10.4 V9.5 Z M18.0 19.0 C21.9 19.0 24.6 18.3 24.6 17.5 C24.6 16.8 22.3 16.2 19.8 16.0 V18.1 C19.2 18.2 18.6 18.2 18.0 18.2 C17.4 18.2 16.8 18.2 16.2 18.1 V16.0 C13.7 16.2 11.4 16.8 11.4 17.5 C11.4 18.3 14.1 19.0 18.0 19.0 Z" fill="#FFFFFF"/>
        </svg>
    """.trimIndent()

    /**
     * Scales a crypto PNG cleanly onto a transparent square canvas preserving its exact natural
     * silhouette (no forced circular crop or backdrop circle). If the source PNG has an accidental
     * opaque white square matte on all 4 corners, removes only the outer corner-connected white
     * background while keeping interior white symbols untouched.
     */
    internal fun prepareCryptoBitmap(source: Bitmap, sizePx: Int): Bitmap {
        val cleaned = stripOpaqueWhiteMatteIfNeeded(source)
        if (cleaned.width == sizePx && cleaned.height == sizePx) {
            return if (cleaned === source) {
                source.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                cleaned
            }
        }
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val srcW = cleaned.width.coerceAtLeast(1).toFloat()
        val srcH = cleaned.height.coerceAtLeast(1).toFloat()
        val scale = minOf(sizePx / srcW, sizePx / srcH)
        val dstW = srcW * scale
        val dstH = srcH * scale
        val left = (sizePx - dstW) / 2f
        val top = (sizePx - dstH) / 2f
        val srcRect = Rect(0, 0, cleaned.width, cleaned.height)
        val dstRect = RectF(left, top, left + dstW, top + dstH)
        canvas.drawBitmap(cleaned, srcRect, dstRect, paint)
        if (cleaned !== source) {
            cleaned.recycle()
        }
        return output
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

    private fun toCircularBitmap(source: Bitmap, sizePx: Int): Bitmap {
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val radius = sizePx / 2f
        canvas.drawCircle(radius, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val srcRect = Rect(0, 0, source.width, source.height)
        val dstRect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        canvas.drawBitmap(source, srcRect, dstRect, paint)
        return output
    }
}
