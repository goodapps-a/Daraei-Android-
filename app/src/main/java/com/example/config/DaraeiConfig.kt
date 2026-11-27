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
    private val ALLOWED_CALLBACK_QUERY_KEYS = setOf(
        "code",
        "auth_error",
        "error",
        "url",
        "path",
    )
    private val DISALLOWED_TOKEN_PARAM_KEYS = setOf(
        "token",
        "login_token",
        "logintoken",
        "sessiontoken",
        "session_token",
        "access_token",
        "accesstoken",
        "id_token",
        "idtoken",
        "refresh_token",
        "refreshtoken",
        "auth_token",
        "authtoken",
        "bearer",
        "jwt",
        "session",
        "sid",
        "cookie",
    )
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
        if (!parsed.userInfo.isNullOrEmpty()) return false
        if (parsed.port != -1) return false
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
     * Parses a Google OAuth return callback strictly from the Verified HTTPS App Link:
     * - `https://darayi.clearworks.workers.dev/auth/app-callback?code=<one-time-code>`
     * - `https://darayi.clearworks.workers.dev/auth/app-callback?auth_error=denied`
     *
     * Security invariants:
     * 1) Custom URI schemes (including `daraei://auth-callback`) are disabled for production
     *    authentication because custom schemes are not exclusively owned by one Android app.
     * 2) Enforces exact scheme (`https`), trusted host (`darayi.clearworks.workers.dev`),
     *    standard port, empty userInfo, and exact path (`/auth/app-callback`).
     * 3) Rejects any callback containing raw authentication tokens (`token`, `login_token`,
     *    `sessionToken`, `access_token`, etc.) in either query or fragment — even if `code` is
     *    also present.
     * 4) Rejects malformed, duplicated, unexpected, or conflicting parameters and any non-empty
     *    fragment payload.
     */
    fun parseAuthCallback(rawUri: String?): AuthCallbackPayload? {
        if (rawUri.isNullOrBlank()) return null
        val parsed = runCatching { URI(rawUri.trim()) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        val host = parsed.host?.lowercase() ?: return null

        // Only Verified HTTPS App Links on the exact trusted host, standard port, and exact path
        // are recognized as authentication callbacks.
        if (scheme != "https") return null
        if (!parsed.userInfo.isNullOrEmpty()) return null
        if (parsed.port != -1) return null
        if (host !in allowedHosts) return null

        val rawPath = parsed.rawPath.orEmpty()
        val normalizedPath = parsed.path.orEmpty()
        if (rawPath != GOOGLE_AUTH_APP_CALLBACK_PATH || normalizedPath != GOOGLE_AUTH_APP_CALLBACK_PATH) {
            return null
        }

        // Reject any non-empty fragment (prevents fragment token/code injection or conflicting params)
        if (!parsed.rawFragment.isNullOrEmpty()) {
            return rejectedAuthCallback()
        }

        val queryParams = parseStrictParams(parsed.rawQuery) ?: return rejectedAuthCallback()
        if (queryParams.isEmpty()) {
            return rejectedAuthCallback()
        }

        // Reject if ANY raw token parameter or unexpected parameter key is present
        for (key in queryParams.keys) {
            if (key in DISALLOWED_TOKEN_PARAM_KEYS) {
                return rejectedAuthCallback()
            }
            if (key !in ALLOWED_CALLBACK_QUERY_KEYS) {
                return rejectedAuthCallback()
            }
        }

        val hasCode = queryParams.containsKey("code")
        val hasAuthError = queryParams.containsKey("auth_error")
        val hasError = queryParams.containsKey("error")
        val hasUrl = queryParams.containsKey("url")
        val hasPath = queryParams.containsKey("path")

        // Reject conflicting auth or destination parameters
        if (hasAuthError && hasError) return rejectedAuthCallback()
        if (hasCode && (hasAuthError || hasError)) return rejectedAuthCallback()
        if (hasUrl && hasPath) return rejectedAuthCallback()
        if (!hasCode && !hasAuthError && !hasError) return rejectedAuthCallback()

        val rawUrl = queryParams["url"]
        val rawPathParam = queryParams["path"]
        val safeTarget = when {
            !rawUrl.isNullOrBlank() -> resolveSafeAppUrl(rawUrl)
            !rawPathParam.isNullOrBlank() -> resolveSafeAppUrl(rawPathParam)
            else -> BASE_URL
        }

        if (hasAuthError || hasError) {
            val rawError = (queryParams["auth_error"] ?: queryParams["error"])?.trim()?.lowercase().orEmpty()
            if (rawError.isEmpty()) return rejectedAuthCallback()
            val normalizedError = when {
                rawError == "cancelled" || rawError == "canceled" || rawError == "access_denied" -> "denied"
                rawError in ALLOWED_AUTH_ERRORS -> rawError
                else -> "error"
            }
            return AuthCallbackPayload(
                token = null,
                targetUrl = safeTarget,
                authError = normalizedError,
                exchangeCode = null,
            )
        }

        val rawCode = queryParams["code"]?.trim().orEmpty()
        if (!isValidExchangeCode(rawCode)) {
            return rejectedAuthCallback()
        }

        return AuthCallbackPayload(
            token = null,
            targetUrl = safeTarget,
            authError = null,
            exchangeCode = rawCode,
        )
    }

    private fun rejectedAuthCallback(): AuthCallbackPayload = AuthCallbackPayload(
        token = null,
        targetUrl = BASE_URL,
        authError = "invalid",
        exchangeCode = null,
    )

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
            val hostLower = parsed.host?.lowercase().orEmpty()
            if (hostLower == "auth-callback" || hostLower == "auth" || hostLower == "callback") {
                return BASE_URL
            }
            val urlParam = extractParam(parsed.rawQuery, "url")
            if (!urlParam.isNullOrBlank() && isTrustedOriginUrl(urlParam)) {
                return resolveSafeAppUrl(urlParam)
            }
            val pathParam = extractParam(parsed.rawQuery, "path")
            if (!pathParam.isNullOrBlank() && pathParam.startsWith("/") && !pathParam.startsWith("//")) {
                return resolveSafeAppUrl(pathParam)
            }
            val hostAsRoute = parsed.host?.takeIf {
                it.isNotBlank() && it != "open"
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
            if (!parsed.userInfo.isNullOrEmpty() || parsed.port != -1) return BASE_URL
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

    /**
     * Strictly parses `key=value&...` query segments for authentication callbacks.
     * Returns `null` on empty segments, missing `=`, invalid percent-encoding, or duplicate keys
     * (case-insensitive).
     */
    private fun parseStrictParams(rawSegment: String?): Map<String, String>? {
        if (rawSegment.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawSegment.split("&")) {
            if (pair.isEmpty()) return null
            val idx = pair.indexOf('=')
            if (idx <= 0) return null
            val rawKey = pair.substring(0, idx)
            val rawVal = pair.substring(idx + 1)
            val decodedKey = decodeStrictPercentUtf8(rawKey) ?: return null
            val decodedVal = decodeStrictPercentUtf8(rawVal) ?: return null
            if (decodedKey.isBlank() || decodedKey.any { it.isWhitespace() || it.isISOControl() }) {
                return null
            }
            val normalizedKey = decodedKey.lowercase()
            if (result.containsKey(normalizedKey)) {
                return null
            }
            result[normalizedKey] = decodedVal
        }
        return result
    }

    private fun decodeStrictPercentUtf8(raw: String): String? {
        // Validate every '%' escape before delegating so truncated/malformed hex escapes always fail
        var i = 0
        while (i < raw.length) {
            if (raw[i] == '%') {
                if (i + 2 >= raw.length) return null
                if (raw[i + 1].digitToIntOrNull(16) == null || raw[i + 2].digitToIntOrNull(16) == null) {
                    return null
                }
                i += 3
            } else {
                i++
            }
        }
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull()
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
            ?.let { decodeStrictPercentUtf8(it) }
    }
}
