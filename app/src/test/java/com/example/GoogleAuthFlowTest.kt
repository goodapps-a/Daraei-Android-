package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import androidx.test.core.app.ApplicationProvider
import com.example.bridge.AndroidWebSessionCleaner
import com.example.bridge.DaraeiJsBridge
import com.example.bridge.SecureTokenStore
import com.example.bridge.WebSessionCleaner
import com.example.config.DaraeiConfig
import com.example.shell.AuthCallbackCoordinator
import com.example.shell.AuthCallbackOutcome
import com.example.widget.api.AppAuthExchangeResult
import com.example.widget.api.DaraeiWidgetApiService
import com.example.widget.api.UserDataFetchResult
import com.example.widget.cache.WidgetCacheStore
import com.example.widget.model.CurrencyUnit
import com.example.widget.model.PortfolioHoldingInput
import com.example.widget.model.PortfolioSnapshot
import com.example.widget.model.WatchlistItem
import com.example.widget.model.WatchlistSnapshot
import com.example.widget.repository.DaraeiWidgetRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class GoogleAuthFlowTest {

    private lateinit var context: Context
    private lateinit var testAesKey: SecretKey

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val keyGen = KeyGenerator.getInstance("AES")
        keyGen.init(256)
        testAesKey = keyGen.generateKey()
    }

    private fun buildInterceptedApiService(
        handler: (okhttp3.Request, String) -> Response,
    ): DaraeiWidgetApiService {
        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val bodyText = req.body?.let { body ->
                        val buf = Buffer()
                        body.writeTo(buf)
                        buf.readUtf8()
                    }.orEmpty()
                    handler(req, bodyText)
                },
            )
            .build()
        return DaraeiWidgetApiService(
            baseUrl = DaraeiConfig.BASE_URL,
            customClient = client,
        )
    }

    private fun jsonResponse(
        request: okhttp3.Request,
        code: Int,
        json: String,
    ): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("HTTP $code")
            .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }

    @Test
    fun exchangeAppAuthCode_postsExactEndpointHeadersAndParsesValidToken() = runTest {
        val validCode = "otc_256bit_entropy_0123456789abcdef0123456789abcdef"
        val issuedToken = "daraei_live_session_token_abcdef0123456789_xyz"
        var capturedUrl = ""
        var capturedMethod = ""
        var capturedCacheControl = ""
        var capturedRequestedWith = ""
        var capturedCodeInBody = ""

        val api = buildInterceptedApiService { req, body ->
            capturedUrl = req.url.toString()
            capturedMethod = req.method
            capturedCacheControl = req.header("Cache-Control").orEmpty()
            capturedRequestedWith = req.header("X-Requested-With").orEmpty()
            capturedCodeInBody = JSONObject(body).optString("code")
            jsonResponse(req, 200, """{"ok":true,"token":"$issuedToken"}""")
        }

        val result = api.exchangeAppAuthCodeResult(validCode)
        assertEquals(AppAuthExchangeResult.Success(issuedToken), result)
        assertEquals("https://darayi.clearworks.workers.dev/api/auth/app/exchange", capturedUrl)
        assertEquals("POST", capturedMethod)
        assertEquals("no-store", capturedCacheControl)
        assertEquals("com.aistudio.daraei.k7m2px", capturedRequestedWith)
        assertEquals(validCode, capturedCodeInBody)
    }

    @Test
    fun exchangeAppAuthCode_mapsExpiredReusedRateLimitAndNetworkErrorsAccurately() = runTest {
        val validCode = "otc_256bit_entropy_fedcba9876543210fedcba9876543210"

        val expiredApi = buildInterceptedApiService { req, _ ->
            jsonResponse(req, 401, """{"ok":false,"error":"expired_or_used"}""")
        }
        assertEquals(AppAuthExchangeResult.ExpiredOrReused, expiredApi.exchangeAppAuthCodeResult(validCode))

        val reusedConflictApi = buildInterceptedApiService { req, _ ->
            jsonResponse(req, 409, """{"ok":false,"error":"already_used"}""")
        }
        assertEquals(AppAuthExchangeResult.ExpiredOrReused, reusedConflictApi.exchangeAppAuthCodeResult(validCode))

        val goneApi = buildInterceptedApiService { req, _ ->
            jsonResponse(req, 410, """{"ok":false,"error":"expired"}""")
        }
        assertEquals(AppAuthExchangeResult.ExpiredOrReused, goneApi.exchangeAppAuthCodeResult(validCode))

        val badReqApi = buildInterceptedApiService { req, _ ->
            jsonResponse(req, 400, """{"ok":false,"error":"invalid_code"}""")
        }
        assertEquals(AppAuthExchangeResult.InvalidCode, badReqApi.exchangeAppAuthCodeResult(validCode))

        val rateLimitedApi = buildInterceptedApiService { req, _ ->
            jsonResponse(req, 429, """{"ok":false,"error":"rate_limited"}""")
        }
        assertEquals(AppAuthExchangeResult.RateLimited, rateLimitedApi.exchangeAppAuthCodeResult(validCode))

        val malformedApi = buildInterceptedApiService { req, _ ->
            jsonResponse(req, 200, """{"ok":true,"token":"bad"}""")
        }
        assertTrue(malformedApi.exchangeAppAuthCodeResult(validCode) is AppAuthExchangeResult.ServerError)

        val networkFailApi = buildInterceptedApiService { _, _ ->
            throw IOException("offline")
        }
        assertEquals(AppAuthExchangeResult.NetworkError, networkFailApi.exchangeAppAuthCodeResult(validCode))

        // Short code is rejected client-side without making any network call
        val shortCodeApi = buildInterceptedApiService { _, _ ->
            throw AssertionError("Network must not be called for invalid short code")
        }
        assertEquals(AppAuthExchangeResult.InvalidCode, shortCodeApi.exchangeAppAuthCodeResult("short"))
    }

    @Test
    fun coordinator_rejectsDuplicateCallbackDeliveryHandlesErrorsWithoutLeakingCode() = runTest {
        val callCount = AtomicInteger(0)
        val validCode = "otc_unique_callback_code_0123456789abcdef0123456789"
        val issuedToken = "daraei_exchanged_token_0123456789abcdef"

        val coordinator = AuthCallbackCoordinator { code ->
            callCount.incrementAndGet()
            assertEquals(validCode, code)
            AppAuthExchangeResult.Success(issuedToken)
        }

        val appLinkUri = "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode"
        val customSchemeUri = "daraei://auth-callback?code=$validCode"

        // Custom scheme is disabled and ignored as NotAuthCallback
        assertEquals(AuthCallbackOutcome.NotAuthCallback, coordinator.handleCallbackUri(customSchemeUri))
        assertEquals(0, callCount.get())

        val first = coordinator.handleCallbackUri(appLinkUri)
        assertEquals(
            AuthCallbackOutcome.Authenticated(issuedToken, DaraeiConfig.BASE_URL),
            first,
        )

        // Repeated delivery of the exact same Verified App Link code is ignored
        val duplicate = coordinator.handleCallbackUri(appLinkUri)
        assertEquals(AuthCallbackOutcome.DuplicateIgnored, duplicate)
        assertEquals(1, callCount.get())

        // Cancelled authentication does not invoke the exchange endpoint
        val cancelled = coordinator.handleCallbackUri(
            "https://darayi.clearworks.workers.dev/auth/app-callback?auth_error=denied",
        )
        assertEquals(AuthCallbackOutcome.AuthFailed("denied", DaraeiConfig.BASE_URL), cancelled)
        assertEquals(1, callCount.get())

        // Expired / network errors map to safe keys that never include the secret code
        val expiredCode = "otc_expired_code_secret_0123456789abcdef0123456789"
        val expiredCoordinator = AuthCallbackCoordinator { AppAuthExchangeResult.ExpiredOrReused }
        val expiredOutcome = expiredCoordinator.handleCallbackUri(
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$expiredCode",
        ) as AuthCallbackOutcome.AuthFailed
        assertEquals("expired", expiredOutcome.errorKey)
        assertFalse(expiredOutcome.errorKey.contains(expiredCode))

        val networkCoordinator = AuthCallbackCoordinator { AppAuthExchangeResult.NetworkError }
        val networkOutcome = networkCoordinator.handleCallbackUri(
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=otc_network_fail_code_0123456789abcdef0123456789",
        ) as AuthCallbackOutcome.AuthFailed
        assertEquals("network", networkOutcome.errorKey)

        // Non-auth URL returns NotAuthCallback
        assertEquals(
            AuthCallbackOutcome.NotAuthCallback,
            coordinator.handleCallbackUri("https://darayi.clearworks.workers.dev/portfolio"),
        )
    }

    @Test
    fun coordinator_concurrentSameCodeExchangesExecuteExactlyOnce() = runTest {
        val exchangeCalls = AtomicInteger(0)
        val releaseExchange = CompletableDeferred<Unit>()
        val validCode = "otc_concurrent_code_0123456789abcdef0123456789abcd"
        val issuedToken = "daraei_concurrent_session_token_0123456789abcdef"

        val coordinator = AuthCallbackCoordinator { code ->
            assertEquals(validCode, code)
            exchangeCalls.incrementAndGet()
            releaseExchange.await()
            AppAuthExchangeResult.Success(issuedToken)
        }

        val uri = "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode"
        val jobs = List(8) {
            async { coordinator.handleCallbackUri(uri) }
        }
        advanceUntilIdle()
        releaseExchange.complete(Unit)
        val outcomes = jobs.awaitAll()

        assertEquals(1, exchangeCalls.get())
        assertEquals(1, outcomes.count { it == AuthCallbackOutcome.Authenticated(issuedToken, DaraeiConfig.BASE_URL) })
        assertEquals(7, outcomes.count { it == AuthCallbackOutcome.DuplicateIgnored })
    }

    @Test
    fun coordinator_explicitLogoutCancelsInFlightExchangeAndPreventsSessionRestore() = runTest {
        val exchangeStarted = CompletableDeferred<Unit>()
        val releaseExchange = CompletableDeferred<Unit>()
        val validCode = "otc_inflight_logout_code_0123456789abcdef0123456789"
        val issuedToken = "daraei_late_session_token_0123456789abcdef"

        val coordinator = AuthCallbackCoordinator {
            exchangeStarted.complete(Unit)
            releaseExchange.await()
            AppAuthExchangeResult.Success(issuedToken)
        }

        val pendingExchange = async {
            coordinator.handleCallbackUri(
                "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode",
            )
        }

        exchangeStarted.await()
        // Explicit logout occurs while the one-time-code exchange is still in flight
        coordinator.invalidateInFlightCallbacks()
        releaseExchange.complete(Unit)

        assertEquals(AuthCallbackOutcome.CancelledByLogout, pendingExchange.await())
    }

    @Test
    fun secureTokenStore_encryptsAndPersistsAndClearsAuthToken() {
        val store = SecureTokenStore(context) { testAesKey }
        val token = "daraei_secure_persisted_token_0123456789abcdef"

        store.clearAuthToken()
        assertFalse(store.hasAuthToken())
        assertNull(store.getAuthToken())

        store.saveAuthToken(token)
        assertTrue(store.hasAuthToken())
        assertEquals(token, store.getAuthToken())

        // Raw SharedPreferences value must be AES-GCM ciphertext, never plaintext
        val rawStored = context.getSharedPreferences("daraei_secure_bridge_prefs", Context.MODE_PRIVATE)
            .getString("encrypted_auth_token", null)
        assertNotEquals(token, rawStored)
        assertFalse(rawStored.orEmpty().contains("daraei_secure_persisted_token"))

        store.clearAuthToken()
        assertFalse(store.hasAuthToken())
        assertNull(store.getAuthToken())
    }

    @Test
    fun jsBridge_logoutClearsTokenAndPrivatePortfolioWhileInitialEmptySyncPreservesFreshLogin() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = SecureTokenStore(context) { testAesKey }
        val cache = WidgetCacheStore(context)
        val freshToken = "daraei_fresh_login_token_0123456789abcdef"
        val cookieClearCalls = AtomicInteger(0)
        val authClearedCallbackCalls = AtomicInteger(0)

        store.saveAuthToken(freshToken)
        store.saveCurrencyUnit(CurrencyUnit.RIAL)
        cache.saveWatchlist(
            WatchlistSnapshot(
                items = listOf(WatchlistItem("usd", "دلار آمریکا", "USD", 293045.0, -0.1, isFeatured = true)),
                lastUpdatedEpochMillis = 1_700_000_000_000L,
            ),
        )
        cache.savePortfolio(
            PortfolioSnapshot(
                holdings = listOf(
                    PortfolioHoldingInput(
                        id = "btc",
                        name = "بیت‌کوین",
                        symbol = "BTC",
                        quantity = 0.5,
                        averageBuyPrice = 5_000_000_000.0,
                        currentPrice = 5_500_000_000.0,
                    ),
                ),
                lastUpdatedEpochMillis = 1_700_000_000_000L,
            ),
        )

        val fakeCleaner = object : WebSessionCleaner {
            override fun clearAllCookies(onComplete: () -> Unit) {
                cookieClearCalls.incrementAndGet()
                onComplete()
            }
        }

        val widgetRefreshCalls = AtomicInteger(0)
        val bridge = DaraeiJsBridge(
            context = context,
            onThemeUpdate = { _, _ -> },
            onAuthCleared = { authClearedCallbackCalls.incrementAndGet() },
            tokenStore = store,
            repository = DaraeiWidgetRepository(context, store) { widgetRefreshCalls.incrementAndGet() },
            sessionCleaner = fakeCleaner,
            ioDispatcher = dispatcher,
        )

        // 1. Non-explicit empty sync before localStorage receives the fresh token must NOT wipe login
        assertTrue(
            bridge.handleWebMessage(
                rawJson = """{"type":"syncPwaState","authToken":"","pwaStateJson":"","explicitLogout":false}""",
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )
        advanceUntilIdle()
        assertEquals(freshToken, store.getAuthToken())
        assertEquals(1, cache.loadPortfolio().holdings.size)

        // 2. Explicit logout command clears token, private portfolio, and cookies without deleting
        // unrelated app preferences or public market watchlist cache
        assertTrue(
            bridge.handleWebMessage(
                rawJson = """{"type":"clearAuthToken"}""",
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        advanceUntilIdle()
        assertNull(store.getAuthToken())
        assertTrue(cache.loadPortfolio().holdings.isEmpty())
        assertEquals(1, cookieClearCalls.get())
        assertEquals(1, authClearedCallbackCalls.get())
        assertTrue("Widgets must refresh after logout", widgetRefreshCalls.get() >= 1)
        assertEquals(CurrencyUnit.RIAL, store.getCurrencyUnit())
        assertEquals(1, cache.loadWatchlist().items.size)
    }

    @Test
    fun jsBridge_syncPwaStateExplicitLogoutTrueClearsAuthEvenWithStalePayload() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = SecureTokenStore(context) { testAesKey }
        val cache = WidgetCacheStore(context)
        val oldToken = "daraei_old_session_token_0123456789abcdef"
        val cookieClearCalls = AtomicInteger(0)
        val authClearedCalls = AtomicInteger(0)

        store.saveAuthToken(oldToken)
        cache.savePortfolio(
            PortfolioSnapshot(
                holdings = listOf(
                    PortfolioHoldingInput("gold18", "طلای ۱۸ عیار", "۱۸ عیار", 1.0, 20_000_000.0, 25_000_000.0),
                ),
                lastUpdatedEpochMillis = 1_700_000_000_000L,
            ),
        )

        val bridge = DaraeiJsBridge(
            context = context,
            onThemeUpdate = { _, _ -> },
            onAuthCleared = { authClearedCalls.incrementAndGet() },
            tokenStore = store,
            repository = DaraeiWidgetRepository(context, store) {},
            sessionCleaner = object : WebSessionCleaner {
                override fun clearAllCookies(onComplete: () -> Unit) {
                    cookieClearCalls.incrementAndGet()
                    onComplete()
                }
            },
            ioDispatcher = dispatcher,
        )

        val staleState = """{"holdings":[{"assetId":"gold18","qty":1,"buyPrice":20000000,"fee":0,"side":"buy"}]}"""
        val msg = JSONObject()
            .put("type", "syncPwaState")
            .put("authToken", oldToken)
            .put("pwaStateJson", staleState)
            .put("explicitLogout", true)
            .toString()

        assertTrue(bridge.handleWebMessage(msg, DaraeiConfig.trustedOrigin, isMainFrame = true))
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        advanceUntilIdle()

        assertNull(store.getAuthToken())
        assertTrue(cache.loadPortfolio().holdings.isEmpty())
        assertEquals(1, cookieClearCalls.get())
        assertEquals(1, authClearedCalls.get())
    }

    @Test
    fun jsBridge_preventsStaleTokenRestorationFromQueuedOrDelayedSyncAfterLogout() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = SecureTokenStore(context) { testAesKey }
        val cache = WidgetCacheStore(context)
        val oldToken = "daraei_logged_out_token_0123456789abcdef"
        val newToken = "daraei_new_fresh_login_token_9876543210fedcba"

        store.saveAuthToken(oldToken)
        val bridge = DaraeiJsBridge(
            context = context,
            onThemeUpdate = { _, _ -> },
            tokenStore = store,
            repository = DaraeiWidgetRepository(context, store) {},
            sessionCleaner = object : WebSessionCleaner {
                override fun clearAllCookies(onComplete: () -> Unit) = onComplete()
            },
            ioDispatcher = dispatcher,
        )

        // Queue a syncPwaState carrying oldToken BEFORE explicit logout runs on the IO dispatcher
        assertTrue(
            bridge.handleWebMessage(
                rawJson = """{"type":"syncPwaState","authToken":"$oldToken","pwaStateJson":"","explicitLogout":false}""",
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )

        // Explicit logout occurs before the queued sync executes
        assertTrue(
            bridge.handleWebMessage(
                rawJson = """{"type":"clearAuthToken"}""",
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )

        // Drain queued coroutines: the pre-logout sync MUST be aborted by the epoch check
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        advanceUntilIdle()
        assertNull("Queued pre-logout sync must not restore oldToken", store.getAuthToken())

        // A delayed message replaying the exact just-logged-out token MUST also be ignored
        assertTrue(
            bridge.handleWebMessage(
                rawJson = """{"type":"syncPwaState","authToken":"$oldToken","pwaStateJson":"","explicitLogout":false}""",
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )
        advanceUntilIdle()
        assertNull("Delayed replay of logged-out token must not restore session", store.getAuthToken())
        assertTrue(cache.loadPortfolio().holdings.isEmpty())

        // A genuine fresh login with a new token works normally
        bridge.onNativeLoginAccepted(newToken)
        assertTrue(
            bridge.handleWebMessage(
                rawJson = """{"type":"syncPwaState","authToken":"$newToken","pwaStateJson":"","explicitLogout":false}""",
                sourceOrigin = DaraeiConfig.trustedOrigin,
                isMainFrame = true,
            ),
        )
        advanceUntilIdle()
        assertEquals(newToken, store.getAuthToken())
    }

    @Test
    fun webSessionCleaner_removesPersistentAndSessionCookiesAndScopesStorageCleanup() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setCookie(
            DaraeiConfig.BASE_URL,
            "session_id=abc123; Path=/; Secure",
        )
        cookieManager.setCookie(
            DaraeiConfig.BASE_URL,
            "persistent_auth=xyz789; Max-Age=86400; Path=/; Secure",
        )
        assertFalse(cookieManager.getCookie(DaraeiConfig.BASE_URL).isNullOrBlank())

        val completed = AtomicBoolean(false)
        AndroidWebSessionCleaner().clearAllCookies {
            completed.set(true)
        }
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue("Cookie cleanup completion callback must fire", completed.get())
        assertTrue(
            "Both session and persistent cookies must be removed",
            cookieManager.getCookie(DaraeiConfig.BASE_URL).isNullOrBlank(),
        )

        // Verify targeted JS cleanup only clears auth keys and does not wipe unrelated guest data
        val js = AndroidWebSessionCleaner.CLEAR_WEB_AUTH_STORAGE_JS
        assertTrue(js.contains("darayi-auth-token"))
        assertTrue(js.contains("darayi-acct-"))
        assertFalse("Must not call localStorage.clear() globally", js.contains("localStorage.clear"))
        assertFalse("Must not touch guest preference key", js.contains("darayi-guest-v1"))
    }

    @Test
    fun appLinksManifest_matchesExactHttpsCallbackOnlyAndDisablesCustomSchemeAuth() {
        val pm = context.packageManager

        val validAppLinkIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://darayi.clearworks.workers.dev/auth/app-callback?code=otc_1234567890abcdef1234567890abcdef"),
        ).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            setPackage(context.packageName)
        }
        val validMatches = pm.queryIntentActivities(validAppLinkIntent, 0)
        assertTrue(
            "Expected MainActivity to match exact App Link /auth/app-callback",
            validMatches.any { it.activityInfo.name == MainActivity::class.java.name },
        )

        // Custom scheme auth-callback must NO LONGER match MainActivity
        val disabledCustomSchemeAuthIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("daraei://auth-callback?code=otc_1234567890abcdef1234567890abcdef"),
        ).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            setPackage(context.packageName)
        }
        assertTrue(
            "Hijackable daraei://auth-callback must not be registered in AndroidManifest",
            pm.queryIntentActivities(disabledCustomSchemeAuthIntent, 0).isEmpty(),
        )

        // Non-auth widget deep link daraei://open remains supported
        val widgetDeepLinkIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("daraei://open?path=%2Fportfolio"),
        ).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            setPackage(context.packageName)
        }
        assertTrue(
            "Non-auth daraei://open widget deep link should remain registered",
            pm.queryIntentActivities(widgetDeepLinkIntent, 0)
                .any { it.activityInfo.name == MainActivity::class.java.name },
        )

        val unrelatedPathIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://darayi.clearworks.workers.dev/portfolio"),
        ).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            setPackage(context.packageName)
        }
        assertTrue(
            "App Link filter must stay scoped only to /auth/app-callback",
            pm.queryIntentActivities(unrelatedPathIntent, 0).isEmpty(),
        )

        val untrustedHostIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://evil.example.com/auth/app-callback?code=otc_1234567890abcdef1234567890abcdef"),
        ).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            setPackage(context.packageName)
        }
        assertTrue(
            "Untrusted HTTPS host must never match MainActivity",
            pm.queryIntentActivities(untrustedHostIntent, 0).isEmpty(),
        )
    }

    @Test
    fun fetchUserDataResult_returnsUnauthorizedOnHttp401() = runTest {
        val api = buildInterceptedApiService { req, _ ->
            jsonResponse(req, 401, """{"ok":false,"error":"unauthorized"}""")
        }
        val result = api.fetchUserDataResult("expired_session_token_0123456789")
        assertEquals(UserDataFetchResult.Unauthorized, result)
    }

    @Test
    fun appLinksManifest_acceptsPackagePinnedChromeIntentFallbackUri() {
        val code = "otc_chrome_intent_1234567890abcdef1234567890abcd"
        val chromeIntentUri =
            "intent://darayi.clearworks.workers.dev/auth/app-callback?code=$code" +
                "#Intent;scheme=https;package=com.aistudio.daraei.k7m2px;end"
        val parsedIntent = Intent.parseUri(chromeIntentUri, Intent.URI_INTENT_SCHEME)
        assertEquals("com.aistudio.daraei.k7m2px", parsedIntent.`package`)
        assertEquals(
            "https://darayi.clearworks.workers.dev/auth/app-callback?code=$code",
            parsedIntent.dataString,
        )

        val payload = DaraeiConfig.parseAuthCallback(parsedIntent.dataString)
        assertEquals(code, payload?.exchangeCode)
        assertNull(payload?.authError)

        // Package name in Robolectric matches application context; rewrite package to test pm resolution
        parsedIntent.setPackage(context.packageName)
        val matches = context.packageManager.queryIntentActivities(parsedIntent, 0)
        assertTrue(
            "MainActivity must resolve package-pinned https intent:// callback",
            matches.any { it.activityInfo.name == MainActivity::class.java.name },
        )
    }

    @Test
    fun systemThemeSync_tracksPhoneDarkModeAndBuildsExpectedSyncScripts() {
        val selectionStore = com.example.widget.cache.WidgetSelectionStore(context)
        selectionStore.saveLastSystemDarkMode(true)
        assertEquals(true, selectionStore.getLastSystemDarkMode())
        selectionStore.saveLastSystemDarkMode(false)
        assertEquals(false, selectionStore.getLastSystemDarkMode())

        val docStartDark = com.example.shell.buildDocumentStartThemeAndSplashJs(systemDarkMode = true)
        assertTrue(docStartDark.contains("var sysTheme = 'dark';"))
        assertTrue(docStartDark.contains("sessionStorage.setItem('darayi_splashed', '1')"))
        assertTrue(docStartDark.contains("darayi-v5"))

        val postLoadDark = com.example.shell.buildPostLoadSystemThemeSyncJs(systemDarkMode = true)
        assertTrue(postLoadDark.contains("var sysTheme = 'dark';"))
        assertTrue(postLoadDark.contains("daraei_android_manual_theme"))
        assertTrue(postLoadDark.contains("daraei_theme_reloaded"))
    }

    @Test
    fun buildConfig_preservesApplicationIdAndSafeMinimumVersionCode() {
        assertEquals("com.aistudio.daraei.k7m2px", BuildConfig.APPLICATION_ID)
        assertTrue("VERSION_CODE must be >= 2 to avoid downgrade", BuildConfig.VERSION_CODE >= 2)
        assertTrue("VERSION_NAME must not be blank", BuildConfig.VERSION_NAME.isNotBlank())
    }

    @Test
    fun ciWorkflow_supportsStableDebugSigningReportsTemporaryKeyAndProtectsSecrets() {
        val repoRoot = listOf(File("."), File(".."))
            .firstOrNull { File(it, ".github/workflows/android-build.yml").isFile }
            ?: throw AssertionError("Could not locate repository root containing .github/workflows/android-build.yml")

        val workflow = File(repoRoot, ".github/workflows/android-build.yml").readText()
        val gradleFile = File(repoRoot, "app/build.gradle.kts").readText()

        // Debug signing supports stable DEBUG_KEYSTORE_BASE64 secret without needing release secrets
        assertTrue(workflow.contains("DEBUG_KEYSTORE_BASE64: \${{ secrets.DEBUG_KEYSTORE_BASE64 }}"))
        assertTrue(workflow.contains("TEMPORARY DEBUG KEY IN USE"))
        assertTrue(workflow.contains("DEBUG_SIGNING_MODE=stable_secret"))
        assertTrue(workflow.contains("DEBUG_SIGNING_MODE=ephemeral_temp"))
        assertTrue(workflow.contains("rm -f debug.keystore"))

        // Release signing keeps fail-fast check on required secrets and temp keystore outside workspace
        assertTrue(workflow.contains("KEYSTORE_BASE64"))
        assertTrue(workflow.contains("STORE_PASSWORD"))
        assertTrue(workflow.contains("KEY_PASSWORD"))
        assertTrue(workflow.contains("mktemp /tmp/daraei-upload-XXXXXX.jks"))
        assertTrue(workflow.contains("trap 'rm -f \"\$KEYSTORE_TMP\"' EXIT"))
        assertTrue(workflow.contains("-alias upload"))

        // Never print raw secret values in CI logs
        assertFalse(workflow.contains("echo \"\$STORE_PASSWORD\""))
        assertFalse(workflow.contains("echo \"\$KEY_PASSWORD\""))
        assertFalse(workflow.contains("echo \"\$KEYSTORE_BASE64\""))
        assertFalse(workflow.contains("echo \"\$DEBUG_KEYSTORE_BASE64\""))

        // Gradle config preserves package ID and signingConfig structure
        assertTrue(gradleFile.contains("applicationId = \"com.aistudio.daraei.k7m2px\""))
        assertTrue(gradleFile.contains("keyAlias = \"upload\""))
        assertTrue(gradleFile.contains("create(\"debugConfig\")"))
    }
}
