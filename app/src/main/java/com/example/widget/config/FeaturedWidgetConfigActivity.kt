package com.example.widget.config

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.ui.theme.DaraeiTheme
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.ui.WatchlistWidget
import com.example.widget.ui.WidgetStateKeys
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Configuration window shown when adding or reconfiguring the Featured Assets widget ("ارزهای منتخب")
 * featuring a live interactive preview and Light, Dark, Liquid Glass, or System theme picker.
 */
class FeaturedWidgetConfigActivity : ComponentActivity() {

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val repository = DaraeiWidgetRepository(this)
        val selectionStore = WidgetSelectionStore(this)
        val initialState = repository.readWatchlistUiState(appWidgetId)
        val initialTheme = selectionStore.getWidgetTheme(appWidgetId)

        setContent {
            DaraeiTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    var selectedTheme by remember { mutableStateOf(initialTheme) }
                    var previewItems by remember { mutableStateOf(initialState.snapshot.items) }
                    var isSaving by remember { mutableStateOf(false) }

                    LaunchedEffect(Unit) {
                        if (previewItems.isEmpty()) {
                            val loaded = withContext(Dispatchers.IO) {
                                runCatching { repository.loadAssetsForPicker() }.getOrDefault(emptyList())
                            }
                            if (loaded.isNotEmpty()) {
                                previewItems = repository.readWatchlistUiState(appWidgetId).snapshot.items
                            }
                        }
                    }

                    WidgetThemeOnlyConfigScreen(
                        title = stringResource(R.string.config_featured_title),
                        subtitle = stringResource(R.string.widget_featured_desc),
                        selectedStyle = selectedTheme,
                        onSelectStyle = { selectedTheme = it },
                        isSaving = isSaving,
                        onConfirm = {
                            if (isSaving) return@WidgetThemeOnlyConfigScreen
                            isSaving = true
                            selectionStore.saveWidgetTheme(appWidgetId, selectedTheme)
                            finishWithSuccess(selectedTheme)
                        },
                        onCancel = { finish() },
                        previewContent = {
                            LiveListWidgetPreview(
                                title = stringResource(R.string.widget_featured_label),
                                items = previewItems,
                                currencyUnit = initialState.currencyUnit,
                                themeStyle = selectedTheme,
                            )
                        },
                    )
                }
            }
        }
    }

    private fun finishWithSuccess(chosenTheme: WidgetThemeStyle) {
        val appContext = applicationContext
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                val repo = DaraeiWidgetRepository(appContext)
                if (repo.readAllCachedAssets().isEmpty()) {
                    runCatching { repo.loadAssetsForPicker() }
                }
                val featured = repo.readWatchlistUiState(appWidgetId).snapshot.items
                runCatching { repo.prefetchIconsForItems(featured) }
            }
            val widget = WatchlistWidget()
            val manager = GlanceAppWidgetManager(appContext)
            runCatching {
                val glanceId = manager.getGlanceIdBy(appWidgetId)
                updateAppWidgetState(
                    context = appContext,
                    definition = PreferencesGlanceStateDefinition,
                    glanceId = glanceId,
                ) { prefs ->
                    prefs.toMutablePreferences().apply {
                        this[WidgetStateKeys.THEME_STYLE] = chosenTheme.name
                        this[WidgetStateKeys.UPDATED_NONCE] = System.currentTimeMillis()
                    }
                }
                widget.update(appContext, glanceId)
            }
            DaraeiWidgetSyncWorker.schedulePeriodicSync(appContext)
            DaraeiWidgetSyncWorker.enqueueImmediateSync(appContext)
            com.example.widget.ui.WidgetUpdateDispatcher.schedulePostConfigRefresh(appContext, widget)
            val resultIntent = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            setResult(RESULT_OK, resultIntent)
            finish()
        }
    }
}
