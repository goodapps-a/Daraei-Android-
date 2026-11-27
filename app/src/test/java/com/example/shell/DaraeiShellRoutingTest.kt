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

        val deduplicatedAppParam = WebViewNavigationPolicy.decide(
            "https://darayi.clearworks.workers.dev/api/auth/google/start?app=web&next=%2F&app=android#sec",
        )
        assertEquals(
            NavigationAction.OpenOAuthInCustomTab(
                "https://darayi.clearworks.workers.dev/api/auth/google/start?next=%2F&app=android#sec",
            ),
            deduplicatedAppParam,
        )
    }

    @Test
    fun navigationPolicy_rejectsSpoofedSubdomainFromWebView() {
        val action = WebViewNavigationPolicy.decide("https://evil.darayi.clearworks.workers.dev/api/auth/google/start")
        assertTrue(action is NavigationAction.OpenExternalInCustomTab)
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
    fun parseAuthCallback_disablesCustomSchemeForProductionAuth() {
        val validCode = "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2"
        assertEquals(
            null,
            DaraeiConfig.parseAuthCallback("daraei://auth-callback?code=$validCode"),
        )
        assertEquals(
            null,
            DaraeiConfig.parseAuthCallback("daraei://auth-callback?code=$validCode&path=%2Fportfolio"),
        )
        assertEquals(
            null,
            DaraeiConfig.parseAuthCallback("daraei://auth-callback?auth_error=denied"),
        )
        assertEquals(
            DaraeiConfig.BASE_URL,
            DaraeiConfig.resolveSafeAppUrl("daraei://auth-callback?path=%2Fportfolio"),
        )
    }

    @Test
    fun parseAuthCallback_extractsOneTimeCodeAndTrustedPathFromVerifiedHttpsAppLink() {
        val validCode = "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2"
        val payload = DaraeiConfig.parseAuthCallback(
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode&path=%2Fportfolio",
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
    fun parseAuthCallback_rejectsRawSessionTokensInQueryOrFragmentEvenWithValidCode() {
        val validCode = "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2"
        val rawTokenUrls = listOf(
            "https://darayi.clearworks.workers.dev/auth/app-callback?token=daraei_sess_token_0123456789abcdef",
            "https://darayi.clearworks.workers.dev/auth/app-callback?login_token=daraei_sess_token_0123456789abcdef",
            "https://darayi.clearworks.workers.dev/auth/app-callback?sessionToken=daraei_sess_token_0123456789abcdef",
            "https://darayi.clearworks.workers.dev/auth/app-callback?access_token=daraei_sess_token_0123456789abcdef",
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode&token=daraei_sess_token_0123456789abcdef",
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode&sessionToken=daraei_sess_token_0123456789abcdef",
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode#token=daraei_sess_token_0123456789abcdef",
            "https://darayi.clearworks.workers.dev/auth/app-callback#login_token=daraei_sess_token_0123456789abcdef",
            "https://darayi.clearworks.workers.dev/auth/app-callback#code=$validCode",
        )

        for (url in rawTokenUrls) {
            val res = DaraeiConfig.parseAuthCallback(url)
            assertEquals("Expected null token for $url", null, res?.token)
            assertEquals("Expected null exchangeCode for $url", null, res?.exchangeCode)
            assertEquals("Expected invalid authError for $url", "invalid", res?.authError)
        }
    }

    @Test
    fun parseAuthCallback_rejectsIncorrectHostSchemePortOrPath() {
        val validCode = "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2"
        val nonCallbackUrls = listOf(
            "http://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode",
            "https://evil.example.com/auth/app-callback?code=$validCode",
            "https://evil.darayi.clearworks.workers.dev/auth/app-callback?code=$validCode",
            "https://darayi.clearworks.workers.dev:8443/auth/app-callback?code=$validCode",
            "https://attacker@darayi.clearworks.workers.dev/auth/app-callback?code=$validCode",
            "https://darayi.clearworks.workers.dev/auth/app-callback/extra?code=$validCode",
            "https://darayi.clearworks.workers.dev/auth/app-callback/?code=$validCode",
            "https://darayi.clearworks.workers.dev/auth/other?code=$validCode",
        )

        for (url in nonCallbackUrls) {
            assertEquals("Expected null for non-matching callback $url", null, DaraeiConfig.parseAuthCallback(url))
        }
    }

    @Test
    fun parseAuthCallback_rejectsMalformedDuplicateUnexpectedAndConflictingParams() {
        val code1 = "a1b2c3d4e5f6g7h8i9j0k1l2m3n4o5p6q7r8s9t0u1v2"
        val code2 = "z9y8x7w6v5u4t3s2r1q0p9o8n7m6l5k4j3i2h1g0f9e8"
        // Malformed percent-encoding in URI is rejected outright (null)
        assertEquals(
            null,
            DaraeiConfig.parseAuthCallback("https://darayi.clearworks.workers.dev/auth/app-callback?code=%ZZinvalid"),
        )

        val invalidUrls = listOf(
            // Short / weak code
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=too_short",
            // Empty query
            "https://darayi.clearworks.workers.dev/auth/app-callback",
            // Malformed query syntax
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code1&",
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code1&bareflag",
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=",
            "https://darayi.clearworks.workers.dev/auth/app-callback?=missingkey",
            // Duplicate parameters (exact and case-insensitive)
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code1&code=$code2",
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code1&CODE=$code2",
            "https://darayi.clearworks.workers.dev/auth/app-callback?auth_error=denied&auth_error=state",
            // Unexpected parameter key
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code1&unexpected=1",
            // Conflicting auth_error + code, auth_error + error, url + path
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code1&auth_error=denied",
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code1&error=denied",
            "https://darayi.clearworks.workers.dev/auth/app-callback?auth_error=denied&error=state",
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code1&url=https%3A%2F%2Fdarayi.clearworks.workers.dev%2F&path=%2Fportfolio",
        )

        for (url in invalidUrls) {
            val res = DaraeiConfig.parseAuthCallback(url)
            assertEquals("Expected null exchangeCode for $url", null, res?.exchangeCode)
            assertEquals("Expected invalid authError for $url", "invalid", res?.authError)
        }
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
