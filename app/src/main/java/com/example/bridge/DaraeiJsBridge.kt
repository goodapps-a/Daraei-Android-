package com.example.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import com.example.config.DaraeiConfig
import com.example.widget.model.CurrencyUnit
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * JavaScript bridge exposed to the trusted Daraei PWA origin as `window.DaraeiAndroid`.
 *
 * Security: Every sensitive bridge method verifies [currentTrustedUrlProvider] before accepting
 * token or preference updates so third-party pages can never write to native storage.
 */
class DaraeiJsBridge(
    private val context: Context,
    private val currentTrustedUrlProvider: () -> String?,
    private val onThemeUpdate: (bgColorHex: String, isDark: Boolean) -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tokenStore = SecureTokenStore(appContext)
    private val repository = DaraeiWidgetRepository(appContext)

    private fun isCallerTrusted(): Boolean {
        return DaraeiConfig.isTrustedOriginUrl(currentTrustedUrlProvider())
    }

    /**
     * Called by the PWA after login or token refresh:
     * `window.DaraeiAndroid?.setAuthToken(token)`
     */
    @JavascriptInterface
    fun setAuthToken(token: String?) {
        if (!isCallerTrusted()) return
        if (token.isNullOrBlank()) {
            clearAuthToken()
            return
        }
        tokenStore.saveAuthToken(token)
        DaraeiWidgetSyncWorker.schedulePeriodicSync(appContext)
        DaraeiWidgetSyncWorker.enqueueImmediateSync(appContext)
    }

    /**
     * Called by the PWA on logout:
     * `window.DaraeiAndroid?.clearAuthToken()`
     */
    @JavascriptInterface
    fun clearAuthToken() {
        if (!isCallerTrusted()) return
        tokenStore.clearAuthToken()
        scope.launch {
            repository.clearPrivatePortfolioData()
            repository.refreshAllWidgets()
        }
    }

    /**
     * Called by the PWA when Toman/Rial or Privacy Mode changes:
     * `window.DaraeiAndroid?.setPreferences('TOMAN', false)`
     */
    @JavascriptInterface
    fun setPreferences(currencyUnit: String?, privacyMode: Boolean) {
        if (!isCallerTrusted()) return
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

    /**
     * Optional real-time snapshot push from the PWA so widgets update immediately with real data
     * even before background WorkManager runs:
     * `window.DaraeiAndroid?.syncWidgetSnapshot(watchlistJson, portfolioJson)`
     */
    @JavascriptInterface
    fun syncWidgetSnapshot(watchlistJson: String?, portfolioJson: String?) {
        if (!isCallerTrusted()) return
        scope.launch {
            repository.ingestBridgeSnapshot(
                watchlistJson = watchlistJson,
                portfolioJson = portfolioJson,
            )
            repository.refreshAllWidgets()
        }
    }

    /**
     * Keeps Android's status bar, navigation bar, and WebView backdrop synced with the PWA's
     * current Light/Dark theme.
     */
    @JavascriptInterface
    fun onThemeChanged(bgColorHex: String?, isDark: Boolean) {
        if (!isCallerTrusted()) return
        val safeHex = bgColorHex?.trim()?.takeIf { HEX_COLOR_REGEX.matches(it) }
            ?: if (isDark) "#0F172A" else "#FFFFFF"
        mainHandler.post {
            onThemeUpdate(safeHex, isDark)
        }
    }

    companion object {
        private val HEX_COLOR_REGEX = Regex("^#[0-9A-Fa-f]{6}$")
    }
}
