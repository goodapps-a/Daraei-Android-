package com.example.config

import java.net.URI
import java.net.URLDecoder

data class AuthCallbackPayload(
    val token: String?,
    val targetUrl: String,
    val authError: String? = null,
    val exchangeCode: String? = null,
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
    const val GOOGLE_AUTH_APP_CALLBACK_PATH: String = "/auth/app-callback"
    const val AUTH_EXCHANGE_ENDPOINT: String = "/api/auth/app/exchange"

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
     * Custom URI scheme used for opening specific PWA paths from widgets or fallback OAuth return.
     */
    const val DEEP_LINK_SCHEME: String = "daraei"

    /**
     * Origin-bound WebMessageListener object names (replaces unsafe addJavascriptInterface).
     */
    const val WEB_MESSAGE_BRIDGE_NAME: String = "DaraeiBridge"
    const val SPLASH_MESSAGE_BRIDGE_NAME: String = "DaraeiSplashBridge"
    const val SPLASH_APP_ASSETS_ORIGIN: String = "https://appassets.androidplatform.net"

    /**
     * Preserved constant name for backward reference in tests.
     */
    const val JS_BRIDGE_NAME: String = WEB_MESSAGE_BRIDGE_NAME

    /**
     * User-Agent token appended in the WebView so the PWA can recognize it is running inside
     * the Android app.
     */
    const val APP_USER_AGENT_MARKER: String = "DaraeiAndroidApp/1.1"

    /**
     * Periodic WorkManager refresh interval for home screen widgets (in minutes, min 15).
     */
    const val WIDGET_SYNC_INTERVAL_MINUTES: Long = 20L

    /**
     * Primary trusted host parsed from [BASE_URL].
     */
    val primaryHost: String = URI(BASE_URL).host.lowercase()

    /**
     * Exact trusted origin string (`https://darayi.clearworks.workers.dev`) used for
     * `WebViewCompat.addWebMessageListener` origin allowlisting.
     */
    val trustedOrigin: String = "https://$primaryHost"

    /**
     * Additional trusted hosts allowed to stay inside the WebView.
     */
    val allowedHosts: Set<String> = setOf(primaryHost)

    private val SAFE_TOKEN_REGEX = Regex("^[A-Za-z0-9._~+/=-]{16,2048}$")
    private val SAFE_CODE_REGEX = Regex("^[A-Za-z0-9._-]{32,256}$")
    private val ALLOWED_AUTH_ERRORS = setOf(
        "denied",
        "cancelled",
        "canceled",
        "state",
        "expired",
        "used",
        "token",
        "claims",
        "invalid",
        "rate_limited",
        "network",
        "error",
    )

    fun isTrustedOriginUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (parsed.scheme?.lowercase() != "https") return false
        val host = parsed.host?.lowercase() ?: return false
        return host in allowedHosts
    }

    fun isValidAuthToken(rawToken: String?): Boolean {
        if (rawToken.isNullOrBlank()) return false
        return SAFE_TOKEN_REGEX.matches(rawToken.trim())
    }

    fun isValidExchangeCode(rawCode: String?): Boolean {
        if (rawCode.isNullOrBlank()) return false
        return SAFE_CODE_REGEX.matches(rawCode.trim())
    }

    /**
     * Parses a Google OAuth return deep link in the secure one-time-code format:
     * - Verified HTTPS App Link (primary):
     *   - `https://darayi.clearworks.workers.dev/auth/app-callback?code=<256-bit-code>`
     *   - `https://darayi.clearworks.workers.dev/auth/app-callback?auth_error=denied`
     * - Custom scheme fallback (never accepts raw session tokens):
     *   - `daraei://auth-callback?code=<256-bit-code>`
     *   - `daraei://auth-callback?auth_error=state`
     *
     * Raw `token` or `login_token` parameters in URLs are deliberately rejected so session tokens
     * are never accepted through URLs, browser history, or hijackable custom schemes.
     */
    fun parseAuthCallback(rawUri: String?): AuthCallbackPayload? {
        if (rawUri.isNullOrBlank()) return null
        val parsed = runCatching { URI(rawUri.trim()) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        val host = parsed.host?.lowercase() ?: return null
        val path = parsed.path?.lowercase().orEmpty()

        val isCustomSchemeCallback = scheme == DEEP_LINK_SCHEME && host == "auth-callback"
        val isHttpsAppCallbackPath = scheme == "https" && host in allowedHosts &&
            (path == GOOGLE_AUTH_APP_CALLBACK_PATH || path == "$GOOGLE_AUTH_APP_CALLBACK_PATH/")

        if (!isCustomSchemeCallback && !isHttpsAppCallbackPath) {
            return null
        }

        val hasDisallowedUrlToken =
            extractParam(parsed.rawFragment, "login_token") != null ||
                extractParam(parsed.rawQuery, "login_token") != null ||
                extractParam(parsed.rawQuery, "token") != null ||
                extractParam(parsed.rawFragment, "token") != null

        val rawCode = (
            extractParam(parsed.rawQuery, "code")
                ?: extractParam(parsed.rawFragment, "code")
            )?.trim()
        val validCode = rawCode?.takeIf { isValidExchangeCode(it) }

        val rawError = (
            extractParam(parsed.rawQuery, "auth_error")
                ?: extractParam(parsed.rawFragment, "auth_error")
                ?: extractParam(parsed.rawQuery, "error")
            )?.trim()?.lowercase()
        val normalizedError = when {
            rawError == "cancelled" || rawError == "canceled" || rawError == "access_denied" -> "denied"
            rawError != null && rawError in ALLOWED_AUTH_ERRORS -> rawError
            rawError != null && rawError.isNotEmpty() -> "error"
            hasDisallowedUrlToken && validCode == null -> "invalid"
            rawCode != null && validCode == null -> "invalid"
            validCode == null -> "invalid"
            else -> null
        }

        val rawUrl = extractParam(parsed.rawQuery, "url")
        val rawPath = extractParam(parsed.rawQuery, "path")

        val safeTarget = when {
            !rawUrl.isNullOrBlank() -> resolveSafeAppUrl(rawUrl)
            !rawPath.isNullOrBlank() -> resolveSafeAppUrl(rawPath)
            else -> BASE_URL
        }
        return AuthCallbackPayload(
            token = null,
            targetUrl = safeTarget,
            authError = normalizedError,
            exchangeCode = if (normalizedError == null) validCode else null,
        )
    }

    /**
     * Resolves a relative path (e.g. "/portfolio") or deep link URI into a safe, same-origin
     * HTTPS URL under [BASE_URL]. Returns [BASE_URL] for any invalid or untrusted input.
     * Never returns `/api/auth/google/start` or `/auth/app-callback` so OAuth redirect loops cannot happen.
     */
    fun resolveSafeAppUrl(rawTarget: String?): String {
        if (rawTarget.isNullOrBlank()) return BASE_URL
        val trimmed = rawTarget.trim()

        if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
            val lower = trimmed.lowercase()
            if (lower.startsWith(GOOGLE_AUTH_START_PATH) || lower.startsWith(GOOGLE_AUTH_APP_CALLBACK_PATH)) {
                return BASE_URL
            }
            return BASE_URL.trimEnd('/') + trimmed
        }

        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return BASE_URL
        val scheme = parsed.scheme?.lowercase()

        if (scheme == DEEP_LINK_SCHEME) {
            val urlParam = extractParam(parsed.rawQuery, "url")
            if (!urlParam.isNullOrBlank() && isTrustedOriginUrl(urlParam)) {
                return resolveSafeAppUrl(urlParam)
            }
            val pathParam = extractParam(parsed.rawQuery, "path")
            if (!pathParam.isNullOrBlank() && pathParam.startsWith("/") && !pathParam.startsWith("//")) {
                return resolveSafeAppUrl(pathParam)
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
            val path = parsed.path?.lowercase().orEmpty()
            if (host in allowedHosts) {
                if (path.startsWith(GOOGLE_AUTH_START_PATH) || path.startsWith(GOOGLE_AUTH_APP_CALLBACK_PATH)) {
                    return BASE_URL
                }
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
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
    }
}
