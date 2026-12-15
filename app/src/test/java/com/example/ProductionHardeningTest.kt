package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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

    @Test
    fun livePwaIcons_overrideFallbacksDynamicallyWithoutHardcodedCryptoPngs() = runTest {
        // 1. Verify NO hardcoded local crypto PNGs (like btc.png) are bundled in assets
        val bundledCryptoAssets = runCatching {
            context.assets.list("widget_icons/crypto").orEmpty().toList()
        }.getOrDefault(emptyList())
        assertTrue(
            "Hardcoded crypto PNG assets must not exist: $bundledCryptoAssets",
            bundledCryptoAssets.isEmpty(),
        )

        // 2. Live PWA SVG ingestion (e.g. borderless Tether SVG or updated Bitcoin SVG) overrides
        //    dynamically and preserves transparent corners with ZERO backdrop circle
        val tetherSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 36 36" fill="none">
              <path d="M8.6 4.8 L30.4 6.7 L18 32 Z" fill="#009393"/>
            </svg>
        """.trimIndent()
        val btcSvgV1 = """
            <svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 36 36" fill="none">
              <circle cx="18" cy="18" r="14" fill="#F7931A"/>
            </svg>
        """.trimIndent()
        val payload = org.json.JSONObject().put(
            "icons",
            org.json.JSONArray()
                .put(org.json.JSONObject().put("id", "usdt").put("svg", tetherSvg))
                .put(org.json.JSONObject().put("id", "btc").put("svg", btcSvgV1)),
        ).toString()

        val firstSync = WidgetIconCache.ingestLivePwaIcons(context, payload)
        assertTrue(firstSync.iconsChanged)
        // Re-ingesting identical PWA payload must be a no-op
        val duplicateSync = WidgetIconCache.ingestLivePwaIcons(context, payload)
        assertFalse(duplicateSync.iconsChanged)

        val usdt = WidgetIconCache.resolveSiteIconBitmap(
            context = context,
            id = "usdt",
            symbol = "USDT",
            name = "تتر",
            category = "crypto",
            sizePx = 96,
        )
        assertEquals(96, usdt.width)
        assertEquals(96, usdt.height)
        assertEquals(0, android.graphics.Color.alpha(usdt.getPixel(0, 0)))
        assertEquals(0, android.graphics.Color.alpha(usdt.getPixel(95, 0)))
        assertEquals(0, android.graphics.Color.alpha(usdt.getPixel(0, 95)))
        assertEquals(0, android.graphics.Color.alpha(usdt.getPixel(95, 95)))

        // 3. When the PWA updates Bitcoin's icon, ingestLivePwaIcons detects the change immediately
        val btcSvgV2 = """
            <svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 36 36" fill="none">
              <rect x="6" y="6" width="24" height="24" fill="#10B981"/>
            </svg>
        """.trimIndent()
        val updatedPayload = org.json.JSONObject().put(
            "icons",
            org.json.JSONArray()
                .put(org.json.JSONObject().put("id", "btc").put("svg", btcSvgV2)),
        ).toString()
        val secondSync = WidgetIconCache.ingestLivePwaIcons(context, updatedPayload)
        assertTrue(secondSync.iconsChanged)

        // 4. Verify DaraeiJsBridge allowlists syncPwaIcons strictly on trusted main frame
        val bridge = DaraeiJsBridge(context = context, onThemeUpdate = { _, _ -> })
        assertTrue(
            bridge.handleWebMessage(
                rawJson = """{"type":"syncPwaIcons","icons":[]}""",
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )
        assertFalse(
            bridge.handleWebMessage(
                rawJson = """{"type":"syncPwaIcons","icons":[]}""",
                sourceOrigin = "https://evil.example.com",
                isMainFrame = true,
            ),
        )

        // 5. prepareCryptoBitmap must strip opaque white matte on outer corners while keeping inner white symbols
        val whiteMatte = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888)
        whiteMatte.eraseColor(android.graphics.Color.WHITE)
        for (y in 4..19) {
            for (x in 4..19) {
                whiteMatte.setPixel(x, y, 0xFF009393.toInt())
            }
        }
        whiteMatte.setPixel(12, 12, android.graphics.Color.WHITE)

        val stripped = WidgetIconCache.stripOpaqueWhiteMatteIfNeeded(whiteMatte)
        assertEquals(0, android.graphics.Color.alpha(stripped.getPixel(0, 0)))
        assertEquals(0, android.graphics.Color.alpha(stripped.getPixel(23, 23)))
        assertEquals(0xFF009393.toInt(), stripped.getPixel(6, 6))
        assertEquals(android.graphics.Color.WHITE, stripped.getPixel(12, 12))

        val exactSized = WidgetIconCache.prepareCryptoBitmap(whiteMatte, 24)
        assertEquals(0, android.graphics.Color.alpha(exactSized.getPixel(0, 0)))
        assertEquals(255, android.graphics.Color.alpha(exactSized.getPixel(12, 12)))

        val scaled = WidgetIconCache.prepareCryptoBitmap(whiteMatte, 48)
        assertEquals(48, scaled.width)
        assertEquals(48, scaled.height)
    }

    @Test
    fun widgetThemePalettes_useDarkModeEmblemAndRefreshIcons() {
        val light = WidgetThemePalettes.forStyle(context, WidgetThemeStyle.LIGHT)
        val dark = WidgetThemePalettes.forStyle(context, WidgetThemeStyle.DARK)

        assertFalse(light.isDark)
        assertTrue(dark.isDark)
        assertEquals(R.drawable.ic_daraei_mark_light, light.appLogoDrawable)
        assertEquals(R.drawable.ic_daraei_mark_dark, dark.appLogoDrawable)
        assertEquals(R.drawable.ic_widget_refresh_light, light.refreshIconDrawable)
        assertEquals(R.drawable.ic_widget_refresh_dark, dark.refreshIconDrawable)
        assertEquals(R.drawable.bg_widget_refresh_light, light.refreshButtonBgDrawable)
        assertEquals(R.drawable.bg_widget_refresh_dark, dark.refreshButtonBgDrawable)
    }

    @Test
    fun networkMonitor_treatsVpnOrCellularWithoutValidatedCapabilityAsOnlineAndClearsStaleOfflineFlag() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val shadowCm = org.robolectric.Shadows.shadowOf(cm)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        val shadowCaps = org.robolectric.Shadows.shadowOf(caps)
        shadowCaps.addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowCaps.addTransportType(android.net.NetworkCapabilities.TRANSPORT_VPN)
        shadowCm.setNetworkCapabilities(cm.activeNetwork, caps)

        val monitor = com.example.shell.NetworkMonitor(context)
        assertTrue(monitor.isCurrentlyOnline())

        // Even if a stale cache snapshot had isOffline=true from an earlier background glitch,
        // reading UI state while online must NOT display the spurious offline badge.
        val cacheStore = WidgetCacheStore(context)
        cacheStore.saveWatchlist(
            WatchlistSnapshot(
                items = listOf(WatchlistItem("usd", "دلار آمریکا", "USD", 293045.0, -0.1, isFeatured = true)),
                lastUpdatedEpochMillis = 1_700_000_000_000L,
                isOffline = true,
            ),
        )
        val repo = DaraeiWidgetRepository(context)
        val uiState = repo.readWatchlistUiState(appWidgetId = 77)
        assertFalse(uiState.snapshot.isOffline)
    }

    @Test
    fun widgetSizingModes_useExactSizeAndPortfolioHydratesLiveSiteSymbols() {
        assertEquals(
            androidx.glance.appwidget.SizeMode.Exact,
            com.example.widget.ui.SingleAssetWidget().sizeMode,
        )
        assertEquals(
            androidx.glance.appwidget.SizeMode.Exact,
            com.example.widget.ui.PortfolioWidget().sizeMode,
        )

        val cacheStore = WidgetCacheStore(context)
        cacheStore.saveWatchlist(
            WatchlistSnapshot(
                items = listOf(
                    WatchlistItem(
                        id = "gold18",
                        name = "طلای ۱۸ عیار",
                        symbol = "Gold18",
                        latestPrice = 26_548_306.0,
                        changePercent = 1.25,
                        category = "gold",
                    ),
                ),
                lastUpdatedEpochMillis = 1_700_000_000_000L,
            ),
        )
        cacheStore.savePortfolio(
            PortfolioSnapshot(
                holdings = listOf(
                    PortfolioHoldingInput(
                        id = "gold18",
                        name = "طلای قدیمی",
                        symbol = "۱۸ عیار",
                        quantity = 1.0,
                        averageBuyPrice = 20_000_000.0,
                        currentPrice = 26_548_306.0,
                    ),
                ),
                lastUpdatedEpochMillis = 1_700_000_000_000L,
            ),
        )

        val repo = DaraeiWidgetRepository(context)
        val portfolioUi = repo.readPortfolioUiState(appWidgetId = 88)
        assertEquals(1, portfolioUi.summary.holdings.size)
        val holding = portfolioUi.summary.holdings.first()
        assertEquals("Gold18", holding.symbol)
        assertEquals("طلای ۱۸ عیار", holding.name)
        assertEquals(6_548_306.0, holding.profitLossAmount, 0.01)

        val palette = WidgetThemePalettes.forStyle(context, WidgetThemeStyle.DARK)
        val rowBmp = WidgetBitmapRenderer.renderPortfolioHoldingRow(
            context = context,
            holding = holding,
            currencyUnit = CurrencyUnit.TOMAN,
            unitShort = "T",
            privacyMode = false,
            palette = palette,
        )
        assertTrue(rowBmp.width > 200 && rowBmp.height > 40)
        assertTrue(rowBmp.allocationByteCount < 200_000)
    }

    @Test
    fun portfolioLayoutMetrics_fitOneTwoAndThreeRowsWithoutClippingAndSortTopThreeLargest() {
        val boxes = listOf(
            340f to 200f, // MIUI 4x2 reference card
            300f to 140f, // Compact launcher 4x2
            340f to 290f, // Resized 4x3 card
        )

        for ((w, h) in boxes) {
            val oneRow = com.example.widget.ui.PortfolioLayoutMetrics.compute(w, h, holdingCount = 1)
            val twoRow = com.example.widget.ui.PortfolioLayoutMetrics.compute(w, h, holdingCount = 2)
            val threeRow = com.example.widget.ui.PortfolioLayoutMetrics.compute(w, h, holdingCount = 3)
            val fiveRow = com.example.widget.ui.PortfolioLayoutMetrics.compute(w, h, holdingCount = 5)

            // 1-holding card trims cleanly from the bottom instead of leaving an empty void
            assertTrue("Expected compactSingleCard=true for 1 holding", oneRow.compactSingleCard)
            assertTrue("1-holding cardHeight (${oneRow.cardHeightDp}) should be smaller than cell height ($h)", oneRow.cardHeightDp < h)
            assertFalse(twoRow.compactSingleCard)
            assertFalse(threeRow.compactSingleCard)

            // 1, 2, and 3-row layouts must fit inside widgetHeightDp with ZERO bottom clipping
            val used1 = oneRow.padTopDp + oneRow.padBottomDp + oneRow.headerHeightDp +
                com.example.widget.ui.PortfolioLayoutMetrics.DIVIDER_HEIGHT_DP + oneRow.rowHeightDp
            val used2 = twoRow.padTopDp + twoRow.padBottomDp + twoRow.headerHeightDp +
                com.example.widget.ui.PortfolioLayoutMetrics.DIVIDER_HEIGHT_DP + (2f * twoRow.rowHeightDp)
            val used3 = threeRow.padTopDp + threeRow.padBottomDp + threeRow.headerHeightDp +
                com.example.widget.ui.PortfolioLayoutMetrics.DIVIDER_HEIGHT_DP + (3f * threeRow.rowHeightDp)

            assertTrue("1-row layout overflowed ${w}x${h}: used=$used1", used1 <= oneRow.cardHeightDp + 0.5f)
            assertTrue("2-row layout overflowed ${w}x${h}: used=$used2", used2 <= h + 0.5f)
            assertTrue("3-row layout overflowed ${w}x${h}: used=$used3", used3 <= h + 0.5f)

            // Portfolio widget displays top 3 largest holdings without LazyColumn scrolling or stray dividers
            assertFalse(oneRow.useScrollableList)
            assertFalse(twoRow.useScrollableList)
            assertFalse(threeRow.useScrollableList)
            assertFalse(fiveRow.useScrollableList)

            // 2-row mode scales rows larger than 3-row mode
            assertTrue(
                "Expected 2-row height (${twoRow.rowHeightDp}) > 3-row height (${threeRow.rowHeightDp}) on ${w}x${h}",
                twoRow.rowHeightDp > threeRow.rowHeightDp + 6f,
            )
        }

        // Verify 4 holdings (3 large 1B + 1 dust 1,000 Toman) sort descending so top-3 excludes dust
        val summary = com.example.widget.calc.PortfolioCalculator.calculatePortfolio(
            listOf(
                PortfolioHoldingInput("dust", "خرد", "DUST", 1.0, 1_000.0, 1_000.0),
                PortfolioHoldingInput("eur", "یورو", "EUR", 1_000.0, 900_000.0, 1_000_000.0),
                PortfolioHoldingInput("omr", "ریال عمان", "OMR", 1_000.0, 1_100_000.0, 1_200_000.0),
                PortfolioHoldingInput("gold18", "طلا", "18", 1_000.0, 950_000.0, 1_100_000.0),
            ),
        )
        val top3Ids = summary.holdings.take(com.example.widget.ui.PortfolioLayoutMetrics.MAX_TOP_HOLDINGS).map { it.id }
        assertEquals(listOf("omr", "gold18", "eur"), top3Ids)

        // Verify unified dark card drawable between Single Asset and Portfolio/List widgets
        val darkSingle = WidgetThemePalettes.forStyle(context, WidgetThemeStyle.DARK, isSingleCard = true)
        val darkList = WidgetThemePalettes.forStyle(context, WidgetThemeStyle.DARK, isSingleCard = false)
        assertEquals(darkSingle.cardBgDrawable, darkList.cardBgDrawable)

        // Verify hero header with huge 11-digit total value positions refresh button cleanly without collision
        val miuiMetrics = com.example.widget.ui.PortfolioLayoutMetrics.compute(340f, 200f, holdingCount = 3)
        val heroRes = WidgetBitmapRenderer.renderPortfolioHeroHeaderWithMetrics(
            context = context,
            totalValueNumber = "20,043,615,615",
            unitShort = "T",
            pnlPercentText = "+20.11%",
            pnlAmountText = "+3,355,500,000",
            updatedTime = "12:05",
            isProfit = true,
            privacyMode = false,
            offlineLabel = null,
            palette = darkList,
            targetWidthDp = miuiMetrics.innerWidthDp,
            targetHeightDp = miuiMetrics.headerHeightDp,
        )
        assertTrue("Refresh button left (${heroRes.refreshLeftDp}) must be > 15dp", heroRes.refreshLeftDp > 15f)
        assertTrue("Refresh button size (${heroRes.refreshSizeDp}) must be in 19..22dp", heroRes.refreshSizeDp in 19f..22f)
        assertTrue(
            "Refresh button right edge must stay within left 72% of header",
            heroRes.refreshLeftDp + heroRes.refreshSizeDp < miuiMetrics.innerWidthDp * 0.72f,
        )

        val holding = PortfolioHoldingComputed(
            id = "sol",
            name = "سولانا",
            symbol = "SOL",
            quantity = 2.0,
            totalCost = 21_990_000.0,
            currentValue = 18_421_785.0,
            profitLossAmount = -3_568_215.0,
            profitLossPercent = -16.23,
        )
        val row = WidgetBitmapRenderer.renderPortfolioHoldingRow(
            context = context,
            holding = holding,
            currencyUnit = CurrencyUnit.TOMAN,
            unitShort = "T",
            privacyMode = false,
            palette = darkList,
            drawBottomDivider = true,
            targetWidthDp = miuiMetrics.innerWidthDp,
            targetHeightDp = miuiMetrics.rowHeightDp,
        )

        val expectedHeroAspect = miuiMetrics.innerWidthDp / miuiMetrics.headerHeightDp
        val actualHeroAspect = heroRes.bitmap.width.toFloat() / heroRes.bitmap.height.toFloat()
        assertTrue(
            "Hero aspect ratio mismatch: expected=$expectedHeroAspect actual=$actualHeroAspect",
            kotlin.math.abs(expectedHeroAspect - actualHeroAspect) < 0.12f,
        )

        val expectedRowAspect = miuiMetrics.innerWidthDp / miuiMetrics.rowHeightDp
        val actualRowAspect = row.width.toFloat() / row.height.toFloat()
        assertTrue(
            "Row aspect ratio mismatch: expected=$expectedRowAspect actual=$actualRowAspect",
            kotlin.math.abs(expectedRowAspect - actualRowAspect) < 0.2f,
        )

        val totalBinderBytes = heroRes.bitmap.allocationByteCount + (3 * row.allocationByteCount)
        assertTrue(
            "Portfolio Binder payload exceeded safe 750KB budget on API 30: $totalBinderBytes",
            totalBinderBytes < 750_000,
        )
    }

    @Test
    fun domCapturedLivePwaIcon_isProtectedFromBackgroundPrefetchOverwrites() = runTest {
        val btcSiteSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="36" height="36" viewBox="0 0 36 36" fill="none">
              <circle cx="18" cy="18" r="16" fill="#F7931A"/>
            </svg>
        """.trimIndent()
        val payload = org.json.JSONObject().put(
            "icons",
            org.json.JSONArray().put(org.json.JSONObject().put("id", "btc").put("svg", btcSiteSvg)),
        ).toString()

        val ingested = WidgetIconCache.ingestLivePwaIcons(context, payload)
        assertTrue(ingested.iconsChanged)

        // Running background prefetchAssetIcons with a different external iconUrl must NOT overwrite
        // the live DOM-captured SVG icon!
        val overwritten = WidgetIconCache.prefetchAssetIcons(
            context = context,
            assets = listOf(
                com.example.widget.cache.AssetIconRequest(
                    id = "btc",
                    symbol = "BTC",
                    name = "بیت‌کوین",
                    category = "crypto",
                    iconUrl = "data:image/svg+xml;utf8," + java.net.URLEncoder.encode(
                        """<svg xmlns="http://www.w3.org/2000/svg" width="36" height="36"><rect width="36" height="36" fill="#FF0000"/></svg>""",
                        "UTF-8",
                    ),
                ),
            ),
            forceRefresh = true,
        )
        assertFalse("Background prefetch must not overwrite live DOM-captured PWA icon", overwritten)
    }

    @Test
    fun opaqueSquareLogo_suchAsSolana_isClippedToUniformCircle() {
        // 1. Opaque dark full-bleed square bitmap (resembling Solana's square dark logo)
        val solSquare = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(18, 22, 34))
        }
        assertTrue(
            "Opaque dark square logo must be detected as opaque square background",
            WidgetIconCache.hasOpaqueSquareBackground(solSquare),
        )
        val processed = WidgetIconCache.prepareCryptoBitmap(solSquare, 64)
        assertEquals(64, processed.width)
        assertEquals(64, processed.height)
        assertEquals(0, Color.alpha(processed.getPixel(0, 0)))
        assertEquals(0, Color.alpha(processed.getPixel(63, 0)))
        assertEquals(0, Color.alpha(processed.getPixel(0, 63)))
        assertEquals(0, Color.alpha(processed.getPixel(63, 63)))
        assertEquals(255, Color.alpha(processed.getPixel(32, 32)))

        // 2. Padded rounded-square logo (transparent outer margin + rounded corners up to ~18%)
        val paddedRoundedSquare = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.TRANSPARENT)
            for (y in 4 until 60) {
                for (x in 4 until 60) {
                    // Cut off tiny 3px corner tips to simulate a rounded square
                    val dx = minOf(x - 4, 59 - x)
                    val dy = minOf(y - 4, 59 - y)
                    if (dx + dy >= 4) {
                        setPixel(x, y, Color.rgb(18, 22, 34))
                    }
                }
            }
        }
        assertTrue(
            "Padded rounded-square logo (e.g. Solana SVG) must also be detected and circularized",
            WidgetIconCache.hasOpaqueSquareBackground(paddedRoundedSquare),
        )
        val processedPadded = WidgetIconCache.prepareCryptoBitmap(paddedRoundedSquare, 64)
        assertEquals(0, Color.alpha(processedPadded.getPixel(0, 0)))
        assertEquals(255, Color.alpha(processedPadded.getPixel(32, 32)))

        // 3. True circular logo (e.g. BTC) or diamond (USDT) must NOT be flagged as opaque square
        val trueCircle = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.TRANSPARENT)
            for (y in 0 until 64) {
                for (x in 0 until 64) {
                    val dx = x - 31.5f
                    val dy = y - 31.5f
                    if (dx * dx + dy * dy <= 28f * 28f) {
                        setPixel(x, y, Color.rgb(38, 161, 123))
                    }
                }
            }
        }
        assertFalse(
            "Circular/diamond transparent-corner icon must not be flagged as opaque square background",
            WidgetIconCache.hasOpaqueSquareBackground(trueCircle),
        )
    }
}
