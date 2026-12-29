package com.mimore.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.DeskMessageEntity
import com.mimore.app.desk.DeskLiveFrame
import com.mimore.app.desk.DeskSourceLink
import com.mimore.app.desk.DeskStepRecord
import com.mimore.app.desk.DeskTaskMode
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.desk.DeskVisitedTab
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.DeskActivityCard
import com.mimore.app.ui.components.DeskArrowDownIcon
import com.mimore.app.ui.components.DeskBoltIcon
import com.mimore.app.ui.components.DeskCheckIcon
import com.mimore.app.ui.components.DeskChevronDownIcon
import com.mimore.app.ui.components.DeskCopyIcon
import com.mimore.app.ui.components.DeskEditIcon
import com.mimore.app.ui.components.DeskFullscreenImageViewer
import com.mimore.app.ui.components.DeskGlobeIcon
import com.mimore.app.ui.components.DeskPasteUrlDialog
import com.mimore.app.ui.components.DeskPlusActionSheet
import com.mimore.app.ui.components.DeskRefreshIcon
import com.mimore.app.ui.components.DeskRichMarkdown
import com.mimore.app.ui.components.DeskShareIcon
import com.mimore.app.ui.components.DeskSourcesSheet
import com.mimore.app.ui.components.DeskSpeakerIcon
import com.mimore.app.ui.components.DeskTaskModeSheet
import com.mimore.app.ui.components.DeskVisitedPagesSheet
import com.mimore.app.ui.components.DottedGlobeCanvas
import com.mimore.app.ui.components.MicOutlineIcon
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimorePulseDot
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.components.mimoreSoftShadow
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.components.stripMarkdownForSpeech
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private val DESK_STARTERS = listOf(
    "Compare small local LLMs",
    "Best budget phones in India",
    "Plan a Manali weekend trip",
    "Latest AI releases this week",
)

private data class FlyingMessageState(
    val text: String,
    val startRect: Rect,
    val endTopY: Float,
    val fromEmptyHero: Boolean,
)

