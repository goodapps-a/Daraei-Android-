package com.example.widget.config

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioHoldingComputed
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WidgetThemeStyle
import com.example.widget.ui.WidgetBitmapRenderer
import com.example.widget.ui.WidgetPalette
import com.example.widget.ui.WidgetThemePalettes

/**
 * Wallpaper-like preview stage that lets users see Light, Dark, and frosted Liquid Glass widgets
 * accurately in real time before placing them on their home screen.
 */
@Composable
internal fun WidgetPreviewStage(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isDark = isSystemInDarkTheme()
    val shape = RoundedCornerShape(24.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                shape = shape,
            ),
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            drawRect(
                brush = Brush.linearGradient(
                    colors = if (isDark) {
                        listOf(Color(0xFF0B1120), Color(0xFF162033), Color(0xFF0F1B24))
                    } else {
                        listOf(Color(0xFFDCEEFB), Color(0xFFE9E4FA), Color(0xFFD8F3EC))
                    },
                ),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (isDark) Color(0x5510B981) else Color(0x6610B981),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.18f, size.height * 0.25f),
                    radius = size.minDimension * 0.85f,
                ),
                radius = size.minDimension * 0.85f,
                center = Offset(size.width * 0.18f, size.height * 0.25f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        if (isDark) Color(0x506366F1) else Color(0x5538BDF8),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.85f, size.height * 0.78f),
                    radius = size.minDimension * 0.9f,
                ),
                radius = size.minDimension * 0.9f,
                center = Offset(size.width * 0.85f, size.height * 0.78f),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (isDark) Color(0x66000000) else Color(0x99FFFFFF),
                border = BorderStroke(
                    0.75.dp,
                    if (isDark) Color(0x33FFFFFF) else Color(0x99FFFFFF),
                ),
            ) {
                Text(
                    text = stringResource(R.string.config_live_preview_badge),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
            content()
        }
    }
}

@Composable
internal fun PreviewWidgetCardSurface(
    palette: WidgetPalette,
    isSingleCard: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val bgBrush = when {
        palette.isGlass && palette.isDark -> Brush.linearGradient(
            colors = listOf(Color(0x94161D2A), Color(0x780F141F), Color(0x8C0C111B)),
        )
        palette.isGlass -> Brush.linearGradient(
            colors = listOf(Color(0x9EFFFFFF), Color(0x78F1F6FC), Color(0x8CF8FAFC)),
        )
        palette.isDark -> Brush.linearGradient(
            colors = listOf(Color(0xFF13161E), Color(0xFF13161E)),
        )
        else -> Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0xFFFFFFFF)))
    }
    val borderColor = when {
        palette.isGlass && palette.isDark -> Color(0x45FFFFFF)
        palette.isGlass -> Color(0xD9FFFFFF)
        palette.isDark -> Color(0xFF252A36)
        else -> Color(0xFFE2E8F0)
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(bgBrush)
            .border(1.1.dp, borderColor, shape),
    ) {
        if (palette.isGlass) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = if (palette.isDark) {
                                listOf(Color(0x26FFFFFF), Color(0x06FFFFFF), Color.Transparent)
                            } else {
                                listOf(Color(0x66FFFFFF), Color(0x14FFFFFF), Color.Transparent)
                            },
                        ),
                    ),
            )
        }
        content()
    }
}

