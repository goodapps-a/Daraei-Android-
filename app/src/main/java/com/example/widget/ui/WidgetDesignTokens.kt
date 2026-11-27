package com.example.widget.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.unit.ColorProvider
import com.example.MainActivity
import com.example.R
import com.example.widget.model.WidgetThemeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object WidgetStateKeys {
    val THEME_STYLE = stringPreferencesKey("widget_theme_style")
    val SINGLE_ASSET_ID = stringPreferencesKey("widget_single_asset_id")
    val CUSTOM_ASSET_IDS = stringPreferencesKey("widget_custom_asset_ids")
    val UPDATED_NONCE = longPreferencesKey("widget_updated_nonce")
}

/**
 * Process-scoped updater so widget configuration activities can push a post-bind update right after
 * `setResult(RESULT_OK)` + `finish()`, eliminating the brief empty state on newly placed widgets.
 */
internal object WidgetUpdateDispatcher {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun schedulePostConfigRefresh(context: Context, widget: GlanceAppWidget) {
        val appContext = context.applicationContext
        appScope.launch {
            runCatching { widget.updateAll(appContext) }
            delay(250L)
            runCatching { widget.updateAll(appContext) }
            delay(900L)
            runCatching { widget.updateAll(appContext) }
        }
    }
}

internal data class WidgetPalette(
    val themeStyle: WidgetThemeStyle,
    @DrawableRes val cardBgDrawable: Int,
    val rowBgColor: ColorProvider,
    @DrawableRes val rowBgDrawable: Int?,
    val divider: ColorProvider,
    @ColorInt val dividerArgb: Int,
    @ColorInt val textPrimaryArgb: Int,
    @ColorInt val textSecondaryArgb: Int,
    @ColorInt val positiveGreenArgb: Int,
    @ColorInt val negativeRedArgb: Int,
    @ColorInt val pillPositiveFillArgb: Int,
    @ColorInt val pillPositiveStrokeArgb: Int,
    @ColorInt val pillNegativeFillArgb: Int,
    @ColorInt val pillNegativeStrokeArgb: Int,
    @ColorInt val offlineBadgeBgArgb: Int,
    @ColorInt val offlineBadgeTextArgb: Int,
)

internal object WidgetThemePalettes {

    fun isSystemDark(context: Context): Boolean {
        return (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    fun forStyle(
        context: Context,
        style: WidgetThemeStyle,
        isSingleCard: Boolean = false,
    ): WidgetPalette {
        val effectiveStyle = when (style) {
            WidgetThemeStyle.SYSTEM -> if (isSystemDark(context)) WidgetThemeStyle.DARK else WidgetThemeStyle.LIGHT
            else -> style
        }

        return when (effectiveStyle) {
            WidgetThemeStyle.LIGHT -> WidgetPalette(
                themeStyle = style,
                cardBgDrawable = R.drawable.bg_widget_light_card,
                rowBgColor = ColorProvider(Color(0xFFF1F5F9)),
                rowBgDrawable = null,
                divider = ColorProvider(Color(0xFFE2E8F0)),
                dividerArgb = 0xFFE2E8F0.toInt(),
                textPrimaryArgb = 0xFF0F172A.toInt(),
                textSecondaryArgb = 0xFF64748B.toInt(),
                positiveGreenArgb = 0xFF059669.toInt(),
                negativeRedArgb = 0xFFDC2626.toInt(),
                pillPositiveFillArgb = 0x1F10B981,
                pillPositiveStrokeArgb = 0x4D10B981,
                pillNegativeFillArgb = 0x1FEF4444,
                pillNegativeStrokeArgb = 0x4DEF4444,
                offlineBadgeBgArgb = 0xFFFEF3C7.toInt(),
                offlineBadgeTextArgb = 0xFFB45309.toInt(),
            )

            WidgetThemeStyle.DARK -> WidgetPalette(
                themeStyle = style,
                cardBgDrawable = if (isSingleCard) {
                    R.drawable.bg_widget_dark_single_card
                } else {
                    R.drawable.bg_widget_dark_card
                },
                rowBgColor = ColorProvider(Color(0xFF1F232B)),
                rowBgDrawable = null,
                divider = ColorProvider(Color(0xFF2A2E37)),
                dividerArgb = 0xFF2A2E37.toInt(),
                textPrimaryArgb = 0xFFF8FAFC.toInt(),
                textSecondaryArgb = 0xFF94A3B8.toInt(),
                positiveGreenArgb = 0xFF4ADE80.toInt(),
                negativeRedArgb = 0xFFFB7185.toInt(),
                pillPositiveFillArgb = 0x2610B981,
                pillPositiveStrokeArgb = 0x5510B981,
                pillNegativeFillArgb = 0x2BF43F5E,
                pillNegativeStrokeArgb = 0x59F43F5E,
                offlineBadgeBgArgb = 0xFF451A03.toInt(),
                offlineBadgeTextArgb = 0xFFFBBF24.toInt(),
            )

            WidgetThemeStyle.LIQUID_GLASS -> {
                val darkWallpaper = isSystemDark(context)
                WidgetPalette(
                    themeStyle = style,
                    cardBgDrawable = R.drawable.bg_widget_liquid_glass,
                    rowBgColor = ColorProvider(if (darkWallpaper) Color(0x66243045) else Color(0x80FFFFFF)),
                    rowBgDrawable = R.drawable.bg_widget_liquid_glass_row,
                    divider = ColorProvider(if (darkWallpaper) Color(0x45FFFFFF) else Color(0x330F172A)),
                    dividerArgb = if (darkWallpaper) 0x45FFFFFF else 0x330F172A,
                    textPrimaryArgb = if (darkWallpaper) 0xFFF8FAFC.toInt() else 0xFF0F172A.toInt(),
                    textSecondaryArgb = if (darkWallpaper) 0xFFCBD5E1.toInt() else 0xFF475569.toInt(),
                    positiveGreenArgb = if (darkWallpaper) 0xFF4ADE80.toInt() else 0xFF047857.toInt(),
                    negativeRedArgb = if (darkWallpaper) 0xFFFB7185.toInt() else 0xFFDC2626.toInt(),
                    pillPositiveFillArgb = 0x3310B981,
                    pillPositiveStrokeArgb = 0x6610B981,
                    pillNegativeFillArgb = 0x33F43F5E,
                    pillNegativeStrokeArgb = 0x66F43F5E,
                    offlineBadgeBgArgb = 0xCCFEF3C7.toInt(),
                    offlineBadgeTextArgb = 0xFF92400E.toInt(),
                )
            }

            WidgetThemeStyle.SYSTEM -> error("Unreachable after resolving SYSTEM")
        }
    }
}

internal fun GlanceModifier.applyCardBackground(palette: WidgetPalette): GlanceModifier {
    return this.background(ImageProvider(palette.cardBgDrawable))
}

internal fun GlanceModifier.applyRowBackground(palette: WidgetPalette): GlanceModifier {
    val drawable = palette.rowBgDrawable
    return if (drawable != null) {
        this.background(ImageProvider(drawable))
    } else {
        this.background(palette.rowBgColor).cornerRadius(12.dp)
    }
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
