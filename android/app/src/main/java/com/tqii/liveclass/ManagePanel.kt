package com.tqii.liveclass

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay

/**
 * "প্রতিষ্ঠান পরিচালনা" tab: the TQII website's own admin panel, shown inside the admin app.
 * The panel itself is not changed; this is only a window onto it. Pages of the website open
 * here, everything else (WhatsApp, phone, other sites) opens in its own app.
 */
object Panel {
    // The institute's own address: some mobile networks do not open *.vercel.app.
    const val HOST = "dashboard.talimulquraninstitute.com"
    const val URL = "https://$HOST/admin"

    fun isOurs(uri: Uri): Boolean = uri.scheme == "https" && uri.host == HOST

    /** The website's call page (a class, an office call or an interview). The app opens its own call screen instead. */
    fun isRoom(uri: Uri): Boolean = isOurs(uri) && uri.path?.trimEnd('/') == "/admin/live-room"

    /** Sign the website out on this phone too (called on app logout). */
    fun clearSession() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }
}

/** Holds the one WebView so switching tabs does not reload the panel. */
class PanelState {
    var web: WebView? = null
    var loading by mutableStateOf(true)
    var progress by mutableIntStateOf(0)
    var offline by mutableStateOf(false)
    /** How many times in a row the page could not be opened. */
    var fails by mutableIntStateOf(0)
    /** The page being opened now has failed. */
    var failed = false
    var canGoBack by mutableStateOf(false)
    /** A room of the page (recording, video) wants the whole screen: the app's header and bar step aside. */
    var full by mutableStateOf(false)
    var pendingFiles: ValueCallback<Array<Uri>>? = null

    var start = Panel.URL

    /** Opens a call of the panel in the app's own call screen. */
    var onRoom: ((Uri) -> Unit)? = null
    /** A call was opened from the page: load the page again when the person comes back to it. */
    var stale = false

    /** Opens one page of the panel ("" = its first page). */
    fun go(path: String) { offline = false; fails = 0; start = Panel.URL + path; web?.loadUrl(start) }

    /** Opens the page again. After a failure the message stays until the page is really open. */
    fun reload() { loading = true; if (offline) web?.loadUrl(start) else web?.reload() }
    fun openOutside(ctx: Context) { web?.url?.let { openExternal(ctx, Uri.parse(it)) } }
}

fun openExternal(ctx: Context, uri: Uri) {
    try {
        val i = if (uri.scheme == "intent") Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
        else Intent(Intent.ACTION_VIEW, uri)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(ctx, L.t("noAppForLink"), Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(ctx, L.t("noAppForLink"), Toast.LENGTH_SHORT).show()
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun buildPanelWebView(ctx: Context, st: PanelState): WebView {
    val main = Handler(Looper.getMainLooper())
    val wv = WebView(ctx)
    wv.setBackgroundColor(Mist.toArgb())
    wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    CookieManager.getInstance().setAcceptCookie(true)
    wv.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        javaScriptCanOpenWindowsAutomatically = true
        setSupportMultipleWindows(false)
        loadWithOverviewMode = true
        useWideViewPort = true
        builtInZoomControls = true
        displayZoomControls = false
        allowFileAccess = false
        allowContentAccess = false
        userAgentString = "$userAgentString TQIIAdminApp/1"
    }

    // window.print() does nothing in a WebView: send it to Android's print / "Save as PDF".
    wv.addJavascriptInterface(PrintBridge(ctx, st, main), "TQIIApp")
    val files = PanelFiles(ctx, main) { need, then -> panelPermissions?.let { it(need, then); true } ?: false }
    wv.addJavascriptInterface(files, "TQIIFile")

    wv.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            val room = st.onRoom
            if (room != null && request.isForMainFrame && Panel.isRoom(uri)) { st.stale = true; room(uri); return true }
            if (Panel.isOurs(uri)) return false
            openExternal(ctx, uri)
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            st.loading = true
            st.failed = false
            st.full = false
            files.clear()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            st.loading = false
            if (!st.failed) { st.offline = false; st.fails = 0 }
            st.canGoBack = view.canGoBack()
            CookieManager.getInstance().flush()
            if (url != null && Panel.isOurs(Uri.parse(url))) {
                view.evaluateJavascript("window.print=function(){TQIIApp.print()};" + files.script, null)
            }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            st.canGoBack = view.canGoBack()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            if (Panel.isOurs(request.url)) st.start = request.url.toString()
            st.failed = true; st.offline = true; st.loading = false; st.fails++
            Diag.log("panel: ${error.errorCode} ${error.description}")
        }
    }

    wv.webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) { st.progress = newProgress }

        // without a picture of its own a video shows a grey triangle, stretched over the whole frame
        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF0E1B3F.toInt()) }

        // microphone and camera for the panel's own pages, after Android's permission
        override fun onPermissionRequest(request: PermissionRequest) {
            val need = request.resources.mapNotNull {
                when (it) {
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
                    else -> null
                }
            }
            if (!Panel.isOurs(request.origin) || need.size != request.resources.size) { request.deny(); return }
            val has = { need.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED } }
            val ask = panelPermissions
            when {
                has() -> request.grant(request.resources)
                ask != null -> ask(need) { if (has()) request.grant(request.resources) else request.deny() }
                else -> request.deny()
            }
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            st.pendingFiles?.onReceiveValue(null)
            st.pendingFiles = callback
            val launch = panelFileLauncher
            if (launch == null) { st.pendingFiles = null; callback.onReceiveValue(null); return false }
            return try { launch(params.createIntent()); true } catch (_: Exception) {
                st.pendingFiles = null; callback.onReceiveValue(null); false
            }
        }
    }

    wv.setDownloadListener { url, userAgent, contentDisposition, mime, _ ->
        val uri = Uri.parse(url)
        if (uri.scheme != "https" && uri.scheme != "http") {
            Toast.makeText(ctx, L.t("downloadInBrowser"), Toast.LENGTH_LONG).show()
            return@setDownloadListener
        }
        try {
            val name = URLUtil.guessFileName(url, contentDisposition, mime)
            val req = DownloadManager.Request(uri)
                .setMimeType(mime)
                .setTitle(name)
                .addRequestHeader("User-Agent", userAgent)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            CookieManager.getInstance().getCookie(url)?.let { req.addRequestHeader("Cookie", it) }
            if (Build.VERSION.SDK_INT >= 29) req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            else req.setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, name)
            (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            Toast.makeText(ctx, L.t("downloading"), Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            openExternal(ctx, uri)
        }
    }

    wv.loadUrl(st.start)
    return wv
}

