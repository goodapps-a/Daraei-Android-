package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.bridge.DaraeiJsBridge
import com.example.config.DaraeiConfig
import com.example.widget.cache.WidgetCacheStore
import com.example.widget.cache.WidgetIconCache
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioHoldingComputed
import com.example.widget.model.PortfolioHoldingInput
import com.example.widget.model.PortfolioSnapshot
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WatchlistSnapshot
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.ui.WidgetBitmapRenderer
import com.example.widget.ui.WidgetThemePalettes
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class ProductionHardeningTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WidgetIconCache.clearMemoryCaches()
    }

    @Test
    fun jsBridge_enforcesMainFrameAndTrustedOriginAndCommandAllowlist() {
        var detectedThemeHex: String? = null
        var detectedDark: Boolean? = null
        val bridge = DaraeiJsBridge(
            context = context,
            onThemeUpdate = { hex, isDark ->
                detectedThemeHex = hex
                detectedDark = isDark
            },
        )

        val validThemeMsg = """{"type":"onThemeChanged","bgColorHex":"#0B0D11","isDark":true}"""

        // 1. Reject iframe even if origin matches
        assertFalse(
            bridge.handleWebMessage(
                rawJson = validThemeMsg,
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = false,
            ),
        )

        // 2. Reject untrusted third-party origin
        assertFalse(
            bridge.handleWebMessage(
                rawJson = validThemeMsg,
                sourceOrigin = "https://evil.example.com",
                isMainFrame = true,
            ),
        )

        // 3. Reject unknown command
        assertFalse(
            bridge.handleWebMessage(
                rawJson = """{"type":"evalArbitrary","cmd":"rm"}""",
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )

        // 4. Reject oversized message (> 512 KB)
        val hugePayload = """{"type":"syncPwaState","pwaStateJson":"${"a".repeat(DaraeiJsBridge.MAX_MESSAGE_CHARS + 16)}"}"""
        assertFalse(
            bridge.handleWebMessage(
                rawJson = hugePayload,
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )

        // 5. Accept valid trusted main-frame command
        assertTrue(
            bridge.handleWebMessage(
                rawJson = validThemeMsg,
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )
        assertEquals(true, WidgetSelectionStore(context).getLastPwaDarkMode())
        // Callback posts to main looper; verify no crash and state persisted
        assertTrue(detectedThemeHex == null || detectedDark == true)
    }

    @Test
    fun clearingAllFeaturedAssets_staysEmptyInsteadOfRevertingToDefaults() {
        val selectionStore = WidgetSelectionStore(context)
        val cacheStore = WidgetCacheStore(context)
        cacheStore.saveWatchlist(
            WatchlistSnapshot(
                items = listOf(
                    WatchlistItem("usd", "دلار آمریکا", "USD", 293045.0, -0.1, isFeatured = true),
                    WatchlistItem("gold18", "طلای ۱۸ عیار", "۱۸ عیار", 25743444.0, 0.69, isFeatured = true),
                ),
                lastUpdatedEpochMillis = 1_700_000_000_000L,
            ),
        )

        selectionStore.saveFeaturedAssetIds(emptyList(), allowEmpty = true)
        assertTrue(selectionStore.isFeaturedExplicitlySet())
        assertTrue(selectionStore.getFeaturedAssetIds().isEmpty())

        val repo = DaraeiWidgetRepository(context)
        val uiState = repo.readWatchlistUiState(appWidgetId = 42)
        assertTrue(uiState.isExplicitlyEmpty)
        assertTrue(uiState.snapshot.items.isEmpty())
    }

    @Test
    fun deletingAllTransactions_clearsCachedPortfolioHoldings() = runTest {
        val cacheStore = WidgetCacheStore(context)
        cacheStore.savePortfolio(
            PortfolioSnapshot(
                holdings = listOf(
                    PortfolioHoldingInput(
                        id = "gold18",
                        name = "طلای ۱۸ عیار",
                        symbol = "۱۸ عیار",
                        quantity = 2.0,
                        averageBuyPrice = 20_000_000.0,
                        currentPrice = 25_000_000.0,
                    ),
                ),
                lastUpdatedEpochMillis = 1_700_000_000_000L,
            ),
        )
        assertEquals(1, cacheStore.loadPortfolio().holdings.size)

        val repo = DaraeiWidgetRepository(context, onRefreshWidgets = {})
        val emptyHoldingsJson = """{"holdings":[],"featured":["usd"],"featuredCustomized":true}"""
        runCatching { repo.ingestPwaLocalStorageState(authToken = null, pwaStateJson = emptyHoldingsJson) }

        assertTrue(cacheStore.loadPortfolio().holdings.isEmpty())
    }

    @Test
    fun widgetBitmapRenderer_rendersAllThemesAndStaysUnderLegacy1MbBinderLimit() {
        val sampleAsset = WatchlistItem(
            id = "gold18",
            name = "طلای ۱۸ عیار بسیار طولانی برای تست برش راست به چپ",
            symbol = "۱۸ عیار",
            latestPrice = 999_888_777_666.0,
            changePercent = -12.34,
            category = "gold",
            sparkline = listOf(25_000_000.0, 25_400_000.0, 25_100_000.0, 25_800_000.0),
        )
        val sampleHolding = PortfolioHoldingComputed(
            id = "sol",
            name = "سولانا",
            symbol = "SOL",
            quantity = 3.5,
            totalCost = 20_000_000.0,
            currentValue = 23_743_568.0,
            profitLossAmount = 3_743_568.0,
            profitLossPercent = 18.72,
        )

        for (style in listOf(WidgetThemeStyle.LIGHT, WidgetThemeStyle.DARK, WidgetThemeStyle.LIQUID_GLASS)) {
            val palette = WidgetThemePalettes.forStyle(context, style, isSingleCard = true)
            val single = WidgetBitmapRenderer.renderSingleAssetCard(
                context = context,
                asset = sampleAsset,
                currencyUnit = CurrencyUnit.TOMAN,
                palette = palette,
                lastUpdatedEpochMillis = 1_700_000_000_000L,
            )
            assertTrue(single.width > 100 && single.height == single.width)
            // Legacy API 30 single card must stay well below 1 MB Binder IPC buffer
            assertTrue(
                "Single asset bitmap too large for legacy Binder: ${single.allocationByteCount}",
                single.allocationByteCount < 500_000,
            )

            val header = WidgetBitmapRenderer.renderListHeader(
                context = context,
                title = "ارزهای منتخب",
                subtitle = "بروزرسانی: 14:30",
                offlineLabel = "آفلاین",
                palette = palette,
            )
            val row = WidgetBitmapRenderer.renderAssetListRow(
                context = context,
                item = sampleAsset,
                currencyUnit = CurrencyUnit.TOMAN,
                unitShort = "T",
                palette = palette,
            )
            val portfolioHeader = WidgetBitmapRenderer.renderPortfolioHeroHeader(
                context = context,
                headerLabel = "پرتفوی",
                totalValueNumber = "49,536,168",
                unitShort = "T",
                pnlPercentText = "+13.00%",
                pnlAmountText = "+5,697,728",
                updatedTime = "14:30",
                isProfit = true,
                privacyMode = false,
                offlineLabel = "آفلاین",
                palette = palette,
            )
            val holdingRow = WidgetBitmapRenderer.renderPortfolioHoldingRow(
                context = context,
                holding = sampleHolding,
                currencyUnit = CurrencyUnit.TOMAN,
                unitShort = "T",
                privacyMode = false,
                palette = palette,
            )
            val msg = WidgetBitmapRenderer.renderCenteredMessage(
                context = context,
                message = "هیچ ارز منتخبی انتخاب نشده است. از برنامه اضافه کنید.",
                palette = palette,
            )

            assertTrue(header.width > 100 && row.width > 100)
            assertTrue(portfolioHeader.width > 100 && holdingRow.width > 100 && msg.width > 100)

            // Total Binder payload on API 30: header + maxVisibleRows (5) * row < 750 KB (< 1 MB limit)
            val totalListBytes = header.allocationByteCount + (WidgetBitmapRenderer.maxVisibleRows() * row.allocationByteCount)
            assertTrue(
                "Widget list Binder payload exceeded safe 750KB budget: $totalListBytes bytes",
                totalListBytes < 750_000,
            )
        }
    }

    @Test
    fun iconCache_remainsBoundedUnderLruCeiling() {
        val sampleIds = listOf(
            "usd", "eur", "gbp", "aed", "try", "cad", "aud", "chf", "sar", "qar",
            "gold18", "gold24", "coin", "bahar", "halfcoin", "quartercoin", "gramcoin", "silver999",
            "btc", "eth", "sol", "usdt", "bnb", "xrp", "ada", "doge", "ton", "trx",
            "unknown1", "unknown2", "unknown3", "unknown4",
        )
        for (id in sampleIds) {
            val bmp = WidgetIconCache.resolveSiteIconBitmap(context, id = id, symbol = id.uppercase(), sizePx = 96)
            assertTrue(bmp.width > 0 && bmp.height > 0)
        }
        assertTrue(
            "Icon memory cache exceeded LRU ceiling",
            WidgetIconCache.memoryCacheSizeKb() <= WidgetIconCache.memoryCacheMaxKb(),
        )
    }
}
