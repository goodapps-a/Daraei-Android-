package com.example.widget.cache

import android.content.Context
import com.example.widget.model.PortfolioSnapshot
import com.example.widget.model.WatchlistSnapshot
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

/**
 * Lightweight JSON cache backed by private SharedPreferences (no database created).
 * Stores the latest real watchlist and portfolio snapshots so widgets display cached real data
 * with an offline badge when there is no internet connection.
 */
class WidgetCacheStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        CACHE_PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val watchlistAdapter = moshi.adapter(WatchlistSnapshot::class.java)
    private val portfolioAdapter = moshi.adapter(PortfolioSnapshot::class.java)

    fun saveWatchlist(snapshot: WatchlistSnapshot) {
        val json = watchlistAdapter.toJson(snapshot)
        prefs.edit().putString(KEY_WATCHLIST, json).apply()
    }

    fun loadWatchlist(): WatchlistSnapshot {
        val json = prefs.getString(KEY_WATCHLIST, null) ?: return WatchlistSnapshot()
        return runCatching { watchlistAdapter.fromJson(json) }.getOrNull() ?: WatchlistSnapshot()
    }

    fun markWatchlistOffline(offline: Boolean) {
        val existing = loadWatchlist()
        if (existing.isOffline != offline) {
            saveWatchlist(existing.copy(isOffline = offline))
        }
    }

    fun savePortfolio(snapshot: PortfolioSnapshot) {
        val json = portfolioAdapter.toJson(snapshot)
        prefs.edit().putString(KEY_PORTFOLIO, json).apply()
    }

    fun loadPortfolio(): PortfolioSnapshot {
        val json = prefs.getString(KEY_PORTFOLIO, null) ?: return PortfolioSnapshot()
        return runCatching { portfolioAdapter.fromJson(json) }.getOrNull() ?: PortfolioSnapshot()
    }

    fun markPortfolioOffline(offline: Boolean) {
        val existing = loadPortfolio()
        if (existing.isOffline != offline) {
            savePortfolio(existing.copy(isOffline = offline))
        }
    }

    fun clearPortfolio() {
        prefs.edit().remove(KEY_PORTFOLIO).apply()
    }

    companion object {
        private const val CACHE_PREFS_NAME = "daraei_widget_cache_prefs"
        private const val KEY_WATCHLIST = "watchlist_snapshot_json"
        private const val KEY_PORTFOLIO = "portfolio_snapshot_json"
    }
}
