package com.example.widget.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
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
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.example.R
import com.example.config.DaraeiConfig
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioHoldingComputed
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.repository.PortfolioWidgetUiState

/**
 * Widget B: Native Jetpack Glance Portfolio Widget ("سبد دارایی من").
 * Top: Total profit/loss (amount and percent) of the whole portfolio.
 * Below: Scrollable list of purchased assets with current value and P/L (amount & percent).
 * Respects Toman/Rial, Privacy Mode, offline caching, manual refresh, and logged-out state.
 */
class PortfolioWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repository = DaraeiWidgetRepository(context)
        val uiState = repository.readPortfolioUiState()

        provideContent {
            PortfolioWidgetContent(
                context = context,
                state = uiState,
            )
        }
    }

    @Composable
    private fun PortfolioWidgetContent(
        context: Context,
        state: PortfolioWidgetUiState,
    ) {
        val openPortfolioAction = actionStartActivity(
            createOpenAppIntent(context, DaraeiConfig.PORTFOLIO_PAGE_PATH),
        )
        val tomanLabel = context.getString(R.string.unit_toman)
        val rialLabel = context.getString(R.string.unit_rial)
        val updatedTime = formatUpdateTime(
            epochMillis = state.lastUpdatedEpochMillis,
            neverText = context.getString(R.string.widget_never_updated),
        )

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(WidgetColors.cardBackground)
                .cornerRadius(20.dp)
                .padding(14.dp),
        ) {
            // Header row
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .clickable(openPortfolioAction),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(34.dp)
                        .background(WidgetColors.rowSurface)
                        .cornerRadius(17.dp)
                        .clickable(actionRunCallback<RefreshWidgetsAction>()),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_refresh),
                        contentDescription = context.getString(R.string.cd_refresh_button),
                        modifier = GlanceModifier.size(18.dp),
                    )
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                if (state.isOffline) {
                    Box(
                        modifier = GlanceModifier
                            .background(WidgetColors.offlineBadgeBg)
                            .cornerRadius(8.dp)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = context.getString(R.string.widget_offline_badge),
                            style = TextStyle(
                                color = WidgetColors.offlineBadgeText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                        )
                    }
                    Spacer(modifier = GlanceModifier.width(6.dp))
                }

                Column(
                    modifier = GlanceModifier.defaultWeight(),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = context.getString(R.string.widget_portfolio_label),
                        style = TextStyle(
                            color = WidgetColors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = "${context.getString(R.string.widget_last_update_prefix)} $updatedTime",
                        style = TextStyle(
                            color = WidgetColors.textSecondary,
                            fontSize = 10.sp,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.width(8.dp))

                Image(
                    provider = ImageProvider(R.drawable.ic_daraei_pwa_mark),
                    contentDescription = context.getString(R.string.daraei_logo_desc),
                    modifier = GlanceModifier.size(26.dp),
                )
            }

            Spacer(modifier = GlanceModifier.height(10.dp))

            if (!state.isLoggedIn) {
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(WidgetColors.rowSurface)
                        .cornerRadius(14.dp)
                        .clickable(openPortfolioAction)
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = context.getString(R.string.widget_please_login),
                        style = TextStyle(
                            color = WidgetColors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                }
                return@Column
            }

            if (state.summary.holdings.isEmpty()) {
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(WidgetColors.rowSurface)
                        .cornerRadius(14.dp)
                        .clickable(openPortfolioAction)
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = context.getString(R.string.widget_empty_portfolio),
                        style = TextStyle(
                            color = WidgetColors.textSecondary,
                            fontSize = 12.sp,
                        ),
                    )
                }
                return@Column
            }

            // Top summary: Total profit/loss (amount and percent)
            val totalPnlColor = if (state.summary.totalProfitLossAmount >= 0.0) {
                WidgetColors.positiveGreen
            } else {
                WidgetColors.negativeRed
            }
            val totalPnlAmountText = PortfolioCalculator.formatMoney(
                amountInToman = state.summary.totalProfitLossAmount,
                unit = state.currencyUnit,
                privacyMode = state.privacyMode,
                showSign = true,
                tomanLabel = tomanLabel,
                rialLabel = rialLabel,
            )
            val totalPnlPercentText = PortfolioCalculator.formatPercent(
                percent = state.summary.totalProfitLossPercent,
                privacyMode = state.privacyMode,
            )

            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(WidgetColors.summarySurface)
                    .cornerRadius(14.dp)
                    .clickable(openPortfolioAction)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = totalPnlAmountText,
                        style = TextStyle(
                            color = if (state.privacyMode) WidgetColors.textPrimary else totalPnlColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = totalPnlPercentText,
                        style = TextStyle(
                            color = if (state.privacyMode) WidgetColors.textSecondary else totalPnlColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.defaultWeight())

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = context.getString(R.string.widget_total_pnl_label),
                        style = TextStyle(
                            color = WidgetColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    if (state.privacyMode) {
                        Text(
                            text = context.getString(R.string.widget_privacy_hidden),
                            style = TextStyle(
                                color = WidgetColors.textSecondary,
                                fontSize = 10.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(modifier = GlanceModifier.height(8.dp))

            // Scrollable list of purchased holdings
            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                items(state.summary.holdings, itemId = { it.id.hashCode().toLong() }) { holding ->
                    PortfolioHoldingRow(
                        holding = holding,
                        currencyUnit = state.currencyUnit,
                        privacyMode = state.privacyMode,
                        tomanLabel = tomanLabel,
                        rialLabel = rialLabel,
                        onClick = openPortfolioAction,
                    )
                }
            }
        }
    }

    @Composable
    private fun PortfolioHoldingRow(
        holding: PortfolioHoldingComputed,
        currencyUnit: CurrencyUnit,
        privacyMode: Boolean,
        tomanLabel: String,
        rialLabel: String,
        onClick: androidx.glance.action.Action,
    ) {
        val pnlColor = if (holding.profitLossAmount >= 0.0) {
            WidgetColors.positiveGreen
        } else {
            WidgetColors.negativeRed
        }
        val currentValueText = PortfolioCalculator.formatMoney(
            amountInToman = holding.currentValue,
            unit = currencyUnit,
            privacyMode = privacyMode,
            tomanLabel = tomanLabel,
            rialLabel = rialLabel,
        )
        val pnlAmountText = PortfolioCalculator.formatMoney(
            amountInToman = holding.profitLossAmount,
            unit = currencyUnit,
            privacyMode = privacyMode,
            showSign = true,
            tomanLabel = tomanLabel,
            rialLabel = rialLabel,
        )
        val pnlPercentText = PortfolioCalculator.formatPercent(
            percent = holding.profitLossPercent,
            privacyMode = privacyMode,
        )

        Column(modifier = GlanceModifier.fillMaxWidth().padding(bottom = 6.dp)) {
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(WidgetColors.rowSurface)
                    .cornerRadius(12.dp)
                    .clickable(onClick)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = currentValueText,
                        style = TextStyle(
                            color = WidgetColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = "$pnlAmountText ($pnlPercentText)",
                        style = TextStyle(
                            color = if (privacyMode) WidgetColors.textSecondary else pnlColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.defaultWeight())

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = holding.name,
                        style = TextStyle(
                            color = WidgetColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    if (holding.symbol.isNotBlank()) {
                        Text(
                            text = holding.symbol,
                            style = TextStyle(
                                color = WidgetColors.textSecondary,
                                fontSize = 10.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
