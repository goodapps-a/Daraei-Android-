package com.example.widget.ui

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.glance.color.ColorProvider
import com.example.MainActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object WidgetColors {
    val cardBackground = ColorProvider(
        day = Color(0xFFFFFFFF),
        night = Color(0xFF111827),
    )
    val rowSurface = ColorProvider(
        day = Color(0xFFF8FAFC),
        night = Color(0xFF1F2937),
    )
    val summarySurface = ColorProvider(
        day = Color(0xFFF1F5F9),
        night = Color(0xFF1E293B),
    )
    val textPrimary = ColorProvider(
        day = Color(0xFF0F172A),
        night = Color(0xFFF8FAFC),
    )
    val textSecondary = ColorProvider(
        day = Color(0xFF64748B),
        night = Color(0xFF94A3B8),
    )
    val positiveGreen = ColorProvider(
        day = Color(0xFF059669),
        night = Color(0xFF34D399),
    )
    val negativeRed = ColorProvider(
        day = Color(0xFFDC2626),
        night = Color(0xFFF87171),
    )
    val offlineBadgeBg = ColorProvider(
        day = Color(0xFFFEF3C7),
        night = Color(0xFF451A03),
    )
    val offlineBadgeText = ColorProvider(
        day = Color(0xFFB45309),
        night = Color(0xFFFBBF24),
    )
}

internal fun createOpenAppIntent(context: Context, targetPath: String): Intent {
    return Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        putExtra(MainActivity.EXTRA_TARGET_PATH, targetPath)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
}

internal fun formatUpdateTime(epochMillis: Long, neverText: String): String {
    if (epochMillis <= 0L) return neverText
    val formatter = SimpleDateFormat("HH:mm", Locale.US)
    return formatter.format(Date(epochMillis))
}
