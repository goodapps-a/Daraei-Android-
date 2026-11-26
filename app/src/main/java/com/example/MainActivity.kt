package com.example

import android.content.Intent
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
import com.example.config.DaraeiConfig
import com.example.shell.DaraeiWebViewScreen
import com.example.ui.theme.DaraeiTheme

class MainActivity : ComponentActivity() {

    private var activeUrl by mutableStateOf(DaraeiConfig.BASE_URL)
    private var isPwaDarkMode by mutableStateOf(false)
    private var pwaBackgroundColor by mutableStateOf(Color.White)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Default to crisp light status & navigation bars matching the PWA's default Light Mode
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )

        activeUrl = extractTargetUrl(intent)

        setContent {
            // Keep Android status bar & gesture navigation bar icons synced with PWA's active theme
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isPwaDarkMode
                controller.isAppearanceLightNavigationBars = !isPwaDarkMode
            }

            DaraeiTheme(darkTheme = isPwaDarkMode) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    DaraeiWebViewScreen(
                        targetUrl = activeUrl,
                        pwaBackgroundColor = pwaBackgroundColor,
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
        activeUrl = extractTargetUrl(intent)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    private fun extractTargetUrl(intent: Intent?): String {
        val explicitRoute = intent?.getStringExtra(EXTRA_TARGET_PATH)
        if (!explicitRoute.isNullOrBlank()) {
            return DaraeiConfig.resolveSafeAppUrl(explicitRoute)
        }
        val dataUri = intent?.dataString
        if (!dataUri.isNullOrBlank()) {
            return DaraeiConfig.resolveSafeAppUrl(dataUri)
        }
        return DaraeiConfig.BASE_URL
    }

    private fun parseSafeColor(hex: String, isDark: Boolean): Color {
        return runCatching { Color(AndroidColor.parseColor(hex)) }
            .getOrElse { if (isDark) Color(0xFF0F172A) else Color.White }
    }

    companion object {
        const val EXTRA_TARGET_PATH = "com.example.daraei.EXTRA_TARGET_PATH"
    }
}
