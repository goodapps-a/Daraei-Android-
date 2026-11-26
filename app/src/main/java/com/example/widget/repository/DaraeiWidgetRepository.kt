package com.example.widget.repository

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.example.bridge.SecureTokenStore
import com.example.shell.NetworkMonitor
import com.example.widget.api.DaraeiWidgetApiService
import com.example.widget.cache.WidgetCacheStore
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioSnapshot
import com.example.widget.model.PortfolioSummary
import com.example.widget.model.WatchlistSnapshot
import com.example.widget.ui.PortfolioWidget
import com.example.widget.ui.WatchlistWidget
import java.io.IOException

data class WatchlistWidgetUiState(
    val snapshot: WatchlistSnapshot,
    val currencyUnit: CurrencyUnit,
)

data class PortfolioWidgetUiState(
    val isLoggedIn: Boolean,
    val summary: PortfolioSummary,
    val lastUpdatedEpochMillis: Long,
    val isOffline: Boolean,
    val currencyUnit: CurrencyUnit,
    val privacyMode: Boolean,
)

/**
 * Coordinates real backend fetches (when configured), live PWA bridge snapshots, encrypted token
 * reads, local JSON cache, and Glance widget updates. Never injects fake/sample numbers.
 */
class DaraeiWidgetRepository(context: Context) {

    private val appContext = context.applicationContext
    private val tokenStore = SecureTokenStore(appContext)
    private val cacheStore = WidgetCacheStore(appContext)
    private val apiService = DaraeiWidgetApiService()
    private val networkMonitor = NetworkMonitor(appContext)

    fun readWatchlistUiState(): WatchlistWidgetUiState {
        val cached = cacheStore.loadWatchlist()
        val offline = !networkMonitor.isCurrentlyOnline() || cached.isOffline
        return WatchlistWidgetUiState(
            snapshot = cached.copy(isOffline = offline),
            currencyUnit = tokenStore.getCurrencyUnit(),
        )
    }

    fun readPortfolioUiState(): PortfolioWidgetUiState {
        val isLoggedIn = tokenStore.hasAuthToken()
        if (!isLoggedIn) {
            return PortfolioWidgetUiState(
                isLoggedIn = false,
                summary = PortfolioCalculator.calculatePortfolio(emptyList()),
                lastUpdatedEpochMillis = 0L,
                isOffline = !networkMonitor.isCurrentlyOnline(),
                currencyUnit = tokenStore.getCurrencyUnit(),
                privacyMode = tokenStore.isPrivacyModeEnabled(),
            )
        }
        val cached = cacheStore.loadPortfolio()
        val offline = !networkMonitor.isCurrentlyOnline() || cached.isOffline
        return PortfolioWidgetUiState(
            isLoggedIn = true,
            summary = PortfolioCalculator.calculatePortfolio(cached.holdings),
            lastUpdatedEpochMillis = cached.lastUpdatedEpochMillis,
            isOffline = offline,
            currencyUnit = tokenStore.getCurrencyUnit(),
            privacyMode = tokenStore.isPrivacyModeEnabled(),
        )
    }

    /**
     * Ingests real live data pushed directly from the trusted Daraei PWA through DaraeiJsBridge.
     */
    fun ingestBridgeSnapshot(watchlistJson: String?, portfolioJson: String?) {
        val now = System.currentTimeMillis()
        if (!watchlistJson.isNullOrBlank()) {
            val items = apiService.parseWatchlistJson(watchlistJson)
            if (items != null) {
                cacheStore.saveWatchlist(
                    WatchlistSnapshot(
                        items = items,
                        lastUpdatedEpochMillis = now,
                        isOffline = false,
                    ),
                )
            }
        }
        if (!portfolioJson.isNullOrBlank() && tokenStore.hasAuthToken()) {
            val holdings = apiService.parsePortfolioJson(portfolioJson)
            if (holdings != null) {
                cacheStore.savePortfolio(
                    PortfolioSnapshot(
                        holdings = holdings,
                        lastUpdatedEpochMillis = now,
                        isOffline = false,
                    ),
                )
            }
        }
    }

    fun clearPrivatePortfolioData() {
        cacheStore.clearPortfolio()
    }

    /**
     * Performs background sync against the real Daraei backend (once Worker endpoints are configured)
     * and gracefully preserves cached real data with an offline flag when disconnected.
     */
    suspend fun syncFromBackend(): Boolean {
        if (!networkMonitor.isCurrentlyOnline()) {
            cacheStore.markWatchlistOffline(true)
            cacheStore.markPortfolioOffline(true)
            refreshAllWidgets()
            return false
        }

        val now = System.currentTimeMillis()
        val token = tokenStore.getAuthToken()
        var encounteredNetworkError = false

        if (apiService.isWatchlistEndpointConfigured()) {
            try {
                val items = apiService.fetchWatchlist(token)
                if (items != null) {
                    cacheStore.saveWatchlist(
                        WatchlistSnapshot(
                            items = items,
                            lastUpdatedEpochMillis = now,
                            isOffline = false,
                        ),
                    )
                }
            } catch (_: IOException) {
                encounteredNetworkError = true
                cacheStore.markWatchlistOffline(true)
            }
        } else {
            cacheStore.markWatchlistOffline(false)
        }

        if (!token.isNullOrBlank() && apiService.isPortfolioEndpointConfigured()) {
            try {
                val holdings = apiService.fetchPortfolio(token)
                if (holdings != null) {
                    cacheStore.savePortfolio(
                        PortfolioSnapshot(
                            holdings = holdings,
                            lastUpdatedEpochMillis = now,
                            isOffline = false,
                        ),
                    )
                }
            } catch (_: IOException) {
                encounteredNetworkError = true
                cacheStore.markPortfolioOffline(true)
            }
        } else if (!token.isNullOrBlank()) {
            cacheStore.markPortfolioOffline(false)
        }

        refreshAllWidgets()
        return !encounteredNetworkError
    }

    suspend fun refreshAllWidgets() {
        WatchlistWidget().updateAll(appContext)
        PortfolioWidget().updateAll(appContext)
    }
}