@Composable
private fun PreviewRefreshPill(palette: WidgetPalette) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(
                when {
                    palette.isGlass && palette.isDark -> Color(0x26FFFFFF)
                    palette.isGlass -> Color(0x66FFFFFF)
                    palette.isDark -> Color(0xFF1C212C)
                    else -> Color(0xFFF1F5F9)
                },
            )
            .border(
                1.dp,
                when {
                    palette.isGlass && palette.isDark -> Color(0x45FFFFFF)
                    palette.isGlass -> Color(0xB8FFFFFF)
                    palette.isDark -> Color(0xFF2E3545)
                    else -> Color(0xFFE2E8F0)
                },
                CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(palette.refreshIconDrawable),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * Live interactive preview for Featured Assets / Custom Watchlist widgets.
 */
@Composable
internal fun LiveListWidgetPreview(
    title: String,
    items: List<WatchlistItem>,
    currencyUnit: CurrencyUnit,
    themeStyle: WidgetThemeStyle,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isDarkSystem = isSystemInDarkTheme()
    val palette = remember(themeStyle, isDarkSystem) {
        WidgetThemePalettes.forStyle(context, themeStyle)
    }
    val unitShort = if (currencyUnit == CurrencyUnit.RIAL) {
        stringResource(R.string.unit_rial_short)
    } else {
        stringResource(R.string.unit_toman_short)
    }
    val previewItems = remember(items) {
        items.take(3).ifEmpty {
            listOf(
                WatchlistItem("usd", "دلار آمریکا", "USD", 82_450.0, 0.45, category = "currency"),
                WatchlistItem("gold18", "طلای ۱۸ عیار", "Gold18", 6_820_000.0, 1.20, category = "gold"),
                WatchlistItem("usdt", "تتر", "USDT", 82_900.0, -0.15, category = "crypto"),
            )
        }
    }

    val headerBmp = remember(title, palette) {
        WidgetBitmapRenderer.renderListHeader(
            context = context,
            title = title,
            subtitle = "${context.getString(R.string.widget_last_update_prefix)} 14:30",
            offlineLabel = null,
            palette = palette,
        )
    }
    val rowBitmaps = remember(previewItems, currencyUnit, palette) {
        previewItems.mapIndexed { idx, item ->
            WidgetBitmapRenderer.renderAssetListRow(
                context = context,
                item = item,
                currencyUnit = currencyUnit,
                unitShort = unitShort,
                palette = palette,
                drawBottomDivider = idx < previewItems.lastIndex,
            )
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        PreviewWidgetCardSurface(
            palette = palette,
            modifier = modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewRefreshPill(palette)
                    Spacer(modifier = Modifier.width(6.dp))
                    Image(
                        bitmap = headerBmp.asImageBitmap(),
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Image(
                        painter = painterResource(palette.appLogoDrawable),
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color(palette.dividerArgb)),
                )
                Spacer(modifier = Modifier.height(2.dp))

                rowBitmaps.forEach { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    )
                }
            }
        }
    }
}

/**
 * Live interactive preview for the 4x2 Portfolio widget matching the exact home-screen
 * [PortfolioLayoutMetrics] proportions (dynamic 2-row spacious scaling and 3-row balanced scaling).
 */