/**
 * Flagship Mimore Desk workspace:
 * - Monumental rotating 3D halftone DottedGlobeCanvas empty state with unclipped FlowRow starters
 * - Claude-grade morphing composer pill <-> elevated 2-row card with Quick/Deep task depth selector
 * - Fluid message-detach & upward flight launch animation into the thread
 * - Stronger 116dp top vignette scrim behind [←]   Desk   [+] (n)
 * - Native Compose DeskRichMarkdown (tables, highlights, underlines, callouts, citations)
 * - Overhauled Live Web Activity Card with Steel JPEG Crossfade, timer, shimmer & fullscreen zoom
 * - Complete message action bar (Copy, Regenerate/Retry with Deep, Share, Read Aloud TTS, Sources)
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun DeskScreen(
    messages: List<DeskMessageEntity>,
    visitedTabs: List<DeskVisitedTab>,
    liveFrames: Map<Long, DeskLiveFrame>,
    messageFrames: Map<Long, List<DeskLiveFrame>> = emptyMap(),
    tabThumbnails: Map<String, String> = emptyMap(),
    isTurnRunning: Boolean,
    activeTurnStartedAtMs: Long = 0L,
    selectedTaskMode: DeskTaskMode = DeskTaskMode.QUICK,
    onSelectTaskMode: (DeskTaskMode) -> Unit = {},
    decodeSteps: (String) -> List<DeskStepRecord>,
    decodeSources: (String) -> List<DeskSourceLink>,
    decodeFollowUps: (String) -> List<String> = { emptyList() },
    onBack: () -> Unit,
    onNewChat: () -> Unit,
    onSendPrompt: (String, String?) -> Unit,
    onRegenerateMessage: (Long, DeskTaskMode?) -> Unit = { _, _ -> },
    onEditAndResend: (Long, String) -> Unit = { _, _ -> },
    onStopTurn: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onOpenVoiceAssist: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val inputFocusRequester = remember { FocusRequester() }

    var input by remember { mutableStateOf("") }
    var isInputFocused by remember { mutableStateOf(false) }
    var editingMessageId by remember { mutableStateOf<Long?>(null) }
    var attachedImageName by remember { mutableStateOf<String?>(null) }

    var showTabsSheet by remember { mutableStateOf(false) }
    var showModeSheet by remember { mutableStateOf(false) }
    var showPlusSheet by remember { mutableStateOf(false) }
    var showPasteUrlDialog by remember { mutableStateOf(false) }
    var activeSourcesSheet by remember { mutableStateOf<List<DeskSourceLink>?>(null) }
    var fullscreenFrame by remember { mutableStateOf<DeskLiveFrame?>(null) }

    // Fluid message-detach launch state
    var composerRect by remember { mutableStateOf(Rect.Zero) }
    var rootRect by remember { mutableStateOf(Rect.Zero) }
    var flyingState by remember { mutableStateOf<FlyingMessageState?>(null) }
    val flightProgress = remember { Animatable(0f) }

    // Hide the newly added user bubble until the flying overlay lands
    var pendingLandText by remember { mutableStateOf<String?>(null) }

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
        if (uri != null) {
            attachedImageName = resolveDisplayName(context, uri) ?: "Screenshot attached"
        }
    }

    // Track whether the user manually scrolled up; never fight their scroll while streaming
    val showScrollToBottom by remember {
        derivedStateOf {
            messages.isNotEmpty() && listState.canScrollForward
        }
    }
    val nearBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            if (total == 0) true
            else {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= total - 2
            }
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty() && nearBottom) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val navBottomPx = WindowInsets.navigationBars.getBottom(density)
    val imeOpen = imeBottomPx > navBottomPx + 40
    val isComposerExpanded = !isTurnRunning && (isInputFocused || imeOpen || input.isNotBlank() || attachedImageName != null)

    val launchPromptWithFlight: (String, String?, Rect?) -> Unit = { rawText, seedUrl, originRect ->
        val cleaned = rawText.trim()
        if (cleaned.isNotEmpty() || !seedUrl.isNullOrBlank()) {
            val fromEmpty = messages.isEmpty()
            val startRect = originRect?.takeIf { !it.isEmpty } ?: composerRect
            val targetTopPx = with(density) {
                if (fromEmpty) 124.dp.toPx()
                else (rootRect.height * 0.44f).coerceAtLeast(140.dp.toPx())
            }
            val editId = editingMessageId
            editingMessageId = null
            val displayText = if (attachedImageName != null && cleaned.isNotEmpty()) {
                "$cleaned\n[Attached: $attachedImageName]"
            } else {
                cleaned.ifBlank { "Inspect ${DeskUrlHelper.extractDomain(seedUrl.orEmpty())}" }
            }
            attachedImageName = null
            input = ""
            focusManager.clearFocus()
            keyboardController?.hide()

            pendingLandText = displayText
            flyingState = FlyingMessageState(
                text = displayText,
                startRect = startRect,
                endTopY = targetTopPx,
                fromEmptyHero = fromEmpty,
            )

            scope.launch {
                flightProgress.snapTo(0f)
                if (editId != null) {
                    onEditAndResend(editId, displayText)
                } else {
                    onSendPrompt(displayText, seedUrl)
                }
                flightProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 340f),
                )
                flyingState = null
                pendingLandText = null
            }
        }
    }

    // Bottom sheets & dialogs
    if (showModeSheet) {
        DeskTaskModeSheet(
            selectedMode = selectedTaskMode,
            onSelect = onSelectTaskMode,
            onDismiss = { showModeSheet = false },
        )
    }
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
    if (showPlusSheet) {
        DeskPlusActionSheet(
            onPasteUrl = { showPasteUrlDialog = true },
            onAttachImage = { imagePicker.launch("image/*") },
            onNewChat = {
                editingMessageId = null
                attachedImageName = null
                onNewChat()
            },
            onDismiss = { showPlusSheet = false },
        )
    }
    if (showPasteUrlDialog) {
        DeskPasteUrlDialog(
            onInspect = { url ->
                launchPromptWithFlight("Open and summarize $url", url, composerRect)
            },
            onDismiss = { showPasteUrlDialog = false },
        )
    }
    fullscreenFrame?.let { frame ->
        DeskFullscreenImageViewer(
            frame = frame,
            onOpenUrl = onOpenExternalUrl,
            onDismiss = { fullscreenFrame = null },
        )
    }

    val heroAlpha by animateFloatAsState(
        targetValue = if (messages.isEmpty() && flyingState?.fromEmptyHero != true) 1f else 0f,
        animationSpec = tween(260),
        label = "desk_hero_alpha",
    )
    val heroScale by animateFloatAsState(
        targetValue = if (messages.isEmpty() && flyingState?.fromEmptyHero != true) 1f else 0.94f,
        animationSpec = tween(260),
        label = "desk_hero_scale",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .onGloballyPositioned { rootRect = it.boundsInRoot() },
    ) {
        // 1. Monumental 3D Halftone Dotted Globe Empty Canvas (fades/scales smoothly on launch)
        if (messages.isEmpty() || heroAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = heroAlpha
                        scaleX = heroScale
                        scaleY = heroScale
                    },
            ) {
                DottedGlobeCanvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(490.dp)
                        .align(Alignment.TopCenter)
                        .offset(y = 28.dp),
                    backgroundFadeColor = p.background,
                    radiusFraction = 0.56f,
                    centerYFraction = 0.46f,
                )

                // Editorial Serif Hero Headline + Clean FlowRow Starter Chips
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = MimoreSpacing.screenMargin)
                        .padding(bottom = 112.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "What should we research?",
                        fontFamily = NewsreaderFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 29.sp,
                        lineHeight = 35.sp,
                        letterSpacing = (-0.5).sp,
                        color = p.primaryText,
                        textAlign = TextAlign.Center,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DESK_STARTERS.forEach { starter ->
                            var chipRect by remember { mutableStateOf(Rect.Zero) }
                            Surface(
                                color = p.elevatedSurface.copy(alpha = if (p.isDark) 0.84f else 0.94f),
                                shape = CircleShape,
                                border = BorderStroke(0.75.dp, p.border),
                                modifier = Modifier
                                    .onGloballyPositioned { chipRect = it.boundsInRoot() }
                                    .clickable { launchPromptWithFlight(starter, null, chipRect) },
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
            }
        }

        // 2. Active conversation LazyColumn scrolling smoothly beneath the stronger vignette
        if (messages.isNotEmpty()) {
            val lastAssistantIdx = messages.indexOfLast { it.role == "assistant" }
            val lastUserIdx = messages.indexOfLast { it.role == "user" }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        focusManager.clearFocus()
                    },
                contentPadding = PaddingValues(
                    start = MimoreSpacing.screenMargin,
                    end = MimoreSpacing.screenMargin,
                    top = 120.dp,
                    bottom = 148.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(messages, key = { _, msg -> msg.id }) { idx, msg ->
                    if (msg.role == "user") {
                        val hideWhileFlying = idx == lastUserIdx &&
                            flyingState != null &&
                            pendingLandText == msg.content
                        DeskUserBubble(
                            message = msg,
                            modifier = Modifier.graphicsLayer { alpha = if (hideWhileFlying) 0f else 1f },
                            onCopy = {
                                copyPlainText(context, "Desk Prompt", msg.content)
                            },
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
                        val isLatestAssistant = idx == lastAssistantIdx
                        DeskAssistantBlock(
                            message = msg,
                            latestFrame = liveFrames[msg.id],
                            capturedFrames = messageFrames[msg.id].orEmpty(),
                            steps = remember(msg.stepsJson) { decodeSteps(msg.stepsJson) },
                            sources = remember(msg.sourcesJson) { decodeSources(msg.sourcesJson) },
                            followUps = remember(msg.followUpsJson) { decodeFollowUps(msg.followUpsJson) },
                            activeTurnStartedAtMs = if (msg.isRunning) activeTurnStartedAtMs else 0L,
                            isLatest = isLatestAssistant,
                            isSpeaking = speakingMessageId == msg.id,
                            onToggleSpeak = { toggleSpeak(msg.id, msg.content) },
                            onRegenerate = { forceMode -> onRegenerateMessage(msg.id, forceMode) },
                            onOpenExternalUrl = onOpenExternalUrl,
                            onOpenSourcesSheet = { list -> activeSourcesSheet = list },
                            onExpandImage = { fr -> fullscreenFrame = fr },
                            onTapFollowUp = { prompt -> launchPromptWithFlight(prompt, null, composerRect) },
                        )
                    }
                }
            }
        }

        // 3. Stronger Top Navbar Vignette Scrim (0..116dp: 0-48% 96%, 48-75% 72%, 75-100% 0%)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(116.dp)
                .background(
                    Brush.verticalGradient(
                        0.00f to p.background.copy(alpha = 0.96f),
                        0.48f to p.background.copy(alpha = 0.96f),
                        0.75f to p.background.copy(alpha = 0.72f),
                        1.00f to Color.Transparent,
                    ),
                ),
        )

        // 4. Minimal Top Bar: [←]   Desk   [+] (n)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .height(58.dp)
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
                        onClick = onBack,
                    )
                    .semantics { contentDescription = "Back" },
                contentAlignment = Alignment.Center,
            ) {
                MimoreBackIcon(tint = p.primaryText, size = 18.dp)
            }

            Text(
                text = "Desk",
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
                                attachedImageName = null
                                onNewChat()
                            },
                        )
                        .semantics { contentDescription = "New Desk chat" },
                    contentAlignment = Alignment.Center,
                ) {
                    MimorePlusIcon(tint = p.primaryText, size = 17.dp)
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

        // 5. Smart Floating Scroll-to-Bottom Pill (↓)
        AnimatedVisibility(
            visible = showScrollToBottom,
            enter = fadeIn(tween(160)) + scaleIn(initialScale = 0.85f),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.85f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = if (isComposerExpanded) 134.dp else 86.dp),
        ) {
            Surface(
                color = p.elevatedSurface,
                shape = CircleShape,
                border = BorderStroke(0.8.dp, p.border),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .size(36.dp)
                    .clickable {
                        scope.launch {
                            if (messages.isNotEmpty()) {
                                listState.animateScrollToItem(messages.lastIndex)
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

        // 6. Soft bottom gradient fade behind composer
        val bottomFadeHeight = with(density) { (maxOf(navBottomPx, imeBottomPx) + 92.dp.roundToPx()).toDp() }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(bottomFadeHeight.coerceAtMost(132.dp))
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.50f to p.background.copy(alpha = 0.86f),
                        1.0f to p.background,
                    ),
                ),
        )

        // 7. Claude-Grade Morphing Composer Bar (Idle Pill <-> Elevated 2-Row Card)
        val cornerDp by animateDpAsState(
            targetValue = if (isComposerExpanded) 24.dp else 28.dp,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
            label = "composer_corner",
        )
        val composerShape = RoundedCornerShape(cornerDp)
        val canSubmit = isTurnRunning || input.isNotBlank()
        val sendBg by animateColorAsState(
            targetValue = when {
                isTurnRunning -> p.danger
                input.isNotBlank() -> Color(0xFFD96B38)
                else -> p.secondaryBackground
            },
            animationSpec = tween(160),
            label = "composer_send_bg",
        )
        val sendScale by animateFloatAsState(
            targetValue = if (canSubmit) 1f else 0.94f,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = 480f),
            label = "composer_send_scale",
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = MimoreSpacing.screenMargin)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Optional Edit indicator pill
            AnimatedVisibility(visible = editingMessageId != null) {
                Surface(
                    color = p.accentSubtle,
                    shape = CircleShape,
                    border = BorderStroke(0.7.dp, p.accent.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        DeskEditIcon(tint = p.accent, size = 12.dp)
                        Text(
                            text = "Editing message — send to branch",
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

            Surface(
                color = p.elevatedSurface,
                shape = composerShape,
                border = BorderStroke(
                    width = if (isComposerExpanded) 0.9.dp else 0.7.dp,
                    color = if (isComposerExpanded) p.accent.copy(alpha = 0.34f) else if (p.isDark) p.hairline else p.border,
                ),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { composerRect = it.boundsInRoot() }
                    .animateContentSize(spring(dampingRatio = 0.82f, stiffness = 420f))
                    .mimoreSoftShadow(
                        shape = composerShape,
                        elevation = if (isComposerExpanded) 10.dp else if (p.isDark) 4.dp else 8.dp,
                        isDark = p.isDark,
                        tint = p.primaryText,
                    ),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Optional attached image chip
                    AnimatedVisibility(visible = attachedImageName != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, top = 10.dp),
                        ) {
                            Surface(
                                color = p.secondaryBackground,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(0.6.dp, p.hairline),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    DeskIconChipText(attachedImageName.orEmpty())
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .clickable { attachedImageName = null },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MimoreCloseIcon(tint = p.mutedText, size = 9.dp)
                                    }
                                }
                            }
                        }
                    }

                    // Single continuously-mounted BasicTextField so focus & keyboard never drop on morph!
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = if (isComposerExpanded) 18.dp else 10.dp,
                                end = if (isComposerExpanded) 18.dp else 10.dp,
                                top = if (isComposerExpanded) 14.dp else 10.dp,
                                bottom = if (isComposerExpanded) 6.dp else 10.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!isComposerExpanded) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(p.secondaryBackground)
                                    .border(0.6.dp, p.hairline, CircleShape)
                                    .clickable { showPlusSheet = true }
                                    .semantics { contentDescription = "Desk actions" },
                                contentAlignment = Alignment.Center,
                            ) {
                                MimorePlusIcon(tint = p.secondaryText, size = 15.dp)
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    enabled = !isTurnRunning,
                                ) {
                                    isInputFocused = true
                                    inputFocusRequester.requestFocus()
                                    keyboardController?.show()
                                },
                        ) {
                            val placeholder = when {
                                isTurnRunning -> "Researching..."
                                messages.isEmpty() -> "Ask Desk to research..."
                                else -> "Reply to Desk..."
                            }
                            if (input.isEmpty()) {
                                Text(
                                    text = placeholder,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.5.sp),
                                    color = p.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = input,
                                onValueChange = { input = it },
                                singleLine = false,
                                minLines = 1,
                                maxLines = if (isComposerExpanded) 6 else 1,
                                enabled = !isTurnRunning,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = p.primaryText,
                                    fontSize = 15.5.sp,
                                    lineHeight = 22.sp,
                                ),
                                cursorBrush = SolidColor(p.accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(inputFocusRequester)
                                    .onFocusChanged { isInputFocused = it.isFocused },
                            )
                        }

                        if (!isComposerExpanded) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onOpenVoiceAssist)
                                    .semantics { contentDescription = "Voice input" },
                                contentAlignment = Alignment.Center,
                            ) {
                                MicOutlineIcon(tint = p.secondaryText, size = 18.dp)
                            }

                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (isTurnRunning) p.danger else p.secondaryBackground)
                                    .clickable {
                                        if (isTurnRunning) onStopTurn()
                                        else onOpenVoiceAssist()
                                    }
                                    .semantics { contentDescription = if (isTurnRunning) "Stop" else "Voice submit" },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isTurnRunning) {
                                    Box(
                                        modifier = Modifier
                                            .size(11.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(Color.White),
                                    )
                                } else {
                                    ArrowUpwardIcon(tint = p.mutedText, size = 16.dp)
                                }
                            }
                        }
                    }

                    // Expanded Bottom Toolbar Row fading/sliding smoothly inside the same card
                    AnimatedVisibility(visible = isComposerExpanded) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(p.secondaryBackground)
                                    .border(0.6.dp, p.hairline, CircleShape)
                                    .clickable { showPlusSheet = true }
                                    .semantics { contentDescription = "Desk actions" },
                                contentAlignment = Alignment.Center,
                            ) {
                                MimorePlusIcon(tint = p.secondaryText, size = 15.dp)
                            }

                            // Task Mode Selector Pill ([Quick ⌄] / [Deep ⌄])
                            Surface(
                                color = if (selectedTaskMode == DeskTaskMode.DEEP) p.accentSubtle else p.secondaryBackground,
                                shape = CircleShape,
                                border = BorderStroke(
                                    0.7.dp,
                                    if (selectedTaskMode == DeskTaskMode.DEEP) p.accent.copy(alpha = 0.42f) else p.hairline,
                                ),
                                modifier = Modifier.clickable { showModeSheet = true },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (selectedTaskMode == DeskTaskMode.QUICK) {
                                        DeskBoltIcon(tint = p.accent, size = 13.dp)
                                    } else {
                                        DeskGlobeIcon(tint = p.primaryText, accentTint = p.accent, size = 14.dp)
                                    }
                                    Text(
                                        text = selectedTaskMode.label,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.5.sp,
                                        ),
                                        color = if (selectedTaskMode == DeskTaskMode.DEEP) p.accent else p.primaryText,
                                    )
                                    DeskChevronDownIcon(tint = p.mutedText, size = 11.dp)
                                }
                            }

                            Spacer(Modifier.weight(1f))

                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onOpenVoiceAssist)
                                    .semantics { contentDescription = "Voice input" },
                                contentAlignment = Alignment.Center,
                            ) {
                                MicOutlineIcon(tint = p.secondaryText, size = 18.dp)
                            }

                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .graphicsLayer {
                                        scaleX = sendScale
                                        scaleY = sendScale
                                    }
                                    .clip(CircleShape)
                                    .background(sendBg)
                                    .clickable(enabled = input.isNotBlank()) {
                                        launchPromptWithFlight(input, null, composerRect)
                                    }
                                    .semantics { contentDescription = "Send" },
                                contentAlignment = Alignment.Center,
                            ) {
                                ArrowUpwardIcon(
                                    tint = if (input.isNotBlank()) Color.White else p.mutedText,
                                    size = 16.dp,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 8. Transient FlyingMessageOverlay (fluid upward detach animation)
        val flying = flyingState
        if (flying != null) {
            val t = flightProgress.value.coerceIn(0f, 1f)
            val startLeft = flying.startRect.left - rootRect.left
            val startTop = flying.startRect.top - rootRect.top
            val targetRightMarginPx = with(density) { MimoreSpacing.screenMargin.toPx() }
            val startWidthPx = flying.startRect.width.coerceAtLeast(with(density) { 180.dp.toPx() })
            val targetWidthPx = (rootRect.width * 0.78f).coerceAtLeast(with(density) { 180.dp.toPx() })
            val currentWidthPx = startWidthPx + (targetWidthPx - startWidthPx) * t
            val endLeft = (rootRect.width - targetRightMarginPx - currentWidthPx).coerceAtLeast(0f)
            val currentLeft = startLeft + (endLeft - startLeft) * t
            val currentTop = startTop + (flying.endTopY - startTop) * t
            val currentCornerDp = (26f - 8f * t).dp

            Surface(
                color = p.elevatedSurface,
                shape = RoundedCornerShape(currentCornerDp),
                border = BorderStroke(0.75.dp, p.accent.copy(alpha = 0.25f * (1f - t) + 0.10f * t)),
                shadowElevation = (6f * (1f - t)).dp,
                modifier = Modifier
                    .offset { IntOffset(currentLeft.roundToInt(), currentTop.roundToInt()) }
                    .width(with(density) { currentWidthPx.toDp() }),
            ) {
                Text(
                    text = flying.text,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                    color = p.primaryText,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                )
            }
        }
    }
}

@Composable
private fun DeskIconChipText(label: String) {
    val p = MimoreTheme.palette
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
        color = p.secondaryText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 180.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeskUserBubble(
    message: DeskMessageEntity,
    modifier: Modifier = Modifier,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
) {
    val p = MimoreTheme.palette
    var menuOpen by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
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
}

@Composable
private fun DeskAssistantBlock(
    message: DeskMessageEntity,
    latestFrame: DeskLiveFrame?,
    capturedFrames: List<DeskLiveFrame>,
    steps: List<DeskStepRecord>,
    sources: List<DeskSourceLink>,
    followUps: List<String>,
    activeTurnStartedAtMs: Long,
    isLatest: Boolean,
    isSpeaking: Boolean,
    onToggleSpeak: () -> Unit,
    onRegenerate: (DeskTaskMode?) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onOpenSourcesSheet: (List<DeskSourceLink>) -> Unit,
    onExpandImage: (DeskLiveFrame) -> Unit,
    onTapFollowUp: (String) -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    val hasFrame = !latestFrame?.screenshotBase64.isNullOrBlank() || !message.lastFrameBase64.isNullOrBlank()
    val hasActivity = message.isRunning || steps.isNotEmpty() || hasFrame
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = 0.88f, stiffness = 360f)),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Overhauled Live Web Activity Card
        if (hasActivity) {
            DeskActivityCard(
                message = message,
                latestFrame = latestFrame,
                capturedFrames = capturedFrames,
                steps = steps,
                activeTurnStartedAtMs = activeTurnStartedAtMs,
                onOpenExternalUrl = onOpenExternalUrl,
                onExpandImage = onExpandImage,
            )
        } else if (message.isRunning) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 4.dp),
            ) {
                MimorePulseDot(active = true, color = p.accent)
                Text(
                    text = message.statusLine.ifBlank { "Planning research strategy..." },
                    style = MaterialTheme.typography.labelMedium,
                    color = p.secondaryText,
                )
            }
        }

        // 2. 1-tap login / CAPTCHA browser handoff banner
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

        // 3. Flagship Native Compose Editorial Markdown Reply
        if (message.content.isNotBlank() && handoffUrl.isNullOrBlank()) {
            DeskRichMarkdown(
                markdown = message.content,
                sources = sources,
                onOpenUrl = onOpenExternalUrl,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }

        // 4. Deduplicated Sources Footer Row + Sources Bottom Sheet trigger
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
                        // Overlapping tiny monogram badges for instant source richness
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

        // 5. Flagship Assistant Message Action Bar (Copy, Regenerate/Deep, Share, Read Aloud)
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
                            leadingIcon = { DeskBoltIcon(tint = p.secondaryText, size = 15.dp) },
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
            }
        }

        // 6. Contextual Follow-Up Chips below latest assistant response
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
