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
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository

/**
 * Widget 1: Featured Dashboard Assets ("ارزهای منتخب").
 * Uses the unified native-row layout shared with CustomWatchlistWidget ("ارزهای دلخواه"):
 * Left: real asset icon + Persian name & symbol | Right: ExtraBold price + Regular unit & Bold % change.
 */
class WatchlistWidget : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val repository = DaraeiWidgetRepository(context)
        repository.ensurePricesHydrated()
        val uiState = repository.readWatchlistUiState(appWidgetId)
        repository.prefetchIconsForItems(uiState.snapshot.items)

        provideContent {
            val prefs = currentState<Preferences>()
            val themeStyle = prefs[WidgetStateKeys.THEME_STYLE]
                ?.let { runCatching { WidgetThemeStyle.valueOf(it) }.getOrNull() }
                ?: uiState.themeStyle

            AssetListWidgetCard(
                context = context,
                title = context.getString(R.string.widget_featured_label),
                items = uiState.snapshot.items,
                currencyUnit = uiState.currencyUnit,
                themeStyle = themeStyle,
                lastUpdatedEpochMillis = uiState.snapshot.lastUpdatedEpochMillis,
                isOffline = uiState.snapshot.isOffline,
                emptyMessage = context.getString(R.string.widget_open_to_sync),
                openAction = actionStartActivity(
                    createOpenAppIntent(context, DaraeiConfig.WATCHLIST_PAGE_PATH),
                ),
            )
        }
    }
}

/**
 * Unified list widget layout used identically by both "ارزهای منتخب" and "ارزهای دلخواه".
 */
@Composable
internal fun AssetListWidgetCard(
    context: Context,
    title: String,
    items: List<WatchlistItem>,
    currencyUnit: CurrencyUnit,
    themeStyle: WidgetThemeStyle,
    lastUpdatedEpochMillis: Long,
    isOffline: Boolean,
    emptyMessage: String,
    openAction: Action,
) {
    val palette = WidgetThemePalettes.forStyle(context, themeStyle)
    val unitShort = if (currencyUnit == CurrencyUnit.RIAL) {
        context.getString(R.string.unit_rial_short)
    } else {
        context.getString(R.string.unit_toman_short)
    }
    val updatedTime = formatUpdateTime(
        epochMillis = lastUpdatedEpochMillis,
        neverText = context.getString(R.string.widget_never_updated),
    )

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .applyCardBackground(palette)
            .padding(14.dp),
    ) {
        // Header row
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
                Spacer(modifier = GlanceModifier.width(6.dp))
            }

            Column(
                modifier = GlanceModifier.defaultWeight(),
                horizontalAlignment = Alignment.End,
            ) {
                VazirmatnWidgetText(
                    context = context,
                    text = title,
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

            Spacer(modifier = GlanceModifier.width(8.dp))

            Image(
                provider = ImageProvider(R.drawable.ic_daraei_pwa_mark),
                contentDescription = context.getString(R.string.daraei_logo_desc),
                modifier = GlanceModifier.size(26.dp),
            )
        }

        Spacer(modifier = GlanceModifier.height(10.dp))

        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.divider),
        ) {}

        Spacer(modifier = GlanceModifier.height(2.dp))

        if (items.isEmpty()) {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .clickable(openAction)
                    .padding(14.dp),
                contentAlignment = Alignment.Center,
            ) {
                VazirmatnWidgetText(
                    context = context,
                    text = emptyMessage,
                    colorArgb = palette.textSecondaryArgb,
                    sizeSp = 12f,
                    weight = VazirmatnWeight.MEDIUM,
                    multiline = true,
                )
            }
        } else {
            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                items(items, itemId = { it.id.hashCode().toLong() }) { item ->
                    UnifiedAssetRow(
                        context = context,
                        item = item,
                        palette = palette,
                        currencyUnit = currencyUnit,
                        unitShort = unitShort,
                        onClick = openAction,
                    )
                }
            }
        }
    }
}

/**
 * Inflates `widget_row_asset.xml` via a single native RemoteViews per row so the middle
 * `layout_weight="1"` asset name column NEVER collapses on Xiaomi MIUI/HyperOS or any launcher:
 * Left: Circular Icon -> Name (SemiBold) + Symbol (Regular)
 * Right: Price (ExtraBold) + Unit (Regular) over % Change (Bold, green/red).
 */
@Composable
internal fun UnifiedAssetRow(
    context: Context,
    item: WatchlistItem,
    palette: WidgetPalette,
    currencyUnit: CurrencyUnit,
    unitShort: String,
    onClick: Action,
) {
    val changeColorArgb = if (item.changePercent >= 0.0) {
        palette.positiveGreenArgb
    } else {
        palette.negativeRedArgb
    }
    val priceNumber = PortfolioCalculator.formatMoney(
        amountInToman = item.latestPrice,
        unit = currencyUnit,
        privacyMode = false,
        isUsdQuoted = item.isUsdQuoted,
        usdQuoteLabel = "",
        tomanLabel = "",
        rialLabel = "",
    ).trim()
    val unitLabel = if (item.isUsdQuoted) {
        item.quoteLabel ?: "USDT"
    } else {
        unitShort
    }
    val formattedPercent = PortfolioCalculator.formatPercent(item.changePercent)
    val cachedBitmap = WidgetIconCache.getCachedBitmap(context, item.id, item.symbol)
    val fallbackRes = AssetIconResolver.resolveDrawableRes(
        symbol = item.symbol,
        name = item.name,
        id = item.id,
    )
    val showSymbol = item.symbol.isNotBlank() && !item.symbol.equals(item.name, ignoreCase = true)

    val rowRv = RemoteViews(context.packageName, R.layout.widget_row_asset).apply {
        if (cachedBitmap != null) {
            setImageViewBitmap(R.id.row_asset_icon, cachedBitmap)
        } else {
            setImageViewResource(R.id.row_asset_icon, fallbackRes)
        }
        setTextViewText(R.id.row_asset_name, item.name)
        setTextColor(R.id.row_asset_name, palette.textPrimaryArgb)

        if (showSymbol) {
            setViewVisibility(R.id.row_asset_symbol, View.VISIBLE)
            setTextViewText(R.id.row_asset_symbol, item.symbol)
            setTextColor(R.id.row_asset_symbol, palette.textSecondaryArgb)
        } else {
            setViewVisibility(R.id.row_asset_symbol, View.GONE)
        }

        setTextViewText(R.id.row_asset_price, priceNumber)
        setTextColor(R.id.row_asset_price, palette.textPrimaryArgb)

        setTextViewText(R.id.row_asset_unit, unitLabel)
        setTextColor(R.id.row_asset_unit, palette.textSecondaryArgb)

        setTextViewText(R.id.row_asset_change, formattedPercent)
        setTextColor(R.id.row_asset_change, changeColorArgb)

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
