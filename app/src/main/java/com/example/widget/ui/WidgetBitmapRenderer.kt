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
     * from the live Daraei website 1:1 (spacious dark margins, uniform circular icon, right-aligned
     * name+symbol centered on the icon, bold hero price + unit, sleek bordered % pill, and crisp
     * bottom-left glowing sparkline).
     */
    fun renderSingleAssetCard(
        context: Context,
        asset: WatchlistItem,
        currencyUnit: CurrencyUnit,
        palette: WidgetPalette,
        lastUpdatedEpochMillis: Long,
    ): Bitmap = runCatching {
        // 500x500 on API 31+ (Ashmem shared, crisp 3x density); 320x320 on API 24-30 (Binder safe)
        val scale = if (supportsSharedBitmaps()) 500f / 540f else 320f / 540f
        val w = (540f * scale).roundToInt()
        val h = w
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)

        val logicalW = 540f
        val logicalH = 540f
        val f = fonts(context)

        // Exact proportions measured 1:1 from live Daraei `.market-card` screenshot
        val padX = 48f
        val padTop = 62f
        val padBottom = 52f
        val iconSize = 94
        val iconLeft = logicalW - padX - iconSize
        val iconTop = padTop

        // 1. Top-right exact site icon (uniform circular / site-proportioned)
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

        // 2. Top right-aligned asset name (Bold 700) + muted symbol (Regular 400),
        //    vertically centered on the 94px icon (icon y=62..156, center=109)
        val textRight = iconLeft - 28f
        val maxNameWidth = (textRight - padX).coerceAtLeast(150f)

        val nameIsRtl = containsRtlChar(asset.name)
        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = palette.textPrimaryArgb
            textSize = 37f
        }.also { applyGlassLegibility(it, palette) }
        while (namePaint.measureText(asset.name) > maxNameWidth && namePaint.textSize > 26f) {
            namePaint.textSize -= 1f
        }
        drawShapedSingleLine(
            canvas = canvas,
            text = if (nameIsRtl) rtlBidiFormatter.unicodeWrap(asset.name, TextDirectionHeuristics.RTL) else asset.name,
            paint = namePaint,
            left = padX,
            width = maxNameWidth,
            centerY = iconTop + 26f,
            alignment = if (nameIsRtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE,
            direction = if (nameIsRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR,
        )

        val showSym = asset.symbol.isNotBlank() && !asset.symbol.equals(asset.name, ignoreCase = true)
        if (showSym) {
            val symPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.regular
                color = palette.textSecondaryArgb
                textSize = 25f
            }.also { applyGlassLegibility(it, palette) }
            val symIsRtl = containsRtlChar(asset.symbol)
            drawShapedSingleLine(
                canvas = canvas,
                text = if (symIsRtl) rtlBidiFormatter.unicodeWrap(asset.symbol, TextDirectionHeuristics.RTL) else asset.symbol,
                paint = symPaint,
                left = padX,
                width = maxNameWidth,
                centerY = iconTop + 72f,
                alignment = if (symIsRtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE,
                direction = if (symIsRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR,
            )
        }

        // 3. Middle right-aligned Hero Price (ExtraBold 800, LTR) + Unit directly underneath (Medium 500)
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

        val priceMaxWidth = logicalW - (padX * 2f)
        val pricePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = palette.textPrimaryArgb
            textSize = 62f
            textAlign = Paint.Align.RIGHT
        }.also {
            if (palette.isGlass) {
                val shadowColor = if (palette.isDark) 0x40000000 else 0x40FFFFFF
                it.setShadowLayer(2.2f, 0f, 1f, shadowColor)
            }
        }
        while (pricePaint.measureText(priceNumberOnly) > priceMaxWidth && pricePaint.textSize > 36f) {
            pricePaint.textSize -= 2f
        }
        // Exact visual-bounds centering eliminates Vazirmatn descent shift on pure digits
        val priceBounds = android.graphics.Rect()
        pricePaint.getTextBounds(priceNumberOnly, 0, priceNumberOnly.length, priceBounds)
        val priceVisualCenterY = 262f
        val priceBaselineY = priceVisualCenterY - priceBounds.exactCenterY()
        canvas.drawText(priceNumberOnly, logicalW - padX, priceBaselineY, pricePaint)

        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = 27f
        }.also { applyGlassLegibility(it, palette) }
        drawShapedSingleLine(
            canvas = canvas,
            text = unitLabel,
            paint = unitPaint,
            left = padX,
            width = priceMaxWidth,
            centerY = 320f,
            alignment = if (asset.isUsdQuoted) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL,
            direction = if (asset.isUsdQuoted) TextDirectionHeuristics.LTR else TextDirectionHeuristics.RTL,
        )

        // 4. Bottom-right sleek bordered % change pill matching live site `.market-card` 1:1
        val isPositive = asset.changePercent >= 0.0
        val changeColor = if (isPositive) palette.positiveGreenArgb else palette.negativeRedArgb
        val pillFill = if (isPositive) palette.pillPositiveFillArgb else palette.pillNegativeFillArgb
        val pillStroke = if (isPositive) palette.pillPositiveStrokeArgb else palette.pillNegativeStrokeArgb
        val percentText = PortfolioCalculator.formatPercent(asset.changePercent)

        val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = changeColor
            textSize = 26.5f
            textAlign = Paint.Align.CENTER
        }
        val pillTextW = pillTextPaint.measureText(percentText)
        val pillW = (pillTextW + 58f).coerceIn(170f, 198f)
        val pillH = 68f
        val pillRect = RectF(
            logicalW - padX - pillW,
            logicalH - padBottom - pillH,
            logicalW - padX,
            logicalH - padBottom,
        )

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
                strokeWidth = 1.8f
                color = pillStroke
            },
        )
        // Exact visual-bounds vertical centering so `-0.97%` sits dead-center inside the pill
        val pillBounds = android.graphics.Rect()
        pillTextPaint.getTextBounds(percentText, 0, percentText.length, pillBounds)
        val pillBaselineY = pillRect.centerY() - pillBounds.exactCenterY()
        canvas.drawText(percentText, pillRect.centerX(), pillBaselineY, pillTextPaint)

        // 5. Bottom-left crisp polyline 1D sparkline with rich gradient fill & glowing ring endpoint
        val sparkRect = RectF(padX, pillRect.top + 2f, pillRect.left - 34f, pillRect.bottom - 2f)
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
                textSize = 23f
            }
            drawShapedSingleLine(
                canvas = canvas,
                text = timeText,
                paint = timePaint,
                left = padX,
                width = (pillRect.left - padX - 18f).coerceAtLeast(80f),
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
        val pctColW = (w * 0.23f).coerceIn(62f, 84f)
        val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = pnlColor
            textSize = (h * 0.32f).coerceIn(12.5f, 16.5f)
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
        val symLeft = iconSize + (h * 0.16f).coerceIn(6f, 10f)
        val preferredSymColW = (w * 0.17f).coerceIn(44f, 58f)
        val symMaxW = minOf(preferredSymColW, (valLeft - 8f - symLeft).coerceAtLeast(28f))
        val symPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = palette.textPrimaryArgb
            textSize = (h * 0.32f).coerceIn(11.5f, 15.5f)
        }.also { applyGlassLegibility(it, palette) }
        while (symPaint.measureText(symbolLabel) > symMaxW && symPaint.textSize > 10f) {
            symPaint.textSize -= 0.5f
        }
        val symIsRtl = containsRtlChar(symbolLabel)
        // Left-align cleanly beside the circular icon (LTR -> ALIGN_NORMAL, RTL -> ALIGN_OPPOSITE)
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
        val logicalH = if (largeTypography) 164f else 156f
        val w = (logicalW * scale).roundToInt()
        val h = (logicalH * scale).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)

        val f = fonts(context)
        val padX = 16f
        val iconSize = if (largeTypography) 102 else 98
        val iconLeft = logicalW - padX - iconSize
        val iconTop = (logicalH - iconSize) / 2f

        // 1. FAR RIGHT: Exact site circular icon (true Persian RTL layout matching widget header)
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
            RectF(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG),
        )

        val topRowY = if (largeTypography) 54f else 52f
        val bottomRowY = if (largeTypography) 114f else 108f

        // 2. FAR LEFT: Larger left-aligned Price (Black 900) + Unit (SemiBold 600) over % change
        val leftColMaxW = if (largeTypography) 445f else 425f
        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.semibold
            color = palette.textSecondaryArgb
            textSize = if (largeTypography) 35f else 32f
        }.also { applyGlassLegibility(it, palette) }
        val pricePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = if (largeTypography) 54f else 50f
        }.also { applyGlassLegibility(it, palette) }
        val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = percentColorArgb
            textSize = if (largeTypography) 42f else 39f
        }.also { applyGlassLegibility(it, palette) }

        val unitGap = if (unitText.isNotEmpty()) 10f else 0f
        val unitWidth = if (unitText.isNotEmpty()) unitPaint.measureText(unitText) + 6f else 0f
        while (pricePaint.measureText(priceText) + unitGap + unitWidth > leftColMaxW && pricePaint.textSize > 30f) {
            pricePaint.textSize -= 2f
        }
        val measuredPriceW = pricePaint.measureText(priceText).coerceAtMost(leftColMaxW - unitGap - unitWidth) + 4f

        drawShapedSingleLine(
            canvas = canvas,
            text = priceText,
            paint = pricePaint,
            left = padX,
            width = measuredPriceW,
            centerY = topRowY,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            direction = TextDirectionHeuristics.LTR,
        )
        if (unitText.isNotEmpty()) {
            drawShapedSingleLine(
                canvas = canvas,
                text = unitText,
                paint = unitPaint,
                left = padX + measuredPriceW + unitGap,
                width = unitWidth,
                centerY = topRowY + 4f,
                alignment = Layout.Alignment.ALIGN_NORMAL,
                direction = TextDirectionHeuristics.LTR,
            )
        }
        val pctWidth = pctPaint.measureText(percentText).coerceAtMost(leftColMaxW) + 8f
        drawShapedSingleLine(
            canvas = canvas,
            text = percentText,
            paint = pctPaint,
            left = padX,
            width = pctWidth,
            centerY = bottomRowY,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            direction = TextDirectionHeuristics.LTR,
        )

        // 3. RIGHT (immediately to the left of the logo): Larger right-aligned asset name + symbol
        val nameRight = iconLeft - 24f
        val nameLeft = padX + leftColMaxW + 14f
        val maxNameWidth = (nameRight - nameLeft).coerceAtLeast(180f)
        val showSymbol = symbol.isNotBlank() && !symbol.equals(name, ignoreCase = true)

        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = palette.textPrimaryArgb
            textSize = if (largeTypography) 44f else 40f
        }.also { applyGlassLegibility(it, palette) }
        while (namePaint.measureText(name) > maxNameWidth && namePaint.textSize > 28f) {
            namePaint.textSize -= 1f
        }
        val nameIsRtl = containsRtlChar(name)
        // Right-aligned beside the right-side logo: RTL -> ALIGN_NORMAL, LTR -> ALIGN_OPPOSITE
        val nameAlignment = if (nameIsRtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
        val nameDir = if (nameIsRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR

        if (showSymbol) {
            drawShapedSingleLine(
                canvas = canvas,
                text = if (nameIsRtl) rtlBidiFormatter.unicodeWrap(name, TextDirectionHeuristics.RTL) else name,
                paint = namePaint,
                left = nameLeft,
                width = maxNameWidth,
                centerY = topRowY,
                alignment = nameAlignment,
                direction = nameDir,
            )
            val symPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.medium
                color = palette.textSecondaryArgb
                textSize = if (largeTypography) 30f else 27f
            }.also { applyGlassLegibility(it, palette) }
            val symIsRtl = containsRtlChar(symbol)
            drawShapedSingleLine(
                canvas = canvas,
                text = if (symIsRtl) rtlBidiFormatter.unicodeWrap(symbol, TextDirectionHeuristics.RTL) else symbol,
                paint = symPaint,
                left = nameLeft,
                width = maxNameWidth,
                centerY = bottomRowY,
                alignment = if (symIsRtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE,
                direction = if (symIsRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR,
            )
        } else {
            drawShapedSingleLine(
                canvas = canvas,
                text = if (nameIsRtl) rtlBidiFormatter.unicodeWrap(name, TextDirectionHeuristics.RTL) else name,
                paint = namePaint,
                left = nameLeft,
                width = maxNameWidth,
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

    internal data class RenderedPortfolioHero(
        val bitmap: Bitmap,
        val refreshLeftDp: Float,
        val refreshSizeDp: Float,
    )

    /**
     * Renders the sleek Portfolio Widget hero header (without any top "Portfolio" text):
     * - Left (vertically centered): Large bold total portfolio value + baseline-aligned muted unit (`T`/`R`)
     * - Immediately to the right of the total value: Reserved slot for the circular refresh button,
     *   returned accurately as [RenderedPortfolioHero.refreshLeftDp] so it never overlaps P&L text.
     * - Upper-right: Thin vertical arrow (`↓`/`↑`) + bold colored P&L percentage
     * - Lower-right: Muted numeric total P&L aligned directly beneath the percentage
     */
    fun renderPortfolioHeroHeaderWithMetrics(
        context: Context,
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
        targetHeightDp: Float = 54f,
    ): RenderedPortfolioHero = runCatching {
        val w = targetWidthDp.coerceAtLeast(180f)
        val h = targetHeightDp.coerceAtLeast(40f)
        val pxPerDp = if (supportsSharedBitmaps()) 2.0f else 1.15f
        val bmpW = (w * pxPerDp).roundToInt().coerceAtLeast(120)
        val bmpH = (h * pxPerDp).roundToInt().coerceAtLeast(36)
        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(bmpW / w, bmpH / h)
        val f = fonts(context)

        // 1. RIGHT COLUMN (measured first so left total value + refresh button never collide with it)
        val pnlColor = when {
            privacyMode -> palette.textPrimaryArgb
            isProfit -> palette.positiveGreenArgb
            else -> palette.negativeRedArgb
        }
        val rightColMaxW = (w * 0.355f).coerceIn(82f, 114f)
        val arrowReserve = if (!privacyMode) 14f else 0f
        val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = pnlColor
            textSize = (h * 0.38f).coerceIn(16f, 22.5f)
        }.also { applyGlassLegibility(it, palette) }
        while (pctPaint.measureText(pnlPercentText) + arrowReserve > rightColMaxW && pctPaint.textSize > 12f) {
            pctPaint.textSize -= 0.5f
        }
        val pctCenterY = h * 0.34f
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
            val cx = w - measuredPctW - 8f
            val halfH = (pctPaint.textSize * 0.34f).coerceIn(5.2f, 7.6f)
            val head = (halfH * 0.48f).coerceIn(2.6f, 3.8f)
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

        val subText = if (privacyMode) updatedTime else pnlAmountText
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = (h * 0.24f).coerceIn(10.5f, 14f)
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
            centerY = h * 0.72f,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        val rightUsedW = maxOf(measuredPctW + arrowReserve, subW)
        val rightColLeft = (w - rightUsedW - 8f).coerceAtLeast(w * 0.58f)

        // 2. LEFT COLUMN: Vertically centered bold total portfolio value + baseline-aligned unit + refresh slot
        val refreshSizeDp = (h * 0.40f).coerceIn(19f, 22f)
        val refreshGapDp = 7f
        val heroCenterY = h * 0.50f

        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = (h * 0.255f).coerceIn(11f, 14.5f)
        }.also { applyGlassLegibility(it, palette) }
        val showUnit = !privacyMode && unitShort.isNotEmpty()
        val unitGap = if (showUnit) 4f else 0f
        val unitReservedW = if (showUnit) unitPaint.measureText(unitShort) + 2f else 0f

        val maxHeroWidth = (rightColLeft - unitGap - unitReservedW - refreshGapDp - refreshSizeDp - 4f)
            .coerceAtLeast(76f)
        val totalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = (h * 0.50f).coerceIn(20f, 29f)
        }.also { applyGlassLegibility(it, palette) }
        while (totalPaint.measureText(totalValueNumber) > maxHeroWidth && totalPaint.textSize > 14f) {
            totalPaint.textSize -= 0.5f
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

        val maxRefreshLeft = (rightColLeft - refreshSizeDp - 3f).coerceAtLeast(0f)
        val refreshLeftDp = (measuredTotalW + unitGap + unitReservedW + refreshGapDp)
            .coerceIn(0f, maxRefreshLeft)

        // Optional discreet offline dot beside refresh button only when actually offline
        if (!offlineLabel.isNullOrBlank()) {
            val dotRadius = 3f
            val dotCx = (refreshLeftDp + refreshSizeDp + 5f).coerceAtMost(rightColLeft - dotRadius - 2f)
            if (dotCx > refreshLeftDp + refreshSizeDp + 1.5f) {
                canvas.drawCircle(
                    dotCx,
                    heroCenterY,
                    dotRadius,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.offlineBadgeTextArgb },
                )
            }
        }

        RenderedPortfolioHero(
            bitmap = toBinderSafeBitmap(bmp),
            refreshLeftDp = refreshLeftDp,
            refreshSizeDp = refreshSizeDp,
        )
    }.getOrElse {
        RenderedPortfolioHero(
            bitmap = safeFallbackBitmap(),
            refreshLeftDp = 120f,
            refreshSizeDp = 20f,
        )
    }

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
        targetHeightDp: Float = 54f,
    ): Bitmap = renderPortfolioHeroHeaderWithMetrics(
        context = context,
        totalValueNumber = totalValueNumber,
        unitShort = unitShort,
        pnlPercentText = pnlPercentText,
        pnlAmountText = pnlAmountText,
        updatedTime = updatedTime,
        isProfit = isProfit,
        privacyMode = privacyMode,
        offlineLabel = offlineLabel,
        palette = palette,
        targetWidthDp = targetWidthDp,
        targetHeightDp = targetHeightDp,
    ).bitmap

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

        val padLeft = 4f
        val padRight = 10f
        val padY = 6f
        val usableW = (bounds.width() - padLeft - padRight).coerceAtLeast(10f)
        val usableH = (bounds.height() - padY * 2f).coerceAtLeast(10f)

        val xs = FloatArray(points.size)
        val ys = FloatArray(points.size)
        val lastIdx = (points.size - 1).coerceAtLeast(1)
        for (i in points.indices) {
            xs[i] = bounds.left + padLeft + (i.toFloat() / lastIdx.toFloat()) * usableW
            val norm = ((points[i] - min) / range).toFloat()
            ys[i] = bounds.bottom - padY - (norm * usableH)
        }

        // Authentic sharp polyline matching the live Daraei website's SVG `<polyline>` sparkline
        val linePath = Path().apply {
            moveTo(xs[0], ys[0])
            for (i in 1 until xs.size) {
                lineTo(xs[i], ys[i])
            }
        }

        val fillPath = Path(linePath).apply {
            lineTo(xs.last(), bounds.bottom)
            lineTo(xs[0], bounds.bottom)
            close()
        }

        val topAlpha = (lineColor and 0x00FFFFFF) or 0x5E000000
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
            strokeWidth = 3.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(linePath, strokePaint)

        // Authentic site glowing endpoint ring + center dot
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = (lineColor and 0x00FFFFFF) or 0x45000000
        }
        canvas.drawCircle(xs.last(), ys.last(), 9.0f, glowPaint)

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
            color = lineColor
        }
        canvas.drawCircle(xs.last(), ys.last(), 4.8f, ringPaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = lineColor
        }
        canvas.drawCircle(xs.last(), ys.last(), 2.4f, dotPaint)
    }
}
