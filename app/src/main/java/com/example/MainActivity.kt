package com.example

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.example.bridge.SecureTokenStore
import com.example.config.DaraeiConfig
import com.example.shell.AuthCallbackCoordinator
import com.example.shell.AuthCallbackOutcome
import com.example.shell.DaraeiWebViewScreen
import com.example.ui.theme.DaraeiTheme
import com.example.widget.api.DaraeiWidgetApiService
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var activeUrl by mutableStateOf(DaraeiConfig.BASE_URL)
    private var pendingAuthToken by mutableStateOf<String?>(null)
    private var pendingAuthError by mutableStateOf<String?>(null)
    private var isPwaDarkMode by mutableStateOf(false)
    private var pwaBackgroundColor by mutableStateOf(Color.White)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashView ->
                splashView.remove()
            }
        }

        // Follow the phone's current Dark/Light mode on first launch and whenever the user toggles
        // system Dark Mode; otherwise preserve any explicit theme choice made inside the PWA.
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val selectionStore = WidgetSelectionStore(this)
        val lastSystemDark = selectionStore.getLastSystemDarkMode()
        val initialDark = if (lastSystemDark == null || lastSystemDark != systemDark) {
            selectionStore.saveLastSystemDarkMode(systemDark)
            selectionStore.saveLastPwaDarkMode(systemDark)
            systemDark
        } else {
            selectionStore.getLastPwaDarkMode() ?: systemDark
        }
        isPwaDarkMode = initialDark
        val initialBg = if (initialDark) DEFAULT_DARK_BG else DEFAULT_LIGHT_BG
        pwaBackgroundColor = initialBg
        window.decorView.setBackgroundColor(initialBg.toArgb())

        val barStyle = if (initialDark) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)

        handleIncomingIntent(intent)

        setContent {
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isPwaDarkMode
                controller.isAppearanceLightNavigationBars = !isPwaDarkMode
                window.decorView.setBackgroundColor(pwaBackgroundColor.toArgb())
            }

            DaraeiTheme(darkTheme = isPwaDarkMode) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    DaraeiWebViewScreen(
                        targetUrl = activeUrl,
                        initialDarkMode = initialDark,
                        systemDarkMode = systemDark,
                        isPwaDarkMode = isPwaDarkMode,
                        pwaBackgroundColor = pwaBackgroundColor,
                        pendingAuthToken = pendingAuthToken,
                        pendingAuthError = pendingAuthError,
                        onAuthTokenDelivered = { pendingAuthToken = null },
                        onAuthErrorConsumed = { pendingAuthError = null },
                        onExplicitLogout = { handleExplicitLogout() },
                        onPwaThemeDetected = { bgHex, isDark ->
                            isPwaDarkMode = isDark
                            pwaBackgroundColor = parseSafeColor(bgHex, isDark)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    private val authCallbackCoordinator = AuthCallbackCoordinator { code ->
        withContext(Dispatchers.IO) {
            DaraeiWidgetApiService().exchangeAppAuthCodeResult(code)
        }
    }

    private fun handleExplicitLogout() {
        authCallbackCoordinator.invalidateInFlightCallbacks()
        pendingAuthToken = null
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val dataUri = intent?.dataString
        val parsedAuth = DaraeiConfig.parseAuthCallback(dataUri)
        if (parsedAuth != null) {
            intent?.data = null
            activeUrl = parsedAuth.targetUrl
            lifecycleScope.launch {
                when (val outcome = authCallbackCoordinator.handleCallbackUri(dataUri)) {
                    is AuthCallbackOutcome.Authenticated -> {
                        activeUrl = outcome.targetUrl
                        acceptAuthenticatedToken(outcome.token)
                    }
                    is AuthCallbackOutcome.AuthFailed -> {
                        activeUrl = outcome.targetUrl
                        pendingAuthError = outcome.errorKey
                    }
                    AuthCallbackOutcome.DuplicateIgnored,
                    AuthCallbackOutcome.CancelledByLogout,
                    AuthCallbackOutcome.NotAuthCallback -> Unit
                }
            }
            return
        }

        val explicitRoute = intent?.getStringExtra(EXTRA_TARGET_PATH)
        if (!explicitRoute.isNullOrBlank()) {
            intent.removeExtra(EXTRA_TARGET_PATH)
            activeUrl = DaraeiConfig.resolveSafeAppUrl(explicitRoute)
            return
        }
        if (!dataUri.isNullOrBlank()) {
            intent?.data = null
            activeUrl = DaraeiConfig.resolveSafeAppUrl(dataUri)
            return
        }
        if (activeUrl.isBlank()) {
            activeUrl = DaraeiConfig.BASE_URL
        }
    }

    private fun acceptAuthenticatedToken(token: String) {
        SecureTokenStore(this).saveAuthToken(token)
        DaraeiWidgetSyncWorker.schedulePeriodicSync(this)
        DaraeiWidgetSyncWorker.enqueueImmediateSync(this)
        pendingAuthToken = token
    }

    private fun parseSafeColor(hex: String, isDark: Boolean): Color {
        return runCatching { Color(AndroidColor.parseColor(hex)) }
            .getOrElse { if (isDark) DEFAULT_DARK_BG else DEFAULT_LIGHT_BG }
    }

    companion object {
        const val EXTRA_TARGET_PATH = "com.example.daraei.EXTRA_TARGET_PATH"
        private val DEFAULT_DARK_BG = Color(0xFF0B0D11)
        private val DEFAULT_LIGHT_BG = Color(0xFFF8FAFC)
    }
}
