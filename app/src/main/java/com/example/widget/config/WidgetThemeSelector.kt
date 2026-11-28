package com.example.widget.config

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WidgetThemeStyle

internal enum class AssetCategoryFilter {
    ALL,
    CURRENCY,
    GOLD,
    CRYPTO,
}

internal fun WatchlistItem.matchesCategory(filter: AssetCategoryFilter): Boolean {
    if (filter == AssetCategoryFilter.ALL) return true
    val cat = category.trim().lowercase()
    val cleanId = id.trim().lowercase()
    val isGold = cat == "gold" || cleanId.contains("gold") || cleanId.contains("coin") ||
        cleanId == "gram" || cleanId == "bahar" || cleanId.contains("silver") || cleanId == "mesghal"
    val isCrypto = isUsdQuoted || cat == "crypto" || cleanId == "usdt"
    return when (filter) {
        AssetCategoryFilter.ALL -> true
        AssetCategoryFilter.GOLD -> isGold
        AssetCategoryFilter.CRYPTO -> isCrypto
        AssetCategoryFilter.CURRENCY -> !isGold && !isCrypto
    }
}

/**
 * Shared polished scaffold for all 4 widget configuration screens with proper edge-to-edge
 * status bar & navigation bar insets, sleek header, and sticky action footer.
 */
@Composable
internal fun WidgetConfigScaffold(
    title: String,
    subtitle: String? = null,
    trailingBadge: String? = null,
    isSaving: Boolean,
    confirmEnabled: Boolean,
    confirmTag: String,
    cancelTag: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.statusBars),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onCancel,
                        enabled = !isSaving,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag(cancelTag),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.config_cd_close),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (!trailingBadge.isNullOrBlank()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = trailingBadge,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                )
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                ) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Button(
                            onClick = onConfirm,
                            enabled = confirmEnabled && !isSaving,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 560.dp)
                                .height(52.dp)
                                .testTag(confirmTag),
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.5.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Text(
                                    text = stringResource(R.string.config_confirm_button),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            content = content,
        )
    }
}

/**
 * Compact, refined 4-option horizontal theme selector for Light / Dark / Liquid Glass / System.
 */
@Composable
fun WidgetThemeSelector(
    selectedStyle: WidgetThemeStyle,
    onSelectStyle: (WidgetThemeStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.widget_theme_section_title),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeStylePillCard(
                style = WidgetThemeStyle.SYSTEM,
                label = stringResource(R.string.widget_theme_system_short),
                selected = selectedStyle == WidgetThemeStyle.SYSTEM,
                onClick = { onSelectStyle(WidgetThemeStyle.SYSTEM) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("widget_theme_system"),
            )
            ThemeStylePillCard(
                style = WidgetThemeStyle.LIGHT,
                label = stringResource(R.string.widget_theme_light_short),
                selected = selectedStyle == WidgetThemeStyle.LIGHT,
                onClick = { onSelectStyle(WidgetThemeStyle.LIGHT) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("widget_theme_light"),
            )
            ThemeStylePillCard(
                style = WidgetThemeStyle.DARK,
                label = stringResource(R.string.widget_theme_dark_short),
                selected = selectedStyle == WidgetThemeStyle.DARK,
                onClick = { onSelectStyle(WidgetThemeStyle.DARK) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("widget_theme_dark"),
            )
            ThemeStylePillCard(
                style = WidgetThemeStyle.LIQUID_GLASS,
                label = stringResource(R.string.widget_theme_glass_short),
                selected = selectedStyle == WidgetThemeStyle.LIQUID_GLASS,
                onClick = { onSelectStyle(WidgetThemeStyle.LIQUID_GLASS) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("widget_theme_liquid_glass"),
            )
        }
    }
}

@Composable
private fun ThemeStylePillCard(
    style: WidgetThemeStyle,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        },
        label = "themeBorder",
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        },
        label = "themeBg",
    )

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                ThemeMiniSwatch(style = style)
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ThemeMiniSwatch(style: WidgetThemeStyle) {
    val swatchShape = RoundedCornerShape(10.dp)
    when (style) {
        WidgetThemeStyle.LIGHT -> {
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 30.dp)
                    .clip(swatchShape)
                    .background(Color(0xFFFFFFFF))
                    .border(1.dp, Color(0xFFCBD5E1), swatchShape)
                    .padding(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF0F172A)),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(0.55f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF10B981)),
                )
            }
        }

        WidgetThemeStyle.DARK -> {
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 30.dp)
                    .clip(swatchShape)
                    .background(Color(0xFF13161E))
                    .border(1.dp, Color(0xFF334155), swatchShape)
                    .padding(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFF8FAFC)),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(0.55f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF4ADE80)),
                )
            }
        }

        WidgetThemeStyle.LIQUID_GLASS -> {
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 30.dp)
                    .clip(swatchShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF0EA5E9),
                                Color(0xFF8B5CF6),
                                Color(0xFF10B981),
                            ),
                        ),
                    )
                    .padding(3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(7.dp))
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0x99FFFFFF), Color(0x4DFFFFFF)),
                            ),
                        )
                        .border(0.9.dp, Color(0xCCFFFFFF), RoundedCornerShape(7.dp)),
                )
            }
        }

        WidgetThemeStyle.SYSTEM -> {
            Row(
                modifier = Modifier
                    .size(width = 44.dp, height = 30.dp)
                    .clip(swatchShape)
                    .border(1.dp, Color(0xFF94A3B8), swatchShape),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color(0xFFFFFFFF)),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color(0xFF16181D)),
                )
            }
        }
    }
}

