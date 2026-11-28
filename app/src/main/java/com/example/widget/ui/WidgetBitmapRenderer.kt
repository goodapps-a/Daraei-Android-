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

        val pad = 42f
        val iconSize = 104
        val iconLeft = logicalW - pad - iconSize
        val iconTop = pad + 4f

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

        // 2. Top right-aligned Persian name (Black 900, RTL) + symbol (Regular 400, LTR)
        val textRight = iconLeft - 22f
        val maxNameWidth = (textRight - pad).coerceAtLeast(140f)

        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = 40f
        }.also { applyGlassLegibility(it, palette) }
        drawShapedSingleLine(
            canvas = canvas,
            text = rtlBidiFormatter.unicodeWrap(asset.name, TextDirectionHeuristics.RTL),
            paint = namePaint,
            left = pad,
            width = maxNameWidth,
            centerY = pad + 32f,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            direction = TextDirectionHeuristics.RTL,
        )

        val showSym = asset.symbol.isNotBlank() && !asset.symbol.equals(asset.name, ignoreCase = true)
        if (showSym) {
            val symPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.regular
                color = palette.textSecondaryArgb
                textSize = 30f
            }.also { applyGlassLegibility(it, palette) }
            drawShapedSingleLine(
                canvas = canvas,
                text = asset.symbol,
                paint = symPaint,
                left = pad,
                width = maxNameWidth,
                centerY = pad + 82f,
                alignment = Layout.Alignment.ALIGN_OPPOSITE,
                direction = TextDirectionHeuristics.LTR,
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
            textSize = 72f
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
            centerY = 282f,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.semibold
            color = palette.textSecondaryArgb
            textSize = 32f
        }.also { applyGlassLegibility(it, palette) }
        drawShapedSingleLine(
            canvas = canvas,
            text = unitLabel,
            paint = unitPaint,
            left = pad,
            width = priceMaxWidth,
            centerY = 346f,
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
     * Renders a Portfolio holding row with the exact same visual language & real site icons.
     */
    fun renderPortfolioHoldingRow(
        context: Context,
        holding: PortfolioHoldingComputed,
        currencyUnit: CurrencyUnit,
        unitShort: String,
        privacyMode: Boolean,
        palette: WidgetPalette,
        drawBottomDivider: Boolean = true,
    ): Bitmap = runCatching {
        val valueText = PortfolioCalculator.formatMoney(
            amountInToman = holding.currentValue,
            unit = currencyUnit,
            privacyMode = privacyMode,
            tomanLabel = "",
            rialLabel = "",
        ).trim()
        val percentText = PortfolioCalculator.formatPercent(
            percent = holding.profitLossPercent,
            privacyMode = privacyMode,
        )
        val pnlColor = when {
            privacyMode -> palette.textSecondaryArgb
            holding.profitLossAmount >= 0.0 -> palette.positiveGreenArgb
            else -> palette.negativeRedArgb
        }

        renderUnifiedRowCanvas(
            context = context,
            id = holding.id,
            name = holding.name.ifBlank { holding.symbol },
            symbol = holding.symbol,
            category = null,
            priceText = valueText,
            unitText = if (privacyMode) "" else unitShort,
            percentText = percentText,
            percentColorArgb = pnlColor,
            palette = palette,
            drawBottomDivider = drawBottomDivider,
            largeTypography = true,
        )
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
     * Renders the Portfolio Widget hero summary header with NO top text label — instead displaying
     * a bold, oversized, vertically centered total portfolio value on the left and enlarged P&L %
     * + amount on the right.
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
    ): Bitmap = runCatching {
        val scale = if (supportsSharedBitmaps()) 600f / 840f else 400f / 840f
        val logicalW = 840f
        val logicalH = 176f
        val w = (logicalW * scale).roundToInt()
        val h = (logicalH * scale).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)
        val f = fonts(context)

        val padX = 12f
        val hasOfflinePill = !offlineLabel.isNullOrBlank()

        // Left: Oversized vertically centered total portfolio value (Black 900) + unit (SemiBold)
        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.semibold
            color = palette.textSecondaryArgb
            textSize = 36f
        }.also { applyGlassLegibility(it, palette) }
        val unitReservedW = if (!privacyMode && unitShort.isNotEmpty()) {
            unitPaint.measureText(unitShort) + 14f
        } else {
            0f
        }

        val maxHeroWidth = 486f - unitReservedW
        val totalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = 76f
        }.also { applyGlassLegibility(it, palette) }
        while (totalPaint.measureText(totalValueNumber) > maxHeroWidth && totalPaint.textSize > 42f) {
            totalPaint.textSize -= 2f
        }
        val totalW = totalPaint.measureText(totalValueNumber).coerceAtMost(maxHeroWidth) + 8f
        val heroCenterY = if (hasOfflinePill) 104f else (logicalH / 2f)

        drawShapedSingleLine(
            canvas = canvas,
            text = totalValueNumber,
            paint = totalPaint,
            left = padX,
            width = totalW,
            centerY = heroCenterY,
            alignment = Layout.Alignment.ALIGN_NORMAL,
            direction = TextDirectionHeuristics.LTR,
        )
        if (!privacyMode && unitShort.isNotEmpty()) {
            drawShapedSingleLine(
                canvas = canvas,
                text = unitShort,
                paint = unitPaint,
                left = padX + totalW + 4f,
                width = unitReservedW,
                centerY = heroCenterY + 8f,
                alignment = Layout.Alignment.ALIGN_NORMAL,
                direction = TextDirectionHeuristics.LTR,
            )
        }

        // Only shown when genuinely offline
        if (hasOfflinePill) {
            val badgeText = offlineLabel!!
            val bPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.semibold
                color = palette.offlineBadgeTextArgb
                textSize = 24f
            }
            val bw = bPaint.measureText(badgeText) + 28f
            val bh = 36f
            val rect = RectF(padX, 12f, padX + bw, 12f + bh)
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
                left = rect.left + 4f,
                width = rect.width() - 8f,
                centerY = rect.centerY(),
                alignment = Layout.Alignment.ALIGN_CENTER,
                direction = TextDirectionHeuristics.RTL,
            )
        }

        // Right column: Crisp vector arrow + enlarged % P&L (ExtraBold 800) over P&L amount + time
        val pnlColor = when {
            privacyMode -> palette.textPrimaryArgb
            isProfit -> palette.positiveGreenArgb
            else -> palette.negativeRedArgb
        }
        val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = pnlColor
            textSize = 52f
        }.also { applyGlassLegibility(it, palette) }
        val pctW = pctPaint.measureText(pnlPercentText).coerceAtMost(310f) + 8f
        drawShapedSingleLine(
            canvas = canvas,
            text = pnlPercentText,
            paint = pctPaint,
            left = logicalW - padX - pctW,
            width = pctW,
            centerY = 58f,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        if (!privacyMode) {
            val cx = logicalW - padX - pctW - 18f
            val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = pnlColor
                style = Paint.Style.STROKE
                strokeWidth = 5.0f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            if (isProfit) {
                canvas.drawLine(cx, 40f, cx, 74f, arrowPaint)
                canvas.drawLine(cx - 11f, 51f, cx, 40f, arrowPaint)
                canvas.drawLine(cx + 11f, 51f, cx, 40f, arrowPaint)
            } else {
                canvas.drawLine(cx, 40f, cx, 74f, arrowPaint)
                canvas.drawLine(cx - 11f, 63f, cx, 74f, arrowPaint)
                canvas.drawLine(cx + 11f, 63f, cx, 74f, arrowPaint)
            }
        }

        val metaText = if (privacyMode) updatedTime else "\u200E$pnlAmountText  •  $updatedTime"
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = 31f
        }.also { applyGlassLegibility(it, palette) }
        while (metaPaint.measureText(metaText) > 344f && metaPaint.textSize > 23f) {
            metaPaint.textSize -= 1.5f
        }
        drawShapedSingleLine(
            canvas = canvas,
            text = metaText,
            paint = metaPaint,
            left = logicalW - padX - 348f,
            width = 348f,
            centerY = 124f,
            alignment = Layout.Alignment.ALIGN_OPPOSITE,
            direction = TextDirectionHeuristics.LTR,
        )

        toBinderSafeBitmap(bmp)
    }.getOrElse { safeFallbackBitmap() }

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
