package com.example.shell

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.bridge.AndroidWebSessionCleaner
import com.example.bridge.DaraeiJsBridge
import com.example.config.DaraeiConfig
import com.example.ui.theme.EmeraldBright
import com.example.widget.worker.DaraeiWidgetSyncWorker
import kotlinx.coroutines.delay
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DaraeiWebViewScreen(
    targetUrl: String,
    initialDarkMode: Boolean,
    systemDarkMode: Boolean = initialDarkMode,
    isPwaDarkMode: Boolean = initialDarkMode,
    pwaBackgroundColor: Color,
    pendingAuthToken: String?,
    pendingAuthError: String? = null,
    onAuthTokenDelivered: () -> Unit,
    onAuthErrorConsumed: () -> Unit = {},
    onExplicitLogout: () -> Unit = {},
    onPwaThemeDetected: (bgColorHex: String, isDark: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val networkMonitor = remember(context) { NetworkMonitor(context) }
    val isOnline by networkMonitor.isOnline.collectAsStateWithLifecycle(
        initialValue = networkMonitor.isCurrentlyOnline(),
    )

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var splashWebViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentPageUrl by remember { mutableStateOf<String?>(targetUrl) }
    var canGoBack by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var hasMainFrameError by remember { mutableStateOf(false) }
    var pendingFileChooserCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    // Local exact CoinSplash v3 state: plays completely uninterrupted at 60fps from local assets,
    // then hands 100% of Chromium's GPU/renderer thread to the live PWA load once landed.
    var isInitialSiteReady by remember { mutableStateOf(false) }
    var splashFirstFrameDrawn by remember { mutableStateOf(false) }
    var mainWebViewLoadStarted by remember { mutableStateOf(false) }
    var splashReachedEnd by remember { mutableStateOf(false) }
    var showLocalSplash by remember { mutableStateOf(true) }

    var lastDeliveredToken by remember { mutableStateOf<String?>(null) }
    var jsBridgeRef by remember { mutableStateOf<DaraeiJsBridge?>(null) }

    // Safety timer so even if WebGL is unavailable or slow to report reached_end, the main
    // WebView is guaranteed to start loading promptly.
    LaunchedEffect(Unit) {
        delay(2600L)
        if (!splashReachedEnd) {
            splashReachedEnd = true
        }
    }

    // Start loading the heavy main PWA WebView ONLY AFTER the 3D coin toss finishes and stops its
    // rAF loop (raf = 0). Because Android WebViews share one Chromium GPU/renderer thread, loading
    // the live site mid-spin causes frame drops and mid-air freezes.
    LaunchedEffect(splashReachedEnd, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!splashReachedEnd || mainWebViewLoadStarted) return@LaunchedEffect
        mainWebViewLoadStarted = true
        wv.loadUrl(targetUrl)
    }

    // Defer background widget sync, heavy localStorage parsing, AND immediately destroy the splash
    // WebView + WebGL context as soon as the splash fades out so zero memory/GPU leaks remain.
    LaunchedEffect(showLocalSplash) {
        if (!showLocalSplash) {
            delay(320L)
            splashWebViewRef?.let { swv ->
                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    runCatching {
                        WebViewCompat.removeWebMessageListener(swv, DaraeiConfig.SPLASH_MESSAGE_BRIDGE_NAME)
                    }
                }
                swv.stopLoading()
                swv.loadUrl("about:blank")
                swv.destroy()
            }
            splashWebViewRef = null

            DaraeiWidgetSyncWorker.schedulePeriodicSync(context)
            DaraeiWidgetSyncWorker.enqueueImmediateSync(context)
            webViewRef?.let { wv ->
                if (DaraeiConfig.isTrustedOriginUrl(currentPageUrl)) {
                    wv.evaluateJavascript(PWA_STATE_SYNC_JS, null)
                }
            }
        }
    }

    // Safety fallback so slow or offline connections never trap the user on the splash screen
    LaunchedEffect(mainWebViewLoadStarted) {
        if (!mainWebViewLoadStarted) return@LaunchedEffect
        delay(5500L)
        if (!isInitialSiteReady) {
            isInitialSiteReady = true
        }
    }

    // Single smooth fade-out once BOTH the coin animation has landed AND the live site is ready
    LaunchedEffect(isInitialSiteReady, splashReachedEnd, hasMainFrameError) {
        if ((isInitialSiteReady || hasMainFrameError) && splashReachedEnd && showLocalSplash) {
            delay(80L)
            showLocalSplash = false
        }
    }

    val multipleFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        pendingFileChooserCallback?.onReceiveValue(uris.toTypedArray())
        pendingFileChooserCallback = null
    }

    val singleFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val result = if (uri != null) arrayOf(uri) else emptyArray()
        pendingFileChooserCallback?.onReceiveValue(result)
        pendingFileChooserCallback = null
    }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    LaunchedEffect(targetUrl) {
        val currentWebView = webViewRef ?: return@LaunchedEffect
        if (mainWebViewLoadStarted && targetUrl.isNotBlank() && currentWebView.url != targetUrl) {
            hasMainFrameError = false
            currentWebView.loadUrl(targetUrl)
        }
    }

    LaunchedEffect(pwaBackgroundColor) {
        webViewRef?.setBackgroundColor(pwaBackgroundColor.toArgb())
    }

    // Switch cache strategy dynamically so offline launches serve the last cached PWA data
    LaunchedEffect(isOnline) {
        val wv = webViewRef ?: return@LaunchedEffect
        wv.settings.cacheMode = if (isOnline) {
            WebSettings.LOAD_DEFAULT
        } else {
            WebSettings.LOAD_CACHE_ELSE_NETWORK
        }
        if (isOnline && hasMainFrameError) {
            hasMainFrameError = false
            if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
                wv.loadUrl(targetUrl)
            } else {
                wv.reload()
            }
        }
    }

    // Surface user-facing Persian OAuth feedback cleanly on cancel/expiry/rate-limit/network/error
    LaunchedEffect(pendingAuthError) {
        val err = pendingAuthError ?: return@LaunchedEffect
        val messageRes = when (err) {
            "denied", "cancelled", "canceled" -> R.string.auth_error_denied
            "state" -> R.string.auth_error_state
            "expired", "used" -> R.string.auth_error_expired
            "rate_limited" -> R.string.auth_error_rate_limited
            "network" -> R.string.auth_error_network
            else -> R.string.auth_error_generic
        }
        Toast.makeText(context, context.getString(messageRes), Toast.LENGTH_LONG).show()
        onAuthErrorConsumed()
    }

    // Deliver auth token returned from Chrome Custom Tab or Verified App Link exactly once
    LaunchedEffect(pendingAuthToken, isLoading, currentPageUrl, isInitialSiteReady) {
        val token = pendingAuthToken ?: return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        if (
            !isLoading &&
            DaraeiConfig.isTrustedOriginUrl(currentPageUrl) &&
            DaraeiConfig.isTrustedOriginUrl(wv.url) &&
            token != lastDeliveredToken
        ) {
            lastDeliveredToken = token
            jsBridgeRef?.onNativeLoginAccepted(token)
            deliverAuthTokenToPwa(wv, token)
            onAuthTokenDelivered()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingFileChooserCallback?.onReceiveValue(null)
            pendingFileChooserCallback = null
            CookieManager.getInstance().flush()
            splashWebViewRef?.apply {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    runCatching {
                        WebViewCompat.removeWebMessageListener(this, DaraeiConfig.SPLASH_MESSAGE_BRIDGE_NAME)
                    }
                }
                stopLoading()
                destroy()
            }
            splashWebViewRef = null
            webViewRef?.apply {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    runCatching {
                        WebViewCompat.removeWebMessageListener(this, DaraeiConfig.WEB_MESSAGE_BRIDGE_NAME)
                    }
                }
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    val customTabToolbarColor = pwaBackgroundColor.toArgb()
    val latestCustomTabToolbarColor by rememberUpdatedState(customTabToolbarColor)
    val latestIsPwaDarkMode by rememberUpdatedState(isPwaDarkMode)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(pwaBackgroundColor)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // Main live PWA WebView (no SwipeRefreshLayout; overScrollMode=NEVER & isNestedScrollingEnabled=false
        // so downward drag at scrollY==0 always triggers the PWA's own glowing-dot setupPullToRefresh).
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("daraei_webview_container"),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundColor(pwaBackgroundColor.toArgb())
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isNestedScrollingEnabled = false

                    configureDaraeiWebViewSettings(
                        webView = this,
                        isOnline = networkMonitor.isCurrentlyOnline(),
                    )

                    val jsBridge = DaraeiJsBridge(
                        context = ctx,
                        onThemeUpdate = { bgHex, isDark ->
                            onPwaThemeDetected(bgHex, isDark)
                        },
                        onAuthCleared = {
                            lastDeliveredToken = null
                            onExplicitLogout()
                            val activeWebView = webViewRef
                            if (activeWebView != null && DaraeiConfig.isTrustedOriginUrl(currentPageUrl)) {
                                activeWebView.evaluateJavascript(
                                    AndroidWebSessionCleaner.CLEAR_WEB_AUTH_STORAGE_JS,
                                    null,
                                )
                            }
                        },
                    )
                    jsBridgeRef = jsBridge
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                        WebViewCompat.addWebMessageListener(
                            this,
                            DaraeiConfig.WEB_MESSAGE_BRIDGE_NAME,
                            setOf(DaraeiConfig.trustedOrigin),
                        ) { _, message, sourceOrigin, isMainFrame, _ ->
                            jsBridge.handleWebMessage(
                                rawJson = message.data,
                                sourceOrigin = sourceOrigin.toString(),
                                isMainFrame = isMainFrame,
                            )
                        }
                    }

                    // Run before any page <script> on the trusted Daraei origin to suppress the
                    // duplicate remote splash and align localStorage theme with phone Dark Mode.
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                        WebViewCompat.addDocumentStartJavaScript(
                            this,
                            buildDocumentStartThemeAndSplashJs(systemDarkMode),
                            setOf(DaraeiConfig.trustedOrigin),
                        )
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val reqUrl = request?.url?.toString()
                            return when (val action = WebViewNavigationPolicy.decide(reqUrl)) {
                                NavigationAction.LoadInWebView -> false
                                is NavigationAction.OpenOAuthInCustomTab -> {
                                    Toast.makeText(
                                        ctx,
                                        ctx.getString(R.string.google_login_opening),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    openInCustomTab(ctx, action.url, latestCustomTabToolbarColor, latestIsPwaDarkMode)
                                    true
                                }
                                is NavigationAction.OpenExternalInCustomTab -> {
                                    openInCustomTab(ctx, action.url, latestCustomTabToolbarColor, latestIsPwaDarkMode)
                                    true
                                }
                                is NavigationAction.OpenSystemIntent -> {
                                    openSystemIntent(ctx, action.url)
                                    true
                                }
                                NavigationAction.Block -> true
                            }
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            currentPageUrl = url
                            isLoading = true
                            hasMainFrameError = false
                            canGoBack = view?.canGoBack() == true
                            // Prevent the live site from replaying a duplicate coin splash since our
                            // local CoinSplash overlay already plays it cleanly at 0ms.
                            if (DaraeiConfig.isTrustedOriginUrl(url)) {
                                view?.evaluateJavascript(SKIP_REMOTE_SPLASH_JS, null)
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            currentPageUrl = url
                            isLoading = false
                            canGoBack = view?.canGoBack() == true
                            CookieManager.getInstance().flush()
                            if (DaraeiConfig.isTrustedOriginUrl(url) && view != null) {
                                view.evaluateJavascript(SKIP_REMOTE_SPLASH_JS, null)
                                view.evaluateJavascript(
                                    buildPostLoadSystemThemeSyncJs(systemDarkMode),
                                ) { rawResult ->
                                    val status = rawResult?.trim()?.trim('"')
                                    if (status != "reloading") {
                                        view.evaluateJavascript(THEME_OBSERVER_JS, null)
                                        isInitialSiteReady = true
                                    }
                                }
                                if (!showLocalSplash) {
                                    view.evaluateJavascript(PWA_STATE_SYNC_JS, null)
                                }
                                val token = pendingAuthToken
                                if (!token.isNullOrBlank() && token != lastDeliveredToken) {
                                    lastDeliveredToken = token
                                    jsBridgeRef?.onNativeLoginAccepted(token)
                                    deliverAuthTokenToPwa(view, token)
                                    onAuthTokenDelivered()
                                }
                            } else {
                                isInitialSiteReady = true
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true) {
                                isLoading = false
                                isInitialSiteReady = true
                                hasMainFrameError = true
                            }
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                            if (newProgress >= 100) {
                                isLoading = false
                            }
                        }

                        override fun onShowFileChooser(
                            webView: WebView?,
                            filePathCallback: ValueCallback<Array<Uri>>?,
                            fileChooserParams: FileChooserParams?,
                        ): Boolean {
                            pendingFileChooserCallback?.onReceiveValue(null)
                            pendingFileChooserCallback = filePathCallback

                            val mimeTypes = fileChooserParams?.acceptTypes
                                ?.filter { it.isNotBlank() }
                                ?.ifEmpty { listOf("*/*") }
                                ?: listOf("*/*")

                            return try {
                                if (fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                                    multipleFilePicker.launch(mimeTypes.toTypedArray())
                                } else {
                                    singleFilePicker.launch(mimeTypes.toTypedArray())
                                }
                                true
                            } catch (_: ActivityNotFoundException) {
                                pendingFileChooserCallback?.onReceiveValue(null)
                                pendingFileChooserCallback = null
                                false
                            }
                        }

                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: Message?,
                        ): Boolean {
                            val hitUrl = view?.hitTestResult?.extra
                            if (!hitUrl.isNullOrBlank()) {
                                when (val action = WebViewNavigationPolicy.decide(hitUrl)) {
                                    NavigationAction.LoadInWebView -> view.loadUrl(hitUrl)
                                    is NavigationAction.OpenOAuthInCustomTab ->
                                        openInCustomTab(ctx, action.url, latestCustomTabToolbarColor, latestIsPwaDarkMode)
                                    is NavigationAction.OpenExternalInCustomTab ->
                                        openInCustomTab(ctx, action.url, latestCustomTabToolbarColor, latestIsPwaDarkMode)
                                    is NavigationAction.OpenSystemIntent ->
                                        openSystemIntent(ctx, action.url)
                                    NavigationAction.Block -> Unit
                                }
                            }
                            return false
                        }
                    }

                    setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                        handleFileDownload(
                            context = ctx,
                            url = url,
                            userAgent = userAgent,
                            contentDisposition = contentDisposition,
                            mimetype = mimetype,
                            toolbarColor = latestCustomTabToolbarColor,
                            isDarkMode = latestIsPwaDarkMode,
                        )
                    }

                    webViewRef = this
                }
            },
        )

        // Subtle top progress bar while navigating inside the PWA (hidden while splash is covering)
        AnimatedVisibility(
            visible = isLoading && !hasMainFrameError && !showLocalSplash,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            LinearProgressIndicator(
                progress = { (loadProgress / 100f).coerceIn(0.05f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .testTag("webview_progress_bar"),
                color = EmeraldBright,
                trackColor = Color.Transparent,
            )
        }

        // Non-blocking offline banner when cached PWA data is being viewed offline
        AnimatedVisibility(
            visible = !isOnline && !hasMainFrameError && !showLocalSplash,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp, start = 16.dp, end = 16.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                shadowElevation = 4.dp,
                modifier = Modifier.testTag("offline_cached_banner"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WifiOff,
                        contentDescription = stringResource(R.string.offline_icon_desc),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.offline_cached_banner),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Full error screen ONLY when the page could not load even from cache
        AnimatedVisibility(
            visible = hasMainFrameError && !showLocalSplash,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            ConnectionErrorScreen(
                isOffline = !isOnline,
                onRetry = {
                    hasMainFrameError = false
                    val wv = webViewRef
                    if (wv != null) {
                        wv.settings.cacheMode = if (networkMonitor.isCurrentlyOnline()) {
                            WebSettings.LOAD_DEFAULT
                        } else {
                            WebSettings.LOAD_CACHE_ELSE_NETWORK
                        }
                        if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
                            wv.loadUrl(targetUrl)
                        } else {
                            wv.reload()
                        }
                    }
                },
                onOpenBrowser = {
                    openInCustomTab(context, DaraeiConfig.BASE_URL, customTabToolbarColor, isPwaDarkMode)
                },
            )
        }

        // Local exact site 3D CoinSplash v3 overlay: plays immediately at 0ms from local assets
        // and fades cleanly in one pass once the live website finishes loading.
        AnimatedVisibility(
            visible = showLocalSplash,
            exit = fadeOut(animationSpec = tween(durationMillis = 260)),
        ) {
            val splashMode = if (initialDarkMode) "dark" else "light"
            val splashBgArgb = if (initialDarkMode) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            val mainHandler = remember { Handler(Looper.getMainLooper()) }

            val splashAssetLoader = remember(context) {
                WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context.applicationContext))
                    .build()
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("local_coin_splash_overlay"),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setBackgroundColor(splashBgArgb)
                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        overScrollMode = View.OVER_SCROLL_NEVER
                        settings.apply {
                            javaScriptEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            @Suppress("DEPRECATION")
                            allowFileAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            allowUniversalAccessFromFileURLs = false
                            domStorageEnabled = false
                            cacheMode = WebSettings.LOAD_NO_CACHE
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? {
                                val uri = request?.url ?: return null
                                return splashAssetLoader.shouldInterceptRequest(uri)
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean = true
                        }
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                            WebViewCompat.addWebMessageListener(
                                this,
                                DaraeiConfig.SPLASH_MESSAGE_BRIDGE_NAME,
                                setOf(DaraeiConfig.SPLASH_APP_ASSETS_ORIGIN),
                            ) { _, message, sourceOrigin, isMainFrame, _ ->
                                if (!isMainFrame) return@addWebMessageListener
                                if (!sourceOrigin.toString().equals(DaraeiConfig.SPLASH_APP_ASSETS_ORIGIN, ignoreCase = true)) {
                                    return@addWebMessageListener
                                }
                                val evt = runCatching {
                                    JSONObject(message.data.orEmpty()).optString("event", "")
                                }.getOrDefault("")
                                mainHandler.post {
                                    when (evt) {
                                        "first_frame" -> splashFirstFrameDrawn = true
                                        "reached_end" -> splashReachedEnd = true
                                        "finished" -> showLocalSplash = false
                                    }
                                }
                            }
                        } else {
                            mainHandler.postDelayed({ splashReachedEnd = true }, 1800L)
                        }
                        splashWebViewRef = this
                        loadUrl("${DaraeiConfig.SPLASH_APP_ASSETS_ORIGIN}/assets/splash/index.html?mode=$splashMode")
                    }
                },
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureDaraeiWebViewSettings(webView: WebView, isOnline: Boolean) {
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)

    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        cacheMode = if (isOnline) WebSettings.LOAD_DEFAULT else WebSettings.LOAD_CACHE_ELSE_NETWORK
        loadsImagesAutomatically = true
        useWideViewPort = true
        loadWithOverviewMode = true
        setSupportZoom(false)
        builtInZoomControls = false
        displayZoomControls = false
        setSupportMultipleWindows(true)
        javaScriptCanOpenWindowsAutomatically = false
        allowFileAccess = false
        allowContentAccess = true
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        mediaPlaybackRequiresUserGesture = true
        if (!userAgentString.contains(DaraeiConfig.APP_USER_AGENT_MARKER)) {
            userAgentString = "$userAgentString ${DaraeiConfig.APP_USER_AGENT_MARKER}"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isAlgorithmicDarkeningAllowed = false
        }
    }
}

