package com.example.shell

import com.example.config.DaraeiConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DaraeiShellRoutingTest {

    @Test
    fun resolveSafeAppUrl_returnsBaseUrlForBlankInput() {
        assertEquals(DaraeiConfig.BASE_URL, DaraeiConfig.resolveSafeAppUrl(null))
        assertEquals(DaraeiConfig.BASE_URL, DaraeiConfig.resolveSafeAppUrl("   "))
    }

    @Test
    fun resolveSafeAppUrl_resolvesRelativePathUnderBaseUrl() {
        assertEquals(
            "https://darayi.clearworks.workers.dev/portfolio",
            DaraeiConfig.resolveSafeAppUrl("/portfolio"),
        )
    }

    @Test
    fun resolveSafeAppUrl_resolvesCustomSchemeDeepLink() {
        assertEquals(
            "https://darayi.clearworks.workers.dev/watchlist",
            DaraeiConfig.resolveSafeAppUrl("daraei://open?path=%2Fwatchlist"),
        )
        assertEquals(
            "https://darayi.clearworks.workers.dev/portfolio",
            DaraeiConfig.resolveSafeAppUrl("daraei://portfolio"),
        )
    }

    @Test
    fun resolveSafeAppUrl_rejectsUntrustedHostAndProtocolRelativeUrls() {
        assertEquals(
            DaraeiConfig.BASE_URL,
            DaraeiConfig.resolveSafeAppUrl("https://evil.example.com/phishing"),
        )
        assertEquals(
            DaraeiConfig.BASE_URL,
            DaraeiConfig.resolveSafeAppUrl("//evil.example.com/phishing"),
        )
        assertEquals(
            DaraeiConfig.BASE_URL,
            DaraeiConfig.resolveSafeAppUrl("javascript:alert(1)"),
        )
    }

    @Test
    fun navigationPolicy_loadsDaraeiHttpsLinksInsideWebView() {
        val action = WebViewNavigationPolicy.decide("https://darayi.clearworks.workers.dev/dashboard")
        assertEquals(NavigationAction.LoadInWebView, action)
    }

    @Test
    fun navigationPolicy_routesGoogleOAuthToCustomTab() {
        val action = WebViewNavigationPolicy.decide("https://accounts.google.com/o/oauth2/v2/auth")
        assertTrue(action is NavigationAction.OpenOAuthInCustomTab)
    }

    @Test
    fun navigationPolicy_interceptsDaraeiGoogleStartForCustomTabWithAndroidFlag() {
        val action = WebViewNavigationPolicy.decide("https://darayi.clearworks.workers.dev/api/auth/google/start")
        assertEquals(
            NavigationAction.OpenOAuthInCustomTab("https://darayi.clearworks.workers.dev/api/auth/google/start?app=android"),
            action,
        )

        val withQueryAndFragment = WebViewNavigationPolicy.decide(
            "https://darayi.clearworks.workers.dev/api/auth/google/start?next=%2Fportfolio#top",
        )
        assertEquals(
            NavigationAction.OpenOAuthInCustomTab(
                "https://darayi.clearworks.workers.dev/api/auth/google/start?next=%2Fportfolio&app=android#top",
            ),
            withQueryAndFragment,
        )
    }

    @Test
    fun navigationPolicy_routesExternalWebsiteToCustomTab() {
        val action = WebViewNavigationPolicy.decide("https://tgju.org/")
        assertTrue(action is NavigationAction.OpenExternalInCustomTab)
    }

    @Test
    fun navigationPolicy_routesMailtoAndTelToSystemIntent() {
        assertTrue(WebViewNavigationPolicy.decide("mailto:support@example.com") is NavigationAction.OpenSystemIntent)
        assertTrue(WebViewNavigationPolicy.decide("tel:+982100000000") is NavigationAction.OpenSystemIntent)
    }

    @Test
    fun navigationPolicy_blocksDangerousSchemes() {
        assertEquals(NavigationAction.Block, WebViewNavigationPolicy.decide("javascript:alert(1)"))
        assertEquals(NavigationAction.Block, WebViewNavigationPolicy.decide("file:///etc/passwd"))
        assertEquals(NavigationAction.Block, WebViewNavigationPolicy.decide("data:text/html,<h1>x</h1>"))
    }

    @Test
    fun parseAuthCallback_extractsOneTimeCodeAndTrustedPath() {
        val validCode = "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2"
        val payload = DaraeiConfig.parseAuthCallback(
            "daraei://auth-callback?code=$validCode&path=%2Fportfolio",
        )
        assertEquals(validCode, payload?.exchangeCode)
        assertEquals(null, payload?.token)
        assertEquals(null, payload?.authError)
        assertEquals("https://darayi.clearworks.workers.dev/portfolio", payload?.targetUrl)
    }

    @Test
    fun parseAuthCallback_rejectsUntrustedRedirectHost() {
        val validCode = "z9y8x7w6v5u4t3s2r1q0p9o8n7m6l5k4j3i2h1g0f9e8"
        val payload = DaraeiConfig.parseAuthCallback(
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode&url=https%3A%2F%2Fevil.example.com%2Fsteal",
        )
        assertEquals(validCode, payload?.exchangeCode)
        assertEquals(DaraeiConfig.BASE_URL, payload?.targetUrl)
    }

    @Test
    fun parseAuthCallback_supportsVerifiedHttpsAppLinkCodeAndErrors() {
        val code = "one_time_exchange_code_1234567890abcdef123456"
        val codePayload = DaraeiConfig.parseAuthCallback(
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code",
        )
        assertEquals(code, codePayload?.exchangeCode)
        assertEquals(null, codePayload?.token)
        assertEquals(null, codePayload?.authError)
        assertEquals(DaraeiConfig.BASE_URL, codePayload?.targetUrl)

        val errPayload = DaraeiConfig.parseAuthCallback(
            "https://darayi.clearworks.workers.dev/auth/app-callback?auth_error=denied",
        )
        assertEquals("denied", errPayload?.authError)
        assertEquals(null, errPayload?.exchangeCode)
        assertEquals(null, errPayload?.token)
    }

    @Test
    fun parseAuthCallback_rejectsRawSessionTokensAndWeakCodesInUrls() {
        // Raw session tokens must NEVER be accepted via URL query or fragment
        val rawTokenScheme = DaraeiConfig.parseAuthCallback(
            "daraei://auth-callback#login_token=daraei_sess_token_0123456789abcdef",
        )
        assertEquals(null, rawTokenScheme?.token)
        assertEquals(null, rawTokenScheme?.exchangeCode)
        assertEquals("invalid", rawTokenScheme?.authError)

        val rawTokenHttps = DaraeiConfig.parseAuthCallback(
            "https://darayi.clearworks.workers.dev/auth/app-callback?token=daraei_sess_token_0123456789abcdef",
        )
        assertEquals(null, rawTokenHttps?.token)
        assertEquals(null, rawTokenHttps?.exchangeCode)
        assertEquals("invalid", rawTokenHttps?.authError)

        // Short / malformed one-time codes must be rejected
        val shortCode = DaraeiConfig.parseAuthCallback(
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=too_short",
        )
        assertEquals(null, shortCode?.exchangeCode)
        assertEquals("invalid", shortCode?.authError)

        // Untrusted HTTPS host must return null
        assertEquals(
            null,
            DaraeiConfig.parseAuthCallback("https://evil.example.com/auth/app-callback?code=a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8"),
        )
    }

    @Test
    fun resolveSafeAppUrl_preventsOAuthRedirectLoops() {
        assertEquals(DaraeiConfig.BASE_URL, DaraeiConfig.resolveSafeAppUrl("/api/auth/google/start"))
        assertEquals(
            DaraeiConfig.BASE_URL,
            DaraeiConfig.resolveSafeAppUrl("https://darayi.clearworks.workers.dev/auth/app-callback"),
        )
    }
}
