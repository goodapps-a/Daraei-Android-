package com.example

import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.example.config.DaraeiConfig
import com.example.shell.DaraeiWebViewScreen
import com.example.ui.theme.DaraeiTheme

class MainActivity : ComponentActivity() {

    private var activeUrl by mutableStateOf(DaraeiConfig.BASE_URL)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        activeUrl = extractTargetUrl(intent)

        setContent {
            DaraeiTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    DaraeiWebViewScreen(targetUrl = activeUrl)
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

    companion object {
        const val EXTRA_TARGET_PATH = "com.example.daraei.EXTRA_TARGET_PATH"
    }
}