private fun deliverAuthTokenToPwa(webView: WebView, token: String) {
    val quotedToken = JSONObject.quote(token)
    val script = """
        (function() {
          try {
            window.__daraeiHadAuthToken = true;
            localStorage.setItem('darayi-auth-token', $quotedToken);
            if (typeof checkSession === 'function') {
              checkSession(true);
            } else {
              location.reload();
            }
          } catch (e) {}
        })();
    """.trimIndent()
    webView.evaluateJavascript(script, null)
}

/**
 * Prevents the live PWA from playing a second duplicate splash after our local CoinSplash v3 runs.
 */
private const val SKIP_REMOTE_SPLASH_JS = """
(function() {
  try {
    sessionStorage.setItem('darayi_splashed', '1');
    var sp = document.getElementById('coin-splash');
    if (sp) sp.remove();
  } catch (e) {}
})();
"""

/**
 * Injected via `WebViewCompat.addDocumentStartJavaScript` strictly on [DaraeiConfig.trustedOrigin]
 * BEFORE any page script runs so:
 * 1) The remote splash is suppressed from millisecond 0 (no double splash).
 * 2) Existing `localStorage['darayi-v5']` or theme keys are aligned with the phone's Dark/Light
 *    mode before the PWA initializes — while respecting any manual theme toggle made inside the
 *    PWA until the phone's system Dark Mode itself changes.
 */
