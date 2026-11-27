package com.example.widget.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.itemsIndexed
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

/**
 * Widget 2: Portfolio Widget ("سبد Daraei Man") rendered via crash-free high-DPI Canvas with
 * authentic Vazirmatn 400–900 font weights, real GitHub repository icons, and Light/Dark/Liquid
 * Glass/System themes.
 */
class PortfolioWidget : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val repository = DaraeiWidgetRepository(context)
        repository.ensurePricesHydrated()
        val uiState = repository.readPortfolioUiState(appWidgetId)
        repository.prefetchIconsForIds(uiState.summary.holdings.map { it.id })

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

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .applyCardBackground(palette)
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            if (!state.isLoggedIn || state.summary.holdings.isEmpty()) {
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
                return@Column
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

            val heroBmp = WidgetBitmapRenderer.renderPortfolioHeroHeader(
                context = context,
                headerLabel = context.getString(R.string.widget_portfolio_header),
                totalValueNumber = totalValueNumber,
                unitShort = unitShort,
                pnlPercentText = totalPnlPercentText,
                pnlAmountText = totalPnlAmountText,
                updatedTime = updatedTime,
                isProfit = isProfit,
                privacyMode = state.privacyMode,
                offlineLabel = if (state.isOffline) context.getString(R.string.widget_offline_badge) else null,
                palette = palette,
            )

            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(54.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    provider = ImageProvider(heroBmp),
                    contentDescription = context.getString(R.string.widget_portfolio_label),
                    contentScale = ContentScale.Fit,
                    modifier = GlanceModifier
                        .defaultWeight()
                        .height(54.dp)
                        .clickable(openPortfolioAction),
                )

                Spacer(modifier = GlanceModifier.width(6.dp))

                Box(
                    modifier = GlanceModifier
                        .size(28.dp)
                        .background(palette.rowBgColor)
                        .cornerRadius(14.dp)
                        .clickable(actionRunCallback<RefreshWidgetsAction>()),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_refresh),
                        contentDescription = context.getString(R.string.cd_refresh_button),
                        modifier = GlanceModifier.size(15.dp),
                    )
                }
            }

            Spacer(modifier = GlanceModifier.height(8.dp))

            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(palette.divider),
            ) {}

            Spacer(modifier = GlanceModifier.height(2.dp))

            val visibleHoldings = state.summary.holdings.take(WidgetBitmapRenderer.maxVisibleRows())
            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                itemsIndexed(visibleHoldings, itemId = { _, h -> h.id.hashCode().toLong() }) { idx, holding ->
                    val rowBmp = WidgetBitmapRenderer.renderPortfolioHoldingRow(
                        context = context,
                        holding = holding,
                        currencyUnit = state.currencyUnit,
                        unitShort = unitShort,
                        privacyMode = state.privacyMode,
                        palette = palette,
                        drawBottomDivider = idx < visibleHoldings.lastIndex,
                    )
                    Box(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clickable(openPortfolioAction),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            provider = ImageProvider(rowBmp),
                            contentDescription = holding.name,
                            contentScale = ContentScale.Fit,
                            modifier = GlanceModifier.fillMaxSize(),
                        )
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
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(38.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = GlanceModifier
                    .size(30.dp)
                    .background(palette.rowBgColor)
                    .cornerRadius(15.dp)
                    .clickable(actionRunCallback<RefreshWidgetsAction>()),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_refresh),
                    contentDescription = context.getString(R.string.cd_refresh_button),
                    modifier = GlanceModifier.size(16.dp),
                )
            }

            Spacer(modifier = GlanceModifier.width(6.dp))

            Image(
                provider = ImageProvider(headerBmp),
                contentDescription = context.getString(R.string.widget_portfolio_label),
                contentScale = ContentScale.Fit,
                modifier = GlanceModifier
                    .defaultWeight()
                    .height(38.dp)
                    .clickable(openAction),
            )
        }
    }
}
