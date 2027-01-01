package com.mimore.app.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mimore.app.desk.DeskLiveSession
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreTheme

private val WHITE_LABEL_DARK_BG = Color(0xFF121210)
private const val READY_BRIDGE_NAME = "MimoreLiveBridge"

/**
 * Tiny JS snippet injected into the live viewer page to notify Android the moment
 * Steel emits `steel:ready` (via DOM event or iframe postMessage) so our dark cover
 * fades out cleanly without ever showing a Steel splash screen.
 */
private val READY_LISTENER_JS = """
(function() {
  if (window.__mimoreReadyHooked) return;
  window.__mimoreReadyHooked = true;
  function signalReady() {
    try {
      if (window.$READY_BRIDGE_NAME && typeof window.$READY_BRIDGE_NAME.onReady === 'function') {
        window.$READY_BRIDGE_NAME.onReady();
      }
    } catch (_) {}
  }
  window.addEventListener('steel:ready', signalReady, { once: true });
  document.addEventListener('steel:ready', signalReady, { once: true });
  window.addEventListener('message', function(e) {
    try {
      var d = e && e.data;
      if (d === 'steel:ready' || (d && (d.type === 'steel:ready' || d.event === 'steel:ready' || d.status === 'ready'))) {
        signalReady();
      }
    } catch (_) {}
  });
})();
""".trimIndent()

/**
 * Single retained hardware-accelerated WebView per Steel live session.
 * - Loads `session.interactiveUrl` (`hideOverlay=true&hideInteractionDialog=true`) ONCE.
 * - Toggling between inline view-only and Take Control re-attaches this exact WebView
 *   and switches native touch-gating (`isUserInControl`) with ZERO reload or splash flash!
 */
class DeskLiveWebViewHandle(
    context: Context,
    val sessionId: String,
    val interactiveUrl: String,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var postLoadTimer: Runnable? = null
    private var safetyTimer: Runnable? = null

    val isStreamReady = mutableStateOf(false)
    @Volatile
    private var userInControl: Boolean = false

    val webView: WebView = createConfiguredWebView(context)

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun createConfiguredWebView(context: Context): WebView {
        val wv = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = false
            isFocusableInTouchMode = false
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                cacheMode = WebSettings.LOAD_DEFAULT
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
            }
            // Native touch-gating:
            // - Inline view-only (`userInControl=false`): swallows accidental taps while letting LazyColumn scroll smoothly.
            // - Take Control (`userInControl=true`): sends all taps, drags, and keyboard input straight to the WebRTC stream.
            setOnTouchListener { view, _ ->
                view.parent?.requestDisallowInterceptTouchEvent(userInControl)
                !userInControl
            }
            addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun onReady() {
                        mainHandler.post { markReady() }
                    }
                },
                READY_BRIDGE_NAME,
            )
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress >= 35) {
                        runCatching { view?.evaluateJavascript(READY_LISTENER_JS, null) }
                    }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    runCatching { view?.evaluateJavascript(READY_LISTENER_JS, null) }
                    schedulePostLoadReady(700L)
                }
            }
        }
        scheduleSafetyFallback(2500L)
        wv.loadUrl(interactiveUrl)
        return wv
    }

    fun setUserInControl(inControl: Boolean) {
        userInControl = inControl
        mainHandler.post {
            if (destroyed) return@post
            webView.isFocusable = inControl
            webView.isFocusableInTouchMode = inControl
            webView.settings.setSupportZoom(inControl)
            webView.settings.builtInZoomControls = inControl
            if (inControl) {
                webView.requestFocus()
            } else {
                webView.clearFocus()
            }
        }
    }

    fun detachFromParent(): WebView {
        (webView.parent as? ViewGroup)?.removeView(webView)
        return webView
    }

    private fun markReady() {
        if (destroyed || isStreamReady.value) return
        cancelTimers()
        isStreamReady.value = true
    }

    private fun schedulePostLoadReady(delayMs: Long) {
        if (destroyed || isStreamReady.value || postLoadTimer != null) return
        val r = Runnable { markReady() }
        postLoadTimer = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun scheduleSafetyFallback(delayMs: Long) {
        if (destroyed || isStreamReady.value) return
        val r = Runnable { markReady() }
        safetyTimer = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelTimers() {
        postLoadTimer?.let { mainHandler.removeCallbacks(it) }
        safetyTimer?.let { mainHandler.removeCallbacks(it) }
        postLoadTimer = null
        safetyTimer = null
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        cancelTimers()
        runCatching {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.removeJavascriptInterface(READY_BRIDGE_NAME)
            webView.loadUrl("about:blank")
            webView.onPause()
            webView.removeAllViews()
            webView.destroy()
        }
    }
}

/**
 * White-labeled inline view-only WebRTC viewport.
 * Reuses the retained [DeskLiveWebViewHandle] so toggling Take Control never reloads or flashes.
 */
@Composable
fun DeskLiveBrowserViewport(
    handle: DeskLiveWebViewHandle,
    modifier: Modifier = Modifier,
) {
    val ready by handle.isStreamReady
    val coverAlpha by animateFloatAsState(
        targetValue = if (ready) 0f else 1f,
        animationSpec = tween(durationMillis = 300),
        label = "live_cover_alpha",
    )

    DisposableEffect(handle) {
        handle.setUserInControl(false)
        onDispose {}
    }

    Box(modifier = modifier.background(WHITE_LABEL_DARK_BG)) {
        AndroidView(
            factory = { handle.detachFromParent() },
            modifier = Modifier.fillMaxSize(),
        )

        // Transparent non-consuming layer prevents accidental taps from triggering the WebView in view-only mode
        // while letting vertical scroll gestures pass straight through to LazyColumn.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(handle) {
                    // Intentionally do NOT consume drag/scroll events so LazyColumn scrolls smoothly.
                },
        )

        if (coverAlpha > 0.01f) {
            WhiteLabelBrowserCover(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = coverAlpha },
            )
        }
    }
}

