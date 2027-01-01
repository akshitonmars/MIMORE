package com.mimore.app.ui.screens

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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mimore.app.muse.BrowserProfileSession
import com.mimore.app.muse.BrowserProfileStatus
import com.mimore.app.ui.components.DeskLiveWebViewHandle
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreTheme
import kotlinx.coroutines.launch

private val SIGN_IN_DARK_BG = Color(0xFF121210)

/**
 * Full-screen frameless interactive browser sheet for signing into Google & saved sites once.
 * Reuses [DeskLiveWebViewHandle] (`hideOverlay=true&hideInteractionDialog=true`, hardware accel,
 * zero Steel splash) and immediately releases the session on Cancel / Back before saving.
 */
@Composable
fun BrowserProfileSignInSheet(
    startUrl: String = "https://accounts.google.com",
    isAddingSites: Boolean = false,
    onStartSession: suspend (String) -> Result<BrowserProfileSession>,
    onSaveSession: suspend (String, String) -> Result<BrowserProfileStatus>,
    onReleaseSession: (String) -> Unit,
    onSaved: (BrowserProfileStatus) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saveInteraction = remember { MutableInteractionSource() }

    var session by remember { mutableStateOf<BrowserProfileSession?>(null) }
    var webViewHandle by remember { mutableStateOf<DeskLiveWebViewHandle?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isOpening by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var saveCompleted by remember { mutableStateOf(false) }
    var releaseSent by remember { mutableStateOf(false) }

    fun releaseAndDismiss() {
        if (isSaving) return
        val sid = session?.sessionId
        if (!sid.isNullOrBlank() && !saveCompleted && !releaseSent) {
            releaseSent = true
            onReleaseSession(sid)
        }
        onDismiss()
    }

    LaunchedEffect(startUrl) {
        isOpening = true
        errorMessage = null
        val res = onStartSession(startUrl)
        res.onSuccess { created ->
            session = created
            val handle = DeskLiveWebViewHandle(
                context = context,
                sessionId = created.sessionId,
                interactiveUrl = created.interactiveUrl,
            )
            handle.setUserInControl(true)
            webViewHandle = handle
            isOpening = false
        }.onFailure { err ->
            errorMessage = err.message?.takeIf { it.isNotBlank() } ?: "Could not open secure browser."
            isOpening = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val sid = session?.sessionId
            if (!sid.isNullOrBlank() && !saveCompleted && !releaseSent) {
                releaseSent = true
                onReleaseSession(sid)
            }
            webViewHandle?.destroy()
            webViewHandle = null
        }
    }

    BackHandler(enabled = true) {
        releaseAndDismiss()
    }

    val handle = webViewHandle
    val streamReady = handle?.isStreamReady?.value ?: false
    val coverAlpha by animateFloatAsState(
        targetValue = if (handle != null && streamReady) 0f else 1f,
        animationSpec = tween(durationMillis = 300),
        label = "browser_signin_cover_alpha",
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
                    text = if (isAddingSites) "Add saved sites" else "Browser Sign-In",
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
                        .clickable(enabled = !isSaving) { releaseAndDismiss() }
                        .semantics { contentDescription = "Close browser sign-in" },
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreCloseIcon(tint = p.secondaryText, size = 14.dp)
                }
            }

            // Full-height interactive hardware-accelerated WebView viewport
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(SIGN_IN_DARK_BG),
            ) {
                if (handle != null) {
                    AndroidView(
                        factory = { handle.detachFromParent() },
                        modifier = Modifier.fillMaxSize(),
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
                                .clickable { releaseAndDismiss() }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                } else if (coverAlpha > 0.01f || isOpening) {
                    SecureBrowserShimmerCover(
                        label = "Opening secure browser…",
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = if (isOpening) 1f else coverAlpha },
                    )
                }

                if (isSaving) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(SIGN_IN_DARK_BG.copy(alpha = 0.72f)),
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
                                text = "Saving session…",
                                fontFamily = FigtreeFontFamily,
                                fontSize = 13.5.sp,
                                color = Color(0xFFEAE5DC),
                            )
                        }
                    }
                }
            }

            // Quiet bottom action bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = when {
                        isSaving -> "Saving session…"
                        isAddingSites -> "Sign into any sites, then tap Save"
                        else -> "Sign into Google, then tap Save"
                    },
                    fontFamily = FigtreeFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = p.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                val canSave = session != null && !isOpening && !isSaving && errorMessage == null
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
                                val res = onSaveSession(active.sessionId, active.profileId)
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
private fun SecureBrowserShimmerCover(
    label: String,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "secure_browser_cover")
    val shift by transition.animateFloat(
        initialValue = -260f,
        targetValue = 980f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1550, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "secure_shimmer_x",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "secure_text_breathe",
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
