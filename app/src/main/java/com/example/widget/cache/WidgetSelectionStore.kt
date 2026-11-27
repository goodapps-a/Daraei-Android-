package com.example.widget.cache

import android.content.Context
import com.example.config.DaraeiConfig
import com.example.widget.model.WidgetThemeStyle

/**
 * Persists per-instance user selections, widget themes, synced featured asset IDs, and last PWA
 * theme using synchronous `.commit()` writes so Glance providers immediately see updated values.
 */
class WidgetSelectionStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    fun saveWidgetTheme(appWidgetId: Int, themeStyle: WidgetThemeStyle) {
        prefs.edit().putString("$KEY_THEME_PREFIX$appWidgetId", themeStyle.name).commit()
    }

    fun getWidgetTheme(appWidgetId: Int): WidgetThemeStyle {
        val raw = prefs.getString("$KEY_THEME_PREFIX$appWidgetId", WidgetThemeStyle.SYSTEM.name)
        return runCatching { WidgetThemeStyle.valueOf(raw ?: WidgetThemeStyle.SYSTEM.name) }
            .getOrDefault(WidgetThemeStyle.SYSTEM)
    }

    fun removeWidgetTheme(appWidgetId: Int) {
        prefs.edit().remove("$KEY_THEME_PREFIX$appWidgetId").commit()
    }

    fun saveSingleAssetId(appWidgetId: Int, assetId: String) {
        prefs.edit().putString("$KEY_SINGLE_PREFIX$appWidgetId", assetId.trim().lowercase()).commit()
    }

    fun getSingleAssetId(appWidgetId: Int): String? {
        return prefs.getString("$KEY_SINGLE_PREFIX$appWidgetId", null)?.takeIf { it.isNotBlank() }
    }

    fun getAllPinnedSingleAssetIds(): Set<String> {
        return prefs.all.entries
            .filter { it.key.startsWith(KEY_SINGLE_PREFIX) }
            .mapNotNull { (it.value as? String)?.trim()?.lowercase()?.takeIf { id -> id.isNotEmpty() } }
            .toSet()
    }

    fun removeSingleAsset(appWidgetId: Int) {
        prefs.edit()
            .remove("$KEY_SINGLE_PREFIX$appWidgetId")
            .remove("$KEY_THEME_PREFIX$appWidgetId")
            .commit()
    }

    fun saveCustomAssetIds(appWidgetId: Int, assetIds: List<String>) {
        val serialized = assetIds
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(DELIMITER)
        prefs.edit().putString("$KEY_CUSTOM_PREFIX$appWidgetId", serialized).commit()
    }

    fun getCustomAssetIds(appWidgetId: Int): List<String> {
        val raw = prefs.getString("$KEY_CUSTOM_PREFIX$appWidgetId", null) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return raw.split(DELIMITER).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }

    fun removeCustomAssets(appWidgetId: Int) {
        prefs.edit()
            .remove("$KEY_CUSTOM_PREFIX$appWidgetId")
            .remove("$KEY_THEME_PREFIX$appWidgetId")
            .commit()
    }

    fun saveFeaturedAssetIds(assetIds: List<String>, allowEmpty: Boolean = true) {
        val cleaned = assetIds
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (cleaned.isEmpty() && !allowEmpty) return
        val serialized = cleaned.joinToString(DELIMITER)
        prefs.edit()
            .putString(KEY_FEATURED_IDS, serialized)
            .putBoolean(KEY_FEATURED_EXPLICITLY_SET, true)
            .commit()
    }

    fun isFeaturedExplicitlySet(): Boolean {
        return prefs.getBoolean(KEY_FEATURED_EXPLICITLY_SET, false)
    }

    fun getFeaturedAssetIds(): List<String> {
        val explicitlySet = prefs.getBoolean(KEY_FEATURED_EXPLICITLY_SET, false)
        val raw = prefs.getString(KEY_FEATURED_IDS, null)
        if (explicitlySet) {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(DELIMITER).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        }
        if (raw.isNullOrBlank()) return DaraeiConfig.DEFAULT_FEATURED_IDS
        val parsed = raw.split(DELIMITER).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return parsed.ifEmpty { DaraeiConfig.DEFAULT_FEATURED_IDS }
    }

    fun saveLastPwaDarkMode(isDark: Boolean) {
        prefs.edit().putBoolean(KEY_LAST_PWA_DARK, isDark).commit()
    }

    fun getLastPwaDarkMode(): Boolean? {
        return if (prefs.contains(KEY_LAST_PWA_DARK)) {
            prefs.getBoolean(KEY_LAST_PWA_DARK, false)
        } else {
            null
        }
    }

    fun saveLastSystemDarkMode(isDark: Boolean) {
        prefs.edit().putBoolean(KEY_LAST_SYSTEM_DARK, isDark).commit()
    }

    fun getLastSystemDarkMode(): Boolean? {
        return if (prefs.contains(KEY_LAST_SYSTEM_DARK)) {
            prefs.getBoolean(KEY_LAST_SYSTEM_DARK, false)
        } else {
            null
        }
    }

    companion object {
        private const val PREFS_NAME = "daraei_widget_selection_prefs"
        private const val KEY_THEME_PREFIX = "widget_theme_"
        private const val KEY_SINGLE_PREFIX = "single_asset_"
        private const val KEY_CUSTOM_PREFIX = "custom_assets_"
        private const val KEY_FEATURED_IDS = "featured_asset_ids"
        private const val KEY_FEATURED_EXPLICITLY_SET = "featured_asset_ids_explicit"
        private const val KEY_LAST_PWA_DARK = "last_pwa_dark_mode"
        private const val KEY_LAST_SYSTEM_DARK = "last_system_dark_mode"
        private const val DELIMITER = "\u001F"
    }
}
