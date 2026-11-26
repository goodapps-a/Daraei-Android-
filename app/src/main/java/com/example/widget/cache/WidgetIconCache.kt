package com.example.widget.cache

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.example.config.DaraeiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Fetches and caches real circular crypto icon PNGs from the Daraei Worker (`/api/crypto-icons?v=7`)
 * so widgets and asset pickers show authentic crypto logos (BTC, ETH, SOL, DOGE, XRP, TON, etc.)
 * matching the live website instead of a generic fallback icon.
 */
object WidgetIconCache {

    private const val ICON_DIR_NAME = "widget_icons"
    private const val MAP_FILE_NAME = "crypto_icons_map.json"
    private const val MAP_TTL_MS = 24L * 60L * 60L * 1000L
    private const val ICON_SIZE_PX = 96

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val memoryCache = ConcurrentHashMap<String, Bitmap>()
    @Volatile
    private var cachedIconUrls: Map<String, String>? = null

    private fun iconDir(context: Context): File {
        return File(context.applicationContext.cacheDir, ICON_DIR_NAME).apply { mkdirs() }
    }

    private fun safeKey(raw: String): String {
        return raw.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "")
    }

    /**
     * Synchronous fast-path read for RemoteViews / Glance widget rendering.
     * Checks in-memory LRU and on-disk PNG cache. Returns null for fiat/gold or uncached coins.
     */
    fun getCachedBitmap(context: Context, id: String?, symbol: String?): Bitmap? {
        val candidates = listOfNotNull(id, symbol)
            .map { safeKey(it) }
            .filter { it.isNotEmpty() }
            .distinct()

        for (key in candidates) {
            memoryCache[key]?.let { if (!it.isRecycled) return it }
            val file = File(iconDir(context), "$key.png")
            if (file.exists() && file.length() > 0L) {
                val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
                if (decoded != null) {
                    memoryCache[key] = decoded
                    return decoded
                }
            }
        }
        return null
    }

    /**
     * Ensures `/api/crypto-icons?v=7` map is loaded and downloads circular PNG icons for the
     * requested `(id, symbol)` pairs into disk + memory cache.
     */
    suspend fun prefetchIcons(
        context: Context,
        assets: Collection<Pair<String, String>>,
    ) = withContext(Dispatchers.IO) {
        if (assets.isEmpty()) return@withContext
        val urlMap = loadOrFetchIconMap(context)
        if (urlMap.isEmpty()) return@withContext

        for ((rawId, rawSymbol) in assets) {
            val idKey = safeKey(rawId)
            val symKey = safeKey(rawSymbol)
            val targetKey = when {
                idKey.isNotEmpty() && urlMap.containsKey(idKey) -> idKey
                symKey.isNotEmpty() && urlMap.containsKey(symKey) -> symKey
                else -> continue
            }
            if (getCachedBitmap(context, targetKey, null) != null) continue
            val rawUrl = urlMap[targetKey] ?: continue
            downloadAndCacheCircularIcon(context, targetKey, rawUrl)
        }
    }

    /**
     * Loads or fetches a single icon bitmap asynchronously (used by Compose asset pickers).
     */
    suspend fun loadOrFetchBitmap(
        context: Context,
        id: String?,
        symbol: String?,
    ): Bitmap? {
        getCachedBitmap(context, id, symbol)?.let { return it }
        return withContext(Dispatchers.IO) {
            val urlMap = loadOrFetchIconMap(context)
            val idKey = id?.let(::safeKey).orEmpty()
            val symKey = symbol?.let(::safeKey).orEmpty()
            val targetKey = when {
                idKey.isNotEmpty() && urlMap.containsKey(idKey) -> idKey
                symKey.isNotEmpty() && urlMap.containsKey(symKey) -> symKey
                else -> return@withContext null
            }
            val rawUrl = urlMap[targetKey] ?: return@withContext null
            downloadAndCacheCircularIcon(context, targetKey, rawUrl)
        }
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

        // Fallback to stale disk map if network failed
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

    private fun downloadAndCacheCircularIcon(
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

        val source = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
            ?: return null
        val circular = toCircularBitmap(source, ICON_SIZE_PX)
        if (circular !== source) {
            source.recycle()
        }

        val outFile = File(iconDir(context), "$key.png")
        runCatching {
            FileOutputStream(outFile).use { fos ->
                circular.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        }
        memoryCache[key] = circular
        return circular
    }

    private fun toCircularBitmap(source: Bitmap, sizePx: Int): Bitmap {
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val radius = sizePx / 2f
        canvas.drawCircle(radius, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val srcRect = Rect(0, 0, source.width, source.height)
        val dstRect = Rect(0, 0, sizePx, sizePx)
        canvas.drawBitmap(source, srcRect, dstRect, paint)
        return output
    }
}
