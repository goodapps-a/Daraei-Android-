package com.example.widget.model

import com.squareup.moshi.JsonClass

enum class CurrencyUnit {
    TOMAN,
    RIAL,
}

enum class WidgetThemeStyle {
    SYSTEM,
    LIGHT,
    DARK,
    LIQUID_GLASS,
}

@JsonClass(generateAdapter = true)
data class WatchlistItem(
    val id: String,
    val name: String,
    val symbol: String,
    /** Latest price in native quote currency (Toman/IRT for domestic & USDT, USDT for crypto). */
    val latestPrice: Double,
    /** 24h percentage change (e.g., 1.25 for +1.25%, -0.45 for -0.45%). */
    val changePercent: Double,
    /** Native quote label when an asset is quoted in USDT/USD instead of Toman/Rial. */
    val quoteLabel: String? = null,
    val isUsdQuoted: Boolean = false,
    /** True when this asset appears on the user's dashboard Featured list ("ارزهای منتخب"). */
    val isFeatured: Boolean = false,
    /** Asset category from /api/prices (currency, gold, crypto, etc.). */
    val category: String = "",
    /** Optional 24h volume used for ranking crypto assets in pickers. */
    val volume: Double = 0.0,
    /** Real price history series from /api/history?id=...&range=1D for Single Asset sparkline. */
    val sparkline: List<Double> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class WatchlistSnapshot(
    val items: List<WatchlistItem> = emptyList(),
    val lastUpdatedEpochMillis: Long = 0L,
    val isOffline: Boolean = false,
)

/**
 * Exact raw holding/transaction record structure stored by Daraei in `/api/me/data` and `darayi-v5`.
 */
@JsonClass(generateAdapter = true)
data class PortfolioTransactionInput(
    val assetId: String,
    val qty: Double,
    val buyPrice: Double,
    val fee: Double = 0.0,
    val side: String = "buy",
    val wallet: String = "اصلی",
    val toWallet: String? = null,
    val date: String = "",
    val createdAt: Long = 0L,
)

/**
 * Parsed cloud or localStorage user state from `/api/me/data` or `darayi-v5`.
 */
data class DaraeiUserDataPayload(
    val transactions: List<PortfolioTransactionInput> = emptyList(),
    val featuredIds: List<String> = emptyList(),
    val watchIds: List<String> = emptyList(),
    val currencyUnit: CurrencyUnit? = null,
    val privacyMode: Boolean? = null,
    val isDarkTheme: Boolean? = null,
    val hasHoldingsField: Boolean = false,
    val hasFeaturedField: Boolean = false,
    val featuredCustomized: Boolean? = null,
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
