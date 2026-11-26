package com.example.config

import java.net.URI

/**
 * Single configuration entry point for the Daraei (دارایی من) Android shell and future widgets.
 *
 * To move to a custom domain later, only update [BASE_URL] here.
 */
object DaraeiConfig {
    /**
     * Live Daraei PWA base URL (always include trailing slash).
     */
    const val BASE_URL: String = "https://darayi.clearworks.workers.dev/"

    /**
     * Custom URI scheme used for opening specific PWA paths from widgets or OAuth callbacks.
     * Example: daraei://open?path=/portfolio
     */
    const val DEEP_LINK_SCHEME: String = "daraei"

    /**
     * Primary trusted host parsed from [BASE_URL].
     */
    val primaryHost: String = URI(BASE_URL).host.lowercase()

    /**
     * Additional trusted hosts allowed to stay inside the WebView (if you ever add a custom domain
     * alongside workers.dev during migration).
     */
    val allowedHosts: Set<String> = setOf(primaryHost)

    /**
     * Resolves a relative path (e.g. "/portfolio") or deep link URI into a safe, same-origin
     * HTTPS URL under [BASE_URL]. Returns [BASE_URL] for any invalid or untrusted input.
     */
    fun resolveSafeAppUrl(rawTarget: String?): String {
        if (rawTarget.isNullOrBlank()) return BASE_URL
        val trimmed = rawTarget.trim()

        // Relative path such as "/portfolio" or "watchlist"
        if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
            return BASE_URL.trimEnd('/') + trimmed
        }

        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return BASE_URL
        val scheme = parsed.scheme?.lowercase()

        // Custom app deep link: daraei://open?path=/portfolio or daraei://portfolio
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

        // Full HTTPS URL matching our trusted host allowlist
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
