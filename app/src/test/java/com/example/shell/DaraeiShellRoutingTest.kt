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
        val payload = DaraeiConfig.parseAuthCallback(
            "daraei://auth-callback?token=abc.def.ghi&path=%2Fportfolio",
        )
        assertEquals("abc.def.ghi", payload?.token)
        assertEquals("https://darayi.clearworks.workers.dev/portfolio", payload?.targetUrl)
    }

    @Test
    fun parseAuthCallback_rejectsUntrustedRedirectHost() {
        val payload = DaraeiConfig.parseAuthCallback(
            "daraei://auth-callback?token=xyz&url=https%3A%2F%2Fevil.example.com%2Fsteal",
        )
        assertEquals("xyz", payload?.token)
        assertEquals(DaraeiConfig.BASE_URL, payload?.targetUrl)
    }
}
