package com.mimore.app.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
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

/**
 * Hardware-accelerated view-only WebRTC viewport embedded inside Desk's frameless 16:10 canvas.
 * - Loads `session.viewOnlyUrl` (`interactive=false`) so accidental thumb taps don't interfere.
 * - Disables scroll/touch interception so vertical scrolling in the chat LazyColumn stays silky smooth.
 * - Crossfades cleanly from shimmer once the live viewer page loads.
 * - Fully destroys the WebView on disposal so zero WebRTC resources leak.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun DeskLiveBrowserViewport(
    session: DeskLiveSession,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var isReady by remember(session.sessionId, session.viewOnlyUrl) { mutableStateOf(false) }

    val webView = remember(session.sessionId, session.viewOnlyUrl) {
        WebView(context).apply {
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
            // View-only: never steal touches or vertical scroll gestures from LazyColumn.
            setOnTouchListener { _, _ -> false }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress >= 80 && !isReady) {
                        isReady = true
                    }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    isReady = true
                }
            }
            loadUrl(session.viewOnlyUrl)
        }
    }

    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.onPause()
                webView.removeAllViews()
                webView.destroy()
            }
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { webView },
            update = { view ->
                if (view.url != session.viewOnlyUrl && view.originalUrl != session.viewOnlyUrl) {
                    view.loadUrl(session.viewOnlyUrl)
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (isReady) 1f else 0.02f),
        )

        // Subtle shimmer placeholder visible until the live WebRTC viewer finishes loading.
        androidx.compose.animation.AnimatedVisibility(
            visible = !isReady,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(340)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MimoreTheme.palette.secondaryBackground),
            ) {
                DeskLiveFrameShimmerPlaceholder()
            }
        }
    }
}

/**
 * Fullscreen / spacious interactive "Take control" overlay where touch & keyboard input
 * flow straight into Steel's live `interactive_url` WebRTC viewer.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DeskTakeControlOverlay(
    session: DeskLiveSession,
    activeUrl: String,
    pauseReason: String?,
    onDoneResume: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    val doneInteraction = remember { MutableInteractionSource() }
    var isReady by remember(session.sessionId, session.interactiveUrl) { mutableStateOf(false) }

    BackHandler(enabled = true) {
        onDoneResume()
    }

    val webView = remember(session.sessionId, session.interactiveUrl) {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(if (p.isDark) 0xFF141311.toInt() else 0xFFF4F1EC.toInt())
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isFocusable = true
            isFocusableInTouchMode = true
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                cacheMode = WebSettings.LOAD_DEFAULT
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress >= 80 && !isReady) {
                        isReady = true
                    }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    isReady = true
                    view?.requestFocus()
                }
            }
            loadUrl(session.interactiveUrl)
        }
    }

    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.onPause()
                webView.removeAllViews()
                webView.destroy()
            }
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
            .pointerInput(Unit) {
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

            // Full interactive WebRTC viewport
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.secondaryBackground),
            ) {
                AndroidView(
                    factory = { webView },
                    modifier = Modifier.fillMaxSize(),
                )
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isReady,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(320)),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        DeskLiveFrameShimmerPlaceholder()
                    }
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
        // Top-right corner
        drawLine(tint, Offset(s - pad - arm, pad), Offset(s - pad, pad), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(s - pad, pad), Offset(s - pad, pad + arm), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(s * 0.56f, s * 0.44f), Offset(s - pad, pad), strokeWidth = stroke, cap = StrokeCap.Round)
        // Bottom-left corner
        drawLine(tint, Offset(pad, s - pad - arm), Offset(pad, s - pad), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(pad, s - pad), Offset(pad + arm, s - pad), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(s * 0.44f, s * 0.56f), Offset(pad, s - pad), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
private fun DeskLiveFrameShimmerPlaceholder() {
    val p = MimoreTheme.palette
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.secondaryBackground),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Connecting live browser…",
            fontFamily = FigtreeFontFamily,
            fontSize = 12.5.sp,
            color = p.mutedText,
        )
    }
}
