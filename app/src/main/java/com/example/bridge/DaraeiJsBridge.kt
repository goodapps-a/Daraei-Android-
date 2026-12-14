package com.example.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.config.DaraeiConfig
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.model.CurrencyUnit
import com.example.widget.repository.DaraeiWidgetRepository
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

/**
 * Origin-bound WebMessage bridge for the Daraei Man Android shell.
 *
 * Security invariants:
 * 1) Never registered via `addJavascriptInterface` (only `WebViewCompat.addWebMessageListener`).
 * 2) Rejects every message from subframes (`!isMainFrame`) or any origin other than
 *    [DaraeiConfig.trustedOrigin].
 * 3) Enforces a strict payload size limit and explicit JSON command allowlist.
 * 4) Validates authentication tokens before writing to encrypted storage and never logs them.
 * 5) Serializes state mutations with a monotonic [authEpoch] and [stateMutex] so an in-flight
 *    sync or delayed stale message can never restore a session after explicit logout.
 */
class DaraeiJsBridge(
    context: Context,
    private val onThemeUpdate: (bgColorHex: String, isDark: Boolean) -> Unit,
    private val onAuthCleared: () -> Unit = {},
    private val tokenStore: SecureTokenStore = SecureTokenStore(context.applicationContext),
    private val repository: DaraeiWidgetRepository = DaraeiWidgetRepository(context.applicationContext, tokenStore),
    private val sessionCleaner: WebSessionCleaner = AndroidWebSessionCleaner(),
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val selectionStore = WidgetSelectionStore(appContext)
    private val stateMutex = Mutex()
    private val authEpoch = AtomicLong(0L)

    @Volatile
    private var lastLoggedOutToken: String? = null

    /**
     * Called when a genuine fresh native OAuth login token is accepted so the new token is
     * never treated as a stale post-logout replay and any late async cookie-cleanup callback
     * from an earlier logout cannot wipe the new session.
     */
    fun onNativeLoginAccepted(token: String) {
        if (DaraeiConfig.isValidAuthToken(token)) {
            lastLoggedOutToken = null
            authEpoch.incrementAndGet()
        }
    }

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
            CMD_SYNC_PWA_ICONS -> {
                syncPwaIcons(rawJson)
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
        // Explicit logout ALWAYS wins, even if the message still carries a stale authToken or
        // cached account holdings in pwaStateJson.
        if (explicitLogout) {
            clearAuthToken(staleTokenCandidate = authToken)
            return
        }

        val previousToken = tokenStore.getAuthToken()
        val candidateToken = authToken?.takeIf { DaraeiConfig.isValidAuthToken(it) }

        // Block stale restoration of a token that was just explicitly logged out.
        if (candidateToken != null && candidateToken == lastLoggedOutToken) {
            return
        }
        val normalizedToken = candidateToken
        val tokenChanged = normalizedToken != previousToken
        val startEpoch = authEpoch.get()

        scope.launch {
            val shouldScheduleSync = stateMutex.withLock {
                // Abort if an explicit logout happened while this sync coroutine was queued.
                if (authEpoch.get() != startEpoch) return@withLock false
                if (normalizedToken != null && normalizedToken == lastLoggedOutToken) return@withLock false

                runCatching {
                    repository.ingestPwaLocalStorageState(normalizedToken, pwaStateJson)
                }
                tokenChanged && normalizedToken != null && authEpoch.get() == startEpoch
            }
            if (shouldScheduleSync) {
                runCatching {
                    DaraeiWidgetSyncWorker.schedulePeriodicSync(appContext)
                    DaraeiWidgetSyncWorker.enqueueImmediateSync(appContext)
                }
            }
        }
    }

    private fun clearAuthToken(staleTokenCandidate: String? = null) {
        val previousToken = tokenStore.getAuthToken() ?: staleTokenCandidate?.takeIf { DaraeiConfig.isValidAuthToken(it) }
        if (previousToken != null) {
            lastLoggedOutToken = previousToken
        }

        // Advance epoch first so any in-flight syncPwaState coroutine immediately sees it is stale.
        val logoutEpoch = authEpoch.incrementAndGet()

        // Immediately clear stored auth token and private widget portfolio cache synchronously.
        tokenStore.clearAuthToken()
        repository.clearPrivatePortfolioData()

        // Notify shell/MainActivity on the main thread (clears pendingAuthToken, lastDeliveredToken,
        // invalidates in-flight OAuth callbacks, and clears auth-only WebStorage keys).
        mainHandler.post { onAuthCleared() }

        // Asynchronously remove BOTH session and persistent WebView cookies and flush inside callback.
        sessionCleaner.clearAllCookies {
            scope.launch {
                val stillLoggedOut = stateMutex.withLock {
                    if (authEpoch.get() == logoutEpoch) {
                        tokenStore.clearAuthToken()
                        repository.clearPrivatePortfolioData()
                        true
                    } else {
                        false
                    }
                }
                if (stillLoggedOut) {
                    runCatching { repository.refreshAllWidgets() }
                }
            }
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

    private fun syncPwaIcons(rawJson: String) {
        scope.launch {
            runCatching {
                repository.ingestPwaLiveIcons(rawJson)
            }
        }
    }

    companion object {
        const val CMD_SYNC_PWA_STATE = "syncPwaState"
        const val CMD_SYNC_PWA_ICONS = "syncPwaIcons"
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
