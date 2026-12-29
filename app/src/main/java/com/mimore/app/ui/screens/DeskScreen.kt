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
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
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
import com.mimore.app.ui.components.DeskIcon
import com.mimore.app.ui.components.DeskLinkIcon
import com.mimore.app.ui.components.DeskPasteUrlDialog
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
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val inputFocusRequester = remember { FocusRequester() }

    var input by remember { mutableStateOf("") }
    var isComposerFocused by remember { mutableStateOf(false) }
    var quickMenuExpanded by remember { mutableStateOf(false) }
    var editingMessageId by remember { mutableStateOf<Long?>(null) }
    var attachedImageName by remember { mutableStateOf<String?>(null) }

    var showTabsSheet by remember { mutableStateOf(false) }
    var showModeSheet by remember { mutableStateOf(false) }
    var showPasteUrlDialog by remember { mutableStateOf(false) }
    var activeSourcesSheet by remember { mutableStateOf<List<DeskSourceLink>?>(null) }
    var fullscreenFrame by remember { mutableStateOf<DeskLiveFrame?>(null) }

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

    val showScrollToBottom by remember {
        derivedStateOf { messages.isNotEmpty() && listState.canScrollForward }
    }

    // Only auto-scroll smoothly when the user sends a fresh message (never fight manual reading scroll)
    val latestUserMsgId = messages.lastOrNull { it.role == "user" }?.id ?: -1L
    LaunchedEffect(latestUserMsgId, messages.size) {
        if (messages.isNotEmpty() && latestUserMsgId > 0L && latestUserMsgId != lastAutoScrolledUserMsgId) {
            lastAutoScrolledUserMsgId = latestUserMsgId
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    fun submitPrompt(rawText: String, seedUrl: String? = null) {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty() && seedUrl.isNullOrBlank()) return
        val editId = editingMessageId
        editingMessageId = null
        val displayText = if (attachedImageName != null && cleaned.isNotEmpty()) {
            "$cleaned\n[Attached: $attachedImageName]"
        } else {
            cleaned.ifBlank { "Open and summarize ${DeskUrlHelper.extractDomain(seedUrl.orEmpty())}" }
        }
        attachedImageName = null
        input = ""
        keyboardController?.hide()
        focusManager.clearFocus(force = true)
        if (editId != null) {
            onEditAndResend(editId, displayText)
        } else {
            onSendPrompt(displayText, seedUrl)
        }
    }

    // Sheets & dialogs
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
    if (showPasteUrlDialog) {
        DeskPasteUrlDialog(
            onInspect = { url -> submitPrompt("Open and summarize $url", url) },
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
                Box(modifier = Modifier.fillMaxSize()) {
                    DottedGlobeCanvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(460.dp)
                            .align(Alignment.TopCenter)
                            .offset(y = 24.dp),
                        backgroundFadeColor = p.background,
                        radiusFraction = 0.56f,
                        centerYFraction = 0.46f,
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = MimoreSpacing.screenMargin)
                            .padding(bottom = 18.dp),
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
                            DeskAssistantBlock(
                                message = msg,
                                latestFrame = liveFrames[msg.id],
                                capturedFrames = messageFrames[msg.id].orEmpty(),
                                steps = remember(msg.stepsJson) { decodeSteps(msg.stepsJson) },
                                sources = remember(msg.sourcesJson) { decodeSources(msg.sourcesJson) },
                                followUps = remember(msg.followUpsJson) { decodeFollowUps(msg.followUpsJson) },
                                activeTurnStartedAtMs = if (msg.isRunning) activeTurnStartedAtMs else 0L,
                                isLatest = idx == lastAssistantIdx,
                                isSpeaking = speakingMessageId == msg.id,
                                onToggleSpeak = { toggleSpeak(msg.id, msg.content) },
                                onRegenerate = { forceMode -> onRegenerateMessage(msg.id, forceMode) },
                                onOpenExternalUrl = onOpenExternalUrl,
                                onOpenSourcesSheet = { list -> activeSourcesSheet = list },
                                onExpandImage = { fr -> fullscreenFrame = fr },
                                onTapFollowUp = { prompt -> submitPrompt(prompt) },
                            )
                        }
                    }
                }
            }

            // Strong Top Navbar Vignette Scrim (0..116dp: 0-48% 96%, 48-75% 72%, 75-100% 0%)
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
                                    lastAutoScrolledUserMsgId = -1L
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
        }

        // Exact CommandScreen morphing Layout composer with bubbly spring physics & clean shadow!
        val isExpanded = isComposerFocused || input.isNotBlank() || attachedImageName != null
        val expandProgress by animateFloatAsState(
            targetValue = if (isExpanded) 1f else 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 380f,
            ),
            label = "desk_composer_morph",
        )
        val plusRotation by animateFloatAsState(
            targetValue = if (quickMenuExpanded) 45f else 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
            label = "desk_composer_plus_rotation",
        )
        val plusBg by animateColorAsState(
            targetValue = if (quickMenuExpanded) p.accentSubtle else p.secondaryBackground,
            animationSpec = tween(160),
            label = "desk_composer_plus_bg",
        )
        val plusTint by animateColorAsState(
            targetValue = if (quickMenuExpanded) p.accent else p.secondaryText,
            animationSpec = tween(160),
            label = "desk_composer_plus_tint",
        )

        val canSubmit = isTurnRunning || input.isNotBlank()
        val sendBg by animateColorAsState(
            targetValue = when {
                isTurnRunning -> p.danger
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
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Optional edit / attachment context pill above composer
            AnimatedVisibility(visible = editingMessageId != null || attachedImageName != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (editingMessageId != null) {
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
                    attachedImageName?.let { name ->
                        Surface(
                            color = p.surface,
                            shape = CircleShape,
                            border = BorderStroke(0.7.dp, p.hairline),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 180.dp),
                                )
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
                                        isTurnRunning -> "Researching…"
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
                                enabled = !isTurnRunning,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(inputFocusRequester)
                                    .onFocusChanged { isComposerFocused = it.isFocused },
                            )
                        }

                        // Slot 1: + button with rotating bubbly spring & CommandScreen-matched DropdownMenu
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(plusBg)
                                    .springyPressScale(addInteraction, pressedScale = 0.90f)
                                    .clickable(
                                        interactionSource = addInteraction,
                                        indication = null,
                                        onClick = { quickMenuExpanded = true },
                                    )
                                    .semantics { contentDescription = "Desk actions" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(modifier = Modifier.rotate(plusRotation)) {
                                    MimorePlusIcon(tint = plusTint, size = 15.dp)
                                }
                            }

                            DropdownMenu(
                                expanded = quickMenuExpanded,
                                onDismissRequest = { quickMenuExpanded = false },
                                offset = DpOffset(0.dp, (-8).dp),
                                shape = RoundedCornerShape(18.dp),
                                containerColor = p.elevatedSurface,
                                border = BorderStroke(0.8.dp, p.hairline),
                                shadowElevation = 0.dp,
                                tonalElevation = 0.dp,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .width(248.dp)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    val isDeep = selectedTaskMode == DeskTaskMode.DEEP
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (isDeep) p.accentSubtle.copy(alpha = 0.45f) else Color.Transparent)
                                            .clickable {
                                                quickMenuExpanded = false
                                                onSelectTaskMode(if (isDeep) DeskTaskMode.QUICK else DeskTaskMode.DEEP)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(if (isDeep) p.accentSubtle else p.surface),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (isDeep) DeskGlobeIcon(tint = p.primaryText, accentTint = p.accent, size = 15.dp)
                                            else DeskBoltIcon(tint = p.accent, size = 15.dp)
                                        }
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                            Text(
                                                text = "Deep Research",
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = p.primaryText,
                                            )
                                            Text(
                                                text = if (isDeep) "40–80+ pages · 2–3 min" else "Quick sweep · 20–30 sec",
                                                fontSize = 11.5.sp,
                                                color = p.secondaryText,
                                            )
                                        }
                                        Text(
                                            text = if (isDeep) "On" else "Off",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isDeep) p.accent else p.mutedText,
                                        )
                                    }

                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
                                        thickness = 0.6.dp,
                                        color = p.hairline,
                                    )

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                quickMenuExpanded = false
                                                showPasteUrlDialog = true
                                            }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(p.surface),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            DeskLinkIcon(tint = p.secondaryText, size = 15.dp)
                                        }
                                        Text(
                                            text = "Paste URL to inspect",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = p.primaryText,
                                        )
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                quickMenuExpanded = false
                                                imagePicker.launch("image/*")
                                            }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(p.surface),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            DeskIcon(tint = p.secondaryText, size = 15.dp)
                                        }
                                        Text(
                                            text = "Attach image",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = p.primaryText,
                                        )
                                    }
                                }
                            }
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
                                    .semantics { contentDescription = if (isTurnRunning) "Stop" else "Send" }
                                    .clickable(
                                        interactionSource = sendInteraction,
                                        indication = null,
                                        enabled = canSubmit,
                                    ) {
                                        if (isTurnRunning) onStopTurn() else submitPrompt(input)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Crossfade(
                                    targetState = isTurnRunning,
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

                        // Slot 3: cross button clears typed text, clears focus, and dismisses IME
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
                                        attachedImageName = null
                                        keyboardController?.hide()
                                        focusManager.clearFocus(force = true)
                                    },
                                )
                                .semantics { contentDescription = "Clear and close input" },
                            contentAlignment = Alignment.Center,
                        ) {
                            MimoreCloseIcon(tint = p.mutedText, size = 13.dp)
                        }

                        // Slot 4: subtle Quick/Deep selector pill smoothly fading beside + when expanded
                        Surface(
                            color = if (selectedTaskMode == DeskTaskMode.DEEP) p.accentSubtle else p.secondaryBackground,
                            shape = CircleShape,
                            border = BorderStroke(
                                0.65.dp,
                                if (selectedTaskMode == DeskTaskMode.DEEP) p.accent.copy(alpha = 0.42f) else p.hairline,
                            ),
                            modifier = Modifier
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
                                    onClick = { showModeSheet = true },
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (selectedTaskMode == DeskTaskMode.QUICK) {
                                    DeskBoltIcon(tint = p.accent, size = 12.dp)
                                } else {
                                    DeskGlobeIcon(tint = p.primaryText, accentTint = p.accent, size = 13.dp)
                                }
                                Text(
                                    text = selectedTaskMode.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                    ),
                                    color = if (selectedTaskMode == DeskTaskMode.DEEP) p.accent else p.primaryText,
                                )
                                DeskChevronDownIcon(tint = p.mutedText, size = 10.dp)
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = progress.coerceIn(0f, 1f)
                val s = 0.88f + 0.12f * progress
                scaleX = s
                scaleY = s
                translationY = (1f - progress) * 28f
            },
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

    // No animateContentSize wrapper here — eliminates scroll rubber-banding & jitter in LazyColumn!
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
