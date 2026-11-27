package com.example.shell

import com.example.config.DaraeiConfig
import java.net.URI

/**
 * Pure URL routing decision for every link or redirect triggered inside the Daraei WebView.
 */
sealed interface NavigationAction {
    /** Load normally inside the Daraei WebView. */
    data object LoadInWebView : NavigationAction

    /**
     * Open in Chrome Custom Tabs for OAuth providers (e.g., Google Sign-In) because Google blocks
     * OAuth inside embedded WebViews (403 disallowed_useragent) and the OAuth state cookie must
     * stay inside Chrome Custom Tabs from `/api/auth/google/start` through callback.
     */
    data class OpenOAuthInCustomTab(val url: String) : NavigationAction

    /** Open external web pages in Chrome Custom Tabs / default browser. */
    data class OpenExternalInCustomTab(val url: String) : NavigationAction

    /** Open safe device schemes such as mailto:, tel:, sms:. */
    data class OpenSystemIntent(val url: String) : NavigationAction

    /** Block unsafe or unsupported schemes (javascript:, file:, data:, etc.). */
    data object Block : NavigationAction
}

object WebViewNavigationPolicy {

    private val oauthHosts = setOf(
        "accounts.google.com",
        "accounts.youtube.com",
        "oauth2.googleapis.com",
        "appleid.apple.com",
    )

    private val safeSystemSchemes = setOf("mailto", "tel", "sms")

    fun decide(
        url: String?,
        allowedHosts: Set<String> = DaraeiConfig.allowedHosts,
    ): NavigationAction {
        if (url.isNullOrBlank()) return NavigationAction.Block
        val trimmed = url.trim()
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return NavigationAction.Block
        val scheme = parsed.scheme?.lowercase() ?: return NavigationAction.Block

        if (scheme in safeSystemSchemes) {
            return NavigationAction.OpenSystemIntent(trimmed)
        }

        if (scheme != "https" && scheme != "http") {
            return NavigationAction.Block
        }

        val host = parsed.host?.lowercase() ?: return NavigationAction.Block
        val isTrustedHost = scheme == "https" &&
            parsed.userInfo.isNullOrEmpty() &&
            parsed.port == -1 &&
            isAllowedHost(host, allowedHosts)

        // Intercept Daraei's Google OAuth start endpoint BEFORE the WebView loads it so the
        // `oauth_state` cookie stays inside Chrome Custom Tabs and `?app=android` informs the
        // Worker to complete the one-time-code Android App Link callback flow.
        if (isTrustedHost && isGoogleAuthStartPath(parsed.rawPath, parsed.path)) {
            return NavigationAction.OpenOAuthInCustomTab(appendAndroidAppParam(trimmed))
        }

        // Keep trusted Daraei HTTPS pages inside the WebView
        if (isTrustedHost) {
            return NavigationAction.LoadInWebView
        }

        // Route Google / third-party OAuth pages through Chrome Custom Tabs
        if (scheme == "https" && isOAuthHost(host)) {
            return NavigationAction.OpenOAuthInCustomTab(trimmed)
        }

        // All other external links open cleanly in Custom Tabs
        return NavigationAction.OpenExternalInCustomTab(trimmed)
    }

    private fun isGoogleAuthStartPath(rawPath: String?, normalizedPath: String?): Boolean {
        if (rawPath.isNullOrBlank() || normalizedPath.isNullOrBlank()) return false
        if (rawPath.contains("..")) return false
        val lowerRaw = rawPath.lowercase()
        val lowerNorm = normalizedPath.lowercase()
        return (lowerRaw == DaraeiConfig.GOOGLE_AUTH_START_PATH || lowerRaw == "${DaraeiConfig.GOOGLE_AUTH_START_PATH}/") &&
            (lowerNorm == DaraeiConfig.GOOGLE_AUTH_START_PATH || lowerNorm == "${DaraeiConfig.GOOGLE_AUTH_START_PATH}/")
    }

    private fun appendAndroidAppParam(url: String): String {
        val hashIndex = url.indexOf('#')
        val withoutFragment = if (hashIndex >= 0) url.substring(0, hashIndex) else url
        val fragment = if (hashIndex >= 0) url.substring(hashIndex) else ""

        val queryIndex = withoutFragment.indexOf('?')
        if (queryIndex < 0) {
            return "$withoutFragment?app=android$fragment"
        }
        val base = withoutFragment.substring(0, queryIndex)
        val rawQuery = withoutFragment.substring(queryIndex + 1)
        val params = rawQuery.split('&').filter { it.isNotBlank() }
        val filtered = params.filterNot { pair ->
            val key = pair.substringBefore('=').lowercase()
            key == "app"
        } + "app=android"
        return "$base?${filtered.joinToString("&")}$fragment"
    }

    private fun isAllowedHost(host: String, allowedHosts: Set<String>): Boolean {
        return host in allowedHosts
    }

    private fun isOAuthHost(host: String): Boolean {
        return oauthHosts.any { oauthHost ->
            host == oauthHost || host.endsWith(".$oauthHost")
        }
    }
}
