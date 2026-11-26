package com.example.widget.ui

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.example.R
import com.example.config.DaraeiConfig
import com.example.widget.cache.WidgetIconCache
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.repository.SingleAssetWidgetUiState

/**
 * Widget 3: True 2x2 Square Single Asset Widget ("تک ارز") matching the Daraei website's
 * featured asset card (`#featuredGrid .market-card`): real crypto/fiat circular icon top-right,
 * Bold Persian name + Regular symbol, ExtraBold right-aligned hero price + Medium unit, and
 * bottom row with real `/api/history` sparkline + bordered Bold percentage pill.
 */
class SingleAssetWidget : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val repository = DaraeiWidgetRepository(context)
        repository.ensurePricesHydrated()
        val initialState = repository.readSingleAssetUiState(appWidgetId)
        initialState.selectedAsset?.let { asset ->
            repository.prefetchIconsForItems(listOf(asset))
            if (asset.sparkline.size < 2) {
                runCatching { repository.refreshSparklineForAsset(asset.id) }
            }
        }

        provideContent {
            val prefs = currentState<Preferences>()
            val themeStyle = prefs[WidgetStateKeys.THEME_STYLE]
                ?.let { runCatching { WidgetThemeStyle.valueOf(it) }.getOrNull() }
                ?: initialState.themeStyle
            val prefAssetId = prefs[WidgetStateKeys.SINGLE_ASSET_ID]

            val liveState = repository.readSingleAssetUiState(
                appWidgetId = appWidgetId,
                overrideAssetId = prefAssetId,
            ).copy(themeStyle = themeStyle)

            SingleAssetWidgetContent(
                context = context,
                state = liveState,
            )
        }
    }

    @Composable
    private fun SingleAssetWidgetContent(
        context: Context,
        state: SingleAssetWidgetUiState,
    ) {
        val palette = WidgetThemePalettes.forStyle(context, state.themeStyle, isSingleCard = true)
        val openAction = actionStartActivity(
            createOpenAppIntent(context, DaraeiConfig.WATCHLIST_PAGE_PATH),
        )
        val asset = state.selectedAsset

        if (asset == null) {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .applyCardBackground(palette)
                    .clickable(openAction)
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                VazirmatnWidgetText(
                    context = context,
                    text = context.getString(
                        if (state.hasConfiguredSelection) {
                            R.string.widget_open_to_sync
                        } else {
                            R.string.widget_select_asset_prompt
                        },
                    ),
                    colorArgb = palette.textSecondaryArgb,
                    sizeSp = 12f,
                    weight = VazirmatnWeight.MEDIUM,
                    multiline = true,
                )
            }
            return
        }

        val isPositive = asset.changePercent >= 0.0
        val changeColorArgb = if (isPositive) palette.positiveGreenArgb else palette.negativeRedArgb
        val pillBgRes = if (isPositive) R.drawable.bg_widget_pill_green else R.drawable.bg_widget_pill_red

        val unitLabel = when {
            asset.isUsdQuoted -> asset.quoteLabel ?: "USDT"
            state.currencyUnit == CurrencyUnit.RIAL -> context.getString(R.string.unit_rial)
            else -> context.getString(R.string.unit_toman)
        }
        val priceNumberOnly = PortfolioCalculator.formatMoney(
            amountInToman = asset.latestPrice,
            unit = state.currencyUnit,
            privacyMode = false,
            isUsdQuoted = asset.isUsdQuoted,
            usdQuoteLabel = "",
            tomanLabel = "",
            rialLabel = "",
        ).trim()
        val percentText = PortfolioCalculator.formatPercent(asset.changePercent)
        val cachedBitmap = WidgetIconCache.getCachedBitmap(context, asset.id, asset.symbol)
        val fallbackIconRes = AssetIconResolver.resolveDrawableRes(
            symbol = asset.symbol,
            name = asset.name,
            id = asset.id,
        )

        val cardRv = RemoteViews(context.packageName, R.layout.widget_single_asset_card).apply {
            setTextViewText(R.id.single_asset_name, asset.name)
            setTextColor(R.id.single_asset_name, palette.textPrimaryArgb)

            setTextViewText(R.id.single_asset_symbol, asset.symbol)
            setTextColor(R.id.single_asset_symbol, palette.textSecondaryArgb)

            if (cachedBitmap != null) {
                setImageViewBitmap(R.id.single_asset_icon, cachedBitmap)
            } else {
                setImageViewResource(R.id.single_asset_icon, fallbackIconRes)
            }

            setTextViewText(R.id.single_asset_price, priceNumberOnly)
            setTextColor(R.id.single_asset_price, palette.textPrimaryArgb)

            setTextViewText(R.id.single_asset_unit, unitLabel)
            setTextColor(R.id.single_asset_unit, palette.textSecondaryArgb)

            setTextViewText(R.id.single_asset_change_pill, percentText)
            setTextColor(R.id.single_asset_change_pill, changeColorArgb)
            setInt(R.id.single_asset_change_pill, "setBackgroundResource", pillBgRes)

            if (asset.sparkline.size >= 2) {
                val sparkColor = if (isPositive) 0xFF10B981.toInt() else 0xFFF43F5E.toInt()
                val bitmap = SparklineBitmapRenderer.render(
                    points = asset.sparkline,
                    lineColor = sparkColor,
                )
                setViewVisibility(R.id.single_asset_sparkline, View.VISIBLE)
                setViewVisibility(R.id.single_asset_time, View.GONE)
                setImageViewBitmap(R.id.single_asset_sparkline, bitmap)
            } else {
                val updatedTime = formatUpdateTime(
                    epochMillis = state.lastUpdatedEpochMillis,
                    neverText = context.getString(R.string.widget_never_updated),
                )
                setViewVisibility(R.id.single_asset_sparkline, View.GONE)
                setViewVisibility(R.id.single_asset_time, View.VISIBLE)
                setTextViewText(R.id.single_asset_time, updatedTime)
                setTextColor(R.id.single_asset_time, palette.textSecondaryArgb)
            }
        }

        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .applyCardBackground(palette)
                .clickable(openAction),
        ) {
            AndroidRemoteViews(
                remoteViews = cardRv,
                modifier = GlanceModifier.fillMaxSize(),
            )
        }
    }
}
