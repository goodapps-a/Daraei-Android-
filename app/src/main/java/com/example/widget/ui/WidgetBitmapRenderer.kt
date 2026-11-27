package com.example.widget.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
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

/**
 * High-DPI Canvas/Bitmap widget renderer using the authentic bundled Vazirmatn TTF weights
 * (Regular 400, Medium 500, SemiBold 600, Bold 700, ExtraBold 800, Black 900) and exact GitHub
 * repository icons (`WidgetIconCache.resolveSiteIconBitmap`).
 *
 * Rendering widget typography and vector/flag/crypto icons via Canvas guarantees:
 * 1) Zero `RemoteViews` `InflateException` crashes (never inflates forbidden `<View>` tags).
 * 2) 100% authentic Vazirmatn 400–900 font weights on Xiaomi MIUI/HyperOS, Samsung OneUI, and
 *    stock Android launchers (bypassing launchers that ignore `@font/` in third-party RemoteViews).
 * 3) Exact visual parity with `#featuredGrid .market-card` and list/portfolio cards on the live site.
 */
internal object WidgetBitmapRenderer {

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

    /**
     * Renders the 2x2 Square Single Asset Widget ("تک ارز") matching `#featuredGrid .market-card`
     * from `src/index.html`:
     * - Top-right: 36dp circular real flag / gold bar / coin / crypto icon
     * - Top-left of icon (right-aligned): Persian name (Vazirmatn Black 900) + Symbol (Regular 400)
     * - Middle-right: Hero price (Vazirmatn Black 900) + Unit (SemiBold 600)
     * - Bottom-left: Glowing smooth 1D sparkline + terminal dot (or update timestamp)
     * - Bottom-right: Bordered rounded `%` change pill (ExtraBold 800)
     */
    fun renderSingleAssetCard(
        context: Context,
        asset: WatchlistItem,
        currencyUnit: CurrencyUnit,
        palette: WidgetPalette,
        lastUpdatedEpochMillis: Long,
    ): Bitmap {
        val w = 540
        val h = 540
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val f = fonts(context)

        val pad = 42f
        val iconSize = 104
        val iconLeft = w - pad - iconSize
        val iconTop = pad + 4f

        // 1. Top-right exact site icon
        val iconBmp = WidgetIconCache.resolveSiteIconBitmap(
            context = context,
            id = asset.id,
            symbol = asset.symbol,
            name = asset.name,
            category = asset.category,
            sizePx = iconSize,
        )
        canvas.drawBitmap(iconBmp, iconLeft, iconTop, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        // 2. Top right-aligned asset name (Black 900) + symbol (Regular 400) to the left of icon
        val textRight = iconLeft - 24f
        val maxNameWidth = (textRight - pad).coerceAtLeast(140f)

        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = 40f
            textAlign = Paint.Align.RIGHT
        }
        val ellipsizedName = TextUtils.ellipsize(asset.name, namePaint, maxNameWidth, TextUtils.TruncateAt.END).toString()
        canvas.drawText(ellipsizedName, textRight, pad + 46f, namePaint)

        val symPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.regular
            color = palette.textSecondaryArgb
            textSize = 30f
            textAlign = Paint.Align.RIGHT
        }
        val showSym = asset.symbol.isNotBlank() && !asset.symbol.equals(asset.name, ignoreCase = true)
        if (showSym) {
            val ellipsizedSym = TextUtils.ellipsize(asset.symbol, symPaint, maxNameWidth, TextUtils.TruncateAt.END).toString()
            canvas.drawText(ellipsizedSym, textRight, pad + 94f, symPaint)
        }

        // 3. Middle right-aligned Hero Price (Black 900) + Unit below (SemiBold 600)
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

