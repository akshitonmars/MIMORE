package com.mimore.app.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import androidx.compose.foundation.border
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mimore.app.muse.BrowserProfileSession
import com.mimore.app.muse.BrowserProfileStatus
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val SIGN_IN_DARK_BG = Color(0xFF121210)
private const val KEEPALIVE_INTERVAL_MS = 90_000L

/**
 * Full-screen frameless interactive browser sheet for E2B Desktop "Clean Chrome" Google Sign-In.
 * - Keeps sign-in inside Mimore's WebView (hardware-accelerated by default, with a software-layer
 *   fallback toggle hidden in the overflow menu alongside an external Chrome fallback).
 * - Sends a `POST /browser-profile/keepalive` heartbeat every 90s while open.
 * - Reloads `liveUrl` on `ON_RESUME` after returning from another app (e.g. 2FA SMS/authenticator).
 * - Always-ready native mobile quick-type bar directly above the bottom Save bar so Gboard,
 *   clipboard paste, and Android autofill work natively via `POST /browser-profile/input`.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserProfileSignInSheet(
    startUrl: String = "https://accounts.google.com",
    isAddingSites: Boolean = false,
    onStartSession: suspend (String) -> Result<BrowserProfileSession>,
    onSaveSession: suspend (String) -> Result<BrowserProfileStatus>,
    onKeepAliveSession: suspend (String) -> Result<Unit> = { Result.success(Unit) },
    onSendInput: suspend (String, String, Boolean, String) -> Result<Unit> = { _, _, _, _ -> Result.success(Unit) },
    onCancelSession: (String) -> Unit,
    onSaved: (BrowserProfileStatus) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val saveInteraction = remember { MutableInteractionSource() }

    var session by remember { mutableStateOf<BrowserProfileSession?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var pageReady by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var streamBannerError by remember { mutableStateOf<String?>(null) }
    var isOpening by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var saveCompleted by remember { mutableStateOf(false) }
    var cancelSent by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var useSoftwareLayer by remember { mutableStateOf(false) }
    var wasPaused by remember { mutableStateOf(false) }

    var typedText by remember { mutableStateOf("") }
    var maskInput by remember { mutableStateOf(false) }
    var isSendingInput by remember { mutableStateOf(false) }

    fun cancelAndDismiss() {
        if (isSaving) return
        val sid = session?.sessionId
        if (!sid.isNullOrBlank() && !saveCompleted && !cancelSent) {
            cancelSent = true
            onCancelSession(sid)
        }
        onDismiss()
    }

    LaunchedEffect(startUrl) {
        isOpening = true
        pageReady = false
        errorMessage = null
        streamBannerError = null
        onStartSession(startUrl)
            .onSuccess { created ->
                session = created
                isOpening = false
            }
            .onFailure { err ->
                errorMessage = err.message?.takeIf { it.isNotBlank() } ?: "Could not open clean browser."
                isOpening = false
            }
    }

    // Safety timer so dark shimmer never traps the user if a VNC page keeps background sockets open.
    LaunchedEffect(session?.sessionId) {
        if (session != null && !pageReady) {
            delay(4500)
            pageReady = true
        }
    }

    // Keepalive heartbeat every 90s so the E2B VM never expires while signing in or checking 2FA.
    LaunchedEffect(session?.sessionId, saveCompleted, cancelSent) {
        val activeId = session?.sessionId ?: return@LaunchedEffect
        if (saveCompleted || cancelSent) return@LaunchedEffect
        while (isActive && !saveCompleted && !cancelSent) {
            delay(KEEPALIVE_INTERVAL_MS)
            if (!isActive || saveCompleted || cancelSent) break
            onKeepAliveSession(activeId)
        }
    }

    // Auto-reload liveUrl when returning from another app (e.g. 2FA SMS / authenticator).
    DisposableEffect(lifecycleOwner, session?.liveUrl) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> wasPaused = true
                Lifecycle.Event.ON_RESUME -> {
                    val activeUrl = session?.liveUrl
                    if (wasPaused && !activeUrl.isNullOrBlank() && !saveCompleted && !isSaving) {
                        wasPaused = false
                        streamBannerError = null
                        webViewRef?.loadUrl(activeUrl)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val sid = session?.sessionId
            if (!sid.isNullOrBlank() && !saveCompleted && !cancelSent) {
                cancelSent = true
                onCancelSession(sid)
            }
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    BackHandler(enabled = true) {
        cancelAndDismiss()
    }

    val coverAlpha by animateFloatAsState(
        targetValue = if (session != null && pageReady) 0f else 1f,
        animationSpec = tween(durationMillis = 280),
        label = "clean_browser_cover_alpha",
    )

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
            // Minimal quiet top bar (external Chrome & software render fallback tucked into overflow menu)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (isAddingSites) "Add / update sites" else "Browser Sign-In",
                    fontFamily = FigtreeFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                val activeSessionForMenu = session
                if (activeSessionForMenu != null) {
                    Box {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !isSaving) { menuExpanded = true }
                                .semantics { contentDescription = "More browser options" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "⋮",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Medium,
                                color = p.secondaryText,
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = p.elevatedSurface,
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Reload view",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 13.sp,
                                        color = p.primaryText,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    streamBannerError = null
                                    webViewRef?.loadUrl(activeSessionForMenu.liveUrl)
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (useSoftwareLayer) "Use hardware rendering" else "Fix black screen (software)",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 13.sp,
                                        color = p.primaryText,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    val next = !useSoftwareLayer
                                    useSoftwareLayer = next
                                    webViewRef?.apply {
                                        setLayerType(
                                            if (next) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_HARDWARE,
                                            null,
                                        )
                                        loadUrl(activeSessionForMenu.liveUrl)
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Open in Chrome (fallback)",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 13.sp,
                                        color = p.secondaryText,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(activeSessionForMenu.liveUrl)),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !isSaving) { cancelAndDismiss() }
                        .semantics { contentDescription = "Close browser sign-in" },
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreCloseIcon(tint = p.secondaryText, size = 14.dp)
                }
            }

            // Full-bleed WebView viewport (no Compose clip layer over noVNC <canvas>)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(SIGN_IN_DARK_BG),
            ) {
                val activeSession = session
                if (activeSession != null && errorMessage == null) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                // Explicit MATCH_PARENT so noVNC's 100vh canvas never collapses to 0px.
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                setBackgroundColor(AndroidColor.parseColor("#121210"))
                                setLayerType(
                                    if (useSoftwareLayer) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_HARDWARE,
                                    null,
                                )
                                isFocusable = true
                                isFocusableInTouchMode = true
                                isVerticalScrollBarEnabled = false
                                isHorizontalScrollBarEnabled = false
                                overScrollMode = View.OVER_SCROLL_NEVER

                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    databaseEnabled = true
                                    mediaPlaybackRequiresUserGesture = false
                                    setSupportZoom(true)
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                    useWideViewPort = false
                                    loadWithOverviewMode = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                    cacheMode = WebSettings.LOAD_DEFAULT
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                        if (consoleMessage != null) {
                                            Log.d(
                                                "BrowserSignInWV",
                                                "[${consoleMessage.messageLevel()}] ${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})",
                                            )
                                        }
                                        return super.onConsoleMessage(consoleMessage)
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        Log.d("BrowserSignInWV", "onPageFinished: $url")
                                        pageReady = true
                                        val nudgeJs = """
                                            (function(){
                                              try {
                                                window.dispatchEvent(new Event('resize'));
                                                var c = document.querySelector('canvas');
                                                var st = document.getElementById('noVNC_status');
                                                console.log('mimore_diag canvas=' + (c ? c.width+'x'+c.height : 'none') +
                                                  ' rect=' + (c ? Math.round(c.getBoundingClientRect().width)+'x'+Math.round(c.getBoundingClientRect().height) : 'none') +
                                                  ' status=' + (st ? st.textContent : 'none'));
                                              } catch(e) {}
                                            })();
                                        """.trimIndent()
                                        view?.postDelayed({ view.evaluateJavascript(nudgeJs, null) }, 600)
                                        view?.postDelayed({ view.evaluateJavascript(nudgeJs, null) }, 2000)
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?,
                                    ) {
                                        super.onReceivedError(view, request, error)
                                        val desc = error?.description?.toString().orEmpty()
                                        Log.w("BrowserSignInWV", "onReceivedError main=${request?.isForMainFrame} code=${error?.errorCode} desc=$desc url=${request?.url}")
                                        if (request?.isForMainFrame == true) {
                                            pageReady = true
                                            streamBannerError = "Stream error (${error?.errorCode ?: 0}): ${desc.ifBlank { "could not load" }}"
                                        }
                                    }

                                    override fun onReceivedHttpError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        errorResponse: WebResourceResponse?,
                                    ) {
                                        super.onReceivedHttpError(view, request, errorResponse)
                                        val code = errorResponse?.statusCode ?: 0
                                        Log.w("BrowserSignInWV", "onReceivedHttpError main=${request?.isForMainFrame} status=$code url=${request?.url}")
                                        if (request?.isForMainFrame == true && code >= 400) {
                                            pageReady = true
                                            streamBannerError = "HTTP $code loading browser stream"
                                        }
                                    }
                                }

                                webViewRef = this
                                loadUrl(activeSession.liveUrl)
                            }
                        },
                        update = { view ->
                            val targetLayer = if (useSoftwareLayer) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_HARDWARE
                            if (view.layerType != targetLayer) {
                                view.setLayerType(targetLayer, null)
                            }
                            if (view.url.isNullOrBlank()) {
                                view.loadUrl(activeSession.liveUrl)
                            }
                        },
                    )
                }

                if (errorMessage != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(SIGN_IN_DARK_BG)
                            .padding(horizontal = 28.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = errorMessage.orEmpty(),
                            fontFamily = FigtreeFontFamily,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = Color(0xFFD8D3C9),
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = "Close",
                            fontFamily = FigtreeFontFamily,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = p.accent,
                            modifier = Modifier
                                .padding(top = 14.dp)
                                .clip(CircleShape)
                                .clickable { cancelAndDismiss() }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                } else if (!pageReady && (coverAlpha > 0.01f || isOpening)) {
                    CleanBrowserShimmerCover(
                        label = "Opening clean browser…",
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = if (isOpening) 1f else coverAlpha },
                    )
                }

                val banner = streamBannerError
                if (banner != null && errorMessage == null) {
                    Text(
                        text = banner,
                        fontFamily = FigtreeFontFamily,
                        fontSize = 12.sp,
                        color = Color(0xFFFFD6A5),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(Color(0xD9331B0E))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }

                if (isSaving) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(SIGN_IN_DARK_BG.copy(alpha = 0.78f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                color = p.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(26.dp),
                            )
                            Text(
                                text = "Saving encrypted login…",
                                fontFamily = FigtreeFontFamily,
                                fontSize = 13.5.sp,
                                color = Color(0xFFEAE5DC),
                            )
                        }
                    }
                }
            }

            // Native Mobile Quick-Type Bar — always visible directly above the bottom Save bar
            // so Gboard, clipboard paste, and Android autofill work natively without fighting noVNC.
            val activeForInput = session
            if (activeForInput != null && !isSaving && errorMessage == null) {
                fun dispatchText(pressReturn: Boolean) {
                    val value = typedText
                    if (value.isEmpty() && !pressReturn) return
                    isSendingInput = true
                    typedText = ""
                    scope.launch {
                        onSendInput(
                            activeForInput.sessionId,
                            value,
                            pressReturn,
                            if (pressReturn) "Return" else "",
                        )
                        isSendingInput = false
                    }
                }

                fun dispatchKey(keyName: String) {
                    if (isSendingInput) return
                    isSendingInput = true
                    scope.launch {
                        onSendInput(activeForInput.sessionId, "", false, keyName)
                        isSendingInput = false
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SIGN_IN_DARK_BG)
                        .border(width = 0.5.dp, color = Color(0xFF262522))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF1C1B18))
                            .padding(start = 11.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (typedText.isEmpty()) {
                                Text(
                                    text = "Tap a box above, then type here…",
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 12.5.sp,
                                    color = Color(0xFF7D7972),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = typedText,
                                onValueChange = { typedText = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 13.5.sp,
                                    color = Color(0xFFF2EFE9),
                                ),
                                cursorBrush = SolidColor(p.accent),
                                visualTransformation = if (maskInput) PasswordVisualTransformation() else VisualTransformation.None,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { dispatchText(pressReturn = true) }),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { maskInput = !maskInput }
                                .semantics {
                                    contentDescription = if (maskInput) "Show typed text" else "Mask typed password"
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            EyeToggleIcon(
                                masked = maskInput,
                                tint = if (maskInput) p.accent else Color(0xFF8C8880),
                                size = 15.dp,
                            )
                        }
                    }

                    Surface(
                        color = if (!isSendingInput) p.accent else p.surface,
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier.clickable(enabled = !isSendingInput) { dispatchText(pressReturn = false) },
                    ) {
                        Text(
                            text = if (isSendingInput) "…" else "Send",
                            fontFamily = FigtreeFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.onAccent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        )
                    }

                    Surface(
                        color = Color(0xFF1E1D1A),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .clickable(enabled = !isSendingInput) { dispatchKey("BackSpace") }
                            .semantics { contentDescription = "Backspace" },
                    ) {
                        Text(
                            text = "⌫",
                            fontSize = 14.sp,
                            color = Color(0xFFD8D3C9),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        )
                    }

                    Surface(
                        color = Color(0xFF1E1D1A),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .clickable(enabled = !isSendingInput) { dispatchKey("Return") }
                            .semantics { contentDescription = "Return" },
                    ) {
                        Text(
                            text = "↵",
                            fontSize = 14.sp,
                            color = Color(0xFFD8D3C9),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Quiet bottom action bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(p.background)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val canSave = session != null && !isOpening && !isSaving && errorMessage == null

                Text(
                    text = if (isSaving) "Saving encrypted login…" else "Sign in, then tap Save",
                    fontFamily = FigtreeFontFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = p.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                Surface(
                    color = if (canSave) p.accent else p.surface,
                    shape = CircleShape,
                    modifier = Modifier
                        .springyPressScale(saveInteraction, pressedScale = 0.94f)
                        .clickable(
                            enabled = canSave,
                            interactionSource = saveInteraction,
                            indication = null,
                        ) {
                            val active = session ?: return@clickable
                            isSaving = true
                            errorMessage = null
                            scope.launch {
                                val res = onSaveSession(active.sessionId)
                                res.onSuccess { status ->
                                    saveCompleted = true
                                    isSaving = false
                                    onSaved(status)
                                }.onFailure { err ->
                                    isSaving = false
                                    errorMessage = err.message?.takeIf { it.isNotBlank() }
                                        ?: "Could not save login. Please try again."
                                }
                            }
                        },
                ) {
                    Text(
                        text = if (isSaving) "Saving…" else "Done · Save login",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canSave) p.onAccent else p.mutedText,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EyeToggleIcon(
    masked: Boolean,
    tint: Color,
    size: Dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cy = h / 2f
        val stroke = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
        val eyePath = Path().apply {
            moveTo(w * 0.08f, cy)
            quadraticTo(w * 0.5f, h * 0.14f, w * 0.92f, cy)
            quadraticTo(w * 0.5f, h * 0.86f, w * 0.08f, cy)
            close()
        }
        drawPath(eyePath, color = tint, style = stroke)
        drawCircle(color = tint, radius = w * 0.12f, center = Offset(w * 0.5f, cy))
        if (masked) {
            drawLine(
                color = tint,
                start = Offset(w * 0.16f, h * 0.84f),
                end = Offset(w * 0.84f, h * 0.16f),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun CleanBrowserShimmerCover(
    label: String,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "clean_browser_cover")
    val shift by transition.animateFloat(
        initialValue = -260f,
        targetValue = 980f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1550, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "clean_shimmer_x",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "clean_text_breathe",
    )

    Box(
        modifier = modifier
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        SIGN_IN_DARK_BG,
                        Color(0xFF1C1B18),
                        SIGN_IN_DARK_BG,
                    ),
                    start = Offset(shift, 0f),
                    end = Offset(shift + 320f, 180f),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = FigtreeFontFamily,
            fontSize = 13.sp,
            fontWeight = FontWeight.Normal,
            color = Color(0xFF8C8880).copy(alpha = breathe),
        )
    }
}
