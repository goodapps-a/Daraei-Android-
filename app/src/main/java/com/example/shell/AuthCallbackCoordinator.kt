package com.example.shell

import com.example.config.DaraeiConfig
import com.example.widget.api.AppAuthExchangeResult

sealed interface AuthCallbackOutcome {
    data object NotAuthCallback : AuthCallbackOutcome
    data object DuplicateIgnored : AuthCallbackOutcome
    data class Authenticated(val token: String, val targetUrl: String) : AuthCallbackOutcome
    data class AuthFailed(val errorKey: String, val targetUrl: String) : AuthCallbackOutcome
}

/**
 * Coordinates Android OAuth callback handling so that:
 * 1) Duplicate deliveries of the same one-time code (e.g. App Link + Custom Scheme fallback or
 *    re-delivered `onNewIntent`) are safely ignored without making a second exchange call.
 * 2) Raw session tokens in callback URLs are rejected.
 * 3) Every cancellation, expiry, rate limit, and network error maps cleanly to a safe error key.
 */
class AuthCallbackCoordinator(
    private val exchangeCodeFn: suspend (String) -> AppAuthExchangeResult,
) {
    private val lock = Any()
    private val processedCodes = ArrayDeque<String>()
    private val seenCodeSet = HashSet<String>()

    suspend fun handleCallbackUri(rawUri: String?): AuthCallbackOutcome {
        val payload = DaraeiConfig.parseAuthCallback(rawUri) ?: return AuthCallbackOutcome.NotAuthCallback

        if (!payload.authError.isNullOrBlank()) {
            return AuthCallbackOutcome.AuthFailed(
                errorKey = payload.authError,
                targetUrl = payload.targetUrl,
            )
        }

        val code = payload.exchangeCode
        if (code.isNullOrBlank()) {
            return AuthCallbackOutcome.AuthFailed(
                errorKey = "invalid",
                targetUrl = payload.targetUrl,
            )
        }

        if (!claimCodeOnce(code)) {
            return AuthCallbackOutcome.DuplicateIgnored
        }

        return when (val res = exchangeCodeFn(code)) {
            is AppAuthExchangeResult.Success -> {
                if (DaraeiConfig.isValidAuthToken(res.token)) {
                    AuthCallbackOutcome.Authenticated(
                        token = res.token,
                        targetUrl = payload.targetUrl,
                    )
                } else {
                    AuthCallbackOutcome.AuthFailed("token", payload.targetUrl)
                }
            }
            AppAuthExchangeResult.ExpiredOrReused ->
                AuthCallbackOutcome.AuthFailed("expired", payload.targetUrl)
            AppAuthExchangeResult.InvalidCode ->
                AuthCallbackOutcome.AuthFailed("invalid", payload.targetUrl)
            AppAuthExchangeResult.RateLimited ->
                AuthCallbackOutcome.AuthFailed("rate_limited", payload.targetUrl)
            AppAuthExchangeResult.NetworkError ->
                AuthCallbackOutcome.AuthFailed("network", payload.targetUrl)
            is AppAuthExchangeResult.ServerError ->
                AuthCallbackOutcome.AuthFailed("token", payload.targetUrl)
        }
    }

    private fun claimCodeOnce(code: String): Boolean {
        synchronized(lock) {
            if (!seenCodeSet.add(code)) {
                return false
            }
            processedCodes.addLast(code)
            while (processedCodes.size > MAX_REMEMBERED_CODES) {
                val oldest = processedCodes.removeFirst()
                seenCodeSet.remove(oldest)
            }
            return true
        }
    }

    companion object {
        private const val MAX_REMEMBERED_CODES = 32
    }
}
