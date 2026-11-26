package com.example.widget.config

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.ui.theme.DaraeiTheme
import com.example.widget.cache.WidgetIconCache
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.ui.AssetIconResolver
import com.example.widget.ui.SingleAssetWidget
import com.example.widget.ui.WidgetStateKeys
import com.example.widget.ui.WidgetUpdateDispatcher
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Configuration screen shown automatically when adding or reconfiguring the Single Asset widget
 * ("تک ارز"): lets users pick widget theme (Light / Dark / Liquid Glass / System) and directly
 * choose any of the 370+ live market assets from `/api/prices`, then populates the widget
 * immediately with its real crypto icon and 1D sparkline.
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

@Composable
internal fun AssetPickerIcon(
    item: WatchlistItem,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val fallbackRes = remember(item.id, item.symbol, item.name) {
        AssetIconResolver.resolveDrawableRes(
            symbol = item.symbol,
            name = item.name,
            id = item.id,
        )
    }
    val bitmap by produceState<Bitmap?>(
        initialValue = WidgetIconCache.getCachedBitmap(context, item.id, item.symbol),
        key1 = item.id,
    ) {
        if (value == null) {
            value = WidgetIconCache.loadOrFetchBitmap(context, item.id, item.symbol)
        }
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = item.name,
            modifier = modifier.clip(CircleShape),
        )
    } else {
        Image(
            painter = painterResource(fallbackRes),
            contentDescription = item.name,
            modifier = modifier,
        )
    }
}

@Composable
private fun SingleAssetPickerScreen(
    assets: List<WatchlistItem>,
    isLoading: Boolean,
    isSaving: Boolean,
    initialSelectedId: String?,
    initialTheme: WidgetThemeStyle,
    onConfirm: (String?, WidgetThemeStyle) -> Unit,
    onCancel: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedTheme by remember { mutableStateOf(initialTheme) }
    var selectedId by remember(assets) {
        mutableStateOf(initialSelectedId ?: assets.firstOrNull()?.id)
    }

    val filtered = remember(assets, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            assets
        } else {
            assets.filter {
                it.name.contains(q, ignoreCase = true) ||
                    it.symbol.contains(q, ignoreCase = true) ||
                    it.id.contains(q, ignoreCase = true)
            }
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
        ) {
            Text(
                text = stringResource(R.string.config_single_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )

            Spacer(modifier = Modifier.height(12.dp))

            WidgetThemeSelector(
                selectedStyle = selectedTheme,
                onSelectStyle = { selectedTheme = it },
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (isLoading && assets.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            } else if (assets.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.config_no_assets_title),
                            style = MaterialTheme.typography.titleMedium,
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
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("single_config_search"),
                    placeholder = { Text(stringResource(R.string.config_search_hint)) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )

                Spacer(modifier = Modifier.height(10.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    items(filtered, key = { it.id }) { item ->
                        val isSelected = selectedId == item.id
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedId = item.id },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedId = item.id },
                                )
                                AssetPickerIcon(
                                    item = item,
                                    modifier = Modifier.size(30.dp),
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    if (item.symbol.isNotBlank()) {
                                        Text(
                                            text = item.symbol,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = !isSaving,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("single_config_cancel"),
                ) {
                    Text(text = stringResource(R.string.config_cancel_button))
                }
                Button(
                    onClick = { onConfirm(selectedId, selectedTheme) },
                    enabled = !isSaving && (assets.isEmpty() || selectedId != null),
                    modifier = Modifier
                        .weight(1.5f)
                        .height(50.dp)
                        .testTag("single_config_confirm"),
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(text = stringResource(R.string.config_confirm_button))
                    }
                }
            }
        }
    }
}
