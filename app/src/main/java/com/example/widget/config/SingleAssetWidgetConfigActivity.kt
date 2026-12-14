package com.example.widget.config

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.example.widget.cache.WidgetIconCache
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.ui.SingleAssetWidget
import com.example.widget.ui.WidgetStateKeys
import com.example.widget.ui.WidgetUpdateDispatcher
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Configuration screen for the Single Asset widget ("تک ارز"): displays a live 2x2 widget preview
 * that reacts instantaneously to theme and asset changes, plus category filters and live prices.
 */
class SingleAssetWidgetConfigActivity : ComponentActivity() {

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
        val previouslySelected = selectionStore.getSingleAssetId(appWidgetId)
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

                    SingleAssetPickerScreen(
                        assets = assets,
                        currencyUnit = currencyUnit,
                        isLoading = isLoading,
                        isSaving = isSaving,
                        initialSelectedId = previouslySelected,
                        initialTheme = initialTheme,
                        onConfirm = { chosenId, chosenTheme ->
                            if (isSaving) return@SingleAssetPickerScreen
                            isSaving = true
                            selectionStore.saveWidgetTheme(appWidgetId, chosenTheme)
                            if (chosenId != null) {
                                selectionStore.saveSingleAssetId(appWidgetId, chosenId)
                            }
                            finishWithSuccess(repository, chosenId, chosenTheme)
                        },
                        onCancel = { finish() },
                    )
                }
            }
        }
    }

    private fun finishWithSuccess(
        repository: DaraeiWidgetRepository,
        chosenId: String?,
        chosenTheme: WidgetThemeStyle,
    ) {
        val appContext = applicationContext
        lifecycleScope.launch {
            if (!chosenId.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    runCatching { repository.refreshSparklineForAsset(chosenId) }
                }
            }
            val widget = SingleAssetWidget()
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
                        if (!chosenId.isNullOrBlank()) {
                            this[WidgetStateKeys.SINGLE_ASSET_ID] = chosenId
                        }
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

/**
 * Renders the true site asset icon WITHOUT forced CircleShape clipping so non-circular assets
 * (Tether shield, Gold bars, Silver bars) keep their exact clean silhouette matching the site.
 */
@Composable
internal fun AssetPickerIcon(
    item: WatchlistItem,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val initialBitmap = remember(item.id, item.symbol, item.name, item.category) {
        WidgetIconCache.resolveSiteIconBitmap(
            context = context,
            id = item.id,
            symbol = item.symbol,
            name = item.name,
            category = item.category,
        )
    }
    val bitmap by produceState<Bitmap>(
        initialValue = initialBitmap,
        key1 = item.id,
        key2 = item.iconUrl,
    ) {
        value = WidgetIconCache.loadOrFetchBitmap(
            context = context,
            id = item.id,
            symbol = item.symbol,
            name = item.name,
            category = item.category,
            iconUrl = item.iconUrl,
        )
    }

    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = item.name,
        contentScale = ContentScale.Fit,
        modifier = modifier,
    )
}

@Composable
private fun SingleAssetPickerScreen(
    assets: List<WatchlistItem>,
    currencyUnit: CurrencyUnit,
    isLoading: Boolean,
    isSaving: Boolean,
    initialSelectedId: String?,
    initialTheme: WidgetThemeStyle,
    onConfirm: (String?, WidgetThemeStyle) -> Unit,
    onCancel: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(AssetCategoryFilter.ALL) }
    var selectedTheme by remember { mutableStateOf(initialTheme) }
    var selectedId by remember(assets) {
        mutableStateOf(initialSelectedId ?: assets.firstOrNull()?.id)
    }

    val selectedAsset = remember(assets, selectedId) {
        assets.firstOrNull { it.id == selectedId }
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
        title = stringResource(R.string.config_single_title),
        subtitle = selectedAsset?.name ?: stringResource(R.string.widget_single_asset_desc),
        isSaving = isSaving,
        confirmEnabled = assets.isEmpty() || selectedId != null,
        confirmTag = "single_config_confirm",
        cancelTag = "single_config_cancel",
        onConfirm = { onConfirm(selectedId, selectedTheme) },
        onCancel = onCancel,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "preview_stage") {
                WidgetPreviewStage {
                    LiveSingleAssetWidgetPreview(
                        asset = selectedAsset,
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
                    Text(
                        text = stringResource(R.string.config_select_asset_section),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    WidgetAssetSearchAndFilters(
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        selectedFilter = selectedFilter,
                        onSelectFilter = { selectedFilter = it },
                        searchTag = "single_config_search",
                    )
                }

                items(filtered, key = { it.id }) { item ->
                    WidgetAssetRowCard(
                        item = item,
                        currencyUnit = currencyUnit,
                        selected = selectedId == item.id,
                        onClick = { selectedId = item.id },
                    )
                }
            }
        }
    }
}
