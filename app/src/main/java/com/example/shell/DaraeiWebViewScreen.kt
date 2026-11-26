package com.example.shell

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.example.R
import com.example.config.DaraeiConfig
import com.example.ui.theme.EmeraldDeep
import com.example.ui.theme.GoldAccent

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DaraeiWebViewScreen(
    targetUrl: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val networkMonitor = remember(context) { NetworkMonitor(context) }
    val isOnline by networkMonitor.isOnline.collectAsStateWithLifecycle(
        initialValue = networkMonitor.isCurrentlyOnline(),
    )

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var swipeRefreshRef by remember { mutableStateOf<SwipeRefreshLayout?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var hasCompletedInitialLoad by remember { mutableStateOf(false) }
    var hasMainFrameError by remember { mutableStateOf(false) }
    var pendingFileChooserCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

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
                stopLoading()
                destroy()
            }
            webViewRef = null
            swipeRefreshRef = null
        }
    }

    val toolbarColor = EmeraldDeep.toArgb()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("daraei_webview_container"),
            factory = { ctx ->
                val webView = WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    overScrollMode = View.OVER_SCROLL_NEVER

                    configureDaraeiWebViewSettings(this)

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
                                    openInCustomTab(ctx, action.url, toolbarColor)
                                    true
                                }
                                is NavigationAction.OpenExternalInCustomTab -> {
                                    openInCustomTab(ctx, action.url, toolbarColor)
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
                            isLoading = true
                            hasMainFrameError = false
                            canGoBack = view?.canGoBack() == true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            isLoading = false
                            hasCompletedInitialLoad = true
                            swipeRefreshRef?.isRefreshing = false
                            canGoBack = view?.canGoBack() == true
                            CookieManager.getInstance().flush()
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
                                swipeRefreshRef?.isRefreshing = false
                            }
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                            if (newProgress >= 100) {
                                isLoading = false
                                swipeRefreshRef?.isRefreshing = false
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

                        // Support target="_blank" links cleanly without breaking WebView state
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
                                        openInCustomTab(ctx, action.url, toolbarColor)
                                    is NavigationAction.OpenExternalInCustomTab ->
                                        openInCustomTab(ctx, action.url, toolbarColor)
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
                            toolbarColor = toolbarColor,
                        )
                    }

                    loadUrl(targetUrl)
                }

                webViewRef = webView

                SwipeRefreshLayout(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setColorSchemeColors(
                        ContextCompat.getColor(ctx, R.color.daraei_splash_bg),
                        ContextCompat.getColor(ctx, R.color.daraei_gold),
                    )
                    // Only trigger pull-to-refresh when the WebView is scrolled to the very top
                    setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }
                    setOnRefreshListener {
                        if (networkMonitor.isCurrentlyOnline()) {
                            hasMainFrameError = false
                            webView.reload()
                        } else {
                            isRefreshing = false
                            hasMainFrameError = true
                        }
                    }
                    addView(webView)
                    swipeRefreshRef = this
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
                    .height(3.dp)
                    .testTag("webview_progress_bar"),
                color = GoldAccent,
                trackColor = EmeraldDeep.copy(alpha = 0.2f),
            )
        }

        // Branded initial splash veil while the PWA performs its first load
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
                    openInCustomTab(context, DaraeiConfig.BASE_URL, toolbarColor)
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
    }
}

@Composable
private fun InitialLoadingOverlay() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        EmeraldDeep,
                        EmeraldDeep.copy(alpha = 0.94f),
                    ),
                ),
            )
            .testTag("initial_loading_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.padding(32.dp),
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_daraei_foreground_1795720911064),
                contentDescription = stringResource(R.string.daraei_logo_desc),
                modifier = Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(24.dp)),
            )
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onPrimary,
            )
            CircularProgressIndicator(
                color = GoldAccent,
                strokeWidth = 3.dp,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = stringResource(R.string.loading_daraei),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f),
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
        // Blob/data exports or custom links fall back cleanly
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
