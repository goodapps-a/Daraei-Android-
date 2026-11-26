package com.example.widget.calc

import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioHoldingComputed
import com.example.widget.model.PortfolioHoldingInput
import com.example.widget.model.PortfolioSummary
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

/**
 * Pure financial calculation and display formatting engine for Daraei native widgets.
 *
 * Uses [BigDecimal] internally to prevent floating-point rounding drift on large Toman/Rial sums.
 * When you share your PWA's exact calculation function, any custom asset multipliers or rounding
 * rules can be synced directly in this single file.
 */
object PortfolioCalculator {

    private const val PRIVACY_MASK = "••••••"
    private const val RIAL_MULTIPLIER = 10L

    fun calculateHolding(input: PortfolioHoldingInput): PortfolioHoldingComputed {
        val qty = BigDecimal.valueOf(input.quantity.coerceAtLeast(0.0))
        val avgBuy = BigDecimal.valueOf(input.averageBuyPrice.coerceAtLeast(0.0))
        val currentPrice = BigDecimal.valueOf(input.currentPrice.coerceAtLeast(0.0))

        val totalCost = qty.multiply(avgBuy)
        val currentValue = qty.multiply(currentPrice)
        val profitLoss = currentValue.subtract(totalCost)

        val profitLossPercent = if (totalCost.compareTo(BigDecimal.ZERO) > 0) {
            profitLoss
                .multiply(BigDecimal(100))
                .divide(totalCost, 4, RoundingMode.HALF_UP)
                .toDouble()
        } else {
            0.0
        }

        return PortfolioHoldingComputed(
            id = input.id,
            name = input.name,
            symbol = input.symbol,
            quantity = input.quantity,
            totalCost = totalCost.setScale(2, RoundingMode.HALF_UP).toDouble(),
            currentValue = currentValue.setScale(2, RoundingMode.HALF_UP).toDouble(),
            profitLossAmount = profitLoss.setScale(2, RoundingMode.HALF_UP).toDouble(),
            profitLossPercent = roundPercent(profitLossPercent),
        )
    }

    fun calculatePortfolio(holdings: List<PortfolioHoldingInput>): PortfolioSummary {
        if (holdings.isEmpty()) {
            return PortfolioSummary(
                totalCurrentValue = 0.0,
                totalCost = 0.0,
                totalProfitLossAmount = 0.0,
                totalProfitLossPercent = 0.0,
                holdings = emptyList(),
            )
        }

        val computed = holdings.map { calculateHolding(it) }
        var totalCost = BigDecimal.ZERO
        var totalCurrent = BigDecimal.ZERO

        for (item in computed) {
            totalCost = totalCost.add(BigDecimal.valueOf(item.totalCost))
            totalCurrent = totalCurrent.add(BigDecimal.valueOf(item.currentValue))
        }

        val totalPnL = totalCurrent.subtract(totalCost)
        val totalPnLPercent = if (totalCost.compareTo(BigDecimal.ZERO) > 0) {
            totalPnL
                .multiply(BigDecimal(100))
                .divide(totalCost, 4, RoundingMode.HALF_UP)
                .toDouble()
        } else {
            0.0
        }

        return PortfolioSummary(
            totalCurrentValue = totalCurrent.setScale(2, RoundingMode.HALF_UP).toDouble(),
            totalCost = totalCost.setScale(2, RoundingMode.HALF_UP).toDouble(),
            totalProfitLossAmount = totalPnL.setScale(2, RoundingMode.HALF_UP).toDouble(),
            totalProfitLossPercent = roundPercent(totalPnLPercent),
            holdings = computed,
        )
    }

    /**
     * Converts a base-Toman value to the active display unit (Toman = 1x, Rial = 10x).
     */
    fun convertFromToman(amountInToman: Double, unit: CurrencyUnit): Double {
        return when (unit) {
            CurrencyUnit.TOMAN -> amountInToman
            CurrencyUnit.RIAL -> BigDecimal.valueOf(amountInToman)
                .multiply(BigDecimal.valueOf(RIAL_MULTIPLIER))
                .toDouble()
        }
    }

    fun formatMoney(
        amountInToman: Double,
        unit: CurrencyUnit,
        privacyMode: Boolean = false,
        showSign: Boolean = false,
        isUsdQuoted: Boolean = false,
        usdQuoteLabel: String? = null,
        tomanLabel: String = "تومان",
        rialLabel: String = "ریال",
    ): String {
        if (privacyMode) return PRIVACY_MASK

        val displayAmount = if (isUsdQuoted) amountInToman else convertFromToman(amountInToman, unit)
        val prefix = when {
            !showSign -> if (displayAmount < 0) "-" else ""
            displayAmount > 0 -> "+"
            displayAmount < 0 -> "-"
            else -> ""
        }

        val absAmount = abs(displayAmount)
        val symbols = DecimalFormatSymbols(Locale.US).apply {
            groupingSeparator = ','
            decimalSeparator = '.'
        }
        val formatter = if (isUsdQuoted) {
            DecimalFormat("#,##0.##", symbols)
        } else {
            DecimalFormat("#,##0", symbols)
        }
        val unitText = when {
            isUsdQuoted -> usdQuoteLabel ?: "USDT"
            unit == CurrencyUnit.RIAL -> rialLabel
            else -> tomanLabel
        }
        return "$prefix${formatter.format(absAmount)} $unitText"
    }

    fun formatPercent(percent: Double, privacyMode: Boolean = false): String {
        if (privacyMode) return "••%"
        val rounded = roundPercent(percent)
        val sign = if (rounded > 0.0) "+" else ""
        return String.format(Locale.US, "%s%.2f%%", sign, rounded)
    }

    private fun roundPercent(value: Double): Double {
        if (value.isNaN() || value.isInfinite()) return 0.0
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toDouble()
    }
}
