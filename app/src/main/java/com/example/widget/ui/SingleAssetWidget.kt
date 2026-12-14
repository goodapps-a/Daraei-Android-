package com.example.widget.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.example.R
import com.example.config.DaraeiConfig
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.repository.SingleAssetWidgetUiState

/**
 * Widget 3: True 1:1 Square Single Asset Widget ("تک ارز") rendered via high-DPI Canvas with
 * authentic Vazirmatn 400–900 font weights and exact Daraei site icons, matching the live
 * website's `#featuredGrid .market-card` 1:1 even on tall MIUI/HyperOS home-screen cells.
 */
class SingleAssetWidget : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Exact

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
        val widgetSize = LocalSize.current
        val squareSide = minOf(widgetSize.width, widgetSize.height).coerceAtLeast(110.dp)
        val asset = state.selectedAsset

        if (asset == null) {
            val emptyBmp = WidgetBitmapRenderer.renderCenteredMessage(
                context = context,
                message = context.getString(
                    if (state.hasConfiguredSelection) {
                        R.string.widget_open_to_sync
                    } else {
                        R.string.widget_select_asset_prompt
                    },
                ),
                palette = palette,
            )
            Box(
                modifier = GlanceModifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(squareSide)
                        .applyCardBackground(palette)
                        .clickable(openAction)
                        .padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(emptyBmp),
                        contentDescription = context.getString(R.string.widget_single_asset_label),
                        contentScale = ContentScale.Fit,
                        modifier = GlanceModifier.fillMaxSize(),
                    )
                }
            }
            return
        }

        val cardBmp = WidgetBitmapRenderer.renderSingleAssetCard(
            context = context,
            asset = asset,
            currencyUnit = state.currencyUnit,
            palette = palette,
            lastUpdatedEpochMillis = state.lastUpdatedEpochMillis,
        )

        Box(
            modifier = GlanceModifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = GlanceModifier
                    .size(squareSide)
                    .applyCardBackground(palette)
                    .clickable(openAction),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(cardBmp),
                    contentDescription = asset.name,
                    contentScale = ContentScale.FillBounds,
                    modifier = GlanceModifier.fillMaxSize(),
                )
            }
        }
    }
}
