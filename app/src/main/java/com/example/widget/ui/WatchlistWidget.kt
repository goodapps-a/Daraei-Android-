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
import com.example.widget.model.WatchlistItem
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.repository.WatchlistWidgetUiState

/**
 * Widget A: Native Jetpack Glance Watchlist Widget ("واچ‌لیست دارایی من").
 * Displays real synced watchlist assets (name/symbol, latest price, green/red % change),
 * respects Toman/Rial, supports manual refresh, offline badge, and tap-to-open-app.
 */
class WatchlistWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repository = DaraeiWidgetRepository(context)
        val uiState = repository.readWatchlistUiState()

        provideContent {
            WatchlistWidgetContent(
                context = context,
                state = uiState,
            )
        }
    }

    @Composable
    private fun WatchlistWidgetContent(
        context: Context,
        state: WatchlistWidgetUiState,
    ) {
        val openWatchlistAction = actionStartActivity(
            createOpenAppIntent(context, DaraeiConfig.WATCHLIST_PAGE_PATH),
        )
        val tomanLabel = context.getString(R.string.unit_toman)
        val rialLabel = context.getString(R.string.unit_rial)
        val updatedTime = formatUpdateTime(
            epochMillis = state.snapshot.lastUpdatedEpochMillis,
            neverText = context.getString(R.string.widget_never_updated),
        )

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(WidgetColors.cardBackground)
                .cornerRadius(20.dp)
                .padding(14.dp),
        ) {
            // Header row: Refresh button (left), offline badge & title (right)
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .clickable(openWatchlistAction),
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

                if (state.snapshot.isOffline) {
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
                        text = context.getString(R.string.widget_watchlist_label),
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

            if (state.snapshot.items.isEmpty()) {
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(WidgetColors.rowSurface)
                        .cornerRadius(14.dp)
                        .clickable(openWatchlistAction)
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = context.getString(R.string.widget_open_to_sync),
                        style = TextStyle(
                            color = WidgetColors.textSecondary,
                            fontSize = 12.sp,
                        ),
                    )
                }
            } else {
                LazyColumn(
                    modifier = GlanceModifier.fillMaxSize(),
                ) {
                    items(state.snapshot.items, itemId = { it.id.hashCode().toLong() }) { item ->
                        WatchlistItemRow(
                            item = item,
                            currencyUnit = state.currencyUnit,
                            tomanLabel = tomanLabel,
                            rialLabel = rialLabel,
                            onClick = openWatchlistAction,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun WatchlistItemRow(
        item: WatchlistItem,
        currencyUnit: CurrencyUnit,
        tomanLabel: String,
        rialLabel: String,
        onClick: androidx.glance.action.Action,
    ) {
        val changeColor = if (item.changePercent >= 0.0) {
            WidgetColors.positiveGreen
        } else {
            WidgetColors.negativeRed
        }
        val formattedPrice = PortfolioCalculator.formatMoney(
            amountInToman = item.latestPrice,
            unit = currencyUnit,
            privacyMode = false,
            isUsdQuoted = item.isUsdQuoted,
            usdQuoteLabel = item.quoteLabel,
            tomanLabel = tomanLabel,
            rialLabel = rialLabel,
        )
        val formattedPercent = PortfolioCalculator.formatPercent(item.changePercent)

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
                        text = formattedPrice,
                        style = TextStyle(
                            color = WidgetColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = formattedPercent,
                        style = TextStyle(
                            color = changeColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }

                Spacer(modifier = GlanceModifier.defaultWeight())

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = item.name,
                        style = TextStyle(
                            color = WidgetColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    if (item.symbol.isNotBlank()) {
                        Text(
                            text = item.symbol,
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
