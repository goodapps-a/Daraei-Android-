package com.example.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import com.example.config.DaraeiConfig
import com.example.widget.cache.WidgetSelectionStore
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
 * Security: Every bridge method verifies [currentTrustedUrlProvider] before accepting token,
 * preference, or state updates so third-party pages can never write to native storage.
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
    private val selectionStore = WidgetSelectionStore(appContext)
    private val repository = DaraeiWidgetRepository(appContext)

    private fun isCallerTrusted(): Boolean {
        return DaraeiConfig.isTrustedOriginUrl(currentTrustedUrlProvider())
    }

    /**
     * Automatically syncs `localStorage.getItem('darayi-auth-token')` and
     * `localStorage.getItem('darayi-v5')` from the live PWA into native widgets.
     */
    @JavascriptInterface
    fun syncPwaState(authToken: String?, pwaStateJson: String?) {
        if (!isCallerTrusted()) return
        val previousToken = tokenStore.getAuthToken()
        val normalizedToken = authToken?.trim()?.takeIf { it.isNotEmpty() }
        val tokenChanged = normalizedToken != previousToken

        if (normalizedToken == null && !previousToken.isNullOrBlank()) {
            tokenStore.clearAuthToken()
            scope.launch {
                repository.clearPrivatePortfolioData()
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

    @JavascriptInterface
    fun clearAuthToken() {
        if (!isCallerTrusted()) return
        tokenStore.clearAuthToken()
        scope.launch {
            repository.clearPrivatePortfolioData()
            repository.refreshAllWidgets()
        }
    }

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

    @JavascriptInterface
    fun onThemeChanged(bgColorHex: String?, isDark: Boolean) {
        if (!isCallerTrusted()) return
        selectionStore.saveLastPwaDarkMode(isDark)
        val safeHex = bgColorHex?.trim()?.takeIf { HEX_COLOR_REGEX.matches(it) }
            ?: if (isDark) "#0B0D11" else "#F8FAFC"
        mainHandler.post {
            onThemeUpdate(safeHex, isDark)
        }
    }

    companion object {
        private val HEX_COLOR_REGEX = Regex("^#[0-9A-Fa-f]{6}$")
    }
}
