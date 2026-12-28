package com.mimore.app.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.mimore.app.desk.DeskAdBlocker
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * Reusable hardened Android WebView controller with clean mobile UA,
 * forced app-hijack blocking, settle waiter, and JS DOM bridge injection.
 */
class MimoreWebViewController(
    private val context: Context,
) {
    private var webView: WebView? = null
    private var bridgeScriptCache: String? = null
    private var pageLoadDeferred: CompletableDeferred<Unit>? = null

    @Volatile
    var blockExternalSchemes: Boolean = true

    @Volatile
    var adBlockEnabled: Boolean = true

    var onPageMetaChanged: ((url: String, title: String) -> Unit)? = null

    private val _state = MutableStateFlow(BrowserSheetState())
    val state: StateFlow<BrowserSheetState> = _state.asStateFlow()

    private fun bridgeScript(): String {
        bridgeScriptCache?.let { return it }
        val loaded = runCatching {
            context.assets.open("mimore_dom_bridge.js").bufferedReader().use { it.readText() }
        }.getOrDefault("")
        bridgeScriptCache = loaded
        return loaded
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun ensureWebView(): WebView {
        webView?.let { return it }
        val wv = WebView(context.applicationContext).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadsImagesAutomatically = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
                // Strip "; wv" token so sites serve standard mobile Chrome pages.
                userAgentString = userAgentString
                    .replace("; wv", "")
                    .replace("Version/4.0 ", "")
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    _state.update { it.copy(progress = newProgress, isLoading = newProgress in 1..99) }
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        _state.update { it.copy(title = title) }
                    }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    if (adBlockEnabled && DeskAdBlocker.isBlockedUrl(request?.url?.toString())) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    if (scheme == "http" || scheme == "https") {
                        return false
                    }
                    // Block intent://, market://, and third-party schemes while driving web flows.
                    return blockExternalSchemes
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    _state.update {
                        it.copy(
                            url = url.orEmpty(),
                            isLoading = true,
                            canGoBack = view?.canGoBack() ?: false,
                            canGoForward = view?.canGoForward() ?: false,
                        )
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    _state.update {
                        it.copy(
                            url = url.orEmpty(),
                            title = view?.title.orEmpty().ifBlank { it.title },
                            isLoading = false,
                            progress = 100,
                            canGoBack = view?.canGoBack() ?: false,
                            canGoForward = view?.canGoForward() ?: false,
                        )
                    }
                    injectBridge(view)
                    val finishedUrl = url.orEmpty()
                    val finishedTitle = view?.title.orEmpty()
                    if (finishedUrl.startsWith("http")) {
                        onPageMetaChanged?.invoke(finishedUrl, finishedTitle)
                    }
                    pageLoadDeferred?.complete(Unit)
                }
            }
        }
        webView = wv
        return wv
    }

    private fun injectBridge(view: WebView?) {
        val script = bridgeScript()
        if (script.isNotBlank()) {
            view?.evaluateJavascript(script, null)
        }
    }

    suspend fun loadUrlAndSettle(url: String, timeoutMs: Long = 6_000L) {
        val safeUrl = url.trim().let {
            when {
                it.startsWith("http://", true) || it.startsWith("https://", true) -> it
                else -> "https://$it"
            }
        }
        val deferred = CompletableDeferred<Unit>()
        pageLoadDeferred = deferred
        withContext(Dispatchers.Main) {
            val wv = ensureWebView()
            _state.update { it.copy(url = safeUrl, isLoading = true) }
            wv.loadUrl(safeUrl)
        }
        withTimeoutOrNull(timeoutMs) {
            deferred.await()
        }
        // 400ms quiet DOM debounce for SPA hydration.
        delay(400L)
        withContext(Dispatchers.Main) {
            injectBridge(webView)
        }
    }

    fun loadUrl(url: String) {
        val safeUrl = url.trim().let {
            when {
                it.startsWith("http://", true) || it.startsWith("https://", true) -> it
                else -> "https://$it"
            }
        }
        ensureWebView().loadUrl(safeUrl)
    }

    fun goBack() {
        webView?.takeIf { it.canGoBack() }?.goBack()
    }

    fun goForward() {
        webView?.takeIf { it.canGoForward() }?.goForward()
    }

    fun reload() {
        webView?.reload()
    }

    suspend fun extractDomState(): String = withContext(Dispatchers.Main) {
        val wv = ensureWebView()
        injectBridge(wv)
        val raw = evaluateJs(wv, "window.MimoreDomBridge ? window.MimoreDomBridge.extractState() : ''")
        decodeJsString(raw)
    }

    suspend fun extractVisibleText(maxLen: Int = 3500): String {
        val res = executeDomAction(JSONObject().put("action", "extract_page"))
        return res.optString("text", "").take(maxLen)
    }

    suspend fun executeDomAction(actionJson: JSONObject): JSONObject = withContext(Dispatchers.Main) {
        val wv = ensureWebView()
        injectBridge(wv)
        val escaped = JSONObject.quote(actionJson.toString())
        val raw = evaluateJs(wv, "window.MimoreDomBridge ? window.MimoreDomBridge.executeAction($escaped) : '{\"ok\":false}'")
        val decoded = decodeJsString(raw)
        runCatching { JSONObject(decoded) }.getOrElse { JSONObject().put("ok", false).put("error", decoded) }
    }

    fun updateSheetMeta(transform: (BrowserSheetState) -> BrowserSheetState) {
        _state.update(transform)
    }

    private suspend fun evaluateJs(wv: WebView, script: String): String =
        suspendCancellableCoroutine { cont ->
            wv.evaluateJavascript(script) { value ->
                if (cont.isActive) cont.resume(value ?: "")
            }
        }

    private fun decodeJsString(raw: String): String {
        if (raw.isBlank() || raw == "null") return ""
        return runCatching {
            val tok = JSONTokener(raw).nextValue()
            if (tok is String) tok else raw
        }.getOrDefault(raw.trim('"'))
    }

    fun clearSessionCookies() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
    }

    fun destroy() {
        webView?.apply {
            stopLoading()
            webChromeClient = null
            destroy()
        }
        webView = null
        pageLoadDeferred?.cancel()
        pageLoadDeferred = null
    }
}
