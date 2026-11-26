package com.example.config

import java.net.URI
import java.net.URLDecoder

data class AuthCallbackPayload(
    val token: String?,
    val targetUrl: String,
)

/**
 * Single configuration entry point for the Daraei Man Android shell and native widgets.
 *
 * All API endpoints and localStorage keys match the real Daraei repository
 * (https://github.com/goodapps-a/Daraei — src/worker.js & src/index.html).
 * To move to a custom domain later, only update [BASE_URL] here.
 */
object DaraeiConfig {
    /**
     * Live Daraei PWA base URL (always include trailing slash).
     */
    const val BASE_URL: String = "https://darayi.clearworks.workers.dev/"

    /**
     * Verified Cloudflare Worker API routes from src/worker.js.
     */
    const val PRICES_ENDPOINT: String = "/api/prices"
    const val CRYPTO_ICONS_ENDPOINT: String = "/api/crypto-icons?v=7"
    const val USER_DATA_ENDPOINT: String = "/api/me/data"
    const val HISTORY_ENDPOINT: String = "/api/history"
    const val ME_ENDPOINT: String = "/api/me"
    const val GOOGLE_AUTH_START_PATH: String = "/api/auth/google/start"
    const val GOOGLE_AUTH_CALLBACK_PATH: String = "/api/auth/google/callback"

    // Aliases preserved for compatibility
    const val WATCHLIST_ENDPOINT: String = PRICES_ENDPOINT
    const val PORTFOLIO_ENDPOINT: String = USER_DATA_ENDPOINT

    /**
     * Exact localStorage keys used by src/index.html.
     */
    const val AUTH_TOKEN_STORAGE_KEY: String = "darayi-auth-token"
    const val APP_STATE_STORAGE_KEY: String = "darayi-v5"

    /**
     * Exact DEFAULT_FEATURED asset IDs from src/index.html when the user hasn't customized them.
     */
    val DEFAULT_FEATURED_IDS: List<String> = listOf(
        "usd",
        "usdt",
        "gold18",
        "btc",
        "eur",
        "gbp",
        "try",
        "cad",
        "coin",
    )

    /**
     * PWA page routes opened when tapping each home screen widget.
     */
    const val WATCHLIST_PAGE_PATH: String = "/"
    const val PORTFOLIO_PAGE_PATH: String = "/"

    /**
     * Custom URI scheme used for opening specific PWA paths from widgets or returning from
     * Chrome Custom Tabs after Google Sign-In.
     */
    const val DEEP_LINK_SCHEME: String = "daraei"

    /**
     * Name of the JavaScript bridge object exposed to the trusted PWA origin (window.DaraeiAndroid).
     */
    const val JS_BRIDGE_NAME: String = "DaraeiAndroid"

    /**
     * User-Agent token appended in the WebView so the PWA can recognize it is running inside
     * the Android app.
     */
    const val APP_USER_AGENT_MARKER: String = "DaraeiAndroidApp/1.0"

    /**
     * Periodic WorkManager refresh interval for home screen widgets (in minutes, min 15).
     */
    const val WIDGET_SYNC_INTERVAL_MINUTES: Long = 20L

    /**
     * Primary trusted host parsed from [BASE_URL].
     */
    val primaryHost: String = URI(BASE_URL).host.lowercase()

    /**
     * Additional trusted hosts allowed to stay inside the WebView.
     */
    val allowedHosts: Set<String> = setOf(primaryHost)

    fun isTrustedOriginUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (parsed.scheme?.lowercase() != "https") return false
        val host = parsed.host?.lowercase() ?: return false
        return host in allowedHosts
    }

    /**
     * Parses a Google OAuth return deep link in any supported format:
     * - `daraei://auth-callback?token=...&path=/`
     * - `daraei://auth-callback#login_token=...`
     * - `daraei://auth?login_token=...`
     * - `https://darayi.clearworks.workers.dev/#login_token=...`
     * - `https://darayi.clearworks.workers.dev/?login_token=...`
     */
    fun parseAuthCallback(rawUri: String?): AuthCallbackPayload? {
        if (rawUri.isNullOrBlank()) return null
        val parsed = runCatching { URI(rawUri.trim()) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        val host = parsed.host?.lowercase() ?: return null

        val isCustomSchemeCallback = scheme == DEEP_LINK_SCHEME &&
            (host == "auth-callback" || host == "auth" || host == "callback")
        val isTrustedHttpsLoginToken = scheme == "https" && host in allowedHosts &&
            (extractParam(parsed.rawFragment, "login_token") != null ||
                extractParam(parsed.rawQuery, "login_token") != null)

        if (!isCustomSchemeCallback && !isTrustedHttpsLoginToken) return null

        val token = (
            extractParam(parsed.rawFragment, "login_token")
                ?: extractParam(parsed.rawQuery, "login_token")
                ?: extractParam(parsed.rawQuery, "token")
                ?: extractParam(parsed.rawFragment, "token")
            )?.takeIf { it.isNotBlank() }

        val rawUrl = extractParam(parsed.rawQuery, "url")
        val rawPath = extractParam(parsed.rawQuery, "path")

        val safeTarget = when {
            !rawUrl.isNullOrBlank() -> resolveSafeAppUrl(rawUrl)
            !rawPath.isNullOrBlank() -> resolveSafeAppUrl(rawPath)
            else -> BASE_URL
        }
        return AuthCallbackPayload(token = token, targetUrl = safeTarget)
    }

    /**
     * Resolves a relative path (e.g. "/portfolio") or deep link URI into a safe, same-origin
     * HTTPS URL under [BASE_URL]. Returns [BASE_URL] for any invalid or untrusted input.
     */
    fun resolveSafeAppUrl(rawTarget: String?): String {
        if (rawTarget.isNullOrBlank()) return BASE_URL
        val trimmed = rawTarget.trim()

        if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
            return BASE_URL.trimEnd('/') + trimmed
        }

        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return BASE_URL
        val scheme = parsed.scheme?.lowercase()

        if (scheme == DEEP_LINK_SCHEME) {
            val urlParam = extractParam(parsed.rawQuery, "url")
            if (!urlParam.isNullOrBlank() && isTrustedOriginUrl(urlParam)) {
                return urlParam
            }
            val pathParam = extractParam(parsed.rawQuery, "path")
            if (!pathParam.isNullOrBlank() && pathParam.startsWith("/") && !pathParam.startsWith("//")) {
                return BASE_URL.trimEnd('/') + pathParam
            }
            val hostAsRoute = parsed.host?.takeIf {
                it.isNotBlank() && it != "open" && it != "auth-callback" && it != "auth" && it != "callback"
            }
            if (hostAsRoute != null) {
                val safeSegment = hostAsRoute.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
                if (safeSegment.isNotEmpty()) {
                    return BASE_URL.trimEnd('/') + "/" + safeSegment
                }
            }
            return BASE_URL
        }

        if (scheme == "https") {
            val host = parsed.host?.lowercase() ?: return BASE_URL
            if (host in allowedHosts) {
                return trimmed
            }
        }

        return BASE_URL
    }

    private fun extractParam(rawSegment: String?, key: String): String? {
        if (rawSegment.isNullOrBlank()) return null
        return rawSegment.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null else pair.substring(0, idx) to pair.substring(idx + 1)
            }
            .firstOrNull { it.first == key }
            ?.second
            ?.let { URLDecoder.decode(it, "UTF-8") }
    }
}