internal fun buildDocumentStartThemeAndSplashJs(systemDarkMode: Boolean): String {
    val sysTheme = if (systemDarkMode) "dark" else "light"
    return """
(function() {
  try {
    sessionStorage.setItem('darayi_splashed', '1');
    var sysTheme = '$sysTheme';
    var lastSys = localStorage.getItem('daraei_android_last_sys_theme');
    if (lastSys !== sysTheme) {
      localStorage.setItem('daraei_android_last_sys_theme', sysTheme);
      localStorage.removeItem('daraei_android_manual_theme');
    }
    var desired = localStorage.getItem('daraei_android_manual_theme') || sysTheme;
    window.__daraeiDesiredTheme = desired;
    var rawState = localStorage.getItem('darayi-v5');
    if (rawState) {
      try {
        var parsed = JSON.parse(rawState);
        if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
          var changed = false;
          if (parsed.theme !== desired) {
            parsed.theme = desired;
            changed = true;
          }
          if (parsed.settings && typeof parsed.settings === 'object' && parsed.settings.theme !== desired) {
            parsed.settings.theme = desired;
            changed = true;
          }
          if (changed) {
            localStorage.setItem('darayi-v5', JSON.stringify(parsed));
          }
        }
      } catch (e) {}
    }
    var altKeys = ['darayi-theme', 'daraei-theme', 'theme'];
    for (var i = 0; i < altKeys.length; i++) {
      if (localStorage.getItem(altKeys[i]) !== null) {
        localStorage.setItem(altKeys[i], desired);
      }
    }
  } catch (e) {}
})();
""".trimIndent()
}

