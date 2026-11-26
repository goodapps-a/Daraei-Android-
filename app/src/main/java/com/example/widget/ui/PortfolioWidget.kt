package com.example.widget.ui

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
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
import com.example.widget.cache.WidgetIconCache
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioHoldingComputed
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.repository.PortfolioWidgetUiState

/**
 * Widget 2: Portfolio Widget ("سبد دارایی من") with real crypto/fiat circular icons, exact
 * Vazirmatn weight hierarchy, unified non-collapsing rows, and Light/Dark/Liquid Glass/System themes.
 */
class PortfolioWidget : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val repository = DaraeiWidgetRepository(context)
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
                .padding(14.dp),
        ) {
            if (!state.isLoggedIn) {
                PortfolioHeaderCompact(
                    context = context,
                    palette = palette,
                    updatedTime = updatedTime,
                    isOffline = state.isOffline,
                    openAction = openPortfolioAction,
                )
                Spacer(modifier = GlanceModifier.height(10.dp))
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .applyRowBackground(palette)
                        .clickable(openPortfolioAction)
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    VazirmatnWidgetText(
                        context = context,
                        text = context.getString(R.string.widget_please_login),
                        colorArgb = palette.textSecondaryArgb,
                        sizeSp = 12f,
                        weight = VazirmatnWeight.MEDIUM,
                        multiline = true,
                    )
                }
                return@Column
            }

            if (state.summary.holdings.isEmpty()) {
                PortfolioHeaderCompact(
                    context = context,
                    palette = palette,
                    updatedTime = updatedTime,
                    isOffline = state.isOffline,
                    openAction = openPortfolioAction,
                )
                Spacer(modifier = GlanceModifier.height(10.dp))
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .applyRowBackground(palette)
                        .clickable(openPortfolioAction)
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    VazirmatnWidgetText(
                        context = context,
                        text = context.getString(R.string.widget_empty_portfolio),
                        colorArgb = palette.textSecondaryArgb,
                        sizeSp = 12f,
                        weight = VazirmatnWeight.MEDIUM,
                        multiline = true,
                    )
                }
                return@Column
            }

            val isProfit = state.summary.totalProfitLossAmount >= 0.0
            val pnlColorArgb = if (isProfit) palette.positiveGreenArgb else palette.negativeRedArgb
            val arrow = if (isProfit) "↑" else "↓"

            val totalValueText = PortfolioCalculator.formatMoney(
                amountInToman = state.summary.totalCurrentValue,
                unit = state.currencyUnit,
                privacyMode = state.privacyMode,
                tomanLabel = unitShort,
                rialLabel = unitShort,
            )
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

            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .clickable(openPortfolioAction),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = GlanceModifier.defaultWeight(),
                    horizontalAlignment = Alignment.Start,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VazirmatnWidgetText(
                            context = context,
                            text = context.getString(R.string.widget_portfolio_header),
                            colorArgb = palette.textSecondaryArgb,
                            sizeSp = 11.5f,
                            weight = VazirmatnWeight.MEDIUM,
                        )
                        if (state.isOffline) {
                            Spacer(modifier = GlanceModifier.width(6.dp))
                            Box(
                                modifier = GlanceModifier
                                    .background(palette.offlineBadgeBg)
                                    .cornerRadius(6.dp)
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                VazirmatnWidgetText(
                                    context = context,
                                    text = context.getString(R.string.widget_offline_badge),
                                    colorArgb = palette.offlineBadgeTextArgb,
                                    sizeSp = 9f,
                                    weight = VazirmatnWeight.MEDIUM,
                                )
                            }
                        } else if (state.privacyMode) {
                            Spacer(modifier = GlanceModifier.width(6.dp))
                            VazirmatnWidgetText(
                                context = context,
                                text = context.getString(R.string.widget_privacy_hidden),
                                colorArgb = palette.textSecondaryArgb,
                                sizeSp = 9f,
                                weight = VazirmatnWeight.REGULAR,
                            )
                        }
                    }

                    Spacer(modifier = GlanceModifier.height(2.dp))

                    VazirmatnWidgetText(
                        context = context,
                        text = totalValueText,
                        colorArgb = palette.textPrimaryArgb,
                        sizeSp = 19f,
                        weight = VazirmatnWeight.EXTRABOLD,
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VazirmatnWidgetText(
                            context = context,
                            text = if (state.privacyMode) totalPnlPercentText else "$arrow $totalPnlPercentText",
                            colorArgb = if (state.privacyMode) palette.textPrimaryArgb else pnlColorArgb,
                            sizeSp = 15f,
                            weight = VazirmatnWeight.BOLD,
                        )
                        Spacer(modifier = GlanceModifier.width(6.dp))
                        Box(
                            modifier = GlanceModifier
                                .size(24.dp)
                                .background(palette.rowBgColor)
                                .cornerRadius(12.dp)
                                .clickable(actionRunCallback<RefreshWidgetsAction>()),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                provider = ImageProvider(R.drawable.ic_widget_refresh),
                                contentDescription = context.getString(R.string.cd_refresh_button),
                                modifier = GlanceModifier.size(14.dp),
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        VazirmatnWidgetText(
                            context = context,
                            text = totalPnlAmountText,
                            colorArgb = palette.textSecondaryArgb,
                            sizeSp = 10.5f,
                            weight = VazirmatnWeight.REGULAR,
                        )
                        Spacer(modifier = GlanceModifier.width(6.dp))
                        VazirmatnWidgetText(
                            context = context,
                            text = updatedTime,
                            colorArgb = palette.textSecondaryArgb,
                            sizeSp = 10f,
                            weight = VazirmatnWeight.REGULAR,
                        )
                    }
                }
            }

            Spacer(modifier = GlanceModifier.height(10.dp))

            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(palette.divider),
            ) {}

            Spacer(modifier = GlanceModifier.height(2.dp))

            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                items(state.summary.holdings, itemId = { it.id.hashCode().toLong() }) { holding ->
                    PortfolioHoldingRow(
                        context = context,
                        holding = holding,
                        palette = palette,
                        currencyUnit = state.currencyUnit,
                        unitShort = unitShort,
                        privacyMode = state.privacyMode,
                        onClick = openPortfolioAction,
                    )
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
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .clickable(openAction),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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

            Spacer(modifier = GlanceModifier.width(8.dp))

            if (isOffline) {
                Box(
                    modifier = GlanceModifier
                        .background(palette.offlineBadgeBg)
                        .cornerRadius(8.dp)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    VazirmatnWidgetText(
                        context = context,
                        text = context.getString(R.string.widget_offline_badge),
                        colorArgb = palette.offlineBadgeTextArgb,
                        sizeSp = 10f,
                        weight = VazirmatnWeight.MEDIUM,
                    )
                }
            }

            Column(
                modifier = GlanceModifier.defaultWeight(),
                horizontalAlignment = Alignment.End,
            ) {
                VazirmatnWidgetText(
                    context = context,
                    text = context.getString(R.string.widget_portfolio_label),
                    colorArgb = palette.textPrimaryArgb,
                    sizeSp = 14f,
                    weight = VazirmatnWeight.SEMIBOLD,
                )
                VazirmatnWidgetText(
                    context = context,
                    text = "${context.getString(R.string.widget_last_update_prefix)} $updatedTime",
                    colorArgb = palette.textSecondaryArgb,
                    sizeSp = 10f,
                    weight = VazirmatnWeight.REGULAR,
                )
            }
        }
    }

    @Composable
    private fun PortfolioHoldingRow(
        context: Context,
        holding: PortfolioHoldingComputed,
        palette: WidgetPalette,
        currencyUnit: CurrencyUnit,
        unitShort: String,
        privacyMode: Boolean,
        onClick: Action,
    ) {
        val pnlColorArgb = if (holding.profitLossAmount >= 0.0) {
            palette.positiveGreenArgb
        } else {
            palette.negativeRedArgb
        }
        val currentValueNumber = PortfolioCalculator.formatMoney(
            amountInToman = holding.currentValue,
            unit = currencyUnit,
            privacyMode = privacyMode,
            tomanLabel = "",
            rialLabel = "",
        ).trim()
        val pnlPercentText = PortfolioCalculator.formatPercent(
            percent = holding.profitLossPercent,
            privacyMode = privacyMode,
        )
        val cachedBitmap = WidgetIconCache.getCachedBitmap(context, holding.id, holding.symbol)
        val fallbackRes = AssetIconResolver.resolveDrawableRes(
            symbol = holding.symbol,
            name = holding.name,
            id = holding.id,
        )
        val showSymbol = holding.symbol.isNotBlank() &&
            !holding.symbol.equals(holding.name, ignoreCase = true)

        val rowRv = RemoteViews(context.packageName, R.layout.widget_row_asset).apply {
            if (cachedBitmap != null) {
                setImageViewBitmap(R.id.row_asset_icon, cachedBitmap)
            } else {
                setImageViewResource(R.id.row_asset_icon, fallbackRes)
            }
            setTextViewText(R.id.row_asset_name, holding.name.ifBlank { holding.symbol })
            setTextColor(R.id.row_asset_name, palette.textPrimaryArgb)

            if (showSymbol) {
                setViewVisibility(R.id.row_asset_symbol, View.VISIBLE)
                setTextViewText(R.id.row_asset_symbol, holding.symbol)
                setTextColor(R.id.row_asset_symbol, palette.textSecondaryArgb)
            } else {
                setViewVisibility(R.id.row_asset_symbol, View.GONE)
            }

            setTextViewText(R.id.row_asset_price, currentValueNumber)
            setTextColor(R.id.row_asset_price, palette.textPrimaryArgb)

            setTextViewText(R.id.row_asset_unit, if (privacyMode) "" else unitShort)
            setTextColor(R.id.row_asset_unit, palette.textSecondaryArgb)

            setTextViewText(R.id.row_asset_change, pnlPercentText)
            setTextColor(
                R.id.row_asset_change,
                if (privacyMode) palette.textSecondaryArgb else pnlColorArgb,
            )

            setInt(R.id.row_divider, "setBackgroundColor", palette.dividerArgb)
        }

        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .clickable(onClick),
        ) {
            AndroidRemoteViews(
                remoteViews = rowRv,
                modifier = GlanceModifier.fillMaxWidth(),
            )
        }
    }
}
