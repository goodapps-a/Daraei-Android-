package com.example.widget.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.annotation.ColorInt

/**
 * Renders a lightweight mini sparkline bitmap (with glowing endpoint dot) matching the
 * Single Asset card aesthetic from the Daraei PWA.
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
        val range = (maxVal - minVal).takeIf { it > 0.0 } ?: 1.0

        val padX = 10f
        val padY = 10f
        val usableW = (widthPx - padX * 2f).coerceAtLeast(1f)
        val usableH = (heightPx - padY * 2f).coerceAtLeast(1f)

        val path = Path()
        var lastX = padX
        var lastY = heightPx / 2f

        validPoints.forEachIndexed { index, value ->
            val x = padX + (index.toFloat() / (validPoints.size - 1).toFloat()) * usableW
            val normalized = ((value - minVal) / range).toFloat()
            val y = (heightPx - padY) - (normalized * usableH)
            if (index == 0) {
                path.moveTo(x, y)
            } else {
                path.lineTo(x, y)
            }
            lastX = x
            lastY = y
        }

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, strokePaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(lastX, lastY, 5.5f, dotPaint)

        return bitmap
    }
}