/**
 * Post-load alignment run on `onPageFinished` (while the local splash is still covering) so even
 * on a brand-new install where `localStorage['darayi-v5']` did not exist prior to first load, a
 * phone in Dark Mode opens the live PWA in native Dark Mode with zero white flash.
 *
 * Returns `"ok"`, `"applied"`, or `"reloading"`.
 */
internal fun buildPostLoadSystemThemeSyncJs(systemDarkMode: Boolean): String {
    val sysTheme = if (systemDarkMode) "dark" else "light"
    return """
(function() {
  try {
    var sysTheme = '$sysTheme';
    var lastSys = localStorage.getItem('daraei_android_last_sys_theme');
    if (lastSys !== sysTheme) {
      localStorage.setItem('daraei_android_last_sys_theme', sysTheme);
      localStorage.removeItem('daraei_android_manual_theme');
    }
    var desired = localStorage.getItem('daraei_android_manual_theme') || sysTheme;
    var wantDark = desired === 'dark';

    function detectDark() {
      var html = document.documentElement;
      var body = document.body;
      var attr = (html && html.getAttribute('data-theme')) || (body && body.getAttribute('data-theme')) || '';
      if (attr === 'dark') return true;
      if (attr === 'light') return false;
      if ((html && html.classList.contains('dark')) || (body && body.classList.contains('dark'))) return true;
      if ((html && html.classList.contains('light')) || (body && body.classList.contains('light'))) return false;
      var bgStr = (body && getComputedStyle(body).backgroundColor) || (html && getComputedStyle(html).backgroundColor) || '';
      var m = bgStr.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)/);
      if (m && (m[4] === undefined || parseFloat(m[4]) > 0)) {
        var lum = (0.299 * parseInt(m[1], 10) + 0.587 * parseInt(m[2], 10) + 0.114 * parseInt(m[3], 10)) / 255;
        return lum < 0.45;
      }
      return false;
    }

    if (detectDark() === wantDark) {
      return 'ok';
    }

    window.__daraeiAutoSyncingTheme = true;
    setTimeout(function() { window.__daraeiAutoSyncingTheme = false; }, 900);

    // 1. Try PWA theme functions if exposed globally
    if (typeof window.setTheme === 'function') {
      try { window.setTheme(desired); } catch (e) {}
    } else if (typeof window.applyTheme === 'function') {
      try { window.applyTheme(desired); } catch (e) {}
    } else if (typeof window.toggleTheme === 'function') {
      try { window.toggleTheme(); } catch (e) {}
    }
    if (detectDark() === wantDark) {
      return 'applied';
    }

    // 2. Try clicking the PWA's own theme toggle button if present
    var btn = document.querySelector(
      '#theme-toggle, #themeToggle, #themeBtn, #darkToggle, [data-theme-toggle], [data-action="theme"], [data-action="toggle-theme"], button[onclick*="theme" i], button[aria-label*="تم"], button[aria-label*="تاریک"], button[aria-label*="روشن"], button[aria-label*="شب"], button[title*="تم"], button[title*="تاریک"], button[title*="روشن"], button[title*="شب"]'
    );
    if (btn && typeof btn.click === 'function') {
      try { btn.click(); } catch (e) {}
    }
    if (detectDark() === wantDark) {
      return 'applied';
    }

    // 3. Persist desired theme into freshly created darayi-v5 / theme keys and apply DOM attributes
    var updatedStorage = false;
    var rawState = localStorage.getItem('darayi-v5');
    if (rawState) {
      try {
        var parsed = JSON.parse(rawState);
        if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
          if (parsed.theme !== desired) {
            parsed.theme = desired;
            updatedStorage = true;
          }
          if (parsed.settings && typeof parsed.settings === 'object' && parsed.settings.theme !== desired) {
            parsed.settings.theme = desired;
            updatedStorage = true;
          }
          if (updatedStorage) {
            localStorage.setItem('darayi-v5', JSON.stringify(parsed));
          }
        }
      } catch (e) {}
    }
    var altKeys = ['darayi-theme', 'daraei-theme', 'theme'];
    for (var i = 0; i < altKeys.length; i++) {
      if (localStorage.getItem(altKeys[i]) !== null && localStorage.getItem(altKeys[i]) !== desired) {
        localStorage.setItem(altKeys[i], desired);
        updatedStorage = true;
      }
    }
    if (updatedStorage && sessionStorage.getItem('daraei_theme_reloaded') !== desired) {
      sessionStorage.setItem('daraei_theme_reloaded', desired);
      location.reload();
      return 'reloading';
    }

    if (document.documentElement) {
      document.documentElement.setAttribute('data-theme', desired);
      document.documentElement.classList.toggle('dark', wantDark);
    }
    if (document.body) {
      document.body.setAttribute('data-theme', desired);
      document.body.classList.toggle('dark', wantDark);
    }
    return 'applied';
  } catch (e) {
    return 'ok';
  }
})();
""".trimIndent()
}

