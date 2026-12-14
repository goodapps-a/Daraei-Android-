package com.example.widget.api

import com.example.config.DaraeiConfig
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.DaraeiUserDataPayload
import com.example.widget.model.PortfolioHoldingInput
import com.example.widget.model.PortfolioTransactionInput
import com.example.widget.model.WatchlistItem
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Url
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface PricesFetchResult {
    data class Success(val items: List<WatchlistItem>) : PricesFetchResult
    data class HttpError(val code: Int) : PricesFetchResult
    data object NetworkError : PricesFetchResult
}

sealed interface UserDataFetchResult {
    data class Success(val payload: DaraeiUserDataPayload) : UserDataFetchResult
    data object Unauthorized : UserDataFetchResult
    data class HttpError(val code: Int) : UserDataFetchResult
    data object NetworkError : UserDataFetchResult
}

sealed interface AppAuthExchangeResult {
    data class Success(val token: String) : AppAuthExchangeResult
    data object ExpiredOrReused : AppAuthExchangeResult
    data object InvalidCode : AppAuthExchangeResult
    data object RateLimited : AppAuthExchangeResult
    data object NetworkError : AppAuthExchangeResult
    data class ServerError(val code: Int) : AppAuthExchangeResult
}

interface DaraeiBackendEndpoints {
    @GET
    suspend fun getRawJson(
        @Url endpointUrl: String,
        @Header("Authorization") authorization: String? = null,
    ): Response<ResponseBody>

    @POST
    suspend fun postRawJson(
        @Url endpointUrl: String,
        @Body body: RequestBody,
        @Header("Cache-Control") cacheControl: String? = null,
        @Header("X-Requested-With") requestedWith: String? = null,
    ): Response<ResponseBody>
}

/**
 * Retrofit/OkHttp client wired directly to the verified Daraei Cloudflare Worker endpoints:
 * - `GET /api/prices` -> live market prices (`items` map of 370+ real assets)
 * - `GET /api/me/data` -> authenticated user's holdings, featured list, watch list, and settings
 * - `GET /api/history?id=<id>&range=1D` -> intraday price points for Single Asset sparklines
 * - `POST /api/auth/app/exchange` -> one-time Android auth code exchange
 */
