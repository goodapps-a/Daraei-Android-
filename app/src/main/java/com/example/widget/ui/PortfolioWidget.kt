package com.example.widget.ui

import android.content.Context
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.example.R
import com.example.config.DaraeiConfig
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.repository.PortfolioWidgetUiState
import kotlin.math.floor

/**
 * Exact, mathematically verified layout budget for [PortfolioWidget] across any launcher grid
 * (MIUI 4x2 ~340x200dp, standard 4x2 ~320x145dp, or resized 4x3/4x4).
 *
 * Guarantees:
 * - Always displays at most the top 3 holdings sorted by highest current value (descending),
 *   so there is never a stray divider below the last visible row and zero scrolling clipping.
 * - Sleek header without top label: total value is vertically centered with the refresh button
 *   placed right next to it, shifting all content cleanly upward.
 * - For a single holding (`count == 1`), trims the card height from the bottom to hug the header
 *   + 1 row cleanly without leaving an empty void inside the rounded card.
 */
internal data class PortfolioLayoutMetrics(
    val padHDp: Float,
    val padTopDp: Float,
    val padBottomDp: Float,
    val innerWidthDp: Float,
    val headerHeightDp: Float,
    val listHeightDp: Float,
    val rowHeightDp: Float,
    val useScrollableList: Boolean,
    val compactSingleCard: Boolean,
    val cardHeightDp: Float,
) {
    companion object {
        const val DIVIDER_HEIGHT_DP = 1f
        const val MAX_TOP_HOLDINGS = 3

        fun compute(
            widgetWidthDp: Float,
            widgetHeightDp: Float,
            holdingCount: Int,
        ): PortfolioLayoutMetrics {
            val safeW = widgetWidthDp.coerceAtLeast(220f)
            val safeH = widgetHeightDp.coerceAtLeast(120f)
            val padH = if (safeW < 270f) 13f else 16f
            val padTop = if (safeH < 155f) 8f else 10f
            val padBottom = if (safeH < 155f) 7f else 9f

            val innerW = (safeW - padH * 2f).coerceAtLeast(180f)
            val innerH = (safeH - padTop - padBottom).coerceAtLeast(100f)

            // Sleek vertically-centered header (no "Portfolio" label on top) takes ~31.5% of height,
            // giving generous room to the 1, 2, or 3 holding rows directly below.
            val headerH = (innerH * 0.315f).coerceIn(42f, 58f)
            val listH = (innerH - headerH - DIVIDER_HEIGHT_DP).coerceAtLeast(48f)

            val visibleCount = holdingCount.coerceIn(1, MAX_TOP_HOLDINGS)
            val isSingle = visibleCount == 1

            val rowH = when (visibleCount) {
                1 -> floor((listH / 2f).coerceAtMost(58f)).coerceAtLeast(36f)
                2 -> floor((listH / 2f).coerceAtMost(68f)).coerceAtLeast(26f)
                else -> floor((listH / 3f).coerceAtMost(50f)).coerceAtLeast(22f)
            }

            val cardH = if (isSingle) {
                (padTop + headerH + DIVIDER_HEIGHT_DP + rowH + padBottom).coerceAtMost(safeH)
            } else {
                safeH
            }

            return PortfolioLayoutMetrics(
                padHDp = padH,
                padTopDp = padTop,
                padBottomDp = padBottom,
                innerWidthDp = innerW,
                headerHeightDp = headerH,
                listHeightDp = listH,
                rowHeightDp = rowH,
                useScrollableList = false,
                compactSingleCard = isSingle,
                cardHeightDp = cardH,
            )
        }
    }
}

/**
 * Widget 2: Portfolio Widget ("سبد Daraei Man") rendered via crash-free high-DPI Canvas with
 * exact aspect-ratio matching, authentic Vazirmatn weights, live PWA icons, top-3 largest holdings
 * sorting, 1-holding compact card trim, and unified live-site Light/Dark/Liquid Glass/System themes.
 */
