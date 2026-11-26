package com.example.widget.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.appwidget.AndroidRemoteViews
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

internal enum class VazirmatnWeight {
    REGULAR,
    MEDIUM,
    SEMIBOLD,
    BOLD,
    EXTRABOLD,
}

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
    val pillPositiveBg: ColorProvider,
    val pillNegativeBg: ColorProvider,
    val offlineBadgeBg: ColorProvider,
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
                pillPositiveBg = ColorProvider(Color(0x1F10B981)),
                pillNegativeBg = ColorProvider(Color(0x1FEF4444)),
                offlineBadgeBg = ColorProvider(Color(0xFFFEF3C7)),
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
                negativeRedArgb = 0xFFF43F5E.toInt(),
                pillPositiveBg = ColorProvider(Color(0x2E10B981)),
                pillNegativeBg = ColorProvider(Color(0x33F43F5E)),
                offlineBadgeBg = ColorProvider(Color(0xFF451A03)),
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
                    dividerArgb = if (darkWallpaper) 0x45FFFFFF.toInt() else 0x330F172A.toInt(),
                    textPrimaryArgb = if (darkWallpaper) 0xFFF8FAFC.toInt() else 0xFF0F172A.toInt(),
                    textSecondaryArgb = if (darkWallpaper) 0xFFCBD5E1.toInt() else 0xFF475569.toInt(),
                    positiveGreenArgb = if (darkWallpaper) 0xFF4ADE80.toInt() else 0xFF047857.toInt(),
                    negativeRedArgb = if (darkWallpaper) 0xFFFB7185.toInt() else 0xFFDC2626.toInt(),
                    pillPositiveBg = ColorProvider(Color(0x3D10B981)),
                    pillNegativeBg = ColorProvider(Color(0x3DF43F5E)),
                    offlineBadgeBg = ColorProvider(Color(0xCCFEF3C7)),
                    offlineBadgeTextArgb = 0xFF92400E.toInt(),
                )
            }

            WidgetThemeStyle.SYSTEM -> error("Unreachable after resolving SYSTEM")
        }
    }
}

/**
 * Renders text inside Jetpack Glance widgets with the exact Vazirmatn font weight file
 * (Regular 400, Medium 500, SemiBold 600, Bold 700, ExtraBold 800) matching the Daraei website.
 */
@Composable
internal fun VazirmatnWidgetText(
    context: Context,
    text: String,
    @ColorInt colorArgb: Int,
    sizeSp: Float,
    weight: VazirmatnWeight = VazirmatnWeight.REGULAR,
    multiline: Boolean = false,
    modifier: GlanceModifier = GlanceModifier,
) {
    val layoutRes = when {
        multiline -> R.layout.widget_vazirmatn_text_multiline
        weight == VazirmatnWeight.EXTRABOLD -> R.layout.widget_vazirmatn_text_extrabold
        weight == VazirmatnWeight.BOLD -> R.layout.widget_vazirmatn_text_bold
        weight == VazirmatnWeight.SEMIBOLD -> R.layout.widget_vazirmatn_text_semibold
        weight == VazirmatnWeight.MEDIUM -> R.layout.widget_vazirmatn_text_medium
        else -> R.layout.widget_vazirmatn_text
    }
    val rv = RemoteViews(context.packageName, layoutRes).apply {
        setTextViewText(R.id.widget_vazirmatn_text, text)
        setTextColor(R.id.widget_vazirmatn_text, colorArgb)
        setTextViewTextSize(R.id.widget_vazirmatn_text, TypedValue.COMPLEX_UNIT_SP, sizeSp)
    }
    AndroidRemoteViews(remoteViews = rv, modifier = modifier)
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
