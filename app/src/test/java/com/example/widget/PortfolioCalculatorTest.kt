package com.example.widget

import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioHoldingInput
import org.junit.Assert.assertEquals
import org.junit.Test

class PortfolioCalculatorTest {

    @Test
    fun calculateHolding_computesProfitCorrectly() {
        val holding = PortfolioHoldingInput(
            id = "gold18",
            name = "طلای ۱۸ عیار",
            symbol = "GOLD18",
            quantity = 2.5,
            averageBuyPrice = 20_000_000.0,
            currentPrice = 25_000_000.0,
        )

        val result = PortfolioCalculator.calculateHolding(holding)

        assertEquals(50_000_000.0, result.totalCost, 0.01)
        assertEquals(62_500_000.0, result.currentValue, 0.01)
        assertEquals(12_500_000.0, result.profitLossAmount, 0.01)
        assertEquals(25.0, result.profitLossPercent, 0.01)
    }

    @Test
    fun calculateHolding_computesLossCorrectly() {
        val holding = PortfolioHoldingInput(
            id = "usd",
            name = "دلار آمریکا",
            symbol = "USD",
            quantity = 100.0,
            averageBuyPrice = 300_000.0,
            currentPrice = 270_000.0,
        )

        val result = PortfolioCalculator.calculateHolding(holding)

        assertEquals(30_000_000.0, result.totalCost, 0.01)
        assertEquals(27_000_000.0, result.currentValue, 0.01)
        assertEquals(-3_000_000.0, result.profitLossAmount, 0.01)
        assertEquals(-10.0, result.profitLossPercent, 0.01)
    }

    @Test
    fun calculateHolding_handlesZeroCostSafely() {
        val holding = PortfolioHoldingInput(
            id = "bonus",
            name = "هدیه",
            symbol = "BONUS",
            quantity = 1.0,
            averageBuyPrice = 0.0,
            currentPrice = 500_000.0,
        )

        val result = PortfolioCalculator.calculateHolding(holding)

        assertEquals(0.0, result.totalCost, 0.01)
        assertEquals(500_000.0, result.currentValue, 0.01)
        assertEquals(500_000.0, result.profitLossAmount, 0.01)
        assertEquals(0.0, result.profitLossPercent, 0.01)
    }

    @Test
    fun calculatePortfolio_aggregatesMultipleHoldingsAccurately() {
        val holdings = listOf(
            PortfolioHoldingInput("a", "دارایی ۱", "A", 10.0, 100_000.0, 120_000.0), // cost 1M, cur 1.2M (+200k)
            PortfolioHoldingInput("b", "دارایی ۲", "B", 5.0, 200_000.0, 190_000.0),  // cost 1M, cur 0.95M (-50k)
        )

        val summary = PortfolioCalculator.calculatePortfolio(holdings)

        assertEquals(2_000_000.0, summary.totalCost, 0.01)
        assertEquals(2_150_000.0, summary.totalCurrentValue, 0.01)
        assertEquals(150_000.0, summary.totalProfitLossAmount, 0.01)
        assertEquals(7.5, summary.totalProfitLossPercent, 0.01)
        assertEquals(2, summary.holdings.size)
    }

    @Test
    fun formatMoney_respectsTomanAndRialConversion() {
        assertEquals(
            "293,045 تومان",
            PortfolioCalculator.formatMoney(293_045.0, CurrencyUnit.TOMAN),
        )
        assertEquals(
            "2,930,450 ریال",
            PortfolioCalculator.formatMoney(293_045.0, CurrencyUnit.RIAL),
        )
    }

    @Test
    fun formatMoneyAndPercent_respectsPrivacyMode() {
        assertEquals(
            "••••••",
            PortfolioCalculator.formatMoney(12_500_000.0, CurrencyUnit.TOMAN, privacyMode = true),
        )
        assertEquals(
            "••%",
            PortfolioCalculator.formatPercent(14.52, privacyMode = true),
        )
    }
}
