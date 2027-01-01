package com.mimore.app.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.util.Log
import android.view.View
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mimore.app.muse.BrowserProfileSession
import com.mimore.app.muse.BrowserProfileStatus
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SIGN_IN_DARK_BG = Color(0xFF121210)

/**
 * Full-screen frameless interactive browser sheet for E2B Desktop "Clean Chrome" Google Sign-In.
 * - Hardware-accelerated WebView with pinch-to-zoom + smooth panning so desktop login pages
 *   are comfortable to tap and type in above the keyboard.
 * - Calls `POST /browser-profile/save` on Save (`Saving encrypted login…`) and
 *   `POST /browser-profile/cancel` immediately on Cancel / Back / dispose to kill the sandbox.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserProfileSignInSheet(
    startUrl: String = "https://accounts.google.com",
    isAddingSites: Boolean = false,
    onStartSession: suspend (String) -> Result<BrowserProfileSession>,
    onSaveSession: suspend (String) -> Result<BrowserProfileStatus>,
    onSendInput: suspend (String, String, Boolean, String) -> Result<Unit> = { _, _, _, _ -> Result.success(Unit) },
    onCancelSession: (String) -> Unit,
    onSaved: (BrowserProfileStatus) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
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
    var typingExpanded by remember { mutableStateOf(false) }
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
                    text = if (isAddingSites) "Add / update sites" else "Browser Sign-In",
                    fontFamily = FigtreeFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val openExternalUrl = session?.liveUrl
                if (!openExternalUrl.isNullOrBlank()) {
                    Text(
                        text = "Open in Chrome",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.secondaryText,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(openExternalUrl)),
                                    )
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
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

            // Full-bleed WebView viewport (no Compose clip layer over noVNC <canvas> to avoid black frames)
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
                                // Use WebView's default compositor — forcing LAYER_TYPE_HARDWARE inside Compose
                                // can render noVNC's rapidly updated 2D <canvas> black on some Android GPUs.
                                setBackgroundColor(AndroidColor.parseColor("#121210"))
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
                                    // Match noVNC's own mobile viewport meta so resize=scale fits 720x1280 cleanly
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
                                        // Force noVNC to recalculate canvas scale after Compose finishes laying out WebView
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

            // Native Gboard typing bar — sends text/keys directly into Chrome via E2B (zero VNC keyboard bugs!)
            val activeForInput = session
            if (typingExpanded && activeForInput != null && !isSaving) {
                fun dispatchTyped(pressEnter: Boolean) {
                    val value = typedText
                    if (value.isEmpty() && !pressEnter) return
                    isSendingInput = true
                    scope.launch {
                        onSendInput(activeForInput.sessionId, value, pressEnter, "")
                        typedText = ""
                        isSendingInput = false
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.secondaryBackground)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(p.elevatedSurface)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                    ) {
                        if (typedText.isEmpty()) {
                            Text(
                                text = "Type email, password, or code…",
                                fontFamily = FigtreeFontFamily,
                                fontSize = 13.5.sp,
                                color = p.mutedText,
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
                                fontSize = 14.sp,
                                color = p.primaryText,
                            ),
                            cursorBrush = SolidColor(p.accent),
                            visualTransformation = if (maskInput) PasswordVisualTransformation() else VisualTransformation.None,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { dispatchTyped(pressEnter = true) }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text(
                        text = if (maskInput) "Show" else "Hide",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 11.5.sp,
                        color = p.mutedText,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { maskInput = !maskInput }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                    Text(
                        text = "⌫",
                        fontSize = 15.sp,
                        color = p.secondaryText,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !isSendingInput) {
                                scope.launch {
                                    onSendInput(activeForInput.sessionId, "", false, "backspace")
                                }
                            }
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                    )
                    Text(
                        text = "↵",
                        fontSize = 15.sp,
                        color = p.secondaryText,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !isSendingInput) {
                                scope.launch {
                                    onSendInput(activeForInput.sessionId, "", false, "enter")
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                    )
                    Surface(
                        color = if (!isSendingInput) p.accent else p.surface,
                        shape = CircleShape,
                        modifier = Modifier.clickable(enabled = !isSendingInput) { dispatchTyped(pressEnter = false) },
                    ) {
                        Text(
                            text = if (isSendingInput) "…" else "Send",
                            fontFamily = FigtreeFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.onAccent,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            // Quiet bottom action bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val canSave = session != null && !isOpening && !isSaving && errorMessage == null
                Surface(
                    color = if (typingExpanded) p.elevatedSurface else p.surface,
                    shape = CircleShape,
                    modifier = Modifier.clickable(enabled = canSave) { typingExpanded = !typingExpanded },
                ) {
                    Text(
                        text = if (typingExpanded) "Hide keys" else "Keyboard",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.primaryText,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                    )
                }

                Text(
                    text = if (isSaving) "Saving encrypted login…" else "Sign in, then Save",
                    fontFamily = FigtreeFontFamily,
                    fontSize = 12.sp,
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
