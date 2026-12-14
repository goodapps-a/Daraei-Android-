package com.example.widget.repository

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.example.bridge.SecureTokenStore
import com.example.shell.NetworkMonitor
import com.example.widget.api.DaraeiWidgetApiService
import com.example.widget.api.PricesFetchResult
import com.example.widget.api.UserDataFetchResult
import com.example.widget.cache.AssetIconRequest
import com.example.widget.cache.WidgetCacheStore
import com.example.widget.cache.WidgetIconCache
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioSnapshot
import com.example.widget.model.PortfolioSummary
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WatchlistSnapshot
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.ui.CustomWatchlistWidget
import com.example.widget.ui.PortfolioWidget
import com.example.widget.ui.SingleAssetWidget
import com.example.widget.ui.WatchlistWidget

sealed interface WidgetSyncOutcome {
    data object Success : WidgetSyncOutcome
    data object AuthCleared : WidgetSyncOutcome
    data class TransientFailure(val reason: String) : WidgetSyncOutcome
}

data class WatchlistWidgetUiState(
    val snapshot: WatchlistSnapshot,
    val currencyUnit: CurrencyUnit,
    val themeStyle: WidgetThemeStyle,
    val isExplicitlyEmpty: Boolean = false,
)

data class SingleAssetWidgetUiState(
    val selectedAsset: WatchlistItem?,
    val hasConfiguredSelection: Boolean,
    val lastUpdatedEpochMillis: Long,
    val isOffline: Boolean,
    val currencyUnit: CurrencyUnit,
    val themeStyle: WidgetThemeStyle,
)

data class CustomWatchlistWidgetUiState(
    val selectedItems: List<WatchlistItem>,
    val hasConfiguredSelection: Boolean,
    val lastUpdatedEpochMillis: Long,
    val isOffline: Boolean,
    val currencyUnit: CurrencyUnit,
    val themeStyle: WidgetThemeStyle,
)

data class PortfolioWidgetUiState(
    val isLoggedIn: Boolean,
    val summary: PortfolioSummary,
    val lastUpdatedEpochMillis: Long,
    val isOffline: Boolean,
    val currencyUnit: CurrencyUnit,
    val privacyMode: Boolean,
    val themeStyle: WidgetThemeStyle,
)

/**
 * Coordinates real live fetches from the Daraei Cloudflare Worker (`/api/prices`,
 * `/api/crypto-icons?v=7`, `/api/me/data`, `/api/history`), live PWA localStorage sync,
 * encrypted token reads, per-widget selections & themes, local JSON & icon cache, and Glance
 * widget updates. Never injects fake or sample numbers.
 */
