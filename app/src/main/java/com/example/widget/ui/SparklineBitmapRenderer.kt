package com.example.widget.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.annotation.ColorInt

/**
 * Renders a crisp, smooth Catmull-Rom mini sparkline bitmap with subtle gradient fill and glowing
 * endpoint dot matching the live Daraei website's `#featuredGrid .market-card` sparkline.
 */
object SparklineBitmapRenderer {

    fun render(
        points: List<Double>,
        @ColorInt lineColor: Int,
        widthPx: Int = 180,
        heightPx: Int = 64,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val validPoints = points.filter { it.isFinite() }
        if (validPoints.size < 2) {
            return bitmap
        }

        val minVal = validPoints.minOrNull() ?: return bitmap
        val maxVal = validPoints.maxOrNull() ?: return bitmap
        val range = (maxVal - minVal).takeIf { it > 1e-12 } ?: 1.0

        val padX = 10f
        val padY = 10f
        val usableW = (widthPx - padX * 2f).coerceAtLeast(1f)
        val usableH = (heightPx - padY * 2f).coerceAtLeast(1f)

        val xs = FloatArray(validPoints.size)
        val ys = FloatArray(validPoints.size)
        val lastIdx = (validPoints.size - 1).coerceAtLeast(1)
        validPoints.forEachIndexed { index, value ->
            xs[index] = padX + (index.toFloat() / lastIdx.toFloat()) * usableW
            val normalized = ((value - minVal) / range).toFloat()
            ys[index] = (heightPx - padY) - (normalized * usableH)
        }

        val linePath = buildSmoothCurvePath(xs, ys, padY, heightPx - padY)

        val fillPath = Path(linePath).apply {
            lineTo(xs.last(), heightPx.toFloat())
            lineTo(xs.first(), heightPx.toFloat())
            close()
        }
        val topAlpha = (lineColor and 0x00FFFFFF) or 0x26000000
        val bottomAlpha = lineColor and 0x00FFFFFF
        canvas.drawPath(
            fillPath,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = LinearGradient(
                    0f,
                    padY,
                    0f,
                    heightPx.toFloat(),
                    topAlpha,
                    bottomAlpha,
                    Shader.TileMode.CLAMP,
                )
            },
        )

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(linePath, strokePaint)

        // Subtle glowing endpoint halo + crisp core dot matching site sparkline
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (lineColor and 0x00FFFFFF) or 0x3D000000
            style = Paint.Style.FILL
        }
        canvas.drawCircle(xs.last(), ys.last(), 7.5f, glowPaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(xs.last(), ys.last(), 3.8f, dotPaint)

        return bitmap
    }

    internal fun buildSmoothCurvePath(
        xs: FloatArray,
        ys: FloatArray,
        minY: Float,
        maxY: Float,
    ): Path {
        val path = Path()
        val n = xs.size
        if (n == 0) return path
        path.moveTo(xs[0], ys[0])
        if (n == 2) {
            path.lineTo(xs[1], ys[1])
            return path
        }
        // Catmull-Rom -> cubic Bezier spline passing accurately through every real price point
        val tension = 0.22f
        for (i in 0 until n - 1) {
            val p0x = xs[(i - 1).coerceAtLeast(0)]
            val p0y = ys[(i - 1).coerceAtLeast(0)]
            val p1x = xs[i]
            val p1y = ys[i]
            val p2x = xs[i + 1]
            val p2y = ys[i + 1]
            val p3x = xs[(i + 2).coerceAtMost(n - 1)]
            val p3y = ys[(i + 2).coerceAtMost(n - 1)]

            val cp1x = p1x + (p2x - p0x) * tension
            val cp1y = (p1y + (p2y - p0y) * tension).coerceIn(minY, maxY)
            val cp2x = p2x - (p3x - p1x) * tension
            val cp2y = (p2y - (p3y - p1y) * tension).coerceIn(minY, maxY)

            path.cubicTo(cp1x, cp1y, cp2x, cp2y, p2x, p2y)
        }
        return path
    }
}
