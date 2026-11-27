package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.bridge.SecureTokenStore
import com.example.config.DaraeiConfig
import com.example.shell.AuthCallbackCoordinator
import com.example.shell.AuthCallbackOutcome
import com.example.widget.api.AppAuthExchangeResult
import com.example.widget.api.DaraeiWidgetApiService
import com.example.widget.api.UserDataFetchResult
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
import org.robolectric.annotation.Config
import java.io.IOException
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
    fun exchangeAppAuthCode_mapsHttpErrorsAndNetworkFailuresAccurately() = runTest {
        val validCode = "otc_256bit_entropy_fedcba9876543210fedcba9876543210"

        val expiredApi = buildInterceptedApiService { req, _ ->
            jsonResponse(req, 401, """{"ok":false,"error":"expired_or_used"}""")
        }
        assertEquals(AppAuthExchangeResult.ExpiredOrReused, expiredApi.exchangeAppAuthCodeResult(validCode))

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
    fun coordinator_rejectsDuplicateCallbackDeliveryAndHandlesCancellation() = runTest {
        val callCount = AtomicInteger(0)
        val validCode = "otc_unique_callback_code_0123456789abcdef0123456789"
        val issuedToken = "daraei_exchanged_token_0123456789abcdef"

        val coordinator = AuthCallbackCoordinator { code ->
            callCount.incrementAndGet()
            assertEquals(validCode, code)
            AppAuthExchangeResult.Success(issuedToken)
        }

        val appLinkUri = "https://darayi.clearworks.workers.dev/auth/app-callback?code=$validCode"
        val customSchemeDuplicate = "daraei://auth-callback?code=$validCode"

        val first = coordinator.handleCallbackUri(appLinkUri)
        assertEquals(
            AuthCallbackOutcome.Authenticated(issuedToken, DaraeiConfig.BASE_URL),
            first,
        )

        // Second delivery of the exact same code (e.g. fallback scheme or repeated onNewIntent) is ignored
        val duplicate = coordinator.handleCallbackUri(customSchemeDuplicate)
        assertEquals(AuthCallbackOutcome.DuplicateIgnored, duplicate)
        assertEquals(1, callCount.get())

        // Cancelled authentication does not invoke the exchange endpoint
        val cancelled = coordinator.handleCallbackUri(
            "https://darayi.clearworks.workers.dev/auth/app-callback?auth_error=denied",
        )
        assertEquals(AuthCallbackOutcome.AuthFailed("denied", DaraeiConfig.BASE_URL), cancelled)
        assertEquals(1, callCount.get())

        // Non-auth URL returns NotAuthCallback
        assertEquals(
            AuthCallbackOutcome.NotAuthCallback,
            coordinator.handleCallbackUri("https://darayi.clearworks.workers.dev/portfolio"),
        )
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
    fun fetchUserDataResult_returnsUnauthorizedOnHttp401() = runTest {
        val api = buildInterceptedApiService { req, _ ->
            jsonResponse(req, 401, """{"ok":false,"error":"unauthorized"}""")
        }
        val result = api.fetchUserDataResult("expired_session_token_0123456789")
        assertEquals(UserDataFetchResult.Unauthorized, result)
    }

    @Test
    fun buildConfig_preservesApplicationIdAndSafeMinimumVersionCode() {
        assertEquals("com.aistudio.daraei.k7m2px", BuildConfig.APPLICATION_ID)
        assertTrue("VERSION_CODE must be >= 2 to avoid downgrade", BuildConfig.VERSION_CODE >= 2)
        assertTrue("VERSION_NAME must not be blank", BuildConfig.VERSION_NAME.isNotBlank())
    }
}
