package com.example.shell

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.bridge.DaraeiJsBridge
import com.example.config.DaraeiConfig
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.InkDark
import com.example.ui.theme.IvorySurface
import com.example.widget.worker.DaraeiWidgetSyncWorker

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DaraeiWebViewScreen(
    targetUrl: String,
    pwaBackgroundColor: Color,
    onPwaThemeDetected: (bgColorHex: String, isDark: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val networkMonitor = remember(context) { NetworkMonitor(context) }
    val isOnline by networkMonitor.isOnline.collectAsStateWithLifecycle(
        initialValue = networkMonitor.isCurrentlyOnline(),
    )

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentPageUrl by remember { mutableStateOf<String?>(targetUrl) }
    var canGoBack by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var hasCompletedInitialLoad by remember { mutableStateOf(false) }
    var hasMainFrameError by remember { mutableStateOf(false) }
    var pendingFileChooserCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    // Ensure background widget sync is registered once the app runs
    LaunchedEffect(Unit) {
        DaraeiWidgetSyncWorker.schedulePeriodicSync(context)
    }

    // Zero-permission SAF file picker for any <input type="file"> inside the PWA (Play Policy compliant)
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

    // Handle Android Back button via WebView history first
    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    // Load updated deep-link URL when Activity receives a new Intent
    LaunchedEffect(targetUrl) {
        val currentWebView = webViewRef ?: return@LaunchedEffect
        if (targetUrl.isNotBlank() && currentWebView.url != targetUrl) {
            hasMainFrameError = false
            currentWebView.loadUrl(targetUrl)
        }
    }

    // Sync WebView backing color whenever the PWA switches between Light and Dark mode
    LaunchedEffect(pwaBackgroundColor) {
        webViewRef?.setBackgroundColor(pwaBackgroundColor.toArgb())
    }

    // Automatically recover when internet connection returns after an offline error
    LaunchedEffect(isOnline) {
        if (isOnline && hasMainFrameError) {
            hasMainFrameError = false
            val wv = webViewRef
            if (wv != null) {
                if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
                    wv.loadUrl(targetUrl)
                } else {
                    wv.reload()
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingFileChooserCallback?.onReceiveValue(null)
            pendingFileChooserCallback = null
            CookieManager.getInstance().flush()
            webViewRef?.apply {
                removeJavascriptInterface(DaraeiConfig.JS_BRIDGE_NAME)
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    val customTabToolbarColor = pwaBackgroundColor.toArgb()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(pwaBackgroundColor)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // WebView sits directly inside AndroidView (no SwipeRefreshLayout) so the PWA's own
        // pull-to-refresh gesture and custom animation work smoothly without ghosting or clipping.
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
                    // Keep opaque light backdrop so translucent headers/cards never show black
                    // ghost trails or dark corners while scrolling.
                    setBackgroundColor(AndroidColor.WHITE)
                    overScrollMode = View.OVER_SCROLL_NEVER

                    configureDaraeiWebViewSettings(this)

                    val jsBridge = DaraeiJsBridge(
                        context = ctx,
                        currentTrustedUrlProvider = { currentPageUrl },
                        onThemeUpdate = { bgHex, isDark ->
                            onPwaThemeDetected(bgHex, isDark)
                        },
                    )
                    addJavascriptInterface(jsBridge, DaraeiConfig.JS_BRIDGE_NAME)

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
                                    openInCustomTab(ctx, action.url, customTabToolbarColor)
                                    true
                                }
                                is NavigationAction.OpenExternalInCustomTab -> {
                                    openInCustomTab(ctx, action.url, customTabToolbarColor)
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
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            currentPageUrl = url
                            isLoading = false
                            hasCompletedInitialLoad = true
                            canGoBack = view?.canGoBack() == true
                            CookieManager.getInstance().flush()
                            if (DaraeiConfig.isTrustedOriginUrl(url)) {
                                view?.evaluateJavascript(THEME_OBSERVER_JS, null)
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
                                hasCompletedInitialLoad = true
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
                                        openInCustomTab(ctx, action.url, customTabToolbarColor)
                                    is NavigationAction.OpenExternalInCustomTab ->
                                        openInCustomTab(ctx, action.url, customTabToolbarColor)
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
                            toolbarColor = customTabToolbarColor,
                        )
                    }

                    webViewRef = this
                    loadUrl(targetUrl)
                }
            },
        )

        // Subtle top progress bar while navigating inside the PWA
        AnimatedVisibility(
            visible = isLoading && hasCompletedInitialLoad && !hasMainFrameError,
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

        // Crisp PWA-matched light splash overlay until the first frame finishes loading
        AnimatedVisibility(
            visible = !hasCompletedInitialLoad && isOnline && !hasMainFrameError,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            InitialLoadingOverlay()
        }

        // Dedicated Persian RTL No-Internet / Connection Error Screen
        AnimatedVisibility(
            visible = !isOnline || hasMainFrameError,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            ConnectionErrorScreen(
                isOffline = !isOnline,
                onRetry = {
                    if (networkMonitor.isCurrentlyOnline()) {
                        hasMainFrameError = false
                        val wv = webViewRef
                        if (wv != null) {
                            if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
                                wv.loadUrl(targetUrl)
                            } else {
                                wv.reload()
                            }
                        }
                    }
                },
                onOpenBrowser = {
                    openInCustomTab(context, DaraeiConfig.BASE_URL, customTabToolbarColor)
                },
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureDaraeiWebViewSettings(webView: WebView) {
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, true)

    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        cacheMode = WebSettings.LOAD_DEFAULT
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
        // Prevent Android Dark Mode from forcibly inverting the PWA's own Light Mode CSS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isAlgorithmicDarkeningAllowed = false
        }
    }
}

/**
 * Read-only observer injected strictly on the trusted Daraei origin to keep Android's status bar,
 * navigation bar, and WebView backdrop aligned with the PWA's active Light/Dark theme.
 */
private const val THEME_OBSERVER_JS = """
(function() {
  if (window.__daraeiThemeHookInstalled) return;
  window.__daraeiThemeHookInstalled = true;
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
  function syncTheme() {
    try {
      var bodyBg = parseRgb(getComputedStyle(document.body).backgroundColor);
      var htmlBg = parseRgb(getComputedStyle(document.documentElement).backgroundColor);
      var rgb = bodyBg || htmlBg || [255, 255, 255];
      var luminance = (0.299 * rgb[0] + 0.587 * rgb[1] + 0.114 * rgb[2]) / 255;
      var hasDarkClass = document.documentElement.classList.contains('dark') ||
                         document.body.classList.contains('dark') ||
                         document.documentElement.getAttribute('data-theme') === 'dark';
      var isDark = hasDarkClass || luminance < 0.45;
      var hex = toHex(rgb);
      if (window.DaraeiAndroid && typeof window.DaraeiAndroid.onThemeChanged === 'function') {
        window.DaraeiAndroid.onThemeChanged(hex, isDark);
      }
    } catch (e) {}
  }
  syncTheme();
  var obs = new MutationObserver(syncTheme);
  obs.observe(document.documentElement, { attributes: true, attributeFilter: ['class', 'data-theme', 'style'] });
  if (document.body) {
    obs.observe(document.body, { attributes: true, attributeFilter: ['class', 'data-theme', 'style'] });
  }
})();
"""

@Composable
private fun InitialLoadingOverlay() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(IvorySurface)
            .testTag("initial_loading_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.padding(32.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = IvorySurface,
                shadowElevation = 6.dp,
                tonalElevation = 1.dp,
                modifier = Modifier.size(88.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_daraei_pwa_mark),
                        contentDescription = stringResource(R.string.daraei_logo_desc),
                        modifier = Modifier.size(54.dp),
                    )
                }
            }

            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = InkDark,
            )

            CircularProgressIndicator(
                color = EmeraldBright,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(28.dp),
            )

            Text(
                text = stringResource(R.string.loading_daraei),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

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

private fun openInCustomTab(context: Context, url: String, toolbarColor: Int) {
    try {
        val colorParams = CustomTabColorSchemeParams.Builder()
            .setToolbarColor(toolbarColor)
            .build()
        val customTabsIntent = CustomTabsIntent.Builder()
            .setDefaultColorSchemeParams(colorParams)
            .setShowTitle(true)
            .build()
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
        openInCustomTab(context, url, toolbarColor)
    }
}
