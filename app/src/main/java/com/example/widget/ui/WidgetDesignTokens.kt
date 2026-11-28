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
    val isDark: Boolean,
    val isGlass: Boolean,
    @DrawableRes val cardBgDrawable: Int,
    @DrawableRes val appLogoDrawable: Int,
    @DrawableRes val refreshIconDrawable: Int,
    @DrawableRes val refreshButtonBgDrawable: Int,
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
                isDark = false,
                isGlass = false,
                cardBgDrawable = R.drawable.bg_widget_light_card,
                appLogoDrawable = R.drawable.ic_daraei_mark_light,
                refreshIconDrawable = R.drawable.ic_widget_refresh_light,
                refreshButtonBgDrawable = R.drawable.bg_widget_refresh_light,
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
                isDark = true,
                isGlass = false,
                cardBgDrawable = if (isSingleCard) {
                    R.drawable.bg_widget_dark_single_card
                } else {
                    R.drawable.bg_widget_dark_card
                },
                appLogoDrawable = R.drawable.ic_daraei_mark_dark,
                refreshIconDrawable = R.drawable.ic_widget_refresh_dark,
                refreshButtonBgDrawable = R.drawable.bg_widget_refresh_dark,
                rowBgColor = ColorProvider(Color(0xFF232833)),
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
                val darkGlass = isSystemDark(context)
                WidgetPalette(
                    themeStyle = style,
                    isDark = darkGlass,
                    isGlass = true,
                    cardBgDrawable = R.drawable.bg_widget_liquid_glass,
                    appLogoDrawable = if (darkGlass) R.drawable.ic_daraei_mark_dark else R.drawable.ic_daraei_mark_light,
                    refreshIconDrawable = if (darkGlass) R.drawable.ic_widget_refresh_dark else R.drawable.ic_widget_refresh_light,
                    refreshButtonBgDrawable = if (darkGlass) {
                        R.drawable.bg_widget_refresh_glass_dark
                    } else {
                        R.drawable.bg_widget_refresh_glass_light
                    },
                    rowBgColor = ColorProvider(if (darkGlass) Color(0x29FFFFFF) else Color(0x66FFFFFF)),
                    rowBgDrawable = R.drawable.bg_widget_liquid_glass_row,
                    divider = ColorProvider(if (darkGlass) Color(0x2BFFFFFF) else Color(0x260F172A)),
                    dividerArgb = if (darkGlass) 0x2BFFFFFF else 0x260F172A,
                    textPrimaryArgb = if (darkGlass) 0xFFFFFFFF.toInt() else 0xFF0B1220.toInt(),
                    textSecondaryArgb = if (darkGlass) 0xFFCBD5E1.toInt() else 0xFF334155.toInt(),
                    positiveGreenArgb = if (darkGlass) 0xFF4ADE80.toInt() else 0xFF047857.toInt(),
                    negativeRedArgb = if (darkGlass) 0xFFFB7185.toInt() else 0xFFBE123C.toInt(),
                    pillPositiveFillArgb = if (darkGlass) 0x3310B981 else 0x2910B981,
                    pillPositiveStrokeArgb = if (darkGlass) 0x664ADE80 else 0x59059669,
                    pillNegativeFillArgb = if (darkGlass) 0x33F43F5E else 0x29EF4444,
                    pillNegativeStrokeArgb = if (darkGlass) 0x66FB7185 else 0x59DC2626,
                    offlineBadgeBgArgb = if (darkGlass) 0xCC451A03.toInt() else 0xD9FEF3C7.toInt(),
                    offlineBadgeTextArgb = if (darkGlass) 0xFFFBBF24.toInt() else 0xFF92400E.toInt(),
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
