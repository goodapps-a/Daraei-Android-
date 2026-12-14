package com.example.widget.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.text.BidiFormatter
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristic
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.ColorInt
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.widget.cache.WidgetIconCache
import com.example.widget.calc.PortfolioCalculator
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioHoldingComputed
import com.example.widget.model.WatchlistItem
import kotlin.math.roundToInt

/**
 * Binder-safe, BiDi/RTL-accurate Canvas/Bitmap widget renderer using authentic bundled Vazirmatn
 * TTF weights (Regular 400, Medium 500, SemiBold 600, Bold 700, ExtraBold 800, Black 900) and
 * exact GitHub repository icons (`WidgetIconCache.resolveSiteIconBitmap`).
 *
 * Key engineering guarantees:
 * 1) **Authentic Persian BiDi/RTL shaping**: uses `StaticLayout.Builder` with
 *    `TextDirectionHeuristics.RTL` + `BidiFormatter` for Persian/mixed text and explicit
 *    `TextDirectionHeuristics.LTR` for numeric/signed strings (`-0.10%`, `+13.00%`, `293,045`),
 *    so mixed Persian+digits never reorder and long Persian names truncate cleanly on the left.
 * 2) **Binder IPC safety (`TransactionTooLargeException` prevention)**:
 *    - On Android 12+ (API 31+), calls `Bitmap.asShared()` so bitmaps cross Binder via Ashmem FD
 *      (~200 bytes) instead of copying raw pixels.
 *    - On Android 7–11 (API 24–30), scales down dimensions cleanly and caps list rows to 5 so the
 *      entire RemoteViews transaction always stays well under Android's 1 MB Binder buffer.
 * 3) **Zero `RemoteViews` inflation crashes**: never inflates forbidden `<View>` tags and wraps
 *    every render call in `runCatching` with a tiny fallback bitmap.
 */
internal object WidgetBitmapRenderer {

    private val rtlBidiFormatter: BidiFormatter by lazy { BidiFormatter.getInstance(true) }

    private data class FontSet(
        val regular: Typeface,
        val medium: Typeface,
        val semibold: Typeface,
        val bold: Typeface,
        val extrabold: Typeface,
        val black: Typeface,
    )

    @Volatile
    private var cachedFonts: FontSet? = null

    /**
     * Maximum list rows rendered in a single RemoteViews transaction.
     * - API 31+ (`Bitmap.asShared()`): up to 10 rows safely via Ashmem FD.
     * - API 24–30 (inline Binder): up to 5 compact rows (~455 KB total), strictly below 1 MB.
     */
    fun maxVisibleRows(): Int = if (supportsSharedBitmaps()) 10 else 5

    private fun supportsSharedBitmaps(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private fun scaleForApi(logicalPx: Float, api31Ratio: Float, legacyRatio: Float): Float {
        return logicalPx * if (supportsSharedBitmaps()) api31Ratio else legacyRatio
    }

    private fun toBinderSafeBitmap(bitmap: Bitmap): Bitmap {
        return if (supportsSharedBitmaps()) {
            runCatching { bitmap.asShared() }.getOrDefault(bitmap)
        } else {
            bitmap
        }
    }

    private fun safeFallbackBitmap(): Bitmap {
        return toBinderSafeBitmap(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888))
    }

    private fun fonts(context: Context): FontSet {
        cachedFonts?.let { return it }
        val app = context.applicationContext
        val reg = runCatching { ResourcesCompat.getFont(app, R.font.vazirmatn_regular) }.getOrNull() ?: Typeface.DEFAULT
        val med = runCatching { ResourcesCompat.getFont(app, R.font.vazirmatn_medium) }.getOrNull() ?: reg
        val semi = runCatching { ResourcesCompat.getFont(app, R.font.vazirmatn_semibold) }.getOrNull() ?: med
        val bold = runCatching { ResourcesCompat.getFont(app, R.font.vazirmatn_bold) }.getOrNull() ?: Typeface.DEFAULT_BOLD
        val extra = runCatching { ResourcesCompat.getFont(app, R.font.vazirmatn_extrabold) }.getOrNull() ?: bold
        val black = runCatching { ResourcesCompat.getFont(app, R.font.vazirmatn_black) }.getOrNull() ?: extra
        return FontSet(reg, med, semi, bold, extra, black).also { cachedFonts = it }
    }

    private fun applyGlassLegibility(paint: TextPaint, palette: WidgetPalette) {
        if (palette.isGlass) {
            val shadowColor = if (palette.isDark) 0x40000000 else 0x40FFFFFF
            paint.setShadowLayer(2.2f, 0f, 1f, shadowColor)
        }
    }

