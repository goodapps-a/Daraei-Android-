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
    fun parseAuthCallback_extractsTokenAndTrustedPath() {
        val validToken = "daraei_sess_token_0123456789abcdef"
        val payload = DaraeiConfig.parseAuthCallback(
            "daraei://auth-callback?token=$validToken&path=%2Fportfolio",
        )
        assertEquals(validToken, payload?.token)
        assertEquals("https://darayi.clearworks.workers.dev/portfolio", payload?.targetUrl)
    }

    @Test
    fun parseAuthCallback_rejectsUntrustedRedirectHost() {
        val validToken = "daraei_sess_token_fedcba9876543210"
        val payload = DaraeiConfig.parseAuthCallback(
            "daraei://auth-callback?token=$validToken&url=https%3A%2F%2Fevil.example.com%2Fsteal",
        )
        assertEquals(validToken, payload?.token)
        assertEquals(DaraeiConfig.BASE_URL, payload?.targetUrl)
    }

    @Test
    fun parseAuthCallback_supportsVerifiedHttpsAppLinkCodeAndErrors() {
        val code = "one_time_exchange_code_1234567890"
        val codePayload = DaraeiConfig.parseAuthCallback(
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code",
        )
        assertEquals(code, codePayload?.exchangeCode)
        assertEquals(null, codePayload?.token)
        assertEquals(DaraeiConfig.BASE_URL, codePayload?.targetUrl)

        val errPayload = DaraeiConfig.parseAuthCallback(
            "https://darayi.clearworks.workers.dev/auth/app-callback?auth_error=denied",
        )
        assertEquals("denied", errPayload?.authError)
        assertEquals(null, errPayload?.token)
    }

    @Test
    fun parseAuthCallback_rejectsMalformedOrTooShortToken() {
        val shortPayload = DaraeiConfig.parseAuthCallback(
            "daraei://auth-callback#login_token=short",
        )
        assertEquals(null, shortPayload?.token)
        assertEquals("invalid", shortPayload?.authError)

        val injectedPayload = DaraeiConfig.parseAuthCallback(
            "daraei://auth-callback?token=bad%20token%3Balert(1)",
        )
        assertEquals(null, injectedPayload?.token)
        assertEquals("invalid", injectedPayload?.authError)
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