/**
 * Trusted-origin observer syncing `localStorage['darayi-auth-token']` and `localStorage['darayi-v5']`
 * via origin-bound `WebMessageListener` (`window.DaraeiBridge.postMessage`) whenever the user logs
 * in/out, edits or deletes featured assets, adds/deletes transactions, switches Toman/Rial, or
 * toggles Privacy Mode.
 */
private const val PWA_STATE_SYNC_JS = """
(function() {
  if (window.__daraeiStateSyncInstalled) return;
  window.__daraeiStateSyncInstalled = true;
  var lastPayload = '';
  if (localStorage.getItem('darayi-auth-token')) {
    window.__daraeiHadAuthToken = true;
  }
  function isWatchedKey(k) {
    return k === 'darayi-v5' || k === 'darayi-auth-token' || k === 'darayi-guest-v1' ||
      (typeof k === 'string' && k.indexOf('darayi-acct-') === 0);
  }
  function pushState(forceLogout) {
    try {
      if (!window.DaraeiBridge || typeof window.DaraeiBridge.postMessage !== 'function') return;
      var tok = localStorage.getItem('darayi-auth-token') || '';
      var st = localStorage.getItem('darayi-v5') || '';
      var isExplicitLogout = !!forceLogout || (!!window.__daraeiHadAuthToken && !tok);
      if (tok) {
        window.__daraeiHadAuthToken = true;
      } else if (isExplicitLogout) {
        window.__daraeiHadAuthToken = false;
      }
      var sig = tok + '|' + st + '|' + (isExplicitLogout ? '1' : '0');
      if (sig === lastPayload) return;
      lastPayload = sig;
      if (isExplicitLogout && !tok) {
        window.DaraeiBridge.postMessage(JSON.stringify({ type: 'clearAuthToken' }));
        window.DaraeiBridge.postMessage(JSON.stringify({
          type: 'syncPwaState',
          authToken: '',
          pwaStateJson: '',
          explicitLogout: true
        }));
        return;
      }
      window.DaraeiBridge.postMessage(JSON.stringify({
        type: 'syncPwaState',
        authToken: tok,
        pwaStateJson: st,
        explicitLogout: false
      }));
    } catch (e) {}
  }
  pushState(false);
  var origSetItem = Storage.prototype.setItem;
  Storage.prototype.setItem = function(k, v) {
    origSetItem.apply(this, arguments);
    if (k === 'darayi-auth-token' && (!v || String(v).trim() === '')) {
      setTimeout(function() { pushState(true); }, 60);
    } else if (isWatchedKey(k)) {
      setTimeout(function() { pushState(false); }, 80);
    }
  };
  var origRemoveItem = Storage.prototype.removeItem;
  Storage.prototype.removeItem = function(k) {
    origRemoveItem.apply(this, arguments);
    if (k === 'darayi-auth-token') {
      setTimeout(function() { pushState(true); }, 60);
    } else if (isWatchedKey(k)) {
      setTimeout(function() { pushState(false); }, 80);
    }
  };
  var origClear = Storage.prototype.clear;
  Storage.prototype.clear = function() {
    var had = !!localStorage.getItem('darayi-auth-token');
    origClear.apply(this, arguments);
    if (had) {
      setTimeout(function() { pushState(true); }, 60);
    }
  };
  window.addEventListener('storage', function() { pushState(false); });
  document.addEventListener('visibilitychange', function() { pushState(false); });
})();
"""