        val priceMaxWidth = w - (pad * 2f)
        val pricePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = 72f
            textAlign = Paint.Align.RIGHT
        }
        // Auto-fit very long numbers cleanly so nothing ever clips
        while (pricePaint.measureText(priceNumberOnly) > priceMaxWidth && pricePaint.textSize > 38f) {
            pricePaint.textSize -= 2f
        }
        canvas.drawText(priceNumberOnly, w - pad, 306f, pricePaint)

        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.semibold
            color = palette.textSecondaryArgb
            textSize = 32f
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(unitLabel, w - pad, 358f, unitPaint)

        // 4. Bottom-right bordered % change pill (ExtraBold 800)
        val isPositive = asset.changePercent >= 0.0
        val changeColor = if (isPositive) palette.positiveGreenArgb else palette.negativeRedArgb
        val pillFill = if (isPositive) palette.pillPositiveFillArgb else palette.pillNegativeFillArgb
        val pillStroke = if (isPositive) palette.pillPositiveStrokeArgb else palette.pillNegativeStrokeArgb
        val percentText = PortfolioCalculator.formatPercent(asset.changePercent)

        val pillTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = changeColor
            textSize = 34f
            textAlign = Paint.Align.CENTER
        }
        val pillTextW = pillTextPaint.measureText(percentText)
        val pillW = (pillTextW + 52f).coerceIn(146f, 236f)
        val pillH = 74f
        val pillRect = RectF(w - pad - pillW, h - pad - pillH, w - pad, h - pad)

        val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = pillFill
        }
        val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
            color = pillStroke
        }
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillFillPaint)
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillStrokePaint)

        val fm = pillTextPaint.fontMetrics
        val pillBaseline = pillRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(percentText, pillRect.centerX(), pillBaseline, pillTextPaint)

        // 5. Bottom-left smooth glowing 1D sparkline (or update timestamp)
        val sparkRect = RectF(pad, h - pad - 80f, pillRect.left - 24f, h - pad - 6f)
        if (asset.sparkline.size >= 2 && sparkRect.width() > 40f) {
            drawSparkline(
                canvas = canvas,
                bounds = sparkRect,
                points = asset.sparkline,
                lineColor = if (isPositive) 0xFF10B981.toInt() else 0xFFF43F5E.toInt(),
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
                textAlign = Paint.Align.LEFT
            }
            canvas.drawText(timeText, pad, pillRect.centerY() + 10f, timePaint)
        }

        return bmp
    }

    /**
     * Renders the unified asset row used identically by BOTH "ارزهای منتخب" (`WatchlistWidget`)
     * AND "ارزهای دلخواه" (`CustomWatchlistWidget`):
     * Left: real site icon -> Middle: Bold 700 Persian Name + Regular 400 Symbol ->
     * Right: Black 900 Price + SemiBold 600 Unit stacked cleanly over ExtraBold 800 % Change.
     */
    fun renderAssetListRow(
        context: Context,
        item: WatchlistItem,
        currencyUnit: CurrencyUnit,
        unitShort: String,
        palette: WidgetPalette,
        drawBottomDivider: Boolean = true,
    ): Bitmap {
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

        return renderUnifiedRowCanvas(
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
    }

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
    ): Bitmap {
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

        return renderUnifiedRowCanvas(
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
        )
    }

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
    ): Bitmap {
        val w = 960
        val h = 152
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val f = fonts(context)

        val padX = 16f
        val iconSize = 96
        val iconTop = (h - iconSize) / 2f

        // 1. Left: Exact site circular icon
        val iconBmp = WidgetIconCache.resolveSiteIconBitmap(
            context = context,
            id = id,
            symbol = symbol,
            name = name,
            category = category,
            sizePx = iconSize,
        )
        canvas.drawBitmap(iconBmp, padX, iconTop, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        // 2. Right: Price (Black 900) + Unit (SemiBold 600) on top line, % change (ExtraBold 800) below
        val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.semibold
            color = palette.textSecondaryArgb
            textSize = 30f
            textAlign = Paint.Align.RIGHT
        }
        val pricePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = 42f
            textAlign = Paint.Align.RIGHT
        }
        val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = percentColorArgb
            textSize = 33f
            textAlign = Paint.Align.RIGHT
        }

        val rightEdge = w - padX
        val unitWidth = if (unitText.isNotEmpty()) unitPaint.measureText(unitText) + 10f else 0f
        if (unitText.isNotEmpty()) {
            canvas.drawText(unitText, rightEdge, 68f, unitPaint)
        }
        val priceRight = rightEdge - unitWidth
        canvas.drawText(priceText, priceRight, 68f, pricePaint)
        canvas.drawText(percentText, rightEdge, 118f, pctPaint)

        val rightColWidth = maxOf(
            pricePaint.measureText(priceText) + unitWidth,
            pctPaint.measureText(percentText),
        )

        // 3. Middle: Persian asset name (Bold 700) + Symbol (Regular 400) right next to icon
        val nameLeft = padX + iconSize + 24f
        val maxMiddleWidth = (rightEdge - rightColWidth - 28f - nameLeft).coerceAtLeast(120f)
        val showSymbol = symbol.isNotBlank() && !symbol.equals(name, ignoreCase = true)

        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.bold
            color = palette.textPrimaryArgb
            textSize = 38f
            textAlign = Paint.Align.LEFT
        }
        val ellipsizedName = TextUtils.ellipsize(name, namePaint, maxMiddleWidth, TextUtils.TruncateAt.END).toString()

        if (showSymbol) {
            canvas.drawText(ellipsizedName, nameLeft, 68f, namePaint)
            val symPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.regular
                color = palette.textSecondaryArgb
                textSize = 28f
                textAlign = Paint.Align.LEFT
            }
            val ellipsizedSym = TextUtils.ellipsize(symbol, symPaint, maxMiddleWidth, TextUtils.TruncateAt.END).toString()
            canvas.drawText(ellipsizedSym, nameLeft, 114f, symPaint)
        } else {
            val fm = namePaint.fontMetrics
            val cy = h / 2f - (fm.ascent + fm.descent) / 2f
            canvas.drawText(ellipsizedName, nameLeft, cy, namePaint)
        }

        // 4. Crisp hairline divider drawn directly on Canvas (no forbidden `<View>` in RemoteViews!)
        if (drawBottomDivider) {
            val divPaint = Paint().apply {
                color = palette.dividerArgb
                strokeWidth = 2.5f
            }
            canvas.drawLine(padX, h - 2f, w - padX, h - 2f, divPaint)
        }

        return bmp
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
    ): Bitmap {
        val w = 720
        val h = 112
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val f = fonts(context)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = palette.textPrimaryArgb
            textSize = 42f
            textAlign = Paint.Align.RIGHT
        }
        val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.regular
            color = palette.textSecondaryArgb
            textSize = 28f
            textAlign = Paint.Align.RIGHT
        }

        canvas.drawText(title, w - 8f, 50f, titlePaint)
        canvas.drawText(subtitle, w - 8f, 94f, subPaint)

        if (!offlineLabel.isNullOrBlank()) {
            val badgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.semibold
                color = palette.offlineBadgeTextArgb
                textSize = 26f
                textAlign = Paint.Align.CENTER
            }
            val bw = badgeTextPaint.measureText(offlineLabel) + 34f
            val bh = 46f
            val rect = RectF(8f, (h - bh) / 2f, 8f + bw, (h + bh) / 2f)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.offlineBadgeBgArgb
            }
            canvas.drawRoundRect(rect, bh / 2f, bh / 2f, bgPaint)
            val fm = badgeTextPaint.fontMetrics
            canvas.drawText(offlineLabel, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, badgeTextPaint)
        }

        return bmp
    }

    /**
     * Renders the Portfolio Widget hero summary header matching the site & user's design:
     * Left: Label ("پرتفوی") + Black 900 total value + unit
     * Right: ExtraBold 800 `↑ +13.00%` + Regular 400 P&L delta + timestamp
     */
    fun renderPortfolioHeroHeader(
        context: Context,
        headerLabel: String,
        totalValueNumber: String,
        unitShort: String,
        pnlPercentText: String,
        pnlAmountText: String,
        updatedTime: String,
        isProfit: Boolean,
        privacyMode: Boolean,
        offlineLabel: String?,
        palette: WidgetPalette,
    ): Bitmap {
        val w = 840
        val h = 156
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val f = fonts(context)

        val padX = 12f

        // Top-left label ("پرتفوی" + optional offline badge)
        val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.semibold
            color = palette.textSecondaryArgb
            textSize = 32f
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(headerLabel, padX, 44f, labelPaint)

        if (!offlineLabel.isNullOrBlank()) {
            val lblW = labelPaint.measureText(headerLabel)
            val bPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.semibold
                color = palette.offlineBadgeTextArgb
                textSize = 24f
                textAlign = Paint.Align.CENTER
            }
            val bw = bPaint.measureText(offlineLabel) + 28f
            val bh = 38f
            val rect = RectF(padX + lblW + 16f, 14f, padX + lblW + 16f + bw, 14f + bh)
            canvas.drawRoundRect(rect, bh / 2f, bh / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.offlineBadgeBgArgb
            })
            val fm = bPaint.fontMetrics
            canvas.drawText(offlineLabel, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, bPaint)
        }

        // Bottom-left hero total portfolio value (Black 900) + short unit (Medium 500)
        val totalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.black
            color = palette.textPrimaryArgb
            textSize = 58f
            textAlign = Paint.Align.LEFT
        }
        while (totalPaint.measureText(totalValueNumber) > 490f && totalPaint.textSize > 34f) {
            totalPaint.textSize -= 2f
        }
        canvas.drawText(totalValueNumber, padX, 124f, totalPaint)
        if (!privacyMode && unitShort.isNotEmpty()) {
            val totalW = totalPaint.measureText(totalValueNumber)
            val unitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = f.medium
                color = palette.textSecondaryArgb
                textSize = 32f
                textAlign = Paint.Align.LEFT
            }
            canvas.drawText(unitShort, padX + totalW + 10f, 122f, unitPaint)
        }

        // Right column: Crisp vector arrow + % P&L (ExtraBold 800) stacked over P&L amount + update time
        val pnlColor = when {
            privacyMode -> palette.textPrimaryArgb
            isProfit -> palette.positiveGreenArgb
            else -> palette.negativeRedArgb
        }
        val pctDisplay = if (privacyMode) pnlPercentText else "\u200E$pnlPercentText"
        val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.extrabold
            color = pnlColor
            textSize = 44f
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(pctDisplay, w - padX, 62f, pctPaint)

        if (!privacyMode) {
            val pctW = pctPaint.measureText(pctDisplay)
            val cx = w - padX - pctW - 22f
            val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = pnlColor
                style = Paint.Style.STROKE
                strokeWidth = 4.5f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            if (isProfit) {
                canvas.drawLine(cx, 32f, cx, 62f, arrowPaint)
                canvas.drawLine(cx - 10f, 42f, cx, 32f, arrowPaint)
                canvas.drawLine(cx + 10f, 42f, cx, 32f, arrowPaint)
            } else {
                canvas.drawLine(cx, 32f, cx, 62f, arrowPaint)
                canvas.drawLine(cx - 10f, 52f, cx, 62f, arrowPaint)
                canvas.drawLine(cx + 10f, 52f, cx, 62f, arrowPaint)
            }
        }

        val metaText = if (privacyMode) updatedTime else "\u200E$pnlAmountText  •  $updatedTime"
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.regular
            color = palette.textSecondaryArgb
            textSize = 27f
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(metaText, w - padX, 114f, metaPaint)

        return bmp
    }

    /**
     * Renders centered multiline Vazirmatn Medium text for empty / login / offline states.
     */
    fun renderCenteredMessage(
        context: Context,
        message: String,
        palette: WidgetPalette,
    ): Bitmap {
        val w = 720
        val h = 180
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val f = fonts(context)

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = f.medium
            color = palette.textSecondaryArgb
            textSize = 34f
            textAlign = Paint.Align.CENTER
        }
        val words = message.split(" ")
        val lines = mutableListOf<String>()
        var current = ""
        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= w - 64f) {
                current = candidate
            } else {
                if (current.isNotEmpty()) lines += current
                current = word
            }
        }
        if (current.isNotEmpty()) lines += current

        val lineHeight = 48f
        val totalHeight = lines.size * lineHeight
        var y = (h - totalHeight) / 2f + 34f
        for (line in lines) {
            canvas.drawText(line, w / 2f, y, paint)
            y += lineHeight
        }
        return bmp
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

        val padX = 10f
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

        val linePath = Path().apply {
            moveTo(xs[0], ys[0])
            for (i in 1 until points.size) {
                val midX = (xs[i - 1] + xs[i]) / 2f
                val midY = (ys[i - 1] + ys[i]) / 2f
                quadTo(xs[i - 1], ys[i - 1], midX, midY)
            }
            lineTo(xs.last(), ys.last())
        }

        val fillPath = Path(linePath).apply {
            lineTo(xs.last(), bounds.bottom)
            lineTo(xs[0], bounds.bottom)
            close()
        }

        val topAlpha = (lineColor and 0x00FFFFFF) or 0x45000000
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
            strokeWidth = 5.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(linePath, strokePaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = lineColor
        }
        canvas.drawCircle(xs.last(), ys.last(), 8.5f, dotPaint)
    }
}