/**
 * Fullscreen interactive "Take control" overlay reusing the exact same retained [DeskLiveWebViewHandle].
 * Zero reload, zero Steel splash, instant native touch/keyboard handoff.
 */
@Composable
fun DeskTakeControlOverlay(
    handle: DeskLiveWebViewHandle,
    session: DeskLiveSession,
    activeUrl: String,
    pauseReason: String?,
    onDoneResume: () -> Unit,
) {
    val p = MimoreTheme.palette
    val doneInteraction = remember { MutableInteractionSource() }
    val ready by handle.isStreamReady
    val coverAlpha by animateFloatAsState(
        targetValue = if (ready) 0f else 1f,
        animationSpec = tween(durationMillis = 300),
        label = "control_cover_alpha",
    )

    BackHandler(enabled = true) {
        onDoneResume()
    }

    DisposableEffect(handle) {
        handle.setUserInControl(true)
        onDispose {
            handle.setUserInControl(false)
        }
    }

    val displayDomain = if (activeUrl.startsWith("http", ignoreCase = true)) {
        DeskUrlHelper.extractDomain(activeUrl)
    } else {
        "Live browser"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .pointerInput(session.sessionId) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent()
                    }
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Minimal quiet top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = displayDomain,
                    fontFamily = FigtreeFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { onDoneResume() }
                        .semantics { contentDescription = "Return to Desk" },
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreCloseIcon(tint = p.secondaryText, size = 14.dp)
                }
            }

            // Same retained WebRTC viewport — instant switch with zero reconnect splash
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(WHITE_LABEL_DARK_BG),
            ) {
                AndroidView(
                    factory = { handle.detachFromParent() },
                    modifier = Modifier.fillMaxSize(),
                )
                if (coverAlpha > 0.01f) {
                    WhiteLabelBrowserCover(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = coverAlpha },
                    )
                }
            }

            // Clean quiet control bar at bottom
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = pauseReason?.takeIf { it.isNotBlank() }
                        ?: "You're in control — sign in or tap anything",
                    fontFamily = FigtreeFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = p.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                Surface(
                    color = p.accent,
                    shape = CircleShape,
                    modifier = Modifier
                        .springyPressScale(doneInteraction, pressedScale = 0.94f)
                        .clickable(
                            interactionSource = doneInteraction,
                            indication = null,
                            onClick = onDoneResume,
                        ),
                ) {
                    Text(
                        text = "Done, resume Desk",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.onAccent,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

/**
 * Quiet diagonal expand icon (⤢) matching Desk's thin-stroke iconography.
 */
@Composable
fun DeskExpandIcon(
    tint: Color,
    size: Dp = 14.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = s * 0.11f
        val pad = s * 0.16f
        val arm = s * 0.28f
        drawLine(tint, Offset(s - pad - arm, pad), Offset(s - pad, pad), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(s - pad, pad), Offset(s - pad, pad + arm), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(s * 0.56f, s * 0.44f), Offset(s - pad, pad), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(pad, s - pad - arm), Offset(pad, s - pad), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(pad, s - pad), Offset(pad + arm, s - pad), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(s * 0.44f, s * 0.56f), Offset(pad, s - pad), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

/**
 * Mimore's clean, frameless white-label dark cover (`#121210`) with a subtle breathing shimmer
 * and quiet muted text — completely hides Steel's branded loading/error splash screens.
 */
@Composable
private fun WhiteLabelBrowserCover(
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "mimore_browser_cover")
    val shift by transition.animateFloat(
        initialValue = -260f,
        targetValue = 980f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1550, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "cover_shimmer_x",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "cover_text_breathe",
    )

    Box(
        modifier = modifier
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        WHITE_LABEL_DARK_BG,
                        Color(0xFF1C1B18),
                        WHITE_LABEL_DARK_BG,
                    ),
                    start = Offset(shift, 0f),
                    end = Offset(shift + 320f, 180f),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Connecting browser…",
            fontFamily = FigtreeFontFamily,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Normal,
            color = Color(0xFF8C8880).copy(alpha = breathe),
        )
    }
}
