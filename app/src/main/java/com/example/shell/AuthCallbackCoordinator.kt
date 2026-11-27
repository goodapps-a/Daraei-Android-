package com.example.shell

import com.example.config.DaraeiConfig
import com.example.widget.api.AppAuthExchangeResult
import java.util.concurrent.atomic.AtomicLong

sealed interface AuthCallbackOutcome {
    data object NotAuthCallback : AuthCallbackOutcome
    data object DuplicateIgnored : AuthCallbackOutcome
    data object CancelledByLogout : AuthCallbackOutcome
    data class Authenticated(val token: String, val targetUrl: String) : AuthCallbackOutcome
    data class AuthFailed(val errorKey: String, val targetUrl: String) : AuthCallbackOutcome
}

/**
 * Coordinates Android OAuth callback handling so that:
 * 1) Concurrent or repeated deliveries of the same one-time code are atomically deduplicated
 *    before any network exchange call is made.
 * 2) Raw session tokens, custom schemes, untrusted hosts/paths, and conflicting parameters are
 *    rejected by [DaraeiConfig.parseAuthCallback].
 * 3) Explicit logout increments [sessionEpoch] so any in-flight exchange started prior to logout
 *    can never restore an authenticated session.
 * 4) Every cancellation, expiry, rate limit, and network error maps cleanly to a safe error key.
 */
class AuthCallbackCoordinator(
    private val exchangeCodeFn: suspend (String) -> AppAuthExchangeResult,
) {
    private val lock = Any()
    private val processedCodes = ArrayDeque<String>()
    private val seenCodeSet = HashSet<String>()
    private val sessionEpoch = AtomicLong(0L)

    /**
     * Invalidates any currently in-flight callback code exchanges so they cannot restore a session
     * after an explicit logout.
     */
    fun invalidateInFlightCallbacks(): Long = sessionEpoch.incrementAndGet()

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

        val epochAtStart = sessionEpoch.get()
        if (!claimCodeOnce(code)) {
            return AuthCallbackOutcome.DuplicateIgnored
        }

        val res = exchangeCodeFn(code)

        // If the user explicitly logged out while the exchange was in flight, drop the result
        // so a stale session is never restored.
        if (sessionEpoch.get() != epochAtStart) {
            return AuthCallbackOutcome.CancelledByLogout
        }

        return when (res) {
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