@Composable
internal fun LivePortfolioWidgetPreview(
    totalValue: Double,
    totalPnlPercent: Double,
    totalPnlAmount: Double,
    holdings: List<PortfolioHoldingComputed>,
    currencyUnit: CurrencyUnit,
    privacyMode: Boolean,
    themeStyle: WidgetThemeStyle,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isDarkSystem = isSystemInDarkTheme()
    val palette = remember(themeStyle, isDarkSystem) {
        WidgetThemePalettes.forStyle(context, themeStyle)
    }
    val unitShort = if (currencyUnit == CurrencyUnit.RIAL) {
        stringResource(R.string.unit_rial_short)
    } else {
        stringResource(R.string.unit_toman_short)
    }
    val effectiveHoldings = remember(holdings) {
        holdings
            .sortedByDescending { it.currentValue }
            .take(3)
            .ifEmpty {
                listOf(
                    PortfolioHoldingComputed("gold18", "طلای ۱۸ عیار", "18", 1.0, 21_847_000.0, 24_623_900.0, 2_776_900.0, 12.71),
                    PortfolioHoldingComputed("sol", "سولانا", "SOL", 2.0, 21_990_000.0, 18_421_785.0, -3_568_215.0, -16.23),
                    PortfolioHoldingComputed("usd", "دلار آمریکا", "USD", 20.0, 1_711_500.0, 1_711_500.0, 0.0, 0.0),
                )
            }
    }
    val effectiveTotal = if (holdings.isNotEmpty()) totalValue else 44_757_185.0
    val effectivePnlPct = if (holdings.isNotEmpty()) totalPnlPercent else -1.74
    val effectivePnlAmt = if (holdings.isNotEmpty()) totalPnlAmount else -792_755.0

    val previewW = 328f
    val previewH = 192f
    val metrics = remember(effectiveHoldings.size) {
        com.example.widget.ui.PortfolioLayoutMetrics.compute(
            widgetWidthDp = previewW,
            widgetHeightDp = previewH,
            holdingCount = effectiveHoldings.size,
        )
    }

    val heroResult = remember(effectiveTotal, effectivePnlPct, effectivePnlAmt, currencyUnit, privacyMode, palette, metrics) {
        WidgetBitmapRenderer.renderPortfolioHeroHeaderWithMetrics(
            context = context,
            totalValueNumber = PortfolioCalculator.formatMoney(
                amountInToman = effectiveTotal,
                unit = currencyUnit,
                privacyMode = privacyMode,
                tomanLabel = "",
                rialLabel = "",
            ).trim(),
            unitShort = unitShort,
            pnlPercentText = PortfolioCalculator.formatPercent(effectivePnlPct, privacyMode = privacyMode),
            pnlAmountText = PortfolioCalculator.formatMoney(
                amountInToman = effectivePnlAmt,
                unit = currencyUnit,
                privacyMode = privacyMode,
                showSign = true,
                tomanLabel = "",
                rialLabel = "",
            ).trim(),
            updatedTime = "14:30",
            isProfit = effectivePnlAmt >= 0.0,
            privacyMode = privacyMode,
            offlineLabel = null,
            palette = palette,
            targetWidthDp = metrics.innerWidthDp,
            targetHeightDp = metrics.headerHeightDp,
        )
    }
    val rowBitmaps = remember(effectiveHoldings, currencyUnit, privacyMode, palette, metrics) {
        effectiveHoldings.mapIndexed { idx, holding ->
            WidgetBitmapRenderer.renderPortfolioHoldingRow(
                context = context,
                holding = holding,
                currencyUnit = currencyUnit,
                unitShort = unitShort,
                privacyMode = privacyMode,
                palette = palette,
                drawBottomDivider = idx < effectiveHoldings.lastIndex,
                targetWidthDp = metrics.innerWidthDp,
                targetHeightDp = metrics.rowHeightDp,
            )
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        PreviewWidgetCardSurface(
            palette = palette,
            modifier = modifier
                .widthIn(max = previewW.dp)
                .fillMaxWidth()
                .height(metrics.cardHeightDp.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = metrics.padHDp.dp,
                        end = metrics.padHDp.dp,
                        top = metrics.padTopDp.dp,
                        bottom = metrics.padBottomDp.dp,
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(metrics.headerHeightDp.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Image(
                        bitmap = heroResult.bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .padding(start = heroResult.refreshLeftDp.dp)
                            .size(heroResult.refreshSizeDp.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    palette.isGlass && palette.isDark -> Color(0x26FFFFFF)
                                    palette.isGlass -> Color(0x66FFFFFF)
                                    palette.isDark -> Color(0xFF1C212C)
                                    else -> Color(0xFFF1F5F9)
                                },
                            )
                            .border(
                                0.8.dp,
                                when {
                                    palette.isGlass && palette.isDark -> Color(0x45FFFFFF)
                                    palette.isGlass -> Color(0xB8FFFFFF)
                                    palette.isDark -> Color(0xFF2E3545)
                                    else -> Color(0xFFE2E8F0)
                                },
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(palette.refreshIconDrawable),
                            contentDescription = null,
                            modifier = Modifier.size((heroResult.refreshSizeDp * 0.54f).dp),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color(palette.dividerArgb)),
                )

                rowBitmaps.forEach { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(metrics.rowHeightDp.dp),
                    )
                }
            }
        }
    }
}

/**
 * Live interactive square preview for the Single Asset widget ("تک ارز").
 */
@Composable
internal fun LiveSingleAssetWidgetPreview(
    asset: WatchlistItem?,
    currencyUnit: CurrencyUnit,
    themeStyle: WidgetThemeStyle,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isDarkSystem = isSystemInDarkTheme()
    val palette = remember(themeStyle, isDarkSystem) {
        WidgetThemePalettes.forStyle(context, themeStyle, isSingleCard = true)
    }
    val previewAsset = remember(asset) {
        val base = asset ?: WatchlistItem(
            id = "usdt",
            name = "تتر",
            symbol = "USDT",
            latestPrice = 82_900.0,
            changePercent = 0.97,
            category = "crypto",
        )
        if (base.sparkline.size >= 2) {
            base
        } else {
            val trend = if (base.changePercent >= 0) {
                listOf(1.00, 1.004, 0.999, 1.008, 1.005, 1.012, 1.010, 1.016)
            } else {
                listOf(1.016, 1.012, 1.015, 1.006, 1.009, 1.002, 1.004, 0.998)
            }
            base.copy(sparkline = trend.map { it * base.latestPrice.coerceAtLeast(1.0) })
        }
    }

    val cardBmp = remember(previewAsset, currencyUnit, palette) {
        WidgetBitmapRenderer.renderSingleAssetCard(
            context = context,
            asset = previewAsset,
            currencyUnit = currencyUnit,
            palette = palette,
            lastUpdatedEpochMillis = System.currentTimeMillis(),
        )
    }

    PreviewWidgetCardSurface(
        palette = palette,
        isSingleCard = true,
        modifier = modifier
            .size(164.dp)
            .aspectRatio(1f),
    ) {
        Image(
            bitmap = cardBmp.asImageBitmap(),
            contentDescription = previewAsset.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