/**
 * Read-only observer injected strictly on the trusted Daraei origin to keep Android's status bar,
 * navigation bar, and WebView backdrop aligned with the PWA's active Light/Dark theme, while
 * recording explicit user toggles inside the PWA.
 */
private const val THEME_OBSERVER_JS = """
(function() {
  if (window.__daraeiThemeHookInstalled) return;
  window.__daraeiThemeHookInstalled = true;
  var initialDarkObserved = null;
  function parseRgb(str) {
    var m = str && str.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)/);
    if (!m) return null;
    if (m[4] !== undefined && parseFloat(m[4]) === 0) return null;
    return [parseInt(m[1], 10), parseInt(m[2], 10), parseInt(m[3], 10)];
  }
  function toHex(rgb) {
    return '#' + rgb.map(function(c) {
      return ('0' + Math.max(0, Math.min(255, c)).toString(16)).slice(-2);
    }).join('');
  }
  function syncTheme(fromMutation) {
    try {
      var bodyBg = parseRgb(getComputedStyle(document.body).backgroundColor);
      var htmlBg = parseRgb(getComputedStyle(document.documentElement).backgroundColor);
      var rgb = bodyBg || htmlBg;
      if (!rgb) return;
      var luminance = (0.299 * rgb[0] + 0.587 * rgb[1] + 0.114 * rgb[2]) / 255;
      var hasDarkClass = document.documentElement.classList.contains('dark') ||
                         document.body.classList.contains('dark') ||
                         document.documentElement.getAttribute('data-theme') === 'dark' ||
                         document.body.getAttribute('data-theme') === 'dark';
      var isDark = hasDarkClass || luminance < 0.45;
      if (initialDarkObserved === null) {
        initialDarkObserved = isDark;
      } else if (fromMutation && !window.__daraeiAutoSyncingTheme && isDark !== initialDarkObserved) {
        initialDarkObserved = isDark;
        localStorage.setItem('daraei_android_manual_theme', isDark ? 'dark' : 'light');
      }
      var hex = toHex(rgb);
      if (window.DaraeiBridge && typeof window.DaraeiBridge.postMessage === 'function') {
        window.DaraeiBridge.postMessage(JSON.stringify({
          type: 'onThemeChanged',
          bgColorHex: hex,
          isDark: isDark
        }));
      }
    } catch (e) {}
  }
  syncTheme(false);
  var obs = new MutationObserver(function() { syncTheme(true); });
  obs.observe(document.documentElement, { attributes: true, attributeFilter: ['class', 'data-theme', 'style'] });
  if (document.body) {
    obs.observe(document.body, { attributes: true, attributeFilter: ['class', 'data-theme', 'style'] });
  }
})();
"""

