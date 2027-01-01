package com.mimore.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import java.io.ByteArrayOutputStream
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.mimore.app.data.db.DeskMessageEntity
import com.mimore.app.desk.DeskAttachedImageWire
import com.mimore.app.desk.DeskChallengeNotice
import com.mimore.app.desk.DeskLiveFrame
import com.mimore.app.desk.DeskLiveSession
import com.mimore.app.desk.DeskSourceLink
import com.mimore.app.desk.DeskStepRecord
import com.mimore.app.desk.DeskTaskMode
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.desk.DeskVisitedTab
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.DeskActivityCard
import com.mimore.app.ui.components.DeskArrowDownIcon
import com.mimore.app.ui.components.DeskCheckIcon
import com.mimore.app.ui.components.DeskChevronDownIcon
import com.mimore.app.ui.components.DeskCopyIcon
import com.mimore.app.ui.components.DeskEditIcon
import com.mimore.app.ui.components.DeskFullscreenImageViewer
import com.mimore.app.ui.components.DeskGlobeIcon
import com.mimore.app.ui.components.DeskLiveWebViewHandle
import com.mimore.app.ui.components.DeskRefreshIcon
import com.mimore.app.ui.components.DeskRichMarkdown
import com.mimore.app.ui.components.DeskShareIcon
import com.mimore.app.ui.components.DeskSourcesSheet
import com.mimore.app.ui.components.DeskSpeakerIcon
import com.mimore.app.ui.components.DeskTakeControlOverlay
import com.mimore.app.ui.components.DeskVisitedPagesSheet
import com.mimore.app.ui.components.DottedGlobeCanvas
import com.mimore.app.ui.components.MicOutlineIcon
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.components.ShimmeringStatusText
import com.mimore.app.ui.components.mimoreSoftShadow
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.components.stripMarkdownForSpeech
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private data class DeskAttachedImage(
    val id: Long,
    val uri: Uri,
    val name: String,
    val isLoading: Boolean = true,
    val bitmap: Bitmap? = null,
    val uploadBase64: String? = null,
)

private val DESK_STARTERS = listOf(
    "Compare small local LLMs",
    "Best budget phones in India",
    "Plan a Manali weekend trip",
    "Latest AI releases this week",
)

