package com.example.widget.config

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.bridge.SecureTokenStore
import com.example.ui.theme.DaraeiTheme
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.ui.CustomWatchlistWidget
import com.example.widget.ui.WidgetStateKeys
import com.example.widget.ui.WidgetUpdateDispatcher
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Configuration screen for the Custom Multi-Asset widget ("ارزهای دلخواه"): displays a live
 * interactive list preview reacting to theme and selection changes, category filters, and live prices.
 */
class CustomWatchlistWidgetConfigActivity : ComponentActivity() {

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
        val currencyUnit = SecureTokenStore(this).getCurrencyUnit()
        val previouslySelected = selectionStore.getCustomAssetIds(appWidgetId)
        val initialTheme = selectionStore.getWidgetTheme(appWidgetId)

        setContent {
            DaraeiTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    var assets by remember { mutableStateOf(repository.readAllCachedAssets()) }
                    var isLoading by remember { mutableStateOf(true) }
                    var isSaving by remember { mutableStateOf(false) }

                    LaunchedEffect(Unit) {
                        val loaded = withContext(Dispatchers.IO) {
                            repository.loadAssetsForPicker()
                        }
                        assets = loaded
                        isLoading = false
                    }

                    CustomWatchlistPickerScreen(
                        assets = assets,
                        currencyUnit = currencyUnit,
                        isLoading = isLoading,
                        isSaving = isSaving,
                        initialSelectedIds = previouslySelected,
                        initialTheme = initialTheme,
                        onConfirm = { chosenIds, chosenTheme ->
                            if (isSaving) return@CustomWatchlistPickerScreen
                            isSaving = true
                            selectionStore.saveWidgetTheme(appWidgetId, chosenTheme)
                            selectionStore.saveCustomAssetIds(appWidgetId, chosenIds)
                            finishWithSuccess(repository, chosenIds, chosenTheme)
                        },
                        onCancel = { finish() },
                    )
                }
            }
        }
    }

    private fun finishWithSuccess(
        repository: DaraeiWidgetRepository,
        chosenIds: List<String>,
        chosenTheme: WidgetThemeStyle,
    ) {
        val appContext = applicationContext
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                runCatching { repository.prefetchIconsForIds(chosenIds) }
            }
            val widget = CustomWatchlistWidget()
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
                        this[WidgetStateKeys.CUSTOM_ASSET_IDS] = chosenIds.joinToString(",")
                        this[WidgetStateKeys.UPDATED_NONCE] = System.currentTimeMillis()
                    }
                }
                widget.update(appContext, glanceId)
            }
            DaraeiWidgetSyncWorker.schedulePeriodicSync(appContext)
            WidgetUpdateDispatcher.schedulePostConfigRefresh(appContext, widget)
            val resultIntent = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            setResult(RESULT_OK, resultIntent)
            finish()
        }
    }
}

@Composable
private fun CustomWatchlistPickerScreen(
    assets: List<WatchlistItem>,
    currencyUnit: CurrencyUnit,
    isLoading: Boolean,
    isSaving: Boolean,
    initialSelectedIds: List<String>,
    initialTheme: WidgetThemeStyle,
    onConfirm: (List<String>, WidgetThemeStyle) -> Unit,
    onCancel: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(AssetCategoryFilter.ALL) }
    var selectedTheme by remember { mutableStateOf(initialTheme) }
    var selectedIds by remember { mutableStateOf(initialSelectedIds.toSet()) }

    val selectedPreviewItems = remember(assets, selectedIds) {
        assets.filter { it.id in selectedIds }
    }

    val filtered = remember(assets, searchQuery, selectedFilter) {
        val q = searchQuery.trim()
        assets.filter { item ->
            item.matchesCategory(selectedFilter) && (
                q.isEmpty() ||
                    item.name.contains(q, ignoreCase = true) ||
                    item.symbol.contains(q, ignoreCase = true) ||
                    item.id.contains(q, ignoreCase = true)
                )
        }
    }

    WidgetConfigScaffold(
        title = stringResource(R.string.config_custom_title),
        subtitle = stringResource(R.string.widget_custom_watchlist_desc),
        trailingBadge = if (selectedIds.isNotEmpty()) {
            stringResource(R.string.config_selected_count, selectedIds.size)
        } else {
            null
        },
        isSaving = isSaving,
        confirmEnabled = assets.isEmpty() || selectedIds.isNotEmpty(),
        confirmTag = "custom_config_confirm",
        cancelTag = "custom_config_cancel",
        onConfirm = {
            val ordered = assets.map { it.id }.filter { it in selectedIds }
            onConfirm(ordered, selectedTheme)
        },
        onCancel = onCancel,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "preview_stage") {
                WidgetPreviewStage {
                    LiveListWidgetPreview(
                        title = stringResource(R.string.widget_custom_watchlist_label),
                        items = selectedPreviewItems,
                        currencyUnit = currencyUnit,
                        themeStyle = selectedTheme,
                    )
                }
            }

            item(key = "theme_selector") {
                Spacer(modifier = Modifier.height(2.dp))
                WidgetThemeSelector(
                    selectedStyle = selectedTheme,
                    onSelectStyle = { selectedTheme = it },
                )
            }

            if (isLoading && assets.isEmpty()) {
                item(key = "loading_state") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (assets.isEmpty()) {
                item(key = "empty_state") {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp, horizontal = 12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.config_no_assets_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource(R.string.config_no_assets_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                item(key = "search_and_filters") {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.config_select_assets_section),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (selectedIds.isNotEmpty()) {
                            TextButton(onClick = { selectedIds = emptySet() }) {
                                Text(
                                    text = stringResource(R.string.config_clear_selection),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    WidgetAssetSearchAndFilters(
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        selectedFilter = selectedFilter,
                        onSelectFilter = { selectedFilter = it },
                        searchTag = "custom_config_search",
                    )
                }

                items(filtered, key = { it.id }) { item ->
                    val isSelected = item.id in selectedIds
                    WidgetAssetRowCard(
                        item = item,
                        currencyUnit = currencyUnit,
                        selected = isSelected,
                        onClick = {
                            selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
                        },
                    )
                }
            }
        }
    }
}
