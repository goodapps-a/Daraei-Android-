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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat
import com.example.bridge.SecureTokenStore
import com.example.config.DaraeiConfig
import com.example.shell.DaraeiWebViewScreen
import com.example.ui.theme.DaraeiTheme
import com.example.widget.cache.WidgetSelectionStore
import com.example.widget.worker.DaraeiWidgetSyncWorker

class MainActivity : ComponentActivity() {

    private var activeUrl by mutableStateOf(DaraeiConfig.BASE_URL)
    private var pendingAuthToken by mutableStateOf<String?>(null)
    private var isPwaDarkMode by mutableStateOf(false)
    private var pwaBackgroundColor by mutableStateOf(Color.White)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashView ->
                splashView.remove()
            }
        }

        // Use the last known PWA theme if available; otherwise match the phone's current Dark/Light
        // mode so launch background, local CoinSplash, and system bars never flash the wrong color.
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val initialDark = WidgetSelectionStore(this).getLastPwaDarkMode() ?: systemDark
        isPwaDarkMode = initialDark
        pwaBackgroundColor = if (initialDark) DEFAULT_DARK_BG else DEFAULT_LIGHT_BG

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
            }

            DaraeiTheme(darkTheme = isPwaDarkMode) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    DaraeiWebViewScreen(
                        targetUrl = activeUrl,
                        initialDarkMode = initialDark,
                        pwaBackgroundColor = pwaBackgroundColor,
                        pendingAuthToken = pendingAuthToken,
                        onAuthTokenDelivered = { pendingAuthToken = null },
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

    private fun handleIncomingIntent(intent: Intent?) {
        val dataUri = intent?.dataString
        val authCallback = DaraeiConfig.parseAuthCallback(dataUri)
        if (authCallback != null) {
            authCallback.token?.let { token ->
                SecureTokenStore(this).saveAuthToken(token)
                DaraeiWidgetSyncWorker.enqueueImmediateSync(this)
                pendingAuthToken = token
            }
            activeUrl = authCallback.targetUrl
            intent?.data = null
            return
        }

        val explicitRoute = intent?.getStringExtra(EXTRA_TARGET_PATH)
        if (!explicitRoute.isNullOrBlank()) {
            activeUrl = DaraeiConfig.resolveSafeAppUrl(explicitRoute)
            return
        }
        if (!dataUri.isNullOrBlank()) {
            activeUrl = DaraeiConfig.resolveSafeAppUrl(dataUri)
            return
        }
        activeUrl = DaraeiConfig.BASE_URL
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