/**
 * Mimore Desk — rebuilt for rock-solid 60fps scrolling, clean editorial Markdown rendering,
 * glitch-free bubble spring prompt entrance, and the exact same morphing Layout composer
 * & bubbly spring interactions as CommandScreen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeskScreen(
    messages: List<DeskMessageEntity>,
    visitedTabs: List<DeskVisitedTab>,
    liveFrames: Map<Long, DeskLiveFrame>,
    liveSessions: Map<Long, DeskLiveSession> = emptyMap(),
    activeControlSession: Pair<Long, DeskLiveSession>? = null,
    activeChallenges: Map<Long, DeskChallengeNotice> = emptyMap(),
    activeApprovals: Map<Long, com.mimore.app.muse.DeskApprovalCard> = emptyMap(),
    messageFrames: Map<Long, List<DeskLiveFrame>> = emptyMap(),
    tabThumbnails: Map<String, String> = emptyMap(),
    isTurnRunning: Boolean,
    activeTurnStartedAtMs: Long = 0L,
    selectedTaskMode: DeskTaskMode = DeskTaskMode.QUICK,
    isHomeRoot: Boolean = false,
    onOpenSidebar: () -> Unit = {},
    onSelectTaskMode: (DeskTaskMode) -> Unit = {},
    decodeSteps: (String) -> List<DeskStepRecord>,
    decodeSources: (String) -> List<DeskSourceLink>,
    decodeFollowUps: (String) -> List<String> = { emptyList() },
    decodeAttachedImages: (String) -> List<DeskAttachedImageWire> = { emptyList() },
    onBack: () -> Unit,
    onNewChat: () -> Unit,
    onSendPrompt: (String, String?, List<DeskAttachedImageWire>) -> Unit,
    onRegenerateMessage: (Long, DeskTaskMode?) -> Unit = { _, _ -> },
    onEditAndResend: (Long, String, List<DeskAttachedImageWire>) -> Unit = { _, _, _ -> },
    onStopTurn: () -> Unit,
    onTakeControl: (Long) -> Unit = {},
    onResumeFromControl: (Long) -> Unit = {},
    onDecideApproval: (Long, String, String) -> Unit = { _, _, _ -> },
    onMonitorPrompt: (String) -> Unit = {},
    onReportMessage: (Long, String, String, String) -> Unit = { _, _, _, _ -> },
    onScreenDisposed: () -> Unit = {},
    onOpenExternalUrl: (String) -> Unit,
    onOpenVoiceAssist: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val inputFocusRequester = remember { FocusRequester() }

    var input by remember { mutableStateOf("") }
    var isComposerFocused by remember { mutableStateOf(false) }
    var editingMessageId by remember { mutableStateOf<Long?>(null) }
    var attachedImages by remember { mutableStateOf<List<DeskAttachedImage>>(emptyList()) }
    var nextImageId by remember { mutableLongStateOf(1L) }

    var showTabsSheet by remember { mutableStateOf(false) }
    var showModeMenu by remember { mutableStateOf(false) }
    var lastModeMenuDismissMs by remember { mutableLongStateOf(0L) }
    var activeSourcesSheet by remember { mutableStateOf<List<DeskSourceLink>?>(null) }
    var fullscreenFrame by remember { mutableStateOf<DeskLiveFrame?>(null) }
    var reportingMessage by remember { mutableStateOf<DeskMessageEntity?>(null) }
    var reportReason by remember { mutableStateOf("Inaccurate") }

    // Same-frame optimistic stop tracking + fresh-response tracking for word-by-word fade-in.
    var locallyStoppedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var seenRunningMsgIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    LaunchedEffect(messages) {
        val activeIds = messages.filter { it.isRunning }.map { it.id }.toSet()
        if (activeIds.isNotEmpty()) {
            seenRunningMsgIds = seenRunningMsgIds + activeIds
        }
        val stillRunningLocallyStopped = locallyStoppedIds.intersect(activeIds)
        if (stillRunningLocallyStopped.size != locallyStoppedIds.size) {
            locallyStoppedIds = stillRunningLocallyStopped
        }
    }
    val effectiveTurnRunning = isTurnRunning || messages.any { it.isRunning && it.id !in locallyStoppedIds }

    // Track last user message ID we scrolled for so streaming updates NEVER hijack manual scroll.
    var lastAutoScrolledUserMsgId by remember { mutableLongStateOf(-1L) }

    // Optional TextToSpeech read-aloud engine
    var speakingMessageId by remember { mutableStateOf<Long?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    val tts = remember(context) {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                instance?.language = Locale.getDefault()
                ttsReady = true
            }
        }
        instance.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                scope.launch { speakingMessageId = null }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                scope.launch { speakingMessageId = null }
            }
        })
        instance
    }
    DisposableEffect(tts) {
        onDispose {
            runCatching {
                tts.stop()
                tts.shutdown()
            }
        }
    }

    // Single retained WebView handle per live Steel sessionId — prevents reload flash
    // and Steel splash when toggling between inline view-only and Take Control.
    val webViewHandles = remember { androidx.compose.runtime.mutableStateMapOf<String, DeskLiveWebViewHandle>() }
    val allActiveSessions = remember(liveSessions, activeControlSession) {
        buildMap<String, DeskLiveSession> {
            liveSessions.values.forEach { put(it.sessionId, it) }
            activeControlSession?.second?.let { put(it.sessionId, it) }
        }
    }
    LaunchedEffect(allActiveSessions.keys.toSet()) {
        allActiveSessions.forEach { (sid, sess) ->
            if (!webViewHandles.containsKey(sid)) {
                webViewHandles[sid] = DeskLiveWebViewHandle(
                    context = context,
                    sessionId = sid,
                    interactiveUrl = sess.interactiveUrl,
                )
            }
        }
        val staleIds = webViewHandles.keys.filterNot { it in allActiveSessions.keys }
        staleIds.forEach { sid ->
            webViewHandles.remove(sid)?.destroy()
        }
    }

    // Release any active live Steel.dev WebRTC session and destroy WebViews cleanly on exit.
    DisposableEffect(Unit) {
        onDispose {
            webViewHandles.values.forEach { it.destroy() }
            webViewHandles.clear()
            onScreenDisposed()
        }
    }

    fun toggleSpeak(messageId: Long, markdown: String) {
        if (speakingMessageId == messageId) {
            runCatching { tts.stop() }
            speakingMessageId = null
            return
        }
        if (!ttsReady) return
        val spoken = stripMarkdownForSpeech(markdown).take(3800)
        if (spoken.isBlank()) return
        speakingMessageId = messageId
        runCatching {
            tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "desk_msg_$messageId")
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri != null && attachedImages.size < 3) {
            val id = nextImageId++
            val name = resolveDisplayName(context, uri) ?: "Image"
            attachedImages = attachedImages + DeskAttachedImage(
                id = id,
                uri = uri,
                name = name,
                isLoading = true,
                bitmap = null,
                uploadBase64 = null,
            )
            scope.launch {
                val decoded = withContext(Dispatchers.IO) {
                    val previewBmp = decodeUriThumbnail(context, uri, maxDim = 320)
                    val uploadB64 = encodeUriJpegBase64(context, uri, maxDim = 1024, quality = 76)
                    previewBmp to uploadB64
                }
                attachedImages = attachedImages.map { item ->
                    if (item.id == id) {
                        item.copy(
                            isLoading = false,
                            bitmap = decoded.first,
                            uploadBase64 = decoded.second,
                        )
                    } else {
                        item
                    }
                }
            }
        }
    }

    val isExpanded = isComposerFocused || input.isNotBlank() || attachedImages.isNotEmpty() || showModeMenu
    val anyImageLoading = attachedImages.any { it.isLoading }

    val showScrollToBottom by remember {
        derivedStateOf { messages.isNotEmpty() && listState.canScrollForward }
    }

    // Only auto-scroll smoothly when the user sends a fresh message (never fight manual reading scroll)
    val latestUserMsgId = messages.lastOrNull { it.role == "user" }?.id ?: -1L
    LaunchedEffect(latestUserMsgId, messages.size) {
        if (messages.isNotEmpty() && latestUserMsgId > 0L && latestUserMsgId != lastAutoScrolledUserMsgId) {
            lastAutoScrolledUserMsgId = latestUserMsgId
            // Index messages.size targets the bottom anchor Spacer at the true end of the list.
            listState.animateScrollToItem(messages.size)
        }
    }

    fun handleStopAction() {
        val runningIds = messages.filter { it.isRunning }.map { it.id }.toSet()
        if (runningIds.isNotEmpty()) {
            locallyStoppedIds = locallyStoppedIds + runningIds
        }
        if (speakingMessageId != null) {
            runCatching { tts.stop() }
            speakingMessageId = null
        }
        onStopTurn()
    }

    fun submitPrompt(rawText: String, seedUrl: String? = null) {
        if (anyImageLoading) return
        val cleaned = rawText.trim()
        val wireImages = attachedImages.mapNotNull { img ->
            val b64 = img.uploadBase64?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            DeskAttachedImageWire(name = img.name, mimeType = "image/jpeg", dataBase64 = b64)
        }
        if (cleaned.isEmpty() && seedUrl.isNullOrBlank() && wireImages.isEmpty()) return
        val editId = editingMessageId
        editingMessageId = null
        val displayText = cleaned.ifBlank {
            if (wireImages.isNotEmpty()) "What is in this image?"
            else "Open and summarize ${DeskUrlHelper.extractDomain(seedUrl.orEmpty())}"
        }
        attachedImages = emptyList()
        showModeMenu = false
        input = ""
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        if (editId != null) {
            onEditAndResend(editId, displayText, wireImages)
        } else {
            onSendPrompt(displayText, seedUrl, wireImages)
        }
    }

    // Sheets & dialogs
    if (showTabsSheet) {
        DeskVisitedPagesSheet(
            visitedTabs = visitedTabs,
            tabThumbnails = tabThumbnails,
            onOpenUrl = onOpenExternalUrl,
            onDismiss = { showTabsSheet = false },
        )
    }
    activeSourcesSheet?.let { sheetSources ->
        DeskSourcesSheet(
            sources = sheetSources,
            onOpenUrl = onOpenExternalUrl,
            onDismiss = { activeSourcesSheet = null },
        )
    }
    fullscreenFrame?.let { frame ->
        DeskFullscreenImageViewer(
            frame = frame,
            onOpenUrl = onOpenExternalUrl,
            onDismiss = { fullscreenFrame = null },
        )
    }

    reportingMessage?.let { rMsg ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { reportingMessage = null },
            containerColor = p.elevatedSurface,
            title = {
                Text(
                    text = "Report response",
                    color = p.primaryText,
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 21.sp,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Help improve Mimore by flagging an issue with this reply.",
                        color = p.secondaryText,
                        fontSize = 13.5.sp,
                    )
                    listOf("Inaccurate", "Inappropriate", "Harmful or unsafe", "Outdated info").forEach { option ->
                        val sel = reportReason == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) p.accentSubtle else Color.Transparent)
                                .clickable { reportReason = option }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = option,
                                color = if (sel) p.accent else p.primaryText,
                                fontSize = 13.5.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        onReportMessage(rMsg.id, reportReason, "", rMsg.content.take(360))
                        reportingMessage = null
                    },
                ) {
                    Text("Submit", color = p.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { reportingMessage = null }) {
                    Text("Cancel", color = p.mutedText)
                }
            },
        )
    }

    // Interactive "Take control" overlay reusing the exact same retained WebView (zero reload splash!)
    activeControlSession?.let { (controlMsgId, controlSession) ->
        val controlMsg = messages.firstOrNull { it.id == controlMsgId }
        val activeUrl = controlMsg?.handoffUrl?.takeIf { it.isNotBlank() }
            ?: liveFrames[controlMsgId]?.url.orEmpty()
            .ifBlank {
                controlMsg?.let { decodeSteps(it.stepsJson).lastOrNull { st -> st.url.startsWith("http") }?.url }.orEmpty()
            }
        val retainedHandle = webViewHandles.getOrPut(controlSession.sessionId) {
            DeskLiveWebViewHandle(
                context = context,
                sessionId = controlSession.sessionId,
                interactiveUrl = controlSession.interactiveUrl,
            )
        }
        DeskTakeControlOverlay(
            handle = retainedHandle,
            session = controlSession,
            activeUrl = activeUrl,
            pauseReason = controlMsg?.pauseReason,
            onDoneResume = { onResumeFromControl(controlMsgId) },
        )
        return
    }

    // Clean Column layout matching CommandScreen: LazyColumn naturally resizes above composer & IME
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background),
    ) {
        // Upper workspace area: either Dotted Globe hero or LazyColumn + top header vignette + scroll-down pill
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(isComposerFocused) {
                    if (isComposerFocused) {
                        detectTapGestures { focusManager.clearFocus(force = true) }
                    }
                },
        ) {
            if (messages.isEmpty()) {
                val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                val isHeroCompact = isExpanded || imeVisible
                val globeOffsetY by animateDpAsState(
                    targetValue = if (isHeroCompact) (-68).dp else 32.dp,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = 340f,
                    ),
                    label = "desk_globe_offset",
                )
                val headlineBottomPad by animateDpAsState(
                    targetValue = if (isHeroCompact) 18.dp else 120.dp,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = 360f,
                    ),
                    label = "desk_headline_bottom",
                )
                val starterHideProgress by animateFloatAsState(
                    targetValue = if (isHeroCompact) 1f else 0f,
                    animationSpec = tween(durationMillis = 200),
                    label = "desk_starters_fade",
                )

                Box(modifier = Modifier.fillMaxSize()) {
                    DottedGlobeCanvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(490.dp)
                            .align(Alignment.TopCenter)
                            .offset(y = globeOffsetY),
                        backgroundFadeColor = p.background,
                        radiusFraction = 0.50f,
                        centerYFraction = 0.48f,
                    )

                    Text(
                        text = "What should we research?",
                        fontFamily = NewsreaderFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 29.sp,
                        lineHeight = 35.sp,
                        letterSpacing = (-0.5).sp,
                        color = p.primaryText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = MimoreSpacing.screenMargin)
                            .padding(bottom = headlineBottomPad),
                    )

                    FlowRow(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = MimoreSpacing.screenMargin)
                            .padding(bottom = 22.dp)
                            .graphicsLayer {
                                alpha = (1f - starterHideProgress).coerceIn(0f, 1f)
                                val s = 1f - 0.04f * starterHideProgress
                                scaleX = s
                                scaleY = s
                                translationY = starterHideProgress * 16.dp.toPx()
                            },
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DESK_STARTERS.forEach { starter ->
                            val chipInteraction = remember { MutableInteractionSource() }
                            Surface(
                                color = p.elevatedSurface.copy(alpha = if (p.isDark) 0.86f else 0.94f),
                                shape = CircleShape,
                                border = BorderStroke(0.75.dp, p.border),
                                modifier = Modifier
                                    .springyPressScale(chipInteraction, pressedScale = 0.94f)
                                    .clickable(
                                        interactionSource = chipInteraction,
                                        indication = null,
                                        enabled = !isHeroCompact,
                                    ) { submitPrompt(starter) },
                            ) {
                                Text(
                                    text = starter,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    color = p.secondaryText,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                val lastAssistantIdx = messages.indexOfLast { it.role == "assistant" }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = MimoreSpacing.screenMargin,
                        end = MimoreSpacing.screenMargin,
                        top = 112.dp,
                        bottom = 18.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(messages, key = { _, msg -> msg.id }) { idx, msg ->
                        if (msg.role == "user") {
                            DeskUserBubble(
                                message = msg,
                                attachedImages = remember(msg.attachedImagesJson) { decodeAttachedImages(msg.attachedImagesJson) },
                                onExpandImage = { fr -> fullscreenFrame = fr },
                                onCopy = { copyPlainText(context, "Desk Prompt", msg.content) },
                                onEdit = {
                                    editingMessageId = msg.id
                                    input = msg.content
                                    scope.launch {
                                        delay(40)
                                        inputFocusRequester.requestFocus()
                                        keyboardController?.show()
                                    }
                                },
                            )
                        } else {
                            val displayMsg = if (msg.id in locallyStoppedIds && msg.isRunning) {
                                msg.copy(isRunning = false, statusLine = "Stopped")
                            } else {
                                msg
                            }
                            val msgLiveSession = liveSessions[msg.id]
                            val precedingUserPrompt = messages
                                .subList(0, idx)
                                .lastOrNull { it.role == "user" }
                                ?.content
                                .orEmpty()
                            DeskAssistantBlock(
                                message = displayMsg,
                                animateWords = !displayMsg.isRunning && displayMsg.id in seenRunningMsgIds && displayMsg.content.isNotBlank(),
                                latestFrame = liveFrames[msg.id],
                                liveSession = msgLiveSession,
                                liveWebViewHandle = msgLiveSession?.let { webViewHandles[it.sessionId] },
                                challengeNotice = activeChallenges[msg.id],
                                approvalCard = activeApprovals[msg.id],
                                isControlExpanded = activeControlSession?.first == msg.id,
                                capturedFrames = messageFrames[msg.id].orEmpty(),
                                steps = remember(msg.stepsJson) { decodeSteps(msg.stepsJson) },
                                sources = remember(msg.sourcesJson) { decodeSources(msg.sourcesJson) },
                                followUps = remember(msg.followUpsJson) { decodeFollowUps(msg.followUpsJson) },
                                activeTurnStartedAtMs = if (displayMsg.isRunning) activeTurnStartedAtMs else 0L,
                                isLatest = idx == lastAssistantIdx,
                                isSpeaking = speakingMessageId == msg.id,
                                onToggleSpeak = { toggleSpeak(msg.id, displayMsg.content) },
                                onRegenerate = { forceMode -> onRegenerateMessage(msg.id, forceMode) },
                                onTakeControl = { onTakeControl(msg.id) },
                                onDecideApproval = { aid, decision -> onDecideApproval(msg.id, aid, decision) },
                                onMonitorThis = { if (precedingUserPrompt.isNotBlank()) onMonitorPrompt(precedingUserPrompt) },
                                onReportThis = { reportingMessage = displayMsg },
                                onOpenExternalUrl = onOpenExternalUrl,
                                onOpenSourcesSheet = { list -> activeSourcesSheet = list },
                                onExpandImage = { fr -> fullscreenFrame = fr },
                                onTapFollowUp = { prompt -> submitPrompt(prompt) },
                            )
                        }
                    }
                    // Anchor item guarantees scroll-to-bottom reaches the true end of long responses.
                    item(key = "desk_bottom_anchor") {
                        Spacer(modifier = Modifier.height(1.dp))
                    }
                }
            }

            // Strong Top Navbar Vignette Scrim (smooth linear falloff to 0% matching p.background)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(112.dp)
                    .background(
                        Brush.verticalGradient(
                            0.00f to p.background,
                            0.45f to p.background.copy(alpha = 0.90f),
                            0.78f to p.background.copy(alpha = 0.45f),
                            1.00f to Color.Transparent,
                        ),
                    ),
            )

            // Bottom linear vignette above composer only when chat messages can scroll behind it
            val bottomVignetteAlpha by animateFloatAsState(
                targetValue = if (messages.isNotEmpty()) 1f else 0f,
                animationSpec = tween(220),
                label = "desk_bottom_vignette",
            )
            if (bottomVignetteAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(54.dp)
                        .graphicsLayer { alpha = bottomVignetteAlpha }
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                0.55f to p.background.copy(alpha = 0.72f),
                                1.00f to p.background,
                            ),
                        ),
                )
            }

            // Minimal Top Bar: [←]   Desk   [+] (n)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(56.dp)
                    .padding(horizontal = MimoreSpacing.screenMargin),
            ) {
                val btnSize = 40.dp
                val backInteraction = remember { MutableInteractionSource() }
                val newInteraction = remember { MutableInteractionSource() }
                val tabInteraction = remember { MutableInteractionSource() }

                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(btnSize)
                        .springyPressScale(backInteraction, pressedScale = 0.92f)
                        .clip(CircleShape)
                        .background(p.elevatedSurface)
                        .border(1.dp, if (p.isDark) Color(0x26F2EFE9) else p.border, CircleShape)
                        .clickable(
                            interactionSource = backInteraction,
                            indication = ripple(bounded = true),
                            onClick = { if (isHomeRoot) onOpenSidebar() else onBack() },
                        )
                        .semantics { contentDescription = if (isHomeRoot) "Menu" else "Back" },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isHomeRoot) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.width(15.dp).height(1.7.dp).background(p.primaryText, CircleShape))
                            Box(Modifier.width(15.dp).height(1.7.dp).background(p.primaryText, CircleShape))
                        }
                    } else {
                        MimoreBackIcon(tint = p.primaryText, size = 18.dp)
                    }
                }

                Text(
                    text = if (isHomeRoot) "Mimore" else "Desk",
                    fontFamily = NewsreaderFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 26.sp,
                    letterSpacing = (-0.4).sp,
                    color = p.primaryText,
                    modifier = Modifier.align(Alignment.Center),
                )

                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(btnSize)
                            .springyPressScale(newInteraction, pressedScale = 0.92f)
                            .clip(CircleShape)
                            .background(p.elevatedSurface)
                            .border(1.dp, if (p.isDark) Color(0x26F2EFE9) else p.border, CircleShape)
                            .clickable(
                                interactionSource = newInteraction,
                                indication = ripple(bounded = true),
                                onClick = {
                                    editingMessageId = null
                                    attachedImages = emptyList()
                                    lastAutoScrolledUserMsgId = -1L
                                    onNewChat()
                                },
                            )
                            .semantics { contentDescription = "New Desk chat" },
                        contentAlignment = Alignment.Center,
                    ) {
                        DeskEditIcon(tint = p.primaryText, size = 17.dp)
                    }

                    Box(
                        modifier = Modifier
                            .size(btnSize)
                            .springyPressScale(tabInteraction, pressedScale = 0.92f)
                            .clip(CircleShape)
                            .background(p.elevatedSurface)
                            .border(1.dp, if (p.isDark) Color(0x26F2EFE9) else p.border, CircleShape)
                            .clickable(
                                interactionSource = tabInteraction,
                                indication = ripple(bounded = true),
                                onClick = { showTabsSheet = true },
                            )
                            .semantics { contentDescription = "Visited pages" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = visitedTabs.size.toString(),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            ),
                            color = p.primaryText,
                        )
                    }
                }
            }

            // Smart Floating Scroll-to-Bottom Pill (↓) pinned cleanly just above composer
            androidx.compose.animation.AnimatedVisibility(
                visible = showScrollToBottom,
                enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.85f),
                exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.85f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp),
            ) {
                val downInteraction = remember { MutableInteractionSource() }
                Surface(
                    color = p.elevatedSurface,
                    shape = CircleShape,
                    border = BorderStroke(0.8.dp, p.border),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .size(36.dp)
                        .springyPressScale(downInteraction, pressedScale = 0.90f)
                        .mimoreSoftShadow(CircleShape, elevation = if (p.isDark) 3.dp else 6.dp, isDark = p.isDark, tint = p.primaryText)
                        .clickable(
                            interactionSource = downInteraction,
                            indication = null,
                        ) {
                            scope.launch {
                                val lastIdx = listState.layoutInfo.totalItemsCount - 1
                                if (lastIdx >= 0) {
                                    listState.animateScrollToItem(lastIdx)
                                }
                            }
                        }
                        .semantics { contentDescription = "Scroll to bottom" },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        DeskArrowDownIcon(tint = p.primaryText, size = 15.dp)
                    }
                }
            }
        }

        // Exact CommandScreen morphing Layout composer with bubbly spring physics & clean shadow!
        val expandProgress by animateFloatAsState(
            targetValue = if (isExpanded) 1f else 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 380f,
            ),
            label = "desk_composer_morph",
        )

        val canSubmit = effectiveTurnRunning || (!anyImageLoading && (input.isNotBlank() || attachedImages.isNotEmpty()))
        val sendBg by animateColorAsState(
            targetValue = when {
                effectiveTurnRunning -> p.danger
                canSubmit -> p.accent
                else -> p.secondaryBackground
            },
            animationSpec = tween(160),
            label = "desk_composer_send_bg",
        )
        val sendTint by animateColorAsState(
            targetValue = if (canSubmit) p.onAccent else p.mutedText,
            animationSpec = tween(160),
            label = "desk_composer_send_tint",
        )

        val addInteraction = remember { MutableInteractionSource() }
        val voiceInteraction = remember { MutableInteractionSource() }
        val sendInteraction = remember { MutableInteractionSource() }
        val collapseInteraction = remember { MutableInteractionSource() }
        val modeInteraction = remember { MutableInteractionSource() }
        val composerShape = RoundedCornerShape(28.dp)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(p.background)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = MimoreSpacing.screenMargin)
                .padding(top = 6.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Optional edit indicator pill
            AnimatedVisibility(visible = editingMessageId != null) {
                Surface(
                    color = p.accentSubtle,
                    shape = CircleShape,
                    border = BorderStroke(0.7.dp, p.accent.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        DeskEditIcon(tint = p.accent, size = 12.dp)
                        Text(
                            text = "Editing message",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = p.accent,
                        )
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .clickable {
                                    editingMessageId = null
                                    input = ""
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            MimoreCloseIcon(tint = p.accent, size = 9.dp)
                        }
                    }
                }
            }

            // Attached image previews with loading spinner & rounded thumbnails
            AnimatedVisibility(visible = attachedImages.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    attachedImages.forEach { img ->
                        Box(
                            modifier = Modifier
                                .size(62.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(p.surface)
                                .border(0.8.dp, p.border, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                img.isLoading -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = p.accent,
                                    )
                                }
                                img.bitmap != null -> {
                                    Image(
                                        bitmap = img.bitmap.asImageBitmap(),
                                        contentDescription = img.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                else -> {
                                    Text(
                                        text = img.name.take(8),
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                        color = p.mutedText,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(4.dp),
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xCC161513))
                                    .clickable {
                                        attachedImages = attachedImages.filterNot { it.id == img.id }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                MimoreCloseIcon(tint = Color(0xFFF2EFE9), size = 9.dp)
                            }
                        }
                    }
                }
            }

            // Identical Surface + mimoreSoftShadow + single-spring Layout as CommandScreen.kt!
            Surface(
                color = p.elevatedSurface,
                shape = composerShape,
                border = if (isComposerFocused) null else BorderStroke(0.65.dp, if (p.isDark) p.hairline else p.border),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .mimoreSoftShadow(
                        shape = composerShape,
                        elevation = if (p.isDark) 3.dp else 8.dp,
                        isDark = p.isDark,
                        tint = p.primaryText,
                    ),
            ) {
                Layout(
                    content = {
                        // Slot 0: Single persistent BasicTextField (never recreated on focus change)
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (input.isEmpty()) {
                                Text(
                                    text = when {
                                        effectiveTurnRunning -> "Researching…"
                                        messages.isEmpty() -> "Ask Desk…"
                                        else -> "Reply to Desk…"
                                    },
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontWeight = FontWeight.Normal,
                                        lineHeight = 22.sp,
                                    ),
                                    color = p.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = input,
                                onValueChange = { input = it },
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = FontWeight.Normal,
                                    color = p.primaryText,
                                    lineHeight = 22.sp,
                                ),
                                cursorBrush = SolidColor(p.accent),
                                singleLine = false,
                                maxLines = 5,
                                enabled = !effectiveTurnRunning,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(inputFocusRequester)
                                    .onFocusChanged { isComposerFocused = it.isFocused },
                            )
                        }

                        // Slot 1: + button directly picks images only (no menu)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(p.secondaryBackground)
                                .springyPressScale(addInteraction, pressedScale = 0.90f)
                                .clickable(
                                    interactionSource = addInteraction,
                                    indication = null,
                                    onClick = { imagePicker.launch("image/*") },
                                )
                                .semantics { contentDescription = "Add image" },
                            contentAlignment = Alignment.Center,
                        ) {
                            MimorePlusIcon(tint = p.secondaryText, size = 15.dp)
                        }

                        // Slot 2: mic + send controls with bouncy press scales & smooth Crossfade
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .springyPressScale(voiceInteraction, pressedScale = 0.90f)
                                    .semantics { contentDescription = "Voice command" }
                                    .clickable(
                                        interactionSource = voiceInteraction,
                                        indication = null,
                                        onClick = onOpenVoiceAssist,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                MicOutlineIcon(tint = p.secondaryText, size = 18.dp)
                            }

                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(sendBg)
                                    .springyPressScale(sendInteraction, pressedScale = 0.90f)
                                    .semantics { contentDescription = if (effectiveTurnRunning) "Stop" else "Send" }
                                    .clickable(
                                        interactionSource = sendInteraction,
                                        indication = null,
                                        enabled = canSubmit,
                                    ) {
                                        if (effectiveTurnRunning) handleStopAction() else submitPrompt(input)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Crossfade(
                                    targetState = effectiveTurnRunning,
                                    animationSpec = tween(150),
                                    label = "desk_composer_send_icon",
                                ) { running ->
                                    if (running) {
                                        Box(
                                            modifier = Modifier
                                                .size(11.dp)
                                                .background(sendTint, RoundedCornerShape(2.5.dp)),
                                        )
                                    } else {
                                        ArrowUpwardIcon(tint = sendTint, size = 17.dp)
                                    }
                                }
                            }
                        }

                        // Slot 3: cross button clears typed text, images, focus, and IME
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .graphicsLayer {
                                    alpha = expandProgress
                                    val s = 0.85f + 0.15f * expandProgress
                                    scaleX = s
                                    scaleY = s
                                }
                                .clip(CircleShape)
                                .springyPressScale(collapseInteraction, pressedScale = 0.90f)
                                .clickable(
                                    interactionSource = collapseInteraction,
                                    indication = null,
                                    enabled = isExpanded,
                                    onClick = {
                                        input = ""
                                        editingMessageId = null
                                        attachedImages = emptyList()
                                        keyboardController?.hide()
                                        focusManager.clearFocus(force = true)
                                    },
                                )
                                .semantics { contentDescription = "Clear and close input" },
                            contentAlignment = Alignment.Center,
                        ) {
                            MimoreCloseIcon(tint = p.mutedText, size = 13.dp)
                        }

                        // Slot 4: Mode selector dropdown anchored cleanly above the pill — works even while keyboard is open!
                        Box {
                            Surface(
                                color = if (selectedTaskMode == DeskTaskMode.DEEP) p.accentSubtle else p.secondaryBackground,
                                shape = CircleShape,
                                border = BorderStroke(
                                    0.65.dp,
                                    if (selectedTaskMode == DeskTaskMode.DEEP) p.accent.copy(alpha = 0.42f) else p.hairline,
                                ),
                                modifier = Modifier
                                    .height(36.dp)
                                    .graphicsLayer {
                                        alpha = expandProgress
                                        val s = 0.90f + 0.10f * expandProgress
                                        scaleX = s
                                        scaleY = s
                                    }
                                    .springyPressScale(modeInteraction, pressedScale = 0.92f)
                                    .clickable(
                                        interactionSource = modeInteraction,
                                        indication = null,
                                        enabled = isExpanded,
                                        onClick = {
                                            if (showModeMenu) {
                                                showModeMenu = false
                                            } else if (SystemClock.uptimeMillis() - lastModeMenuDismissMs > 280L) {
                                                showModeMenu = true
                                            }
                                        },
                                    ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (selectedTaskMode == DeskTaskMode.DEEP) {
                                        DeskGlobeIcon(tint = p.accent, size = 13.dp)
                                    }
                                    Text(
                                        text = selectedTaskMode.label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.5.sp,
                                        ),
                                        color = if (selectedTaskMode == DeskTaskMode.DEEP) p.accent else p.primaryText,
                                    )
                                    DeskChevronDownIcon(tint = p.mutedText, flipped = showModeMenu, size = 10.dp)
                                }
                            }

                            DropdownMenu(
                                expanded = showModeMenu,
                                onDismissRequest = {
                                    lastModeMenuDismissMs = SystemClock.uptimeMillis()
                                    showModeMenu = false
                                },
                                offset = DpOffset(0.dp, (-8).dp),
                                properties = PopupProperties(
                                    focusable = false,
                                    dismissOnBackPress = true,
                                    dismissOnClickOutside = true,
                                ),
                                shape = RoundedCornerShape(18.dp),
                                containerColor = p.elevatedSurface,
                                border = BorderStroke(0.8.dp, p.hairline),
                                shadowElevation = 0.dp,
                                tonalElevation = 0.dp,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .width(236.dp)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    DeskTaskMode.entries.forEach { mode ->
                                        val isSel = mode == selectedTaskMode
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(
                                                    if (isSel) p.accentSubtle.copy(alpha = 0.45f)
                                                    else Color.Transparent,
                                                )
                                                .clickable {
                                                    onSelectTaskMode(mode)
                                                    showModeMenu = false
                                                }
                                                .padding(horizontal = 11.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(1.dp),
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Text(
                                                        text = mode.label,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = p.primaryText,
                                                    )
                                                    Text(
                                                        text = mode.etaLabel,
                                                        fontSize = 11.sp,
                                                        color = p.mutedText,
                                                    )
                                                }
                                                Text(
                                                    text = if (mode == DeskTaskMode.QUICK) "Fast sweep · 10–15 sources"
                                                    else "Multi-wave · 40–80+ pages",
                                                    fontSize = 11.5.sp,
                                                    color = p.secondaryText,
                                                )
                                            }
                                            if (isSel) {
                                                DeskCheckIcon(tint = p.accent, size = 14.dp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                ) { measurables, constraints ->
                    val t = expandProgress.coerceIn(0f, 1f)
                    val w = constraints.maxWidth
                    val sidePad = 8.dp.roundToPx()
                    val fieldSidePadExpanded = 18.dp.roundToPx()
                    val gapH = 10.dp.roundToPx()
                    val topPadExpanded = 14.dp.roundToPx()
                    val bottomPad = 8.dp.roundToPx()
                    val rowGapExpanded = 12.dp.roundToPx()
                    val minPillH = 52.dp.roundToPx()
                    val minExpandedFieldH = 44.dp.roundToPx()

                    val loose = constraints.copy(minWidth = 0, minHeight = 0)
                    val plusP = measurables[1].measure(loose)
                    val actionsP = measurables[2].measure(loose)
                    val closeP = measurables[3].measure(loose)
                    val modeP = measurables[4].measure(loose)

                    val collapsedFieldW = (w - (sidePad + plusP.width + gapH) - (gapH + actionsP.width + sidePad)).coerceAtLeast(48)
                    val expandedFieldW = (w - fieldSidePadExpanded - (closeP.width + sidePad + 6.dp.roundToPx())).coerceAtLeast(48)
                    val fieldW = (collapsedFieldW + (expandedFieldW - collapsedFieldW) * t).roundToInt()

                    val fieldP = measurables[0].measure(
                        Constraints(
                            minWidth = fieldW,
                            maxWidth = fieldW,
                            minHeight = 0,
                            maxHeight = Constraints.Infinity,
                        ),
                    )

                    val bottomRowH = maxOf(plusP.height, actionsP.height)
                    val collapsedH = maxOf(minPillH, maxOf(bottomRowH, fieldP.height) + bottomPad * 2)
                    val expandedFieldH = maxOf(minExpandedFieldH, fieldP.height)
                    val expandedH = topPadExpanded + expandedFieldH + rowGapExpanded + bottomRowH + bottomPad
                    val totalH = (collapsedH + (expandedH - collapsedH) * t).roundToInt()

                    layout(w, totalH) {
                        val fieldX = ((sidePad + plusP.width + gapH) + (fieldSidePadExpanded - (sidePad + plusP.width + gapH)) * t).roundToInt()
                        val fieldYCollapsed = (collapsedH - fieldP.height) / 2f
                        val fieldYExpanded = topPadExpanded.toFloat()
                        val fieldY = (fieldYCollapsed + (fieldYExpanded - fieldYCollapsed) * t).roundToInt()
                        fieldP.placeRelative(fieldX, fieldY)

                        val plusYCollapsed = (collapsedH - plusP.height) / 2f
                        val plusYExpanded = (totalH - bottomPad - plusP.height).toFloat()
                        plusP.placeRelative(sidePad, (plusYCollapsed + (plusYExpanded - plusYCollapsed) * t).roundToInt())

                        val actionsYCollapsed = (collapsedH - actionsP.height) / 2f
                        val actionsYExpanded = (totalH - bottomPad - actionsP.height).toFloat()
                        actionsP.placeRelative(
                            w - sidePad - actionsP.width,
                            (actionsYCollapsed + (actionsYExpanded - actionsYCollapsed) * t).roundToInt(),
                        )

                        closeP.placeRelative(w - sidePad - closeP.width, 10.dp.roundToPx())

                        // Mode pill sits cleanly beside + on the expanded bottom row
                        if (t > 0.02f) {
                            val modeX = sidePad + plusP.width + 8.dp.roundToPx()
                            val modeY = totalH - bottomPad - (bottomRowH + modeP.height) / 2
                            modeP.placeRelative(modeX, modeY)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeskUserBubble(
    message: DeskMessageEntity,
    attachedImages: List<DeskAttachedImageWire>,
    onExpandImage: (DeskLiveFrame) -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
) {
    val p = MimoreTheme.palette
    var menuOpen by remember { mutableStateOf(false) }

    // Smooth, glitch-free spring bubble entrance on freshly sent user messages (zero coordinate guessing!)
    val isFresh = remember(message.id) { System.currentTimeMillis() - message.createdAt < 1800L }
    val enterAnim = remember(message.id) { Animatable(if (isFresh) 0f else 1f) }
    LaunchedEffect(message.id) {
        if (isFresh) {
            enterAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.74f,
                    stiffness = 380f,
                ),
            )
        }
    }

    val progress = enterAnim.value
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = progress.coerceIn(0f, 1f)
                val s = 0.88f + 0.12f * progress
                scaleX = s
                scaleY = s
                translationY = (1f - progress) * 28f
            },
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Real rounded image previews above the text bubble (never plain filename strings!)
        if (attachedImages.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .padding(start = 44.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                attachedImages.forEach { img ->
                    val bmp by produceState<Bitmap?>(initialValue = null, key1 = img.dataBase64) {
                        value = withContext(Dispatchers.Default) {
                            runCatching {
                                val bytes = Base64.decode(img.dataBase64.substringAfter(',', img.dataBase64), Base64.DEFAULT)
                                if (bytes.isEmpty()) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            }.getOrNull()
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(if (attachedImages.size == 1) 156.dp else 112.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(p.surface)
                            .border(0.7.dp, p.hairline, RoundedCornerShape(16.dp))
                            .clickable(enabled = img.dataBase64.isNotBlank()) {
                                onExpandImage(
                                    DeskLiveFrame(
                                        url = "",
                                        title = img.name,
                                        screenshotBase64 = img.dataBase64,
                                    ),
                                )
                            },
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp!!.asImageBitmap(),
                                contentDescription = img.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }

        Box {
            Surface(
                color = p.elevatedSurface,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(0.7.dp, p.hairline),
                modifier = Modifier
                    .padding(start = 44.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { menuOpen = true },
                    ),
            ) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    ),
                    color = p.primaryText,
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp),
                )
            }

            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = p.elevatedSurface,
            ) {
                DropdownMenuItem(
                    text = { Text("Copy prompt", color = p.primaryText) },
                    leadingIcon = { DeskCopyIcon(tint = p.secondaryText, size = 15.dp) },
                    onClick = {
                        menuOpen = false
                        onCopy()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Edit & Re-send", color = p.primaryText) },
                    leadingIcon = { DeskEditIcon(tint = p.accent, size = 15.dp) },
                    onClick = {
                        menuOpen = false
                        onEdit()
                    },
                )
            }
        }
    }
}

@Composable
private fun DeskAssistantBlock(
    message: DeskMessageEntity,
    animateWords: Boolean = false,
    latestFrame: DeskLiveFrame?,
    liveSession: DeskLiveSession? = null,
    liveWebViewHandle: DeskLiveWebViewHandle? = null,
    challengeNotice: DeskChallengeNotice? = null,
    approvalCard: com.mimore.app.muse.DeskApprovalCard? = null,
    isControlExpanded: Boolean = false,
    capturedFrames: List<DeskLiveFrame>,
    steps: List<DeskStepRecord>,
    sources: List<DeskSourceLink>,
    followUps: List<String>,
    activeTurnStartedAtMs: Long,
    isLatest: Boolean,
    isSpeaking: Boolean,
    onToggleSpeak: () -> Unit,
    onRegenerate: (DeskTaskMode?) -> Unit,
    onTakeControl: () -> Unit = {},
    onDecideApproval: (String, String) -> Unit = { _, _ -> },
    onMonitorThis: () -> Unit = {},
    onReportThis: () -> Unit = {},
    onOpenExternalUrl: (String) -> Unit,
    onOpenSourcesSheet: (List<DeskSourceLink>) -> Unit,
    onExpandImage: (DeskLiveFrame) -> Unit,
    onTapFollowUp: (String) -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    val hasFrame = !latestFrame?.screenshotBase64.isNullOrBlank() || !message.lastFrameBase64.isNullOrBlank()
    val hasActivity = message.isRunning || steps.isNotEmpty() || hasFrame || liveSession != null || approvalCard != null
    var copied by remember { mutableStateOf(false) }
    var regenMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val visibleSources = remember(sources, message.handoffUrl) {
        if (message.handoffUrl.isNullOrBlank()) sources
        else {
            val host = DeskUrlHelper.extractDomain(message.handoffUrl).lowercase()
            sources.filterNot {
                it.url.equals(message.handoffUrl, ignoreCase = true) ||
                    DeskUrlHelper.extractDomain(it.url).lowercase() == host
            }
        }
    }

    // No animateContentSize wrapper here — eliminates scroll rubber-banding & jitter in LazyColumn!
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (hasActivity) {
            DeskActivityCard(
                message = message,
                latestFrame = latestFrame,
                liveSession = liveSession,
                liveWebViewHandle = liveWebViewHandle,
                challengeNotice = challengeNotice,
                isControlExpanded = isControlExpanded,
                capturedFrames = capturedFrames,
                steps = steps,
                activeTurnStartedAtMs = activeTurnStartedAtMs,
                onTakeControl = onTakeControl,
                onOpenExternalUrl = onOpenExternalUrl,
                onExpandImage = onExpandImage,
            )
        } else if (message.isRunning) {
            ShimmeringStatusText(
                text = message.statusLine.ifBlank { "Thinking" }.trimEnd('…'),
                baseColor = p.secondaryText,
                highlightColor = if (p.isDark) Color(0xFFF2EFE9) else Color(0xFF1A1916),
                modifier = Modifier.padding(vertical = 3.dp),
            )
        }

        // Clean editorial inline approval card for write/external connector actions
        if (approvalCard != null) {
            Surface(
                color = p.elevatedSurface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(0.8.dp, p.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = approvalCard.actionTitle,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = p.primaryText,
                    )
                    approvalCard.summaryFields.forEach { field ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "${field.label}:",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = p.mutedText,
                            )
                            Text(
                                text = field.value,
                                fontSize = 12.5.sp,
                                color = p.primaryText,
                                modifier = Modifier.weight(1f),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    when (approvalCard.status) {
                        "approved" -> Text("Approved — executing…", fontSize = 12.5.sp, color = p.success, fontWeight = FontWeight.Medium)
                        "cancelled" -> Text("Cancelled", fontSize = 12.5.sp, color = p.mutedText)
                        else -> Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Surface(
                                color = p.accent,
                                shape = CircleShape,
                                modifier = Modifier.clickable { onDecideApproval(approvalCard.approvalId, "approve") },
                            ) {
                                Text(
                                    text = "Approve",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = p.onAccent,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                            Surface(
                                color = p.secondaryBackground,
                                shape = CircleShape,
                                modifier = Modifier.clickable { onDecideApproval(approvalCard.approvalId, "cancel") },
                            ) {
                                Text(
                                    text = "Cancel",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = p.secondaryText,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        val handoffUrl = message.handoffUrl
        if (!handoffUrl.isNullOrBlank()) {
            Surface(
                color = p.warning.copy(alpha = if (p.isDark) 0.14f else 0.10f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(0.8.dp, p.warning.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = message.pauseReason ?: "Verification required on this site.",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.primaryText,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        color = p.accent,
                        shape = CircleShape,
                        modifier = Modifier.clickable { onOpenExternalUrl(handoffUrl) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "Open in browser",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = p.onAccent,
                            )
                            NorthEastArrowIcon(tint = p.onAccent, size = 10.dp)
                        }
                    }
                }
            }
        }

        if (message.content.isNotBlank() && handoffUrl.isNullOrBlank()) {
            DeskRichMarkdown(
                markdown = message.content,
                sources = sources,
                onOpenUrl = onOpenExternalUrl,
                animateWords = animateWords,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }

        if (!message.isRunning && visibleSources.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Surface(
                    color = p.elevatedSurface,
                    shape = CircleShape,
                    border = BorderStroke(0.75.dp, p.border),
                    modifier = Modifier.clickable { onOpenSourcesSheet(visibleSources) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                            visibleSources.take(3).forEach { src ->
                                val letter = DeskUrlHelper.extractDomain(src.url).firstOrNull()?.uppercase() ?: "S"
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clip(CircleShape)
                                        .background(p.accentSubtle)
                                        .border(1.dp, p.elevatedSurface, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = letter,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = p.accent,
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${visibleSources.size} ${if (visibleSources.size == 1) "source" else "sources"}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.5.sp,
                            ),
                            color = p.primaryText,
                        )
                    }
                }

                visibleSources.take(6).forEach { src ->
                    Surface(
                        color = p.surface,
                        shape = CircleShape,
                        border = BorderStroke(0.65.dp, p.hairline),
                        modifier = Modifier.clickable { onOpenExternalUrl(src.url) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = DeskUrlHelper.extractDomain(src.url),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 11.5.sp,
                                ),
                                color = p.secondaryText,
                                maxLines = 1,
                            )
                            NorthEastArrowIcon(tint = p.mutedText, size = 9.5.dp)
                        }
                    }
                }
            }
        }

        if (!message.isRunning && message.content.isNotBlank() && handoffUrl.isNullOrBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                ActionIconBtn(
                    label = if (copied) "Copied" else "Copy",
                    tint = if (copied) p.success else p.mutedText,
                    onClick = {
                        copyPlainText(context, "Desk Report", message.content)
                        copied = true
                    },
                ) {
                    if (copied) DeskCheckIcon(tint = p.success, size = 14.dp)
                    else DeskCopyIcon(tint = p.mutedText, size = 14.dp)
                }

                Box {
                    ActionIconBtn(
                        label = "Retry",
                        tint = p.mutedText,
                        onClick = {
                            if (message.taskMode.equals("quick", ignoreCase = true)) {
                                regenMenuOpen = true
                            } else {
                                onRegenerate(null)
                            }
                        },
                    ) {
                        DeskRefreshIcon(tint = p.mutedText, size = 14.dp)
                    }
                    DropdownMenu(
                        expanded = regenMenuOpen,
                        onDismissRequest = { regenMenuOpen = false },
                        containerColor = p.elevatedSurface,
                    ) {
                        DropdownMenuItem(
                            text = { Text("Regenerate (Quick)", color = p.primaryText) },
                            onClick = {
                                regenMenuOpen = false
                                onRegenerate(DeskTaskMode.QUICK)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Retry with Deep", color = p.accent, fontWeight = FontWeight.Medium) },
                            leadingIcon = { DeskGlobeIcon(tint = p.primaryText, accentTint = p.accent, size = 16.dp) },
                            onClick = {
                                regenMenuOpen = false
                                onRegenerate(DeskTaskMode.DEEP)
                            },
                        )
                    }
                }

                ActionIconBtn(
                    label = "Share",
                    tint = p.mutedText,
                    onClick = {
                        val citations = if (sources.isNotEmpty()) {
                            "\n\nSources:\n" + sources.mapIndexed { i, s -> "${i + 1}. ${s.title} — ${s.url}" }.joinToString("\n")
                        } else ""
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, message.content + citations)
                        }
                        context.startActivity(Intent.createChooser(sendIntent, "Share Desk report"))
                    },
                ) {
                    DeskShareIcon(tint = p.mutedText, size = 14.dp)
                }

                ActionIconBtn(
                    label = if (isSpeaking) "Stop" else "Listen",
                    tint = if (isSpeaking) p.accent else p.mutedText,
                    onClick = onToggleSpeak,
                ) {
                    DeskSpeakerIcon(tint = if (isSpeaking) p.accent else p.mutedText, active = isSpeaking, size = 14.dp)
                }

                Spacer(Modifier.width(6.dp))

                Text(
                    text = "Monitor this",
                    fontSize = 12.sp,
                    color = p.mutedText,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onMonitorThis)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )

                Text(
                    text = "Report",
                    fontSize = 12.sp,
                    color = p.mutedText,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onReportThis)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }

        if (isLatest && !message.isRunning && followUps.isNotEmpty() && handoffUrl.isNullOrBlank()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                followUps.take(3).forEach { nextPrompt ->
                    Surface(
                        color = Color.Transparent,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.75.dp, p.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onTapFollowUp(nextPrompt) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = nextPrompt,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = p.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            NorthEastArrowIcon(tint = p.accent, size = 12.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionIconBtn(
    label: String,
    tint: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        icon()
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = tint,
        )
    }
}

private fun copyPlainText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun resolveDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

private fun decodeUriThumbnail(context: Context, uri: Uri, maxDim: Int = 320): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
}.getOrNull()

private fun encodeUriJpegBase64(context: Context, uri: Uri, maxDim: Int = 1024, quality: Int = 76): String? = runCatching {
    val bmp = decodeUriThumbnail(context, uri, maxDim = maxDim) ?: return@runCatching null
    val scaled = if (bmp.width > maxDim || bmp.height > maxDim) {
        val ratio = minOf(maxDim.toFloat() / bmp.width, maxDim.toFloat() / bmp.height)
        val w = (bmp.width * ratio).toInt().coerceAtLeast(1)
        val h = (bmp.height * ratio).toInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(bmp, w, h, true).also {
            if (it !== bmp) bmp.recycle()
        }
    } else {
        bmp
    }
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
    scaled.recycle()
    Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}.getOrNull()
