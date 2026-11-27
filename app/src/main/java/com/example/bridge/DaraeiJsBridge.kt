package com.example.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.config.DaraeiConfig
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.model.CurrencyUnit
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Origin-bound WebMessage bridge for the Daraei Man Android shell.
 *
 * Security invariants:
 * 1) Never registered via `addJavascriptInterface` (only `WebViewCompat.addWebMessageListener`).
 * 2) Rejects every message from subframes (`!isMainFrame`) or any origin other than
 *    [DaraeiConfig.trustedOrigin].
 * 3) Enforces a strict payload size limit and explicit JSON command allowlist.
 * 4) Validates authentication tokens before writing to encrypted storage and never logs them.
 */
class DaraeiJsBridge(
    context: Context,
    private val onThemeUpdate: (bgColorHex: String, isDark: Boolean) -> Unit,
    private val onAuthCleared: () -> Unit = {},
    private val tokenStore: SecureTokenStore = SecureTokenStore(context.applicationContext),
    private val repository: DaraeiWidgetRepository = DaraeiWidgetRepository(context.applicationContext),
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val selectionStore = WidgetSelectionStore(appContext)

    /**
     * Entry point called by `WebViewCompat.addWebMessageListener`.
     * Returns `true` if the message passed all origin, frame, size, and schema checks.
     */
    fun handleWebMessage(
        rawJson: String?,
        sourceOrigin: String?,
        isMainFrame: Boolean,
    ): Boolean {
        if (!isMainFrame) return false
        if (!isTrustedMessageOrigin(sourceOrigin)) return false
        if (rawJson.isNullOrBlank() || rawJson.length > MAX_MESSAGE_CHARS) return false

        val json = runCatching { JSONObject(rawJson) }.getOrNull() ?: return false
        return when (json.optString("type", "").trim()) {
            CMD_SYNC_PWA_STATE -> {
                val authToken = json.optString("authToken", "").trim().takeIf { it.isNotEmpty() }
                val pwaStateJson = json.optString("pwaStateJson", "").takeIf { it.isNotBlank() }
                val explicitLogout = json.optBoolean("explicitLogout", false)
                syncPwaState(authToken, pwaStateJson, explicitLogout)
                true
            }
            CMD_THEME_CHANGED -> {
                val bgHex = json.optString("bgColorHex", "").trim()
                val isDark = json.optBoolean("isDark", false)
                onThemeChanged(bgHex, isDark)
                true
            }
            CMD_SET_PREFERENCES -> {
                val unit = json.optString("currencyUnit", "").trim()
                val privacy = json.optBoolean("privacyMode", false)
                setPreferences(unit, privacy)
                true
            }
            CMD_CLEAR_AUTH -> {
                clearAuthToken()
                true
            }
            else -> false
        }
    }

    private fun syncPwaState(
        authToken: String?,
        pwaStateJson: String?,
        explicitLogout: Boolean,
    ) {
        val previousToken = tokenStore.getAuthToken()
        val normalizedToken = authToken?.takeIf { DaraeiConfig.isValidAuthToken(it) }
        val tokenChanged = normalizedToken != previousToken

        if (explicitLogout && authToken == null) {
            clearAuthToken()
            scope.launch {
                repository.ingestPwaLocalStorageState(null, pwaStateJson)
            }
            return
        }

        scope.launch {
            repository.ingestPwaLocalStorageState(normalizedToken, pwaStateJson)
            if (tokenChanged && normalizedToken != null) {
                DaraeiWidgetSyncWorker.schedulePeriodicSync(appContext)
                DaraeiWidgetSyncWorker.enqueueImmediateSync(appContext)
            }
        }
    }

    private fun clearAuthToken() {
        tokenStore.clearAuthToken()
        repository.clearPrivatePortfolioData()
        runCatching {
            val cm = android.webkit.CookieManager.getInstance()
            cm.removeSessionCookies(null)
            cm.flush()
        }
        mainHandler.post { onAuthCleared() }
        scope.launch {
            repository.refreshAllWidgets()
        }
    }

    private fun setPreferences(currencyUnit: String?, privacyMode: Boolean) {
        val parsedUnit = when (currencyUnit?.trim()?.uppercase()) {
            "RIAL", "IRR" -> CurrencyUnit.RIAL
            else -> CurrencyUnit.TOMAN
        }
        tokenStore.saveCurrencyUnit(parsedUnit)
        tokenStore.savePrivacyMode(privacyMode)
        scope.launch {
            repository.refreshAllWidgets()
        }
    }

    private fun onThemeChanged(bgColorHex: String?, isDark: Boolean) {
        selectionStore.saveLastPwaDarkMode(isDark)
        val safeHex = bgColorHex?.trim()?.takeIf { HEX_COLOR_REGEX.matches(it) }
            ?: if (isDark) "#0B0D11" else "#F8FAFC"
        mainHandler.post {
            onThemeUpdate(safeHex, isDark)
        }
    }

    companion object {
        const val CMD_SYNC_PWA_STATE = "syncPwaState"
        const val CMD_THEME_CHANGED = "onThemeChanged"
        const val CMD_SET_PREFERENCES = "setPreferences"
        const val CMD_CLEAR_AUTH = "clearAuthToken"
        const val MAX_MESSAGE_CHARS = 512 * 1024

        private val HEX_COLOR_REGEX = Regex("^#[0-9A-Fa-f]{6}$")

        fun isTrustedMessageOrigin(sourceOrigin: String?): Boolean {
            if (sourceOrigin.isNullOrBlank()) return false
            return sourceOrigin.trim().trimEnd('/').equals(DaraeiConfig.trustedOrigin, ignoreCase = true)
        }
    }
}
