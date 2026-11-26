package com.example.config

import java.net.URI

/**
 * Single configuration entry point for the Daraei (دارایی من) Android shell and native widgets.
 *
 * To move to a custom domain later, only update [BASE_URL] here.
 * To connect WorkManager background widget sync to your Cloudflare Worker routes, paste your
 * exact endpoints from src/worker.js into [WATCHLIST_ENDPOINT] and [PORTFOLIO_ENDPOINT].
 */
object DaraeiConfig {
    /**
     * Live Daraei PWA base URL (always include trailing slash).
     */
    const val BASE_URL: String = "https://darayi.clearworks.workers.dev/"

    /**
     * Relative API paths from your Cloudflare Worker (src/worker.js).
     * Intentionally left empty until exact routes are provided — never guessed.
     */
    const val WATCHLIST_ENDPOINT: String = ""
    const val PORTFOLIO_ENDPOINT: String = ""

    /**
     * PWA page routes opened when tapping each home screen widget.
     * Update if your PWA uses specific hash/path routes for Watchlist vs Portfolio.
     */
    const val WATCHLIST_PAGE_PATH: String = "/"
    const val PORTFOLIO_PAGE_PATH: String = "/"

    /**
     * Custom URI scheme used for opening specific PWA paths from widgets or OAuth callbacks.
     */
    const val DEEP_LINK_SCHEME: String = "daraei"

    /**
     * Name of the JavaScript bridge object exposed to the trusted PWA origin (window.DaraeiAndroid).
     */
    const val JS_BRIDGE_NAME: String = "DaraeiAndroid"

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
            val pathParam = extractQueryParam(parsed.rawQuery, "path")
            if (!pathParam.isNullOrBlank() && pathParam.startsWith("/") && !pathParam.startsWith("//")) {
                return BASE_URL.trimEnd('/') + pathParam
            }
            val hostAsRoute = parsed.host?.takeIf { it.isNotBlank() && it != "open" }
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

    private fun extractQueryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        return rawQuery.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null else pair.substring(0, idx) to pair.substring(idx + 1)
            }
            .firstOrNull { it.first == key }
            ?.second
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
    }
}