    /**
     * Draws a single shaped line inside `[left, left + width]` vertically centered at `centerY`
     * using `StaticLayout.Builder` for accurate Persian/Arabic ligatures, BiDi ordering, and
     * RTL/LTR truncation.
     */
    private fun drawShapedSingleLine(
        canvas: Canvas,
        text: CharSequence,
        paint: TextPaint,
        left: Float,
        width: Float,
        centerY: Float,
        alignment: Layout.Alignment,
        direction: TextDirectionHeuristic,
    ) {
        val safeW = width.roundToInt().coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, safeW)
            .setAlignment(alignment)
            .setTextDirection(direction)
            .setIncludePad(false)
            .setMaxLines(1)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        val top = centerY - layout.height / 2f
        canvas.save()
        canvas.translate(left, top)
        layout.draw(canvas)
        canvas.restore()
    }

    /**
     * Renders the 2x2 Square Single Asset Widget ("تک ارز") matching `#featuredGrid .market-card`
     * from `src/index.html`.
     */
    fun renderSingleAssetCard(
        context: Context,
        asset: WatchlistItem,
        currencyUnit: CurrencyUnit,
        palette: WidgetPalette,
        lastUpdatedEpochMillis: Long,
    ): Bitmap = runCatching {
        val scale = if (supportsSharedBitmaps()) 440f / 540f else 320f / 540f
        val w = (540f * scale).roundToInt()
        val h = w
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)

        val logicalW = 540f
        val logicalH = 540f
        val f = fonts(context)

        val pad = 36f
        val iconSize = 96
        val iconLeft = logicalW - pad - iconSize
        val iconTop = pad + 2f

        // 1. Top-right exact site icon
        val iconBmp = WidgetIconCache.resolveSiteIconBitmap(
            context = context,
            id = asset.id,
            symbol = asset.symbol,
            name = asset.name,
            category = asset.category,
            sizePx = (iconSize * scale).roundToInt().coerceAtLeast(48),
        )
        canvas.drawBitmap(
            iconBmp,
            null,
            RectF(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )

        // 2. Top right-aligned Persian name (Black 900, RTL) + site symbol (Regular 400, LTR)
        val textRight = iconLeft - 20f
        val maxNameWidth = (textRight - pad).coerceAtLeast(140f)

        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = 42f
        }.also { applyGlassLegibility(it, palette) }
        drawShapedSingleLine(
            canvas = canvas,
            text = rtlBidiFormatter.unicodeWrap(asset.name, TextDirectionHeuristics.RTL),
            paint = namePaint,
            left = pad,
            width = maxNameWidth,
            centerY = pad + 28f,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            direction = TextDirectionHeuristics.RTL,
        )

        val showSym = asset.symbol.isNotBlank() && !asset.symbol.equals(asset.name, ignoreCase = true)
        if (showSym) {
            val symPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.regular
                color = palette.textSecondaryArgb
                textSize = 28f
            }.also { applyGlassLegibility(it, palette) }
            val symIsRtl = containsRtlChar(asset.symbol)
            drawShapedSingleLine(
                canvas = canvas,
                text = if (symIsRtl) rtlBidiFormatter.unicodeWrap(asset.symbol, TextDirectionHeuristics.RTL) else asset.symbol,
                paint = symPaint,
                left = pad,
                width = maxNameWidth,
                centerY = pad + 76f,
                alignment = if (symIsRtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE,
                direction = if (symIsRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR,
            )
        }

        // 3. Middle right-aligned Hero Price (Black 900, LTR) + Unit below (SemiBold 600, RTL)
        val priceNumberOnly = PortfolioCalculator.formatMoney(
            amountInToman = asset.latestPrice,
            unit = currencyUnit,
            privacyMode = false,
            isUsdQuoted = asset.isUsdQuoted,
            usdQuoteLabel = "",
            tomanLabel = "",
            rialLabel = "",
        ).trim()
        val unitLabel = when {
            asset.isUsdQuoted -> asset.quoteLabel ?: "USDT"
            currencyUnit == CurrencyUnit.RIAL -> context.getString(R.string.unit_rial)
            else -> context.getString(R.string.unit_toman)
        }

        val priceMaxWidth = logicalW - (pad * 2f)
        val pricePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = 74f
        }.also { applyGlassLegibility(it, palette) }
        while (pricePaint.measureText(priceNumberOnly) > priceMaxWidth && pricePaint.textSize > 38f) {
            pricePaint.textSize -= 2f
        }
        drawShapedSingleLine(
            canvas = canvas,
            text = priceNumberOnly,
            paint = pricePaint,
            left = pad,
            width = priceMaxWidth,
            centerY = 274f,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.semibold
            color = palette.textSecondaryArgb
            textSize = 30f
        }.also { applyGlassLegibility(it, palette) }
        drawShapedSingleLine(
            canvas = canvas,
            text = unitLabel,
            paint = unitPaint,
            left = pad,
            width = priceMaxWidth,
            centerY = 338f,
            alignment = if (asset.isUsdQuoted) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL,
            direction = if (asset.isUsdQuoted) TextDirectionHeuristics.LTR else TextDirectionHeuristics.RTL,
        )

        // 4. Bottom-right bordered % change pill (ExtraBold 800, strict LTR so `-0.10%` never flips)
        val isPositive = asset.changePercent >= 0.0
        val changeColor = if (isPositive) palette.positiveGreenArgb else palette.negativeRedArgb
        val pillFill = if (isPositive) palette.pillPositiveFillArgb else palette.pillNegativeFillArgb
        val pillStroke = if (isPositive) palette.pillPositiveStrokeArgb else palette.pillNegativeStrokeArgb
        val percentText = PortfolioCalculator.formatPercent(asset.changePercent)

        val pillTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = changeColor
            textSize = 34f
        }
        val pillTextW = pillTextPaint.measureText(percentText)
        val pillW = (pillTextW + 52f).coerceIn(146f, 236f)
        val pillH = 74f
        val pillRect = RectF(logicalW - pad - pillW, logicalH - pad - pillH, logicalW - pad, logicalH - pad)

        canvas.drawRoundRect(
            pillRect,
            pillH / 2f,
            pillH / 2f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = pillFill
            },
        )
        canvas.drawRoundRect(
            pillRect,
            pillH / 2f,
            pillH / 2f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = pillStroke
            },
        )
        drawShapedSingleLine(
            canvas = canvas,
            text = percentText,
            paint = pillTextPaint,
            left = pillRect.left + 8f,
            width = pillRect.width() - 16f,
            centerY = pillRect.centerY(),
            alignment = Layout.Alignment.ALIGN_CENTER,
            direction = TextDirectionHeuristics.LTR,
        )

        // 5. Bottom-left smooth glowing 1D sparkline matching live site card (or update timestamp)
        val sparkRect = RectF(pad, logicalH - pad - 74f, pillRect.left - 22f, logicalH - pad - 4f)
        if (asset.sparkline.size >= 2 && sparkRect.width() > 40f) {
            drawSparkline(
                canvas = canvas,
                bounds = sparkRect,
                points = asset.sparkline,
                lineColor = changeColor,
            )
        } else {
            val timeText = formatUpdateTime(
                epochMillis = lastUpdatedEpochMillis,
                neverText = context.getString(R.string.widget_never_updated),
            )
            val timePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.regular
                color = palette.textSecondaryArgb
                textSize = 26f
            }
            drawShapedSingleLine(
                canvas = canvas,
                text = timeText,
                paint = timePaint,
                left = pad,
                width = (pillRect.left - pad - 16f).coerceAtLeast(80f),
                centerY = pillRect.centerY(),
                alignment = Layout.Alignment.ALIGN_NORMAL,
                direction = TextDirectionHeuristics.FIRSTSTRONG_RTL,
            )
        }

        toBinderSafeBitmap(bmp)
    }.getOrElse { safeFallbackBitmap() }

    /**
     * Renders the unified asset row used identically by BOTH "ارزهای منتخب" (`WatchlistWidget`)
     * AND "ارزهای دلخواه" (`CustomWatchlistWidget`).
     */
    fun renderAssetListRow(
        context: Context,
        item: WatchlistItem,
        currencyUnit: CurrencyUnit,
        unitShort: String,
        palette: WidgetPalette,
        drawBottomDivider: Boolean = true,
    ): Bitmap = runCatching {
        val priceNumber = PortfolioCalculator.formatMoney(
            amountInToman = item.latestPrice,
            unit = currencyUnit,
            privacyMode = false,
            isUsdQuoted = item.isUsdQuoted,
            usdQuoteLabel = "",
            tomanLabel = "",
            rialLabel = "",
        ).trim()
        val unitLabel = if (item.isUsdQuoted) item.quoteLabel ?: "USDT" else unitShort
        val percentText = PortfolioCalculator.formatPercent(item.changePercent)
        val changeColor = if (item.changePercent >= 0.0) {
            palette.positiveGreenArgb
        } else {
            palette.negativeRedArgb
        }

        renderUnifiedRowCanvas(
            context = context,
            id = item.id,
            name = item.name,
            symbol = item.symbol,
            category = item.category,
            priceText = priceNumber,
            unitText = unitLabel,
            percentText = percentText,
            percentColorArgb = changeColor,
            palette = palette,
            drawBottomDivider = drawBottomDivider,
        )
    }.getOrElse { safeFallbackBitmap() }

    /**
     * Renders a Portfolio holding row using exact `(targetWidthDp, targetHeightDp)` aspect-ratio
     * geometry so `ContentScale.FillBounds` produces zero letterboxing and zero distortion on any
     * launcher grid:
     * - Left: Live PWA asset icon + short site symbol (e.g., 18, SOL, USD, Gold18)
     * - Middle-right: Bold current value + muted unit (`T`/`R`), aligned to one fixed vertical rail
     * - Far-right: Bold colored profit/loss % since purchase (`+12.71%`, `-16.23%`)
     *
     * Scales typography and icon size smoothly between spacious 2-row mode (~54dp row height) and
     * balanced 3-row mode (~36dp row height).
     */
    fun renderPortfolioHoldingRow(
        context: Context,
        holding: PortfolioHoldingComputed,
        currencyUnit: CurrencyUnit,
        unitShort: String,
        privacyMode: Boolean,
        palette: WidgetPalette,
        drawBottomDivider: Boolean = true,
        targetWidthDp: Float = 308f,
        targetHeightDp: Float = 44f,
    ): Bitmap = runCatching {
        val w = targetWidthDp.coerceAtLeast(180f)
        val h = targetHeightDp.coerceAtLeast(24f)
        val pxPerDp = if (supportsSharedBitmaps()) 2.0f else 1.15f
        val bmpW = (w * pxPerDp).roundToInt().coerceAtLeast(120)
        val bmpH = (h * pxPerDp).roundToInt().coerceAtLeast(24)
        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(bmpW / w, bmpH / h)

        val f = fonts(context)
        val dividerThickness = if (drawBottomDivider) 0.8f else 0f
        val rowCenterY = (h - dividerThickness) / 2f

        // Dynamic proportions scaled cleanly to row height (36dp 3-row vs 54dp 2-row)
        val iconSize = (h * 0.65f).coerceIn(20f, 36f)
        val symGap = (h * 0.25f).coerceIn(8f, 13f)

        // 1. FAR-RIGHT: Profit/Loss % since purchase
        val pnlColor = when {
            privacyMode -> palette.textSecondaryArgb
            holding.profitLossAmount >= 0.0 -> palette.positiveGreenArgb
            else -> palette.negativeRedArgb
        }
        val percentText = PortfolioCalculator.formatPercent(
            percent = holding.profitLossPercent,
            privacyMode = privacyMode,
        )
        val pctColW = (w * 0.245f).coerceIn(66f, 92f)
        val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = pnlColor
            textSize = (h * 0.39f).coerceIn(13f, 19.5f)
        }.also { applyGlassLegibility(it, palette) }
        while (pctPaint.measureText(percentText) > pctColW && pctPaint.textSize > 10.5f) {
            pctPaint.textSize -= 0.5f
        }
        val pctDrawW = pctPaint.measureText(percentText).coerceAtMost(pctColW) + 2f
        drawShapedSingleLine(
            canvas = canvas,
            text = percentText,
            paint = pctPaint,
            left = w - pctDrawW,
            width = pctDrawW,
            centerY = rowCenterY,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        // 2. MIDDLE-RIGHT: Current holding value + muted unit aligned to a fixed vertical rail
        val valueText = PortfolioCalculator.formatMoney(
            amountInToman = holding.currentValue,
            unit = currencyUnit,
            privacyMode = privacyMode,
            tomanLabel = "",
            rialLabel = "",
        ).trim()
        val effectiveUnit = if (privacyMode) "" else unitShort
        val valGapToPct = (w * 0.032f).coerceIn(8f, 14f)
        val valRight = w - pctColW - valGapToPct
        val leftMinReserve = iconSize + symGap + (w * 0.16f).coerceIn(36f, 64f)
        val valMaxW = (valRight - leftMinReserve - 6f).coerceAtLeast(70f)

        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = (h * 0.29f).coerceIn(10f, 14.5f)
        }.also { applyGlassLegibility(it, palette) }
        val unitGap = if (effectiveUnit.isNotEmpty()) 3.5f else 0f
        val unitW = if (effectiveUnit.isNotEmpty()) unitPaint.measureText(effectiveUnit) + 1.5f else 0f

        val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = palette.textPrimaryArgb
            textSize = (h * 0.43f).coerceIn(14f, 22f)
        }.also { applyGlassLegibility(it, palette) }
        while (valuePaint.measureText(valueText) + unitGap + unitW > valMaxW && valuePaint.textSize > 11.5f) {
            valuePaint.textSize -= 0.5f
        }

        if (effectiveUnit.isNotEmpty()) {
            val unitBaselineOffset = (valuePaint.textSize - unitPaint.textSize) * 0.18f
            drawShapedSingleLine(
                canvas = canvas,
                text = effectiveUnit,
                paint = unitPaint,
                left = valRight - unitW,
                width = unitW,
                centerY = rowCenterY + unitBaselineOffset,
                alignment = Layout.Alignment.ALIGN_OPPOSITE,
                direction = TextDirectionHeuristics.LTR,
            )
        }
        val measuredValW = valuePaint.measureText(valueText)
            .coerceAtMost((valMaxW - unitGap - unitW).coerceAtLeast(30f)) + 2f
        val valLeft = (valRight - unitW - unitGap - measuredValW).coerceAtLeast(iconSize + symGap + 24f)
        drawShapedSingleLine(
            canvas = canvas,
            text = valueText,
            paint = valuePaint,
            left = valLeft,
            width = measuredValW,
            centerY = rowCenterY,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        // 3. LEFT: Live site icon + short site symbol
        val iconTop = rowCenterY - iconSize / 2f
        val iconBmp = WidgetIconCache.resolveSiteIconBitmap(
            context = context,
            id = holding.id,
            symbol = holding.symbol,
            name = holding.name,
            category = null,
            sizePx = (iconSize * pxPerDp).roundToInt().coerceAtLeast(36),
        )
        canvas.drawBitmap(
            iconBmp,
            null,
            RectF(0f, iconTop, iconSize, iconTop + iconSize),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )

        val symbolLabel = holding.symbol.trim().ifBlank { holding.id.uppercase() }
        val symLeft = iconSize + symGap
        val symMaxW = (valLeft - 8f - symLeft).coerceAtLeast(28f)
        val symPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = palette.textPrimaryArgb
            textSize = (h * 0.43f).coerceIn(14f, 22f)
        }.also { applyGlassLegibility(it, palette) }
        while (symPaint.measureText(symbolLabel) > symMaxW && symPaint.textSize > 11f) {
            symPaint.textSize -= 0.5f
        }
        val symIsRtl = containsRtlChar(symbolLabel)
        drawShapedSingleLine(
            canvas = canvas,
            text = if (symIsRtl) rtlBidiFormatter.unicodeWrap(symbolLabel, TextDirectionHeuristics.RTL) else symbolLabel,
            paint = symPaint,
            left = symLeft,
            width = symMaxW,
            centerY = rowCenterY,
            alignment = if (symIsRtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL,
            direction = if (symIsRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR,
        )

        // 4. Crisp hairline bottom divider between rows (omitted on last row)
        if (drawBottomDivider) {
            val divPaint = Paint().apply {
                color = palette.dividerArgb
                strokeWidth = 0.8f
            }
            canvas.drawLine(0f, h - 0.8f, w, h - 0.8f, divPaint)
        }

        toBinderSafeBitmap(bmp)
    }.getOrElse { safeFallbackBitmap() }

    private fun renderUnifiedRowCanvas(
        context: Context,
        id: String,
        name: String,
        symbol: String,
        category: String?,
        priceText: String,
        unitText: String,
        percentText: String,
        @ColorInt percentColorArgb: Int,
        palette: WidgetPalette,
        drawBottomDivider: Boolean,
        largeTypography: Boolean = false,
    ): Bitmap {
        // Binder-safe scaling: 600px wide on API 31+ (asShared Ashmem), 380px wide on API 24–30
        val scale = if (supportsSharedBitmaps()) 600f / 960f else 380f / 960f
        val logicalW = 960f
        val logicalH = if (largeTypography) 164f else 152f
        val w = (logicalW * scale).roundToInt()
        val h = (logicalH * scale).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)

        val f = fonts(context)
        val padX = 16f
        val iconSize = if (largeTypography) 102 else 96
        val iconTop = (logicalH - iconSize) / 2f

        // 1. Left: Exact site circular icon
        val iconBmp = WidgetIconCache.resolveSiteIconBitmap(
            context = context,
            id = id,
            symbol = symbol,
            name = name,
            category = category,
            sizePx = (iconSize * scale).roundToInt().coerceAtLeast(40),
        )
        canvas.drawBitmap(
            iconBmp,
            null,
            RectF(padX, iconTop, padX + iconSize, iconTop + iconSize),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )

        // 2. Right: Price (Black 900, LTR) + Unit (SemiBold 600, LTR) on top line, % change below
        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.semibold
            color = palette.textSecondaryArgb
            textSize = if (largeTypography) 34f else 30f
        }.also { applyGlassLegibility(it, palette) }
        val pricePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = if (largeTypography) 48f else 42f
        }.also { applyGlassLegibility(it, palette) }
        val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = percentColorArgb
            textSize = if (largeTypography) 38f else 33f
        }.also { applyGlassLegibility(it, palette) }

        val rightEdge = logicalW - padX
        val maxRightCol = if (largeTypography) 430f else 390f
        val unitWidth = if (unitText.isNotEmpty()) unitPaint.measureText(unitText) + 10f else 0f
        while (pricePaint.measureText(priceText) + unitWidth > maxRightCol && pricePaint.textSize > 28f) {
            pricePaint.textSize -= 2f
        }

        val topRowY = if (largeTypography) 55f else 52f
        val bottomRowY = if (largeTypography) 114f else 104f

        if (unitText.isNotEmpty()) {
            drawShapedSingleLine(
                canvas = canvas,
                text = unitText,
                paint = unitPaint,
                left = rightEdge - unitWidth,
                width = unitWidth,
                centerY = topRowY + 2f,
                alignment = Layout.Alignment.ALIGN_OPPOSITE,
                direction = TextDirectionHeuristics.LTR,
            )
        }
        val priceWidth = pricePaint.measureText(priceText).coerceAtMost(maxRightCol - unitWidth) + 8f
        drawShapedSingleLine(
            canvas = canvas,
            text = priceText,
            paint = pricePaint,
            left = rightEdge - unitWidth - priceWidth,
            width = priceWidth,
            centerY = topRowY,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )
        val pctWidth = pctPaint.measureText(percentText).coerceAtMost(maxRightCol) + 12f
        drawShapedSingleLine(
            canvas = canvas,
            text = percentText,
            paint = pctPaint,
            left = rightEdge - pctWidth,
            width = pctWidth,
            centerY = bottomRowY,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        val rightColWidth = maxOf(
            pricePaint.measureText(priceText) + unitWidth,
            pctPaint.measureText(percentText),
        ).coerceAtMost(maxRightCol)

        // 3. Middle: Persian asset name (Bold 700, BiDi RTL) + Symbol (Regular/Medium, LTR)
        val nameLeft = padX + iconSize + 24f
        val maxMiddleWidth = (rightEdge - rightColWidth - 24f - nameLeft).coerceAtLeast(120f)
        val showSymbol = symbol.isNotBlank() && !symbol.equals(name, ignoreCase = true)

        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = palette.textPrimaryArgb
            textSize = if (largeTypography) 44f else 38f
        }.also { applyGlassLegibility(it, palette) }
        val nameIsRtl = containsRtlChar(name)
        val nameAlignment = if (nameIsRtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
        val nameDir = if (nameIsRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR

        if (showSymbol) {
            drawShapedSingleLine(
                canvas = canvas,
                text = if (nameIsRtl) rtlBidiFormatter.unicodeWrap(name, TextDirectionHeuristics.RTL) else name,
                paint = namePaint,
                left = nameLeft,
                width = maxMiddleWidth,
                centerY = topRowY,
                alignment = nameAlignment,
                direction = nameDir,
            )
            val symPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = if (largeTypography) f.medium else f.regular
                color = palette.textSecondaryArgb
                textSize = if (largeTypography) 32f else 28f
            }.also { applyGlassLegibility(it, palette) }
            val symIsRtl = containsRtlChar(symbol)
            drawShapedSingleLine(
                canvas = canvas,
                text = symbol,
                paint = symPaint,
                left = nameLeft,
                width = maxMiddleWidth,
                centerY = bottomRowY - 2f,
                alignment = if (symIsRtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL,
                direction = if (symIsRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR,
            )
        } else {
            drawShapedSingleLine(
                canvas = canvas,
                text = if (nameIsRtl) rtlBidiFormatter.unicodeWrap(name, TextDirectionHeuristics.RTL) else name,
                paint = namePaint,
                left = nameLeft,
                width = maxMiddleWidth,
                centerY = logicalH / 2f,
                alignment = nameAlignment,
                direction = nameDir,
            )
        }

        // 4. Crisp hairline divider drawn directly on Canvas
        if (drawBottomDivider) {
            val divPaint = Paint().apply {
                color = palette.dividerArgb
                strokeWidth = 2.5f
            }
            canvas.drawLine(padX, logicalH - 2f, logicalW - padX, logicalH - 2f, divPaint)
        }

        return toBinderSafeBitmap(bmp)
    }

    /**
     * Renders the right-aligned Vazirmatn header title + update timestamp (+ optional offline pill)
     * for list widgets ("ارزهای منتخب" & "ارزهای دلخواه").
     */
    fun renderListHeader(
        context: Context,
        title: String,
        subtitle: String,
        offlineLabel: String?,
        palette: WidgetPalette,
    ): Bitmap = runCatching {
        val scale = if (supportsSharedBitmaps()) 540f / 720f else 360f / 720f
        val logicalW = 720f
        val logicalH = 112f
        val w = (logicalW * scale).roundToInt()
        val h = (logicalH * scale).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)
        val f = fonts(context)

        var reservedLeft = 8f
        if (!offlineLabel.isNullOrBlank()) {
            val badgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.semibold
                color = palette.offlineBadgeTextArgb
                textSize = 26f
            }
            val bw = badgeTextPaint.measureText(offlineLabel) + 34f
            val bh = 46f
            val rect = RectF(8f, (logicalH - bh) / 2f, 8f + bw, (logicalH + bh) / 2f)
            canvas.drawRoundRect(
                rect,
                bh / 2f,
                bh / 2f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.offlineBadgeBgArgb },
            )
            drawShapedSingleLine(
                canvas = canvas,
                text = offlineLabel,
                paint = badgeTextPaint,
                left = rect.left + 4f,
                width = rect.width() - 8f,
                centerY = rect.centerY(),
                alignment = Layout.Alignment.ALIGN_CENTER,
                direction = TextDirectionHeuristics.RTL,
            )
            reservedLeft = rect.right + 14f
        }

        val textWidth = (logicalW - 8f - reservedLeft).coerceAtLeast(120f)
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = palette.textPrimaryArgb
            textSize = 42f
        }.also { applyGlassLegibility(it, palette) }
        drawShapedSingleLine(
            canvas = canvas,
            text = rtlBidiFormatter.unicodeWrap(title, TextDirectionHeuristics.RTL),
            paint = titlePaint,
            left = reservedLeft,
            width = textWidth,
            centerY = 34f,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            direction = TextDirectionHeuristics.RTL,
        )

        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.regular
            color = palette.textSecondaryArgb
            textSize = 28f
        }.also { applyGlassLegibility(it, palette) }
        drawShapedSingleLine(
            canvas = canvas,
            text = rtlBidiFormatter.unicodeWrap(subtitle, TextDirectionHeuristics.RTL),
            paint = subPaint,
            left = reservedLeft,
            width = textWidth,
            centerY = 82f,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            direction = TextDirectionHeuristics.RTL,
        )

        toBinderSafeBitmap(bmp)
    }.getOrElse { safeFallbackBitmap() }

    /**
     * Renders the Portfolio Widget hero header using exact `(targetWidthDp, targetHeightDp)`
     * geometry matching the reference MIUI 4x2 design 1:1:
     * - Top-left: Crisp miniature 3-bar portfolio icon + muted `Portfolio` label (+ optional offline badge)
     * - Bottom-left: Large bold total portfolio value + baseline-aligned muted unit (`T`/`R`)
     * - Upper-right: Thin vertical arrow (`↓`/`↑`) + bold colored P&L percentage
     * - Lower-right: Muted numeric total P&L aligned directly beneath the percentage
     */
    fun renderPortfolioHeroHeader(
        context: Context,
        headerLabel: String = "",
        totalValueNumber: String,
        unitShort: String,
        pnlPercentText: String,
        pnlAmountText: String,
        updatedTime: String,
        isProfit: Boolean,
        privacyMode: Boolean,
        offlineLabel: String?,
        palette: WidgetPalette,
        targetWidthDp: Float = 308f,
        targetHeightDp: Float = 68f,
    ): Bitmap = runCatching {
        val w = targetWidthDp.coerceAtLeast(180f)
        val h = targetHeightDp.coerceAtLeast(48f)
        val pxPerDp = if (supportsSharedBitmaps()) 2.0f else 1.15f
        val bmpW = (w * pxPerDp).roundToInt().coerceAtLeast(120)
        val bmpH = (h * pxPerDp).roundToInt().coerceAtLeast(40)
        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(bmpW / w, bmpH / h)
        val f = fonts(context)

        val hasOfflinePill = !offlineLabel.isNullOrBlank()
        val effectiveLabel = headerLabel.trim().ifEmpty { "Portfolio" }

        // 1. TOP-LEFT: Miniature 3-bar chart badge + muted "Portfolio" label
        val labelCenterY = h * 0.165f
        val chartIconSize = (h * 0.19f).coerceIn(11f, 14f)
        drawMiniPortfolioChartIcon(
            canvas = canvas,
            left = 0f,
            top = labelCenterY - chartIconSize / 2f,
            size = chartIconSize,
            isDark = palette.isDark,
        )

        val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = (h * 0.19f).coerceIn(11f, 13.5f)
        }.also { applyGlassLegibility(it, palette) }
        val labelLeft = chartIconSize + 5.5f
        val labelIsRtl = containsRtlChar(effectiveLabel)
        val labelW = labelPaint.measureText(effectiveLabel).coerceAtMost(w * 0.36f) + 3f
        drawShapedSingleLine(
            canvas = canvas,
            text = if (labelIsRtl) rtlBidiFormatter.unicodeWrap(effectiveLabel, TextDirectionHeuristics.RTL) else effectiveLabel,
            paint = labelPaint,
            left = labelLeft,
            width = labelW,
            centerY = labelCenterY,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            direction = if (labelIsRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR,
        )

        // Optional compact offline pill placed cleanly to the right of the refresh button zone
        if (hasOfflinePill) {
            val badgeText = offlineLabel!!
            val bPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.semibold
                color = palette.offlineBadgeTextArgb
                textSize = (h * 0.145f).coerceIn(8.5f, 10.5f)
            }
            val bw = bPaint.measureText(badgeText) + 10f
            val bh = (h * 0.22f).coerceIn(13f, 16f)
            val pillLeft = (labelLeft + labelW + 28f).coerceAtMost(w * 0.56f - bw)
            if (pillLeft > labelLeft + labelW + 4f) {
                val rect = RectF(pillLeft, labelCenterY - bh / 2f, pillLeft + bw, labelCenterY + bh / 2f)
                canvas.drawRoundRect(
                    rect,
                    bh / 2f,
                    bh / 2f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.offlineBadgeBgArgb },
                )
                drawShapedSingleLine(
                    canvas = canvas,
                    text = badgeText,
                    paint = bPaint,
                    left = rect.left + 2f,
                    width = rect.width() - 4f,
                    centerY = rect.centerY(),
                    alignment = Layout.Alignment.ALIGN_CENTER,
                    direction = TextDirectionHeuristics.RTL,
                )
            }
        }

        // 2. BOTTOM-LEFT: Huge bold total value + muted baseline-aligned unit (T/R)
        val heroCenterY = h * 0.695f
        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = (h * 0.21f).coerceIn(11f, 15f)
        }.also { applyGlassLegibility(it, palette) }
        val showUnit = !privacyMode && unitShort.isNotEmpty()
        val unitGap = if (showUnit) 4.5f else 0f
        val unitReservedW = if (showUnit) unitPaint.measureText(unitShort) + 2f else 0f

        val maxHeroWidth = (w * 0.60f - unitGap - unitReservedW).coerceAtLeast(96f)
        val totalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = (h * 0.445f).coerceIn(22f, 32f)
        }.also { applyGlassLegibility(it, palette) }
        while (totalPaint.measureText(totalValueNumber) > maxHeroWidth && totalPaint.textSize > 16f) {
            totalPaint.textSize -= 0.75f
        }
        val measuredTotalW = totalPaint.measureText(totalValueNumber).coerceAtMost(maxHeroWidth) + 2f

        drawShapedSingleLine(
            canvas = canvas,
            text = totalValueNumber,
            paint = totalPaint,
            left = 0f,
            width = measuredTotalW,
            centerY = heroCenterY,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            direction = TextDirectionHeuristics.LTR,
        )
        if (showUnit) {
            val unitBaselineOffset = (totalPaint.textSize - unitPaint.textSize) * 0.20f
            drawShapedSingleLine(
                canvas = canvas,
                text = unitShort,
                paint = unitPaint,
                left = measuredTotalW + unitGap,
                width = unitReservedW,
                centerY = heroCenterY + unitBaselineOffset,
                alignment = Layout.Alignment.ALIGN_NORMAL,
                direction = TextDirectionHeuristics.LTR,
            )
        }

        // 3. UPPER-RIGHT: Thin vertical arrow + bold colored P&L percentage
        val pnlColor = when {
            privacyMode -> palette.textPrimaryArgb
            isProfit -> palette.positiveGreenArgb
            else -> palette.negativeRedArgb
        }
        val rightColMaxW = (w * 0.375f).coerceAtLeast(86f)
        val arrowReserve = if (!privacyMode) 15f else 0f
        val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = pnlColor
            textSize = (h * 0.34f).coerceIn(17f, 24.5f)
        }.also { applyGlassLegibility(it, palette) }
        while (pctPaint.measureText(pnlPercentText) + arrowReserve > rightColMaxW && pctPaint.textSize > 12.5f) {
            pctPaint.textSize -= 0.5f
        }
        val pctCenterY = h * 0.37f
        val measuredPctW = pctPaint.measureText(pnlPercentText).coerceAtMost(rightColMaxW - arrowReserve) + 2f
        drawShapedSingleLine(
            canvas = canvas,
            text = pnlPercentText,
            paint = pctPaint,
            left = w - measuredPctW,
            width = measuredPctW,
            centerY = pctCenterY,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        if (!privacyMode) {
            val cx = w - measuredPctW - 8.5f
            val halfH = (pctPaint.textSize * 0.34f).coerceIn(5.5f, 8.2f)
            val head = (halfH * 0.48f).coerceIn(2.8f, 4.0f)
            val topY = pctCenterY - halfH
            val botY = pctCenterY + halfH
            val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = pnlColor
                style = Paint.Style.STROKE
                strokeWidth = 1.45f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawLine(cx, topY, cx, botY, arrowPaint)
            if (isProfit) {
                canvas.drawLine(cx - head, topY + head, cx, topY, arrowPaint)
                canvas.drawLine(cx + head, topY + head, cx, topY, arrowPaint)
            } else {
                canvas.drawLine(cx - head, botY - head, cx, botY, arrowPaint)
                canvas.drawLine(cx + head, botY - head, cx, botY, arrowPaint)
            }
        }

        // 4. LOWER-RIGHT: Muted numeric total P&L directly beneath the percentage
        val subText = if (privacyMode) updatedTime else pnlAmountText
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = (h * 0.21f).coerceIn(11f, 15f)
        }.also { applyGlassLegibility(it, palette) }
        while (subPaint.measureText(subText) > rightColMaxW && subPaint.textSize > 9.5f) {
            subPaint.textSize -= 0.5f
        }
        val subW = subPaint.measureText(subText).coerceAtMost(rightColMaxW) + 2f
        drawShapedSingleLine(
            canvas = canvas,
            text = subText,
            paint = subPaint,
            left = w - subW,
            width = subW,
            centerY = h * 0.785f,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        toBinderSafeBitmap(bmp)
    }.getOrElse { safeFallbackBitmap() }

    private fun drawMiniPortfolioChartIcon(
        canvas: Canvas,
        left: Float,
        top: Float,
        size: Float,
        isDark: Boolean,
    ) {
        val rect = RectF(left, top, left + size, top + size)
        val radius = size * 0.16f
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (isDark) 0xFFD8DEE9.toInt() else 0xFFE2E8F0.toInt()
        }
        canvas.drawRoundRect(rect, radius, radius, bgPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.7f
            color = if (isDark) 0xFF94A3B8.toInt() else 0xFF94A3B8.toInt()
        }
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        val padX = size * 0.16f
        val bottomY = top + size - size * 0.14f
        val barGap = size * 0.08f
        val barW = (size - padX * 2f - barGap * 2f) / 3f

        // Left green bar, middle coral-red bar, right blue bar
        val bar1 = RectF(left + padX, bottomY - size * 0.56f, left + padX + barW, bottomY)
        val bar2 = RectF(bar1.right + barGap, bottomY - size * 0.34f, bar1.right + barGap + barW, bottomY)
        val bar3 = RectF(bar2.right + barGap, bottomY - size * 0.68f, bar2.right + barGap + barW, bottomY)

        val pGreen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF22C55E.toInt() }
        val pRed = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEF4444.toInt() }
        val pBlue = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3B82F6.toInt() }

        canvas.drawRect(bar1, pGreen)
        canvas.drawRect(bar2, pRed)
        canvas.drawRect(bar3, pBlue)
    }

    /**
     * Renders centered multiline Vazirmatn Medium RTL text for empty / login / offline states.
     */
    fun renderCenteredMessage(
        context: Context,
        message: String,
        palette: WidgetPalette,
    ): Bitmap = runCatching {
        val scale = if (supportsSharedBitmaps()) 520f / 720f else 360f / 720f
        val logicalW = 720f
        val logicalH = 180f
        val w = (logicalW * scale).roundToInt()
        val h = (logicalH * scale).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)
        val f = fonts(context)

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = 34f
        }
        val wrapped = rtlBidiFormatter.unicodeWrap(message, TextDirectionHeuristics.RTL)
        val textBoxW = (logicalW - 64f).roundToInt()
        val layout = StaticLayout.Builder.obtain(wrapped, 0, wrapped.length, paint, textBoxW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setTextDirection(TextDirectionHeuristics.RTL)
            .setLineSpacing(6f, 1.0f)
            .setIncludePad(false)
            .setMaxLines(3)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()

        val top = ((logicalH - layout.height) / 2f).coerceAtLeast(8f)
        canvas.save()
        canvas.translate(32f, top)
        layout.draw(canvas)
        canvas.restore()

        toBinderSafeBitmap(bmp)
    }.getOrElse { safeFallbackBitmap() }

    private fun containsRtlChar(text: String): Boolean {
        for (ch in text) {
            val dir = Character.getDirectionality(ch)
            if (dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
            ) {
                return true
            }
        }
        return false
    }

    private fun drawSparkline(
        canvas: Canvas,
        bounds: RectF,
        points: List<Double>,
        @ColorInt lineColor: Int,
    ) {
        val min = points.minOrNull() ?: return
        val max = points.maxOrNull() ?: return
        val range = (max - min).takeIf { it > 1e-12 } ?: 1.0

        val padX = 12f
        val padY = 10f
        val usableW = (bounds.width() - padX * 2f).coerceAtLeast(10f)
        val usableH = (bounds.height() - padY * 2f).coerceAtLeast(10f)

        val xs = FloatArray(points.size)
        val ys = FloatArray(points.size)
        val lastIdx = (points.size - 1).coerceAtLeast(1)
        for (i in points.indices) {
            xs[i] = bounds.left + padX + (i.toFloat() / lastIdx.toFloat()) * usableW
            val norm = ((points[i] - min) / range).toFloat()
            ys[i] = bounds.bottom - padY - (norm * usableH)
        }

        val linePath = SparklineBitmapRenderer.buildSmoothCurvePath(
            xs = xs,
            ys = ys,
            minY = bounds.top + padY * 0.5f,
            maxY = bounds.bottom - padY * 0.5f,
        )

        val fillPath = Path(linePath).apply {
            lineTo(xs.last(), bounds.bottom)
            lineTo(xs[0], bounds.bottom)
            close()
        }

        val topAlpha = (lineColor and 0x00FFFFFF) or 0x28000000
        val bottomAlpha = lineColor and 0x00FFFFFF
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f,
                bounds.top,
                0f,
                bounds.bottom,
                topAlpha,
                bottomAlpha,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawPath(fillPath, fillPaint)

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = lineColor
            strokeWidth = 3.8f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(linePath, strokePaint)

        // Subtle glowing endpoint ring + crisp center dot matching the live site card sparkline
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = (lineColor and 0x00FFFFFF) or 0x3D000000
        }
        canvas.drawCircle(xs.last(), ys.last(), 9.5f, glowPaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = lineColor
        }
        canvas.drawCircle(xs.last(), ys.last(), 4.8f, dotPaint)
    }
}