/** window.print() bridge: opens Android's print dialog (print or "Save as PDF") for the current page. */
class PrintBridge(private val ctx: Context, private val st: PanelState, private val main: Handler) {
    /** The page says when one of its rooms fills the screen, and when it is closed again. */
    @JavascriptInterface
    fun full(on: Boolean) { main.post { st.full = on } }

    @JavascriptInterface
    fun print() {
        main.post {
            val w = st.web ?: return@post
            try {
                val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
                val name = "TQII-" + (w.title ?: "document").take(40)
                pm.print(name, w.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
            } catch (_: Exception) { }
        }
    }
}

/** Set while the panel tab is on screen; the WebView's file chooser uses it. */
private var panelFileLauncher: ((Intent) -> Unit)? = null
/** Asks for Android permissions while the panel tab is on screen, then runs the second part. */
private var panelPermissions: ((List<String>, () -> Unit) -> Unit)? = null

/** The panel under the app's header. The header ends straight here: the page goes on right below it, with no corners between two colours. */
@Composable
fun AdminPanelTab(st: PanelState, role: String, outside: () -> Unit) {
    val full = st.full
    Column(Modifier.fillMaxSize().background(if (full) RoomBlue else Mist).then(if (full) Modifier.statusBarsPadding().navigationBarsPadding().imePadding() else Modifier)) {
        // drawn after the web page, so the page can never cover it
        if (!full) Box(Modifier.zIndex(1f)) {
            BrandHeader(L.t("adminTagline"), role, corner = 0.dp, lines = 2, actions = {
                HeadButton(Icons.Rounded.OpenInBrowser, L.t("openInBrowser"), outside)
                HeadButton(Icons.Rounded.Refresh, L.t("refresh")) { st.reload() }
            })
        }
        AdminPanelWeb(st)
    }
}
private val RoomBlue = Color(0xFF1746C9)

@Composable
fun AdminPanelWeb(st: PanelState) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        st.pendingFiles?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res.resultCode, res.data))
        st.pendingFiles = null
    }
    var afterAsk by remember { mutableStateOf<(() -> Unit)?>(null) }
    val asker = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { afterAsk?.invoke(); afterAsk = null }
    DisposableEffect(Unit) {
        panelFileLauncher = { picker.launch(it) }
        panelPermissions = { list, then -> afterAsk = then; asker.launch(list.toTypedArray()) }
        onDispose { panelFileLauncher = null; panelPermissions = null }
    }
    // back from a call that was opened from the page: show the page fresh
    LifecycleResumeEffect(Unit) {
        if (st.stale) { st.stale = false; st.reload() }
        onPauseOrDispose { }
    }

    // A weak or just-changed connection: try again by itself a few times.
    LaunchedEffect(st.fails) {
        if (st.fails in 1..5) { delay(2000L * st.fails); if (st.offline && !st.loading) st.reload() }
    }

    BackHandler(enabled = st.canGoBack) { st.web?.goBack() }
    // inside a room "back" is the room's own way out, which asks first
    BackHandler(enabled = st.full) { st.web?.evaluateJavascript("window.TQIIBack&&window.TQIIBack()", null) }

    Box(Modifier.fillMaxSize().background(Mist)) {
        AndroidView(
            modifier = Modifier.fillMaxSize().clipToBounds(), // a web page may paint outside its own area
            factory = { c ->
                val w = st.web ?: buildPanelWebView(c, st).also { st.web = it }
                (w.parent as? ViewGroup)?.removeView(w)
                w
            }
        )
        if (st.loading && st.progress < 100) {
            LinearProgressIndicator(
                progress = { st.progress / 100f },
                modifier = Modifier.fillMaxWidth().height(3.dp).align(Alignment.TopCenter),
                color = Blue, trackColor = BlueSoft
            )
        }
        if (st.offline) {
            Column(
                Modifier.fillMaxSize().background(Mist).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Rounded.CloudOff, null, tint = BlueDeep, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text(L.t("panelOffline"), fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text(L.t("panelOfflineHint"), fontSize = 14.sp, color = Muted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                MainButton(L.t("tryAgain"), loading = st.loading) { st.fails = 0; st.reload() }
            }
        }
    }
}