class DaraeiWidgetApiService(
    private val baseUrl: String = DaraeiConfig.BASE_URL,
    customClient: OkHttpClient? = null,
) {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val okHttpClient: OkHttpClient = customClient ?: OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36 ${DaraeiConfig.APP_USER_AGENT_MARKER}",
                )
                .header("Accept", "application/json, */*")
                .header("Referer", baseUrl)
                .build()
            chain.proceed(req)
        }
        .build()

    private val endpoints: DaraeiBackendEndpoints by lazy {
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .build()
            .create(DaraeiBackendEndpoints::class.java)
    }

    private fun buildEndpointUrl(path: String): String {
        return baseUrl.trimEnd('/') + if (path.startsWith("/")) path else "/$path"
    }

    fun isWatchlistEndpointConfigured(): Boolean = DaraeiConfig.PRICES_ENDPOINT.isNotBlank()

    fun isPortfolioEndpointConfigured(): Boolean = DaraeiConfig.USER_DATA_ENDPOINT.isNotBlank()

    suspend fun fetchLivePricesResult(
        featuredIds: List<String> = DaraeiConfig.DEFAULT_FEATURED_IDS,
    ): PricesFetchResult {
        val url = buildEndpointUrl(DaraeiConfig.PRICES_ENDPOINT)
        return try {
            val response = endpoints.getRawJson(url, null)
            if (!response.isSuccessful) {
                return PricesFetchResult.HttpError(response.code())
            }
            val body = response.body()?.string() ?: return PricesFetchResult.HttpError(response.code())
            val parsed = parsePricesApiResponse(body, featuredIds)
                ?: return PricesFetchResult.HttpError(response.code())
            PricesFetchResult.Success(parsed)
        } catch (_: IOException) {
            PricesFetchResult.NetworkError
        }
    }

    suspend fun fetchLivePrices(
        featuredIds: List<String> = DaraeiConfig.DEFAULT_FEATURED_IDS,
    ): List<WatchlistItem>? {
        return when (val result = fetchLivePricesResult(featuredIds)) {
            is PricesFetchResult.Success -> result.items
            else -> null
        }
    }

    suspend fun fetchUserDataResult(authToken: String): UserDataFetchResult {
        if (authToken.isBlank()) return UserDataFetchResult.Unauthorized
        val url = buildEndpointUrl(DaraeiConfig.USER_DATA_ENDPOINT)
        return try {
            val response = endpoints.getRawJson(url, "Bearer $authToken")
            if (response.code() == 401) {
                return UserDataFetchResult.Unauthorized
            }
            if (!response.isSuccessful) {
                return UserDataFetchResult.HttpError(response.code())
            }
            val body = response.body()?.string() ?: return UserDataFetchResult.HttpError(response.code())
            val parsed = parseUserDataResponse(body)
                ?: return UserDataFetchResult.HttpError(response.code())
            UserDataFetchResult.Success(parsed)
        } catch (_: IOException) {
            UserDataFetchResult.NetworkError
        }
    }

    suspend fun fetchUserData(authToken: String): DaraeiUserDataPayload? {
        return when (val result = fetchUserDataResult(authToken)) {
            is UserDataFetchResult.Success -> result.payload
            else -> null
        }
    }

    /**
     * Exchanges a short-lived one-time app login code received via Android Verified App Link
     * (`/auth/app-callback?code=...`) for a session Bearer token via `POST /api/auth/app/exchange`.
     */
    suspend fun exchangeAppAuthCodeResult(code: String): AppAuthExchangeResult {
        val trimmed = code.trim()
        if (!DaraeiConfig.isValidExchangeCode(trimmed)) {
            return AppAuthExchangeResult.InvalidCode
        }
        val url = buildEndpointUrl(DaraeiConfig.AUTH_EXCHANGE_ENDPOINT)
        return try {
            val payload = JSONObject().put("code", trimmed).toString()
            val body = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
            val response = endpoints.postRawJson(
                endpointUrl = url,
                body = body,
                cacheControl = "no-store",
                requestedWith = "com.aistudio.daraei.k7m2px",
            )
            when (response.code()) {
                400 -> return AppAuthExchangeResult.InvalidCode
                401, 409, 410 -> return AppAuthExchangeResult.ExpiredOrReused
                429 -> return AppAuthExchangeResult.RateLimited
            }
            if (!response.isSuccessful) {
                return AppAuthExchangeResult.ServerError(response.code())
            }
            val raw = response.body()?.string() ?: return AppAuthExchangeResult.ServerError(response.code())
            val json = runCatching { JSONObject(raw) }.getOrNull()
                ?: return AppAuthExchangeResult.ServerError(response.code())
            val dataObj = json.optJSONObject("data")
            val token = listOf(
                json.optString("token", ""),
                json.optString("sessionToken", ""),
                dataObj?.optString("token", "").orEmpty(),
                dataObj?.optString("sessionToken", "").orEmpty(),
            ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (DaraeiConfig.isValidAuthToken(token)) {
                AppAuthExchangeResult.Success(token)
            } else {
                AppAuthExchangeResult.ServerError(response.code())
            }
        } catch (_: IOException) {
            AppAuthExchangeResult.NetworkError
        }
    }

    suspend fun exchangeAppAuthCode(code: String): String? {
        return when (val result = exchangeAppAuthCodeResult(code)) {
            is AppAuthExchangeResult.Success -> result.token
            else -> null
        }
    }

    suspend fun fetchAssetSparkline(assetId: String, range: String = "1D"): List<Double> {
        val safeId = assetId.trim().lowercase()
        if (!ASSET_ID_REGEX.matches(safeId)) return emptyList()
        val url = DaraeiConfig.resolveSafeAppUrl(
            "${DaraeiConfig.HISTORY_ENDPOINT}?id=$safeId&range=$range",
        )
        return runCatching {
            val response = endpoints.getRawJson(url, null)
            if (!response.isSuccessful) return@runCatching emptyList()
            val body = response.body()?.string() ?: return@runCatching emptyList()
            parseHistoryPoints(body)
        }.getOrDefault(emptyList())
    }

    /**
     * Parses the exact `/api/prices` response:
     * `{ "version": 1, "updatedAt": ..., "items": { "usd": { "price": ..., "change": ..., "currency": "IRT", ... }, ... } }`
     */
    fun parsePricesApiResponse(
        rawJson: String,
        featuredIds: List<String> = DaraeiConfig.DEFAULT_FEATURED_IDS,
    ): List<WatchlistItem>? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val itemsObj = root.optJSONObject("items") ?: return null
        val featuredSet = featuredIds.map { it.lowercase() }.toSet()
        val parsed = mutableListOf<WatchlistItem>()

        val keys = itemsObj.keys()
        while (keys.hasNext()) {
            val rawId = keys.next()
            val id = rawId.trim().lowercase()
            val obj = itemsObj.optJSONObject(rawId) ?: continue
            val price = obj.optDouble("price", Double.NaN)
            if (price.isNaN() || price <= 0.0) continue

            val change = obj.optDouble("change", 0.0).takeIf { !it.isNaN() && !it.isInfinite() } ?: 0.0
            val currency = obj.optString("currency", "IRT").trim().uppercase()
            val kind = obj.optString("kind", "").trim().lowercase()
            val cat = obj.optString("cat", kind).trim().lowercase()
            val volume = obj.optDouble("volume", 0.0).takeIf { !it.isNaN() && !it.isInfinite() } ?: 0.0

            val fallbackMeta = KNOWN_ASSET_METADATA[id]
            val name = obj.optString("name", "").trim()
                .ifBlank { fallbackMeta?.first ?: id.uppercase() }
            val symbol = obj.optString("symbol", "").trim()
                .ifBlank { fallbackMeta?.second ?: id.uppercase() }
            val isUsdQuoted = currency != "IRT" && currency != "IRR" && currency != "TOMAN"
            val iconUrl = listOf(
                obj.optString("icon", ""),
                obj.optString("iconUrl", ""),
                obj.optString("logo", ""),
                obj.optString("image", ""),
            ).firstOrNull { it.isNotBlank() }?.trim()

            parsed += WatchlistItem(
                id = id,
                name = name,
                symbol = symbol,
                latestPrice = price,
                changePercent = change,
                quoteLabel = if (isUsdQuoted) currency else null,
                isUsdQuoted = isUsdQuoted,
                isFeatured = id in featuredSet,
                category = cat.ifBlank { if (isUsdQuoted) "crypto" else "currency" },
                volume = volume,
                iconUrl = iconUrl,
            )
        }

        val featuredOrder = featuredIds.mapIndexed { idx, s -> s.lowercase() to idx }.toMap()
        return parsed.sortedWith(
            compareBy<WatchlistItem>(
                { featuredOrder[it.id] ?: Int.MAX_VALUE },
                {
                    when {
                        !it.isUsdQuoted && it.category == "currency" -> 0
                        !it.isUsdQuoted && it.category == "gold" -> 1
                        !it.isUsdQuoted -> 2
                        else -> 3
                    }
                },
                { -it.volume },
                { it.name },
            ),
        )
    }

    /**
     * Parses both `/api/me/data` (`{ ok: true, data: { holdings, featured, watch, settings } }`)
     * AND localStorage `darayi-v5` (`{ holdings, featured, watch, unit, portfolioUnit, privacy, theme }`).
     */
    fun parseUserDataResponse(rawJson: String): DaraeiUserDataPayload? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val dataObj = root.optJSONObject("data") ?: root
        val settingsObj = dataObj.optJSONObject("settings") ?: dataObj

        val hasHoldingsField = dataObj.has("holdings") && !dataObj.isNull("holdings")
        val hasFeaturedField = dataObj.has("featured") && !dataObj.isNull("featured")
        val featuredCustomized = when {
            settingsObj.has("featuredCustomized") -> settingsObj.optBoolean("featuredCustomized", false)
            dataObj.has("featuredCustomized") -> dataObj.optBoolean("featuredCustomized", false)
            else -> null
        }

        val transactions = parseTransactionsArray(dataObj.optJSONArray("holdings"))
        val featuredIds = parseStringArray(dataObj.optJSONArray("featured"))
        val watchIds = parseStringArray(dataObj.optJSONArray("watch"))

        val rawUnit = settingsObj.optString("unit", "")
            .ifBlank { settingsObj.optString("portfolioUnit", "") }
            .trim()
            .lowercase()
        val unit = when (rawUnit) {
            "rial", "irr" -> CurrencyUnit.RIAL
            "toman", "irt" -> CurrencyUnit.TOMAN
            else -> null
        }

        val privacy = when {
            settingsObj.has("privacy") -> settingsObj.optBoolean("privacy", false)
            dataObj.has("privacy") -> dataObj.optBoolean("privacy", false)
            else -> null
        }

        val rawTheme = settingsObj.optString("theme", "")
            .ifBlank { dataObj.optString("theme", "") }
            .trim()
            .lowercase()
        val isDark = when (rawTheme) {
            "dark" -> true
            "light" -> false
            else -> null
        }

        return DaraeiUserDataPayload(
            transactions = transactions,
            featuredIds = featuredIds,
            watchIds = watchIds,
            currencyUnit = unit,
            privacyMode = privacy,
            isDarkTheme = isDark,
            hasHoldingsField = hasHoldingsField,
            hasFeaturedField = hasFeaturedField,
            featuredCustomized = featuredCustomized,
        )
    }

    /**
     * Parses `/api/history?id=...&range=1D` response: `{ "points": [[ts, price], ...] }`.
     */
    fun parseHistoryPoints(rawJson: String): List<Double> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("points") ?: return emptyList()
        val values = ArrayList<Double>(arr.length())
        for (i in 0 until arr.length()) {
            val pair = arr.optJSONArray(i) ?: continue
            if (pair.length() < 2) continue
            val price = pair.optDouble(1, Double.NaN)
            if (!price.isNaN() && !price.isInfinite() && price > 0.0) {
                values += price
            }
        }
        // Downsample smoothly to <= 40 points while preserving exact first, last, and peak shape
        val targetCount = 40
        if (values.size <= targetCount) return values
        val sampled = ArrayList<Double>(targetCount)
        sampled.add(values.first())
        val innerCount = targetCount - 2
        val bucketSize = (values.size - 2).toDouble() / innerCount.toDouble()
        for (i in 0 until innerCount) {
            val start = 1 + (i * bucketSize).toInt()
            val end = (1 + ((i + 1) * bucketSize).toInt()).coerceAtMost(values.size - 1)
            if (start >= end) {
                sampled.add(values[start.coerceAtMost(values.lastIndex)])
            } else {
                var sum = 0.0
                for (j in start until end) sum += values[j]
                sampled.add(sum / (end - start))
            }
        }
        sampled.add(values.last())
        return sampled
    }

    fun parseWatchlistJson(rawJson: String): List<WatchlistItem>? {
        val type = Types.newParameterizedType(List::class.java, WatchlistItem::class.java)
        val adapter = moshi.adapter<List<WatchlistItem>>(type)
        return runCatching { adapter.fromJson(rawJson) }.getOrNull()
    }

    fun parsePortfolioJson(rawJson: String): List<PortfolioHoldingInput>? {
        val type = Types.newParameterizedType(List::class.java, PortfolioHoldingInput::class.java)
        val adapter = moshi.adapter<List<PortfolioHoldingInput>>(type)
        return runCatching { adapter.fromJson(rawJson) }.getOrNull()
    }

    private fun parseTransactionsArray(arr: JSONArray?): List<PortfolioTransactionInput> {
        if (arr == null) return emptyList()
        val list = ArrayList<PortfolioTransactionInput>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val assetId = obj.optString("assetId", "").trim().lowercase()
            if (assetId.isEmpty()) continue
            val qty = obj.optDouble("qty", 0.0)
            val buyPrice = obj.optDouble("buyPrice", 0.0)
            val fee = obj.optDouble("fee", 0.0).takeIf { !it.isNaN() } ?: 0.0
            if (qty.isNaN() || qty <= 0.0 || buyPrice.isNaN()) continue
            list += PortfolioTransactionInput(
                assetId = assetId,
                qty = qty,
                buyPrice = buyPrice,
                fee = fee,
                side = obj.optString("side", "buy").trim().lowercase().ifBlank { "buy" },
                wallet = obj.optString("wallet", "اصلی").ifBlank { "اصلی" },
                toWallet = obj.optString("toWallet", "").takeIf { it.isNotBlank() },
                date = obj.optString("date", ""),
                createdAt = obj.optLong("createdAt", 0L),
            )
        }
        return list
    }

    private fun parseStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim().lowercase()
            if (s.isNotEmpty()) list += s
        }
        return list.distinct()
    }

    companion object {
        private val ASSET_ID_REGEX = Regex("^[a-z0-9]{1,20}$")

        /**
         * Exact fallback Persian names/symbols from src/index.html `seed` for items whose `/api/prices`
         * entry omits `name` or `symbol` (e.g. `usdt`).
         */
        private val KNOWN_ASSET_METADATA: Map<String, Pair<String, String>> = mapOf(
            "usdt" to ("تتر" to "USDT"),
            "usd" to ("دلار آمریکا" to "USD"),
            "eur" to ("یورو" to "EUR"),
            "gbp" to ("پوند انگلیس" to "GBP"),
            "aed" to ("درهم امارات" to "AED"),
            "try" to ("لیر ترکیه" to "TRY"),
            "cad" to ("دلار کانادا" to "CAD"),
            "gold18" to ("طلای ۱۸ عیار" to "Gold18"),
            "gold24" to ("طلای ۲۴ عیار" to "Gold24"),
            "gram" to ("طلای آب‌شده" to "مثقال"),
            "coin" to ("سکه امامی" to "سکه"),
            "bahar" to ("سکه بهار آزادی" to "بهار"),
            "halfcoin" to ("نیم‌سکه" to "نیم"),
            "quartercoin" to ("ربع‌سکه" to "ربع"),
            "gramcoin" to ("سکه گرمی" to "گرمی"),
            "silver999" to ("نقره ۹۹۹" to "Silver999"),
            "btc" to ("بیت‌کوین" to "BTC"),
            "eth" to ("اتریوم" to "ETH"),
            "sol" to ("سولانا" to "SOL"),
            "bnb" to ("بایننس کوین" to "BNB"),
            "xrp" to ("ریپل" to "XRP"),
        )
    }
}
