package com.example.widget.ui

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.example.R
import com.example.config.DaraeiConfig
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository

/**
 * Widget 4: Custom Multi-Asset Watchlist ("ارزهای دلخواه").
 * Uses the exact same unified layout, icons, and Vazirmatn weight hierarchy as WatchlistWidget.
 */
class CustomWatchlistWidget : GlanceAppWidget() {

    override val stateDefinition = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val repository = DaraeiWidgetRepository(context)
        repository.ensurePricesHydrated()
        val initialState = repository.readCustomWatchlistUiState(appWidgetId)
        repository.prefetchIconsForItems(initialState.selectedItems)

        provideContent {
            val prefs = currentState<Preferences>()
            val themeStyle = prefs[WidgetStateKeys.THEME_STYLE]
                ?.let { runCatching { WidgetThemeStyle.valueOf(it) }.getOrNull() }
                ?: initialState.themeStyle

            val prefIds = prefs[WidgetStateKeys.CUSTOM_ASSET_IDS]
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.takeIf { it.isNotEmpty() }

            val uiState = if (prefIds != null) {
                repository.readCustomWatchlistUiState(appWidgetId, overrideAssetIds = prefIds)
            } else {
                repository.readCustomWatchlistUiState(appWidgetId)
            }

            val emptyMessage = if (uiState.hasConfiguredSelection) {
                context.getString(R.string.widget_open_to_sync)
            } else {
                context.getString(R.string.widget_select_custom_prompt)
            }

            AssetListWidgetCard(
                context = context,
                title = context.getString(R.string.widget_custom_watchlist_label),
                items = uiState.selectedItems,
                currencyUnit = uiState.currencyUnit,
                themeStyle = themeStyle,
                lastUpdatedEpochMillis = uiState.lastUpdatedEpochMillis,
                isOffline = uiState.isOffline,
                emptyMessage = emptyMessage,
                openAction = actionStartActivity(
                    createOpenAppIntent(context, DaraeiConfig.WATCHLIST_PAGE_PATH),
                ),
            )
        }
    }
}