/**
 * Polished Search Field + Horizontal Category Filter Chips for asset picker config screens.
 */
@Composable
internal fun WidgetAssetSearchAndFilters(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    selectedFilter: AssetCategoryFilter,
    onSelectFilter: (AssetCategoryFilter) -> Unit,
    searchTag: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(searchTag),
            placeholder = {
                Text(
                    text = stringResource(R.string.config_search_hint),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.config_cd_clear_search),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                null
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            ),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val filters = listOf(
                AssetCategoryFilter.ALL to R.string.config_filter_all,
                AssetCategoryFilter.CURRENCY to R.string.config_filter_currency,
                AssetCategoryFilter.GOLD to R.string.config_filter_gold,
                AssetCategoryFilter.CRYPTO to R.string.config_filter_crypto,
            )
            filters.forEach { (filter, labelRes) ->
                val active = selectedFilter == filter
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (active) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    },
                    border = if (active) {
                        null
                    } else {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { onSelectFilter(filter) },
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/**
 * Refined asset selection row showing unclipped site icon, Persian name, symbol, live price,
 * % change pill, and animated check indicator.
 */
@Composable
internal fun WidgetAssetRowCard(
    item: WatchlistItem,
    currencyUnit: CurrencyUnit,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = isSystemInDarkTheme()
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        },
        label = "rowBorder",
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.42f else 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.38f else 0.45f)
        },
        label = "rowBg",
    )

    val priceText = remember(item.latestPrice, currencyUnit, item.isUsdQuoted) {
        PortfolioCalculator.formatMoney(
            amountInToman = item.latestPrice,
            unit = currencyUnit,
            privacyMode = false,
            isUsdQuoted = item.isUsdQuoted,
            usdQuoteLabel = "",
            tomanLabel = "",
            rialLabel = "",
        ).trim()
    }
    val pctText = remember(item.changePercent) {
        PortfolioCalculator.formatPercent(item.changePercent)
    }
    val isPositive = item.changePercent >= 0.0
    val pctColor = if (isPositive) {
        if (isDark) Color(0xFF4ADE80) else Color(0xFF059669)
    } else {
        if (isDark) Color(0xFFFB7185) else Color(0xFFDC2626)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(if (selected) 1.75.dp else 1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssetPickerIcon(
                item = item,
                modifier = Modifier.size(34.dp),
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.symbol.isNotBlank() && !item.symbol.equals(item.name, ignoreCase = true)) {
                    Text(
                        text = item.symbol,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = priceText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        text = pctText,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        fontWeight = FontWeight.Bold,
                        color = pctColor,
                        maxLines = 1,
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                    )
                    .border(
                        width = if (selected) 0.dp else 1.75.dp,
                        color = if (selected) Color.Transparent else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

/**
 * Shared theme-only configuration screen with live interactive widget preview, used by
 * Featured Assets ("ارزهای منتخب") and Portfolio ("سبد دارایی من").
 */
@Composable
fun WidgetThemeOnlyConfigScreen(
    title: String,
    subtitle: String,
    selectedStyle: WidgetThemeStyle,
    onSelectStyle: (WidgetThemeStyle) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    isSaving: Boolean = false,
    previewContent: @Composable () -> Unit = {},
) {
    WidgetConfigScaffold(
        title = title,
        subtitle = subtitle,
        isSaving = isSaving,
        confirmEnabled = true,
        confirmTag = "theme_config_confirm",
        cancelTag = "theme_config_cancel",
        onConfirm = onConfirm,
        onCancel = onCancel,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            WidgetPreviewStage {
                previewContent()
            }

            WidgetThemeSelector(
                selectedStyle = selectedStyle,
                onSelectStyle = onSelectStyle,
            )
        }
    }
}
