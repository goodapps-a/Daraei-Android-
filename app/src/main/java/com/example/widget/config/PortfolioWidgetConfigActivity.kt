package com.example.widget.config

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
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
import com.example.widget.ui.PortfolioWidget
import com.example.widget.ui.WidgetStateKeys
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.launch

/**
 * Configuration window shown when adding or reconfiguring the Portfolio widget ("سبد دارایی من")
 * so the user can choose Light, Dark, Liquid Glass, or System theme style.
 */
class PortfolioWidgetConfigActivity : ComponentActivity() {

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

        val selectionStore = WidgetSelectionStore(this)
        val initialTheme = selectionStore.getWidgetTheme(appWidgetId)

        setContent {
            DaraeiTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    var selectedTheme by remember { mutableStateOf(initialTheme) }
                    WidgetThemeOnlyConfigScreen(
                        title = stringResource(R.string.config_portfolio_title),
                        subtitle = stringResource(R.string.widget_portfolio_desc),
                        selectedStyle = selectedTheme,
                        onSelectStyle = { selectedTheme = it },
                        onConfirm = {
                            selectionStore.saveWidgetTheme(appWidgetId, selectedTheme)
                            finishWithSuccess(selectedTheme)
                        },
                        onCancel = { finish() },
                    )
                }
            }
        }
    }

    private fun finishWithSuccess(chosenTheme: WidgetThemeStyle) {
        val appContext = applicationContext
        lifecycleScope.launch {
            val widget = PortfolioWidget()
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