@Composable
private fun ConnectionErrorScreen(
    isOffline: Boolean,
    onRetry: () -> Unit,
    onOpenBrowser: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("offline_error_screen"),
        color = MaterialTheme.colorScheme.background,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 420.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(88.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isOffline) Icons.Rounded.WifiOff else Icons.Rounded.CloudOff,
                        contentDescription = stringResource(R.string.offline_icon_desc),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(44.dp),
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = stringResource(
                        if (isOffline) R.string.offline_title else R.string.error_page_title,
                    ),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )

                Text(
                    text = stringResource(
                        if (isOffline) R.string.offline_subtitle else R.string.error_page_subtitle,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = onRetry,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("retry_connection_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.cd_refresh_button),
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.retry_button),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                OutlinedButton(
                    onClick = onOpenBrowser,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("open_in_browser_button"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.open_in_browser),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

private fun openInCustomTab(
    context: Context,
    url: String,
    toolbarColor: Int,
    isDarkMode: Boolean = false,
) {
    try {
        val colorParams = CustomTabColorSchemeParams.Builder()
            .setToolbarColor(toolbarColor)
            .build()
        val colorScheme = if (isDarkMode) {
            CustomTabsIntent.COLOR_SCHEME_DARK
        } else {
            CustomTabsIntent.COLOR_SCHEME_LIGHT
        }
        val customTabsIntent = CustomTabsIntent.Builder()
            .setColorScheme(colorScheme)
            .setDefaultColorSchemeParams(colorParams)
            .setShowTitle(true)
            .setUrlBarHidingEnabled(false)
            .build()
        val providerPackage = CustomTabsClient.getPackageName(context, null)
        if (!providerPackage.isNullOrBlank()) {
            customTabsIntent.intent.setPackage(providerPackage)
        }
        customTabsIntent.launchUrl(context, Uri.parse(url))
    } catch (_: ActivityNotFoundException) {
        openSystemIntent(context, url)
    }
}

private fun openSystemIntent(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(
            context,
            context.getString(R.string.external_link_error),
            Toast.LENGTH_SHORT,
        ).show()
    }
}

private fun handleFileDownload(
    context: Context,
    url: String,
    userAgent: String?,
    contentDisposition: String?,
    mimetype: String?,
    toolbarColor: Int,
    isDarkMode: Boolean = false,
) {
    val parsed = Uri.parse(url)
    val scheme = parsed.scheme?.lowercase()
    if (scheme != "https" && scheme != "http") {
        Toast.makeText(context, context.getString(R.string.download_failed), Toast.LENGTH_SHORT).show()
        return
    }

    try {
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimetype)
        val request = DownloadManager.Request(parsed).apply {
            setMimeType(mimetype)
            val cookies = CookieManager.getInstance().getCookie(url)
            if (!cookies.isNullOrBlank()) {
                addRequestHeader("Cookie", cookies)
            }
            if (!userAgent.isNullOrBlank()) {
                addRequestHeader("User-Agent", userAgent)
            }
            setTitle(fileName)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.enqueue(request)
        Toast.makeText(context, context.getString(R.string.download_started), Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        openInCustomTab(context, url, toolbarColor, isDarkMode)
    }
}
