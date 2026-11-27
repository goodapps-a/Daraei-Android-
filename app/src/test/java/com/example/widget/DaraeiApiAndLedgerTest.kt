package com.example.widget

import com.example.config.DaraeiConfig
import com.example.widget.api.DaraeiWidgetApiService
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioTransactionInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class DaraeiApiAndLedgerTest {

    private val apiService = DaraeiWidgetApiService()

    @Test
    fun parsesRealPricesApiSchemaIncludingDomesticAndCrypto() {
        val sampleJson = """
            {
              "version": 1,
              "updatedAt": 1795733528,
              "items": {
                "usd": { "price": 293045, "change": -0.1, "currency": "IRT", "kind": "domestic", "name": "دلار آمریکا", "symbol": "USD", "cat": "currency" },
                "usdt": { "price": 297184, "change": 0.97, "currency": "IRT" },
                "gold18": { "price": 25743444.5, "change": 0.69, "currency": "IRT", "kind": "domestic", "name": "طلای ۱۸ عیار", "symbol": "Gold18", "cat": "gold" },
                "sol": { "price": 71.26, "change": 0.94, "currency": "USDT", "kind": "crypto", "name": "سولانا", "symbol": "SOL", "volume": 22899358 }
              }
            }
        """.trimIndent()

        val items = apiService.parsePricesApiResponse(sampleJson, listOf("usd", "gold18"))
        assertNotNull(items)
        assertEquals(4, items!!.size)

        val usd = items.first { it.id == "usd" }
        assertEquals("دلار آمریکا", usd.name)
        assertFalse(usd.isUsdQuoted)
        assertTrue(usd.isFeatured)

        val usdt = items.first { it.id == "usdt" }
        assertEquals("تتر", usdt.name)
        assertEquals("USDT", usdt.symbol)
        assertFalse(usdt.isUsdQuoted)

        val sol = items.first { it.id == "sol" }
        assertTrue(sol.isUsdQuoted)
        assertEquals("USDT", sol.quoteLabel)
    }

    @Test
    fun parsesUserDataAndComputesExactLedgerWithUsdtConversion() {
        val pricesJson = """
            {
              "items": {
                "usdt": { "price": 100000, "change": 0.0, "currency": "IRT" },
                "gold18": { "price": 5000000, "change": 1.0, "currency": "IRT", "name": "طلای ۱۸ عیار", "symbol": "Gold18", "cat": "gold" },
                "sol": { "price": 100, "change": 2.0, "currency": "USDT", "name": "سولانا", "symbol": "SOL" }
              }
            }
        """.trimIndent()
        val priceMap = apiService.parsePricesApiResponse(pricesJson)!!.associateBy { it.id }

        val userDataJson = """
            {
              "ok": true,
              "data": {
                "featured": ["usd", "gold18", "sol"],
                "holdings": [
                  { "assetId": "gold18", "qty": 2, "buyPrice": 4000000, "fee": 0, "side": "buy", "date": "2025-01-01" },
                  { "assetId": "gold18", "qty": 1, "buyPrice": 4500000, "fee": 0, "side": "sell", "date": "2025-01-02" },
                  { "assetId": "sol", "qty": 1, "buyPrice": 8000000, "fee": 0, "side": "buy", "date": "2025-01-03" }
                ],
                "settings": { "unit": "rial", "privacy": true, "theme": "dark" }
              }
            }
        """.trimIndent()

        val userData = apiService.parseUserDataResponse(userDataJson)
        assertNotNull(userData)
        assertEquals(listOf("usd", "gold18", "sol"), userData!!.featuredIds)
        assertEquals(CurrencyUnit.RIAL, userData.currencyUnit)
        assertEquals(true, userData.privacyMode)
        assertEquals(true, userData.isDarkTheme)

        val holdings = PortfolioCalculator.computeHoldingsFromLedger(userData.transactions, priceMap)
        assertEquals(2, holdings.size)

        val summary = PortfolioCalculator.calculatePortfolio(holdings)
        // gold18: remaining qty=1, cost=4,000,000, current=5,000,000 (+1,000,000)
        // sol: qty=1, cost=8,000,000, current=100 USDT * 100,000 T = 10,000,000 (+2,000,000)
        // total cost = 12,000,000, total value = 15,000,000, PnL = +3,000,000 (+25.00%)
        assertEquals(15000000.0, summary.totalCurrentValue, 0.01)
        assertEquals(12000000.0, summary.totalCost, 0.01)
        assertEquals(3000000.0, summary.totalProfitLossAmount, 0.01)
        assertEquals(25.0, summary.totalProfitLossPercent, 0.01)
    }

    @Test
    fun parsesHistorySparklinePointsAndOneTimeCodeCallbacks() {
        val historyJson = """
            {"id":"usd","range":"1D","points":[[1795647712,293345],[1795648912,293000],[1795649512,293500]]}
        """.trimIndent()
        val points = apiService.parseHistoryPoints(historyJson)
        assertEquals(listOf(293345.0, 293000.0, 293500.0), points)

        val validHttpsCode = "daraei_https_otc_abcdef0123456789abcdef0123456789"
        val httpsCallback = DaraeiConfig.parseAuthCallback(
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validHttpsCode",
        )
        assertNotNull(httpsCallback)
        assertEquals(validHttpsCode, httpsCallback!!.exchangeCode)
        assertEquals(null, httpsCallback.token)

        val validSchemeCode = "daraei_scheme_otc_9876543210fedcba9876543210fedcba"
        val schemeCallback = DaraeiConfig.parseAuthCallback(
            "daraei://auth-callback?code=$validSchemeCode",
        )
        assertNotNull(schemeCallback)
        assertEquals(validSchemeCode, schemeCallback!!.exchangeCode)
        assertEquals(null, schemeCallback.token)
    }

    @Test
    fun detectsExplicitEmptyHoldingsAndFeaturedArrays() {
        val emptyStateJson = """
            {
              "holdings": [],
              "featured": [],
              "featuredCustomized": true,
              "unit": "toman",
              "privacy": false
            }
        """.trimIndent()
        val parsed = apiService.parseUserDataResponse(emptyStateJson)
        assertNotNull(parsed)
        assertTrue(parsed!!.hasHoldingsField)
        assertTrue(parsed.transactions.isEmpty())
        assertTrue(parsed.hasFeaturedField)
        assertTrue(parsed.featuredIds.isEmpty())
        assertEquals(true, parsed.featuredCustomized)
    }
}
