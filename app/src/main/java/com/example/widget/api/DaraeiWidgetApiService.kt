package com.example.widget.api

import com.example.config.DaraeiConfig
import com.example.widget.model.PortfolioHoldingInput
import com.example.widget.model.WatchlistItem
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Url
import java.util.concurrent.TimeUnit

interface DaraeiBackendEndpoints {
    @GET
    suspend fun getWatchlist(
        @Url endpointUrl: String,
        @Header("Authorization") authorization: String?,
    ): Response<List<WatchlistItem>>

    @GET
    suspend fun getPortfolio(
        @Url endpointUrl: String,
        @Header("Authorization") authorization: String,
    ): Response<List<PortfolioHoldingInput>>
}

/**
 * Retrofit/OkHttp client for fetching real data from the existing Daraei Cloudflare Worker.
 *
 * Strictly obeys the rule "Never guess API endpoints": if [DaraeiConfig.WATCHLIST_ENDPOINT] or
 * [DaraeiConfig.PORTFOLIO_ENDPOINT] is blank, no network request is made until exact routes from
 * `src/worker.js` are wired in.
 */
class DaraeiWidgetApiService {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val endpoints: DaraeiBackendEndpoints by lazy {
        Retrofit.Builder()
            .baseUrl(DaraeiConfig.BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(DaraeiBackendEndpoints::class.java)
    }

    fun isWatchlistEndpointConfigured(): Boolean = DaraeiConfig.WATCHLIST_ENDPOINT.isNotBlank()

    fun isPortfolioEndpointConfigured(): Boolean = DaraeiConfig.PORTFOLIO_ENDPOINT.isNotBlank()

    suspend fun fetchWatchlist(authToken: String?): List<WatchlistItem>? {
        val path = DaraeiConfig.WATCHLIST_ENDPOINT.trim()
        if (path.isEmpty()) return null
        val url = DaraeiConfig.resolveSafeAppUrl(path)
        val authHeader = authToken?.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
        val response = endpoints.getWatchlist(url, authHeader)
        return if (response.isSuccessful) response.body() else null
    }

    suspend fun fetchPortfolio(authToken: String): List<PortfolioHoldingInput>? {
        val path = DaraeiConfig.PORTFOLIO_ENDPOINT.trim()
        if (path.isEmpty()) return null
        val url = DaraeiConfig.resolveSafeAppUrl(path)
        val response = endpoints.getPortfolio(url, "Bearer $authToken")
        return if (response.isSuccessful) response.body() else null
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
}
