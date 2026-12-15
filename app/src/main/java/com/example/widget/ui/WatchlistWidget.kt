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
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository

/**
 * Widget 1: Featured Dashboard Assets ("ارزهای منتخب").
 * Uses the unified crash-free Canvas row renderer shared identically with CustomWatchlistWidget:
 * Left: real site icon -> Middle: Bold Persian name + Regular symbol -> Right: Black price +
 * SemiBold unit stacked cleanly over ExtraBold % change.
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
                emptyMessage = context.getString(
                    if (uiState.isExplicitlyEmpty) R.string.widget_featured_empty else R.string.widget_open_to_sync,
                ),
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

    val headerBmp = WidgetBitmapRenderer.renderListHeader(
        context = context,
        title = title,
        subtitle = "${context.getString(R.string.widget_last_update_prefix)} $updatedTime",
        offlineLabel = if (isOffline) context.getString(R.string.widget_offline_badge) else null,
        palette = palette,
    )

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .applyCardBackground(palette)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        val isRtlLocale = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        // Header row: interactive Refresh button (physical left) + Vazirmatn title/time + logo (physical right)
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(38.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isRtlLocale) {
                Image(
                    provider = ImageProvider(palette.appLogoDrawable),
                    contentDescription = context.getString(R.string.daraei_logo_desc),
                    modifier = GlanceModifier
                        .size(28.dp)
                        .clickable(openAction),
                )
                Spacer(modifier = GlanceModifier.width(6.dp))
            } else {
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
                contentDescription = title,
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
            } else {
                Spacer(modifier = GlanceModifier.width(6.dp))
                Image(
                    provider = ImageProvider(palette.appLogoDrawable),
                    contentDescription = context.getString(R.string.daraei_logo_desc),
                    modifier = GlanceModifier
                        .size(28.dp)
                        .clickable(openAction),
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

        if (items.isEmpty()) {
            val emptyBmp = WidgetBitmapRenderer.renderCenteredMessage(
                context = context,
                message = emptyMessage,
                palette = palette,
            )
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .clickable(openAction)
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(emptyBmp),
                    contentDescription = emptyMessage,
                    contentScale = ContentScale.Fit,
                    modifier = GlanceModifier.fillMaxWidth().height(64.dp),
                )
            }
        } else {
            val visibleItems = items.take(WidgetBitmapRenderer.maxVisibleRows())
            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                itemsIndexed(visibleItems, itemId = { _, item -> item.id.hashCode().toLong() }) { index, item ->
                    val rowBmp = WidgetBitmapRenderer.renderAssetListRow(
                        context = context,
                        item = item,
                        currencyUnit = currencyUnit,
                        unitShort = unitShort,
                        palette = palette,
                        drawBottomDivider = index < visibleItems.lastIndex,
                    )
                    Box(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clickable(openAction),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            provider = ImageProvider(rowBmp),
                            contentDescription = item.name,
                            contentScale = ContentScale.Fit,
                            modifier = GlanceModifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}