class DaraeiWidgetRepository(
    context: Context,
    private val tokenStore: SecureTokenStore = SecureTokenStore(context.applicationContext),
    private val onRefreshWidgets: (suspend () -> Unit)? = null,
) {

    private val appContext = context.applicationContext
    private val cacheStore = WidgetCacheStore(appContext)
    private val selectionStore = WidgetSelectionStore(appContext)
    private val apiService = DaraeiWidgetApiService()
    private val networkMonitor = NetworkMonitor(appContext)

    fun readAllCachedAssets(): List<WatchlistItem> = cacheStore.loadWatchlist().items

    /**
     * Fetches the live 370+ asset list directly from `GET /api/prices` so Single Asset and Custom
     * Watchlist pickers show all real market assets immediately without opening the main app.
     */
    suspend fun loadAssetsForPicker(): List<WatchlistItem> {
        val featuredIds = selectionStore.getFeaturedAssetIds()
        if (networkMonitor.isCurrentlyOnline() && apiService.isWatchlistEndpointConfigured()) {
            runCatching {
                val live = apiService.fetchLivePrices(featuredIds)
                if (!live.isNullOrEmpty()) {
                    val existingSparklines = cacheStore.loadWatchlist().items
                        .associate { it.id to it.sparkline }
                    val merged = live.map { item ->
                        val cachedSpark = existingSparklines[item.id].orEmpty()
                        if (item.sparkline.isEmpty() && cachedSpark.isNotEmpty()) {
                            item.copy(sparkline = cachedSpark)
                        } else {
                            item
                        }
                    }
                    cacheStore.saveWatchlist(
                        WatchlistSnapshot(
                            items = merged,
                            lastUpdatedEpochMillis = System.currentTimeMillis(),
                            isOffline = false,
                        ),
                    )
                    return merged
                }
            }
        }
        return cacheStore.loadWatchlist().items
    }

    /**
     * Ensures live market prices are cached if a widget is rendered before the user ever opens
     * the app or triggers background sync.
     */
    suspend fun ensurePricesHydrated() {
        if (cacheStore.loadWatchlist().items.isEmpty() && networkMonitor.isCurrentlyOnline()) {
            runCatching { loadAssetsForPicker() }
        }
    }

    /**
     * Prefetches live icons directly from the PWA (`/api/prices` `icon`, `/api/crypto-icons`,
     * `/logos/crypto/...`, `/flags/...`) for the given items.
     */
    suspend fun prefetchIconsForItems(
        items: List<WatchlistItem>,
        forceRefresh: Boolean = false,
    ) {
        if (items.isEmpty() || !networkMonitor.isCurrentlyOnline()) return
        val requests = items.map { item ->
            AssetIconRequest(
                id = item.id,
                symbol = item.symbol,
                name = item.name,
                category = item.category,
                iconUrl = item.iconUrl,
            )
        }
        runCatching { WidgetIconCache.prefetchAssetIcons(appContext, requests, forceRefresh = forceRefresh) }
    }

    suspend fun prefetchIconsForIds(
        assetIds: List<String>,
        forceRefresh: Boolean = false,
    ) {
        if (assetIds.isEmpty() || !networkMonitor.isCurrentlyOnline()) return
        val byId = cacheStore.loadWatchlist().items.associateBy { it.id.lowercase() }
        val requests = assetIds.map { raw ->
            val id = raw.trim().lowercase()
            val item = byId[id]
            AssetIconRequest(
                id = id,
                symbol = item?.symbol ?: id,
                name = item?.name,
                category = item?.category,
                iconUrl = item?.iconUrl,
            )
        }
        runCatching { WidgetIconCache.prefetchAssetIcons(appContext, requests, forceRefresh = forceRefresh) }
    }

    /**
     * Ingests live `<img>` URLs, inline `<svg>` icons, and display labels captured verbatim from
     * the running PWA WebView DOM so any visual/icon change in the PWA propagates automatically.
     */
    suspend fun ingestPwaLiveIcons(payloadJson: String) {
        if (payloadJson.isBlank()) return
        val syncResult = runCatching {
            WidgetIconCache.ingestLivePwaIcons(appContext, payloadJson)
        }.getOrNull() ?: return

        var labelsChanged = false
        if (syncResult.liveLabelsById.isNotEmpty()) {
            val cached = cacheStore.loadWatchlist()
            if (cached.items.isNotEmpty()) {
                val updatedItems = cached.items.map { item ->
                    val live = syncResult.liveLabelsById[item.id.lowercase()]
                    if (live != null) {
                        val newName = live.first.ifBlank { item.name }
                        val newSym = live.second.ifBlank { item.symbol }
                        if (newName != item.name || newSym != item.symbol) {
                            labelsChanged = true
                            item.copy(name = newName, symbol = newSym)
                        } else {
                            item
                        }
                    } else {
                        item
                    }
                }
                if (labelsChanged) {
                    cacheStore.saveWatchlist(cached.copy(items = updatedItems))
                }
            }
        }

        if (syncResult.iconsChanged || labelsChanged) {
            refreshAllWidgets()
        }
    }

    /**
     * Ensures a selected single asset has both its real 1D sparkline (`/api/history`) and its
     * real circular crypto icon (`/api/crypto-icons?v=7`) cached on disk before rendering.
     */
    suspend fun refreshSparklineForAsset(assetId: String) {
        if (!networkMonitor.isCurrentlyOnline()) return
        val normalizedId = assetId.trim().lowercase()
        prefetchIconsForIds(listOf(normalizedId))
        val spark = apiService.fetchAssetSparkline(normalizedId, range = "1D")
        if (spark.size < 2) return
        val cached = cacheStore.loadWatchlist()
        if (cached.items.isEmpty()) return
        val updated = cached.items.map { item ->
            if (item.id == normalizedId) item.copy(sparkline = spark) else item
        }
        cacheStore.saveWatchlist(cached.copy(items = updated))
    }

    fun readWatchlistUiState(appWidgetId: Int): WatchlistWidgetUiState {
        val cached = cacheStore.loadWatchlist()
        val explicitlySet = selectionStore.isFeaturedExplicitlySet()
        val featuredIds = selectionStore.getFeaturedAssetIds()
        val byId = cached.items.associateBy { it.id }
        val orderedFeatured = if (explicitlySet && featuredIds.isEmpty()) {
            emptyList()
        } else {
            featuredIds.mapNotNull { byId[it] }
                .ifEmpty { cached.items.filter { it.isFeatured } }
                .ifEmpty { cached.items.take(9) }
        }
        val offline = !networkMonitor.isCurrentlyOnline()
        return WatchlistWidgetUiState(
            snapshot = cached.copy(items = orderedFeatured, isOffline = offline),
            currencyUnit = tokenStore.getCurrencyUnit(),
            themeStyle = selectionStore.getWidgetTheme(appWidgetId),
            isExplicitlyEmpty = explicitlySet && featuredIds.isEmpty(),
        )
    }

    fun readSingleAssetUiState(
        appWidgetId: Int,
        overrideAssetId: String? = null,
    ): SingleAssetWidgetUiState {
        val cached = cacheStore.loadWatchlist()
        val selectedId = overrideAssetId?.takeIf { it.isNotBlank() }
            ?: selectionStore.getSingleAssetId(appWidgetId)
        val matched = if (selectedId != null) {
            cached.items.firstOrNull {
                it.id.equals(selectedId, ignoreCase = true) ||
                    it.symbol.equals(selectedId, ignoreCase = true)
            }
        } else {
            null
        }
        val offline = !networkMonitor.isCurrentlyOnline()
        return SingleAssetWidgetUiState(
            selectedAsset = matched,
            hasConfiguredSelection = selectedId != null,
            lastUpdatedEpochMillis = cached.lastUpdatedEpochMillis,
            isOffline = offline,
            currencyUnit = tokenStore.getCurrencyUnit(),
            themeStyle = selectionStore.getWidgetTheme(appWidgetId),
        )
    }

    fun readCustomWatchlistUiState(
        appWidgetId: Int,
        overrideAssetIds: List<String>? = null,
    ): CustomWatchlistWidgetUiState {
        val cached = cacheStore.loadWatchlist()
        val selectedIds = overrideAssetIds?.takeIf { it.isNotEmpty() }
            ?: selectionStore.getCustomAssetIds(appWidgetId)
        val itemMap = cached.items.associateBy { it.id }
        val matched = selectedIds.mapNotNull { id ->
            val key = id.trim().lowercase()
            itemMap[key] ?: cached.items.firstOrNull { it.symbol.equals(key, ignoreCase = true) }
        }
        val offline = !networkMonitor.isCurrentlyOnline()
        return CustomWatchlistWidgetUiState(
            selectedItems = matched,
            hasConfiguredSelection = selectedIds.isNotEmpty(),
            lastUpdatedEpochMillis = cached.lastUpdatedEpochMillis,
            isOffline = offline,
            currencyUnit = tokenStore.getCurrencyUnit(),
            themeStyle = selectionStore.getWidgetTheme(appWidgetId),
        )
    }

    fun readPortfolioUiState(appWidgetId: Int): PortfolioWidgetUiState {
        val cached = cacheStore.loadPortfolio()
        val isLoggedIn = tokenStore.hasAuthToken() || cached.holdings.isNotEmpty()
        val themeStyle = selectionStore.getWidgetTheme(appWidgetId)
        if (!isLoggedIn) {
            return PortfolioWidgetUiState(
                isLoggedIn = false,
                summary = PortfolioCalculator.calculatePortfolio(emptyList()),
                lastUpdatedEpochMillis = 0L,
                isOffline = !networkMonitor.isCurrentlyOnline(),
                currencyUnit = tokenStore.getCurrencyUnit(),
                privacyMode = tokenStore.isPrivacyModeEnabled(),
                themeStyle = themeStyle,
            )
        }
        val offline = !networkMonitor.isCurrentlyOnline()
        val liveById = cacheStore.loadWatchlist().items.associateBy { it.id.lowercase() }
        val hydratedHoldings = cached.holdings.map { h ->
            val live = liveById[h.id.lowercase()]
            if (live != null) {
                h.copy(
                    name = live.name.ifBlank { h.name },
                    symbol = live.symbol.ifBlank { h.symbol },
                )
            } else {
                h
            }
        }
        return PortfolioWidgetUiState(
            isLoggedIn = true,
            summary = PortfolioCalculator.calculatePortfolio(hydratedHoldings),
            lastUpdatedEpochMillis = cached.lastUpdatedEpochMillis,
            isOffline = offline,
            currencyUnit = tokenStore.getCurrencyUnit(),
            privacyMode = tokenStore.isPrivacyModeEnabled(),
            themeStyle = themeStyle,
        )
    }

    /**
     * Syncs real user state read directly from the PWA's `localStorage` (`darayi-auth-token` and
     * `darayi-v5`) inside the trusted WebView so widgets immediately reflect featured assets,
     * portfolio holdings, Toman/Rial, and Privacy Mode.
     */
    suspend fun ingestPwaLocalStorageState(authToken: String?, pwaStateJson: String?) {
        if (!authToken.isNullOrBlank()) {
            tokenStore.saveAuthToken(authToken)
        }

        val parsed = pwaStateJson?.takeIf { it.isNotBlank() }
            ?.let { apiService.parseUserDataResponse(it) }

        if (parsed != null) {
            if (parsed.hasFeaturedField) {
                val allowEmpty = parsed.featuredCustomized != false
                selectionStore.saveFeaturedAssetIds(parsed.featuredIds, allowEmpty = allowEmpty)
            }
            parsed.currencyUnit?.let { tokenStore.saveCurrencyUnit(it) }
            parsed.privacyMode?.let { tokenStore.savePrivacyMode(it) }
            parsed.isDarkTheme?.let { selectionStore.saveLastPwaDarkMode(it) }

            val needsLivePrices = parsed.hasHoldingsField && parsed.transactions.isNotEmpty()
            val cachedPrices = cacheStore.loadWatchlist().items
            val liveItems = if (needsLivePrices && cachedPrices.isEmpty() && networkMonitor.isCurrentlyOnline()) {
                apiService.fetchLivePrices(selectionStore.getFeaturedAssetIds()).orEmpty()
            } else {
                cachedPrices
            }
            if (liveItems.isNotEmpty() && cachedPrices.isEmpty()) {
                cacheStore.saveWatchlist(
                    WatchlistSnapshot(
                        items = liveItems,
                        lastUpdatedEpochMillis = System.currentTimeMillis(),
                        isOffline = false,
                    ),
                )
            } else if (networkMonitor.isCurrentlyOnline()) {
                cacheStore.markWatchlistOffline(false)
            }

            if (parsed.hasHoldingsField) {
                if (parsed.transactions.isEmpty()) {
                    cacheStore.savePortfolio(
                        PortfolioSnapshot(
                            holdings = emptyList(),
                            lastUpdatedEpochMillis = System.currentTimeMillis(),
                            isOffline = false,
                        ),
                    )
                } else if (liveItems.isNotEmpty()) {
                    val priceMap = liveItems.associateBy { it.id }
                    val computedHoldings = PortfolioCalculator.computeHoldingsFromLedger(
                        transactions = parsed.transactions,
                        livePricesById = priceMap,
                    )
                    cacheStore.savePortfolio(
                        PortfolioSnapshot(
                            holdings = computedHoldings,
                            lastUpdatedEpochMillis = System.currentTimeMillis(),
                            isOffline = false,
                        ),
                    )
                    prefetchIconsForIds(computedHoldings.map { it.id })
                }
            }
            prefetchIconsForIds(selectionStore.getFeaturedAssetIds())
        }

        refreshAllWidgets()
    }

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

    suspend fun syncFromBackend(forceIconRefresh: Boolean = false): WidgetSyncOutcome {
        if (!networkMonitor.isCurrentlyOnline()) {
            cacheStore.markWatchlistOffline(true)
            cacheStore.markPortfolioOffline(true)
            refreshAllWidgets()
            return WidgetSyncOutcome.TransientFailure("offline")
        }

        val now = System.currentTimeMillis()
        val token = tokenStore.getAuthToken()
        var transientErrorReason: String? = null
        var authWasCleared = false

        // 1. If authenticated, pull real cloud user settings, featured list, and holdings
        val cloudUserData = if (!token.isNullOrBlank()) {
            when (val userRes = apiService.fetchUserDataResult(token)) {
                is UserDataFetchResult.Success -> userRes.payload
                UserDataFetchResult.Unauthorized -> {
                    // Session token expired or revoked on server: immediately clear stale private data
                    tokenStore.clearAuthToken()
                    cacheStore.clearPortfolio()
                    authWasCleared = true
                    null
                }
                is UserDataFetchResult.HttpError -> {
                    transientErrorReason = "user_http_${userRes.code}"
                    if (!networkMonitor.isCurrentlyOnline()) {
                        cacheStore.markPortfolioOffline(true)
                    }
                    null
                }
                UserDataFetchResult.NetworkError -> {
                    transientErrorReason = "user_network"
                    if (!networkMonitor.isCurrentlyOnline()) {
                        cacheStore.markPortfolioOffline(true)
                    }
                    null
                }
            }
        } else {
            null
        }

        if (cloudUserData != null) {
            if (cloudUserData.hasFeaturedField) {
                val allowEmpty = cloudUserData.featuredCustomized != false
                selectionStore.saveFeaturedAssetIds(cloudUserData.featuredIds, allowEmpty = allowEmpty)
            }
            cloudUserData.currencyUnit?.let { tokenStore.saveCurrencyUnit(it) }
            cloudUserData.privacyMode?.let { tokenStore.savePrivacyMode(it) }
            cloudUserData.isDarkTheme?.let { selectionStore.saveLastPwaDarkMode(it) }
        }

        // 2. Fetch live prices from GET /api/prices
        val featuredIds = selectionStore.getFeaturedAssetIds()
        val liveItems: List<WatchlistItem>? = when (val pricesRes = apiService.fetchLivePricesResult(featuredIds)) {
            is PricesFetchResult.Success -> pricesRes.items
            is PricesFetchResult.HttpError -> {
                transientErrorReason = "prices_http_${pricesRes.code}"
                if (!networkMonitor.isCurrentlyOnline()) {
                    cacheStore.markWatchlistOffline(true)
                }
                null
            }
            PricesFetchResult.NetworkError -> {
                transientErrorReason = "prices_network"
                if (!networkMonitor.isCurrentlyOnline()) {
                    cacheStore.markWatchlistOffline(true)
                }
                null
            }
        }

        if (!liveItems.isNullOrEmpty()) {
            val previousSparklines = cacheStore.loadWatchlist().items
                .associate { it.id to it.sparkline }
                .toMutableMap()

            val pinnedSingleIds = selectionStore.getAllPinnedSingleAssetIds()
            for (pinnedId in pinnedSingleIds) {
                val spark = apiService.fetchAssetSparkline(pinnedId, range = "1D")
                if (spark.size >= 2) {
                    previousSparklines[pinnedId] = spark
                }
            }

            val enrichedItems = liveItems.map { item ->
                val spark = previousSparklines[item.id].orEmpty()
                if (spark.isNotEmpty()) item.copy(sparkline = spark) else item
            }

            cacheStore.saveWatchlist(
                WatchlistSnapshot(
                    items = enrichedItems,
                    lastUpdatedEpochMillis = now,
                    isOffline = false,
                ),
            )

            // Prefetch real crypto icons for featured, single-asset, and portfolio assets
            val iconIdsToPrefetch = LinkedHashSet<String>()
            iconIdsToPrefetch.addAll(featuredIds)
            iconIdsToPrefetch.addAll(pinnedSingleIds)

            // 3. Compute exact portfolio holdings against fresh live prices (including empty deletion!)
            if (cloudUserData != null && cloudUserData.hasHoldingsField) {
                val priceMap = enrichedItems.associateBy { it.id }
                val holdings = PortfolioCalculator.computeHoldingsFromLedger(
                    transactions = cloudUserData.transactions,
                    livePricesById = priceMap,
                )
                cacheStore.savePortfolio(
                    PortfolioSnapshot(
                        holdings = holdings,
                        lastUpdatedEpochMillis = now,
                        isOffline = false,
                    ),
                )
                holdings.forEach { iconIdsToPrefetch.add(it.id) }
            }

            prefetchIconsForIds(iconIdsToPrefetch.toList(), forceRefresh = forceIconRefresh)
        } else if (cloudUserData != null && cloudUserData.hasHoldingsField && cloudUserData.transactions.isEmpty()) {
            // Even if price refresh had a transient glitch, empty holdings can still be reflected immediately
            cacheStore.savePortfolio(
                PortfolioSnapshot(
                    holdings = emptyList(),
                    lastUpdatedEpochMillis = now,
                    isOffline = false,
                ),
            )
        }

        refreshAllWidgets()
        return when {
            transientErrorReason != null -> WidgetSyncOutcome.TransientFailure(transientErrorReason)
            authWasCleared -> WidgetSyncOutcome.AuthCleared
            else -> WidgetSyncOutcome.Success
        }
    }

    suspend fun refreshAllWidgets() {
        val customRefresher = onRefreshWidgets
        if (customRefresher != null) {
            customRefresher()
            return
        }
        WatchlistWidget().updateAll(appContext)
        PortfolioWidget().updateAll(appContext)
        SingleAssetWidget().updateAll(appContext)
        CustomWatchlistWidget().updateAll(appContext)
    }
}