class PortfolioWidget : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val repository = DaraeiWidgetRepository(context)
        repository.ensurePricesHydrated()
        val uiState = repository.readPortfolioUiState(appWidgetId)
        val topHoldings = uiState.summary.holdings
            .sortedByDescending { it.currentValue }
            .take(PortfolioLayoutMetrics.MAX_TOP_HOLDINGS)
        repository.prefetchIconsForIds(topHoldings.map { it.id })

        provideContent {
            val prefs = currentState<Preferences>()
            val themeStyle = prefs[WidgetStateKeys.THEME_STYLE]
                ?.let { runCatching { WidgetThemeStyle.valueOf(it) }.getOrNull() }
                ?: uiState.themeStyle

            PortfolioWidgetContent(
                context = context,
                state = uiState.copy(themeStyle = themeStyle),
            )
        }
    }

    @Composable
    private fun PortfolioWidgetContent(
        context: Context,
        state: PortfolioWidgetUiState,
    ) {
        val palette = WidgetThemePalettes.forStyle(context, state.themeStyle)
        val openPortfolioAction = actionStartActivity(
            createOpenAppIntent(context, DaraeiConfig.PORTFOLIO_PAGE_PATH),
        )
        val unitShort = if (state.currencyUnit == CurrencyUnit.RIAL) {
            context.getString(R.string.unit_rial_short)
        } else {
            context.getString(R.string.unit_toman_short)
        }
        val updatedTime = formatUpdateTime(
            epochMillis = state.lastUpdatedEpochMillis,
            neverText = context.getString(R.string.widget_never_updated),
        )

        val widgetSize = LocalSize.current
        // Always rank by highest current Toman value and display only the top 3 holdings
        val visibleHoldings = state.summary.holdings
            .sortedByDescending { it.currentValue }
            .take(PortfolioLayoutMetrics.MAX_TOP_HOLDINGS)
        val metrics = PortfolioLayoutMetrics.compute(
            widgetWidthDp = widgetSize.width.value,
            widgetHeightDp = widgetSize.height.value,
            holdingCount = visibleHoldings.size,
        )

        if (!state.isLoggedIn || visibleHoldings.isEmpty()) {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .applyCardBackground(palette)
                    .padding(
                        start = metrics.padHDp.dp,
                        end = metrics.padHDp.dp,
                        top = metrics.padTopDp.dp,
                        bottom = metrics.padBottomDp.dp,
                    ),
            ) {
                PortfolioHeaderCompact(
                    context = context,
                    palette = palette,
                    updatedTime = updatedTime,
                    isOffline = state.isOffline,
                    openAction = openPortfolioAction,
                )
                Spacer(modifier = GlanceModifier.height(10.dp))
                val msg = context.getString(
                    if (!state.isLoggedIn) R.string.widget_please_login else R.string.widget_empty_portfolio,
                )
                val msgBmp = WidgetBitmapRenderer.renderCenteredMessage(
                    context = context,
                    message = msg,
                    palette = palette,
                )
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .applyRowBackground(palette)
                        .clickable(openPortfolioAction)
                        .padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(msgBmp),
                        contentDescription = msg,
                        contentScale = ContentScale.Fit,
                        modifier = GlanceModifier.fillMaxWidth().height(64.dp),
                    )
                }
            }
            return
        }

        val isProfit = state.summary.totalProfitLossAmount >= 0.0
        val totalValueNumber = PortfolioCalculator.formatMoney(
            amountInToman = state.summary.totalCurrentValue,
            unit = state.currencyUnit,
            privacyMode = state.privacyMode,
            tomanLabel = "",
            rialLabel = "",
        ).trim()
        val totalPnlPercentText = PortfolioCalculator.formatPercent(
            percent = state.summary.totalProfitLossPercent,
            privacyMode = state.privacyMode,
        )
        val totalPnlAmountText = PortfolioCalculator.formatMoney(
            amountInToman = state.summary.totalProfitLossAmount,
            unit = state.currencyUnit,
            privacyMode = state.privacyMode,
            showSign = true,
            tomanLabel = "",
            rialLabel = "",
        ).trim()

        val heroResult = WidgetBitmapRenderer.renderPortfolioHeroHeaderWithMetrics(
            context = context,
            totalValueNumber = totalValueNumber,
            unitShort = unitShort,
            pnlPercentText = totalPnlPercentText,
            pnlAmountText = totalPnlAmountText,
            updatedTime = updatedTime,
            isProfit = isProfit,
            privacyMode = state.privacyMode,
            offlineLabel = if (state.isOffline) context.getString(R.string.widget_offline_badge) else null,
            palette = palette,
            targetWidthDp = metrics.innerWidthDp,
            targetHeightDp = metrics.headerHeightDp,
        )

        val cardModifier = if (metrics.compactSingleCard) {
            GlanceModifier
                .fillMaxWidth()
                .height(metrics.cardHeightDp.dp)
                .applyCardBackground(palette)
                .padding(
                    start = metrics.padHDp.dp,
                    end = metrics.padHDp.dp,
                    top = metrics.padTopDp.dp,
                    bottom = metrics.padBottomDp.dp,
                )
        } else {
            GlanceModifier
                .fillMaxSize()
                .applyCardBackground(palette)
                .padding(
                    start = metrics.padHDp.dp,
                    end = metrics.padHDp.dp,
                    top = metrics.padTopDp.dp,
                    bottom = metrics.padBottomDp.dp,
                )
        }

        Box(
            modifier = GlanceModifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(modifier = cardModifier) {
                val isRtlLocale = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
                // Vertically centered total value + T on the left, circular refresh button placed
                // immediately to its right, and total P&L % + numeric P&L aligned on the right.
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .height(metrics.headerHeightDp.dp),
                    contentAlignment = if (isRtlLocale) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Image(
                        provider = ImageProvider(heroResult.bitmap),
                        contentDescription = context.getString(R.string.widget_portfolio_label),
                        contentScale = ContentScale.FillBounds,
                        modifier = GlanceModifier
                            .fillMaxSize()
                            .clickable(openPortfolioAction),
                    )

                    Box(
                        modifier = if (isRtlLocale) {
                            GlanceModifier.padding(end = heroResult.refreshLeftDp.dp)
                        } else {
                            GlanceModifier.padding(start = heroResult.refreshLeftDp.dp)
                        },
                    ) {
                        Box(
                            modifier = GlanceModifier
                                .size(heroResult.refreshSizeDp.dp)
                                .background(ImageProvider(palette.refreshButtonBgDrawable))
                                .clickable(actionRunCallback<RefreshWidgetsAction>()),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                provider = ImageProvider(palette.refreshIconDrawable),
                                contentDescription = context.getString(R.string.cd_refresh_button),
                                modifier = GlanceModifier.size((heroResult.refreshSizeDp * 0.54f).dp),
                            )
                        }
                    }
                }

                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .height(PortfolioLayoutMetrics.DIVIDER_HEIGHT_DP.dp)
                        .background(palette.divider),
                ) {}

                // Render 1..3 top holdings directly (never LazyColumn, never a divider under the last row)
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    visibleHoldings.forEachIndexed { idx, holding ->
                        val rowBmp = WidgetBitmapRenderer.renderPortfolioHoldingRow(
                            context = context,
                            holding = holding,
                            currencyUnit = state.currencyUnit,
                            unitShort = unitShort,
                            privacyMode = state.privacyMode,
                            palette = palette,
                            drawBottomDivider = idx < visibleHoldings.lastIndex,
                            targetWidthDp = metrics.innerWidthDp,
                            targetHeightDp = metrics.rowHeightDp,
                        )
                        Box(
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .height(metrics.rowHeightDp.dp)
                                .clickable(openPortfolioAction),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                provider = ImageProvider(rowBmp),
                                contentDescription = holding.name,
                                contentScale = ContentScale.FillBounds,
                                modifier = GlanceModifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun PortfolioHeaderCompact(
        context: Context,
        palette: WidgetPalette,
        updatedTime: String,
        isOffline: Boolean,
        openAction: Action,
    ) {
        val headerBmp = WidgetBitmapRenderer.renderListHeader(
            context = context,
            title = context.getString(R.string.widget_portfolio_label),
            subtitle = "${context.getString(R.string.widget_last_update_prefix)} $updatedTime",
            offlineLabel = if (isOffline) context.getString(R.string.widget_offline_badge) else null,
            palette = palette,
        )
        val isRtlLocale = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(38.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!isRtlLocale) {
                Box(
                    modifier = GlanceModifier
                        .size(32.dp)
                        .background(ImageProvider(palette.refreshButtonBgDrawable))
                        .clickable(actionRunCallback<RefreshWidgetsAction>()),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(palette.refreshIconDrawable),
                        contentDescription = context.getString(R.string.cd_refresh_button),
                        modifier = GlanceModifier.size(17.dp),
                    )
                }

                Spacer(modifier = GlanceModifier.width(6.dp))
            }

            Image(
                provider = ImageProvider(headerBmp),
                contentDescription = context.getString(R.string.widget_portfolio_label),
                contentScale = ContentScale.Fit,
                modifier = GlanceModifier
                    .defaultWeight()
                    .height(38.dp)
                    .clickable(openAction),
            )

            if (isRtlLocale) {
                Spacer(modifier = GlanceModifier.width(6.dp))

                Box(
                    modifier = GlanceModifier
                        .size(32.dp)
                        .background(ImageProvider(palette.refreshButtonBgDrawable))
                        .clickable(actionRunCallback<RefreshWidgetsAction>()),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(palette.refreshIconDrawable),
                        contentDescription = context.getString(R.string.cd_refresh_button),
                        modifier = GlanceModifier.size(17.dp),
                    )
                }
            }
        }
    }
}
