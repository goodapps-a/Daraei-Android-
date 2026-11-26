package com.example.widget.model

import com.squareup.moshi.JsonClass

enum class CurrencyUnit {
    TOMAN,
    RIAL,
}

@JsonClass(generateAdapter = true)
data class WatchlistItem(
    val id: String,
    val name: String,
    val symbol: String,
    /** Latest price in base unit (Toman by default unless [isUsdQuoted] is true). */
    val latestPrice: Double,
    /** 24h percentage change (e.g., 1.25 for +1.25%, -0.45 for -0.45%). */
    val changePercent: Double,
    /** Optional native quote label when an asset is quoted in USDT/USD instead of Toman/Rial. */
    val quoteLabel: String? = null,
    val isUsdQuoted: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class WatchlistSnapshot(
    val items: List<WatchlistItem> = emptyList(),
    val lastUpdatedEpochMillis: Long = 0L,
    val isOffline: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class PortfolioHoldingInput(
    val id: String,
    val name: String,
    val symbol: String,
    val quantity: Double,
    /** Average unit buy price in Toman (base unit). */
    val averageBuyPrice: Double,
    /** Current unit market price in Toman (base unit). */
    val currentPrice: Double,
)

data class PortfolioHoldingComputed(
    val id: String,
    val name: String,
    val symbol: String,
    val quantity: Double,
    val totalCost: Double,
    val currentValue: Double,
    val profitLossAmount: Double,
    val profitLossPercent: Double,
)

data class PortfolioSummary(
    val totalCurrentValue: Double,
    val totalCost: Double,
    val totalProfitLossAmount: Double,
    val totalProfitLossPercent: Double,
    val holdings: List<PortfolioHoldingComputed>,
)

@JsonClass(generateAdapter = true)
data class PortfolioSnapshot(
    val holdings: List<PortfolioHoldingInput> = emptyList(),
    val lastUpdatedEpochMillis: Long = 0L,
    val isOffline: Boolean = false,
)
