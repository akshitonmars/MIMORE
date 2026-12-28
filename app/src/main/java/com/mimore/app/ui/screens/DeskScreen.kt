package com.mimore.app.ui.screens

import android.view.MotionEvent
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mimore.app.data.db.DeskMessageEntity
import com.mimore.app.data.db.DeskTabEntity
import com.mimore.app.desk.DeskSourceLink
import com.mimore.app.desk.DeskStepRecord
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.desk.DeskWebViewManager
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.DeskIcon
import com.mimore.app.ui.components.MicOutlineIcon
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.components.mimoreSoftShadow
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily

/**
 * Pure Chat-First "Desk" workspace (Gemini Tasks / Claude style):
 * - Strict minimal top bar with soft vertical vignette: [←]   Desk   [+] [n]
 * - Continuous multi-turn conversation thread with collapsible Steps/Thinking cards
 * - Non-scroll-trapping Inline Live Browser Window (~210dp) inside the active assistant message
 * - Floating bottom input bar matched to the main Command composer
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeskScreen(
    messages: List<DeskMessageEntity>,
    tabs: List<DeskTabEntity>,
    isTurnRunning: Boolean,
    webViewManager: DeskWebViewManager,
    decodeSteps: (String) -> List<DeskStepRecord>,
    decodeSources: (String) -> List<DeskSourceLink>,
    onBack: () -> Unit,
    onNewChat: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopTurn: () -> Unit,
    onOpenTabFullScreen: (DeskTabEntity) -> Unit,
    onOpenTabByIdFullScreen: (Long) -> Unit,
    onCloseTab: (Long) -> Unit,
    onOpenSourceUrl: (String) -> Unit,
    onOpenVoiceAssist: () -> Unit,
) {
    val p = MimoreTheme.palette
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()

    var input by remember { mutableStateOf("") }
    var showTabsSheet by remember { mutableStateOf(false) }

    // Scroll smoothly to latest message as turns arrive.
    LaunchedEffect(messages.size, messages.lastOrNull()?.isRunning) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    if (showTabsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTabsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.elevatedSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Open tabs (${tabs.size})",
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 22.sp,
                    color = p.primaryText,
                )
                if (tabs.isEmpty()) {
                    Text(
                        text = "No open browser tabs yet. Ask Desk to look something up to open one.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                    )
                } else {
                    tabs.forEach { tab ->
                        Surface(
                            color = p.surface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(0.7.dp, p.hairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showTabsSheet = false
                                    onOpenTabFullScreen(tab)
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                DeskIcon(tint = p.secondaryText, size = 18.dp)
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = tab.title.ifBlank { DeskUrlHelper.extractDomain(tab.url) },
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        color = p.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = DeskUrlHelper.extractDomain(tab.url),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.mutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(p.secondaryBackground)
                                        .clickable { onCloseTab(tab.id) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MimoreCloseIcon(tint = p.secondaryText, size = 10.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background),
    ) {
        // 1. Continuous chat thread scrolling smoothly under the top vignette & floating composer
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
                top = 108.dp,
                bottom = 120.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (messages.isEmpty()) {
                item(key = "desk_empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 64.dp, bottom = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DeskIcon(tint = p.mutedText, size = 28.dp)
                        Text(
                            text = "Desk",
                            fontFamily = NewsreaderFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 30.sp,
                            color = p.primaryText,
                        )
                        Text(
                            text = "Browse, compare prices, or track changes right inside one chat.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = p.secondaryText,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                "Compare Moto Edge 60 vs Redmi Note 14 Pro",
                                "Check latest AI news today",
                                "Watch a price drop on Flipkart",
                            ).forEach { starter ->
                                Surface(
                                    color = p.surface,
                                    shape = CircleShape,
                                    border = BorderStroke(0.7.dp, p.hairline),
                                    modifier = Modifier.clickable { onSendPrompt(starter) },
                                ) {
                                    Text(
                                        text = starter,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = p.secondaryText,
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    if (msg.role == "user") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Surface(
                                color = p.elevatedSurface,
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(0.7.dp, p.hairline),
                                modifier = Modifier.padding(start = 42.dp),
                            ) {
                                Text(
                                    text = msg.content,
                                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                                    color = p.primaryText,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                )
                            }
                        }
                    } else {
                        DeskAssistantMessage(
                            message = msg,
                            steps = remember(msg.stepsJson) { decodeSteps(msg.stepsJson) },
                            sources = remember(msg.sourcesJson) { decodeSources(msg.sourcesJson) },
                            webViewManager = webViewManager,
                            onExpandTab = { tabId -> onOpenTabByIdFullScreen(tabId) },
                            onOpenSource = onOpenSourceUrl,
                        )
                    }
                }
            }
        }

        // 2. Soft top vertical vignette scrim so chat fades smoothly underneath header
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(104.dp)
                .background(
                    Brush.verticalGradient(
                        0.0f to p.background,
                        0.55f to p.background.copy(alpha = 0.88f),
                        1.0f to Color.Transparent,
                    ),
                ),
        )

        // 3. Strict minimal top bar: [←]    Desk    [+] [n]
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

            // Left: circular Back button
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(btnSize)
                    .springyPressScale(backInteraction, pressedScale = 0.92f)
                    .clip(CircleShape)
                    .background(p.elevatedSurface)
                    .border(1.dp, p.hairline, CircleShape)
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

            // Center: Desk title strictly center-aligned
            Text(
                text = "Desk",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 26.sp,
                letterSpacing = (-0.4).sp,
                color = p.primaryText,
                modifier = Modifier.align(Alignment.Center),
            )

            // Right: ONLY [+] and [n] matching circles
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
                        .border(1.dp, p.hairline, CircleShape)
                        .clickable(
                            interactionSource = newInteraction,
                            indication = ripple(bounded = true),
                            onClick = onNewChat,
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
                        .border(1.dp, p.hairline, CircleShape)
                        .clickable(
                            interactionSource = tabInteraction,
                            indication = ripple(bounded = true),
                            onClick = { showTabsSheet = true },
                        )
                        .semantics { contentDescription = "Open tabs" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tabs.size.toString(),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        ),
                        color = p.primaryText,
                    )
                }
            }
        }

        // 4. Bottom soft vignette + Floating input box matched to Main Command composer
        val density = LocalDensity.current
        val navBottomPx = WindowInsets.navigationBars.getBottom(density)
        val imeBottomPx = WindowInsets.ime.getBottom(density)
        val bottomFadeHeight = with(density) { (maxOf(navBottomPx, imeBottomPx) + 86.dp.roundToPx()).toDp() }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(bottomFadeHeight.coerceAtMost(120.dp))
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.55f to p.background.copy(alpha = 0.85f),
                        1.0f to p.background,
                    ),
                ),
        )

        val composerShape = RoundedCornerShape(28.dp)
        val canSend = isTurnRunning || input.isNotBlank()
        Surface(
            color = p.elevatedSurface,
            shape = composerShape,
            border = BorderStroke(0.65.dp, if (p.isDark) p.hairline else p.border),
            shadowElevation = 0.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = MimoreSpacing.screenMargin)
                .padding(bottom = 12.dp)
                .mimoreSoftShadow(
                    shape = composerShape,
                    elevation = if (p.isDark) 3.dp else 8.dp,
                    isDark = p.isDark,
                    tint = p.primaryText,
                ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (input.isEmpty()) {
                        Text(
                            text = "Ask Desk to browse, compare, or track…",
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
                        maxLines = 5,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = p.primaryText,
                            fontSize = 15.5.sp,
                            lineHeight = 22.sp,
                        ),
                        cursorBrush = SolidColor(p.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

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
                        .background(
                            when {
                                isTurnRunning -> p.danger
                                canSend -> p.accent
                                else -> p.secondaryBackground
                            },
                        )
                        .clickable(enabled = canSend) {
                            if (isTurnRunning) {
                                onStopTurn()
                            } else {
                                val text = input.trim()
                                input = ""
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSendPrompt(text)
                            }
                        }
                        .semantics { contentDescription = if (isTurnRunning) "Stop" else "Send" },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isTurnRunning) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(p.onAccent),
                        )
                    } else {
                        ArrowUpwardIcon(
                            tint = if (canSend) p.onAccent else p.mutedText,
                            size = 16.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeskAssistantMessage(
    message: DeskMessageEntity,
    steps: List<DeskStepRecord>,
    sources: List<DeskSourceLink>,
    webViewManager: DeskWebViewManager,
    onExpandTab: (Long) -> Unit,
    onOpenSource: (String) -> Unit,
) {
    val p = MimoreTheme.palette
    // Auto-expand while actively running; auto-collapse cleanly when final reply lands.
    var stepsExpanded by remember(message.id, message.isRunning) { mutableStateOf(message.isRunning) }
    var previewExpanded by remember(message.id, message.isRunning) { mutableStateOf(message.isRunning) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 360f)),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Collapsible Steps / Thinking header + Inline Live Browser Window
        if (message.isRunning || steps.isNotEmpty() || message.activeTabId != null) {
            Surface(
                color = p.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(0.7.dp, p.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                stepsExpanded = !stepsExpanded
                                if (message.activeTabId != null) {
                                    previewExpanded = !previewExpanded
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (message.isRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.6.dp,
                                color = p.accent,
                            )
                        } else {
                            DeskIcon(tint = p.secondaryText, size = 15.dp)
                        }
                        val headerText = when {
                            message.isRunning -> message.statusLine.ifBlank { "Working…" }
                            message.statusLine.isNotBlank() -> message.statusLine
                            steps.isNotEmpty() -> "Checked ${steps.size} ${if (steps.size == 1) "step" else "steps"}"
                            else -> "Browser session"
                        }
                        Text(
                            text = headerText,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = if (message.pauseReason != null) p.warning else p.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (stepsExpanded) "⌃" else "⌄",
                            color = p.mutedText,
                            fontSize = 14.sp,
                        )
                    }

                    // Inline Live Browser Window (~210dp, clipped, non-scroll-trapping)
                    val tabId = message.activeTabId
                    AnimatedVisibility(
                        visible = tabId != null && (message.isRunning || previewExpanded || message.pauseReason != null),
                        enter = expandVertically(),
                        exit = shrinkVertically(),
                    ) {
                        if (tabId != null) {
                            val wvController = remember(tabId) { webViewManager.getOrCreate(tabId) }
                            val webView = remember(tabId) { wvController.ensureWebView() }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(210.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clipToBounds()
                                    .border(0.6.dp, p.hairline, RoundedCornerShape(12.dp)),
                            ) {
                                AndroidView(
                                    factory = {
                                        (webView.parent as? ViewGroup)?.removeView(webView)
                                        // Disable direct touch/scroll interception so vertical chat scrolling never gets trapped.
                                        webView.setOnTouchListener { v, _ ->
                                            v.parent?.requestDisallowInterceptTouchEvent(false)
                                            true
                                        }
                                        webView
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                DisposableEffect(tabId) {
                                    onDispose {
                                        webView.setOnTouchListener(null)
                                        (webView.parent as? ViewGroup)?.removeView(webView)
                                    }
                                }
                                Surface(
                                    color = p.elevatedSurface.copy(alpha = 0.94f),
                                    shape = CircleShape,
                                    border = BorderStroke(0.6.dp, p.hairline),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(8.dp)
                                        .clickable { onExpandTab(tabId) },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = "Expand",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = p.primaryText,
                                        )
                                        NorthEastArrowIcon(tint = p.secondaryText, size = 10.dp)
                                    }
                                }
                            }
                        }
                    }

                    // Step-by-step log
                    AnimatedVisibility(visible = stepsExpanded && steps.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            steps.forEach { st ->
                                Text(
                                    text = "• ${st.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.mutedText,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Final conversational reply
        if (message.content.isNotBlank()) {
            Text(
                text = message.content,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                color = if (message.pauseReason != null) p.warning else p.primaryText,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }

        // Clickable source pills
        if (sources.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                sources.forEach { src ->
                    Surface(
                        color = p.surface,
                        shape = CircleShape,
                        border = BorderStroke(0.7.dp, p.hairline),
                        modifier = Modifier.clickable { onOpenSource(src.url) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = src.title.ifBlank { DeskUrlHelper.extractDomain(src.url) },
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = p.secondaryText,
                                maxLines = 1,
                            )
                            NorthEastArrowIcon(tint = p.mutedText, size = 10.dp)
                        }
                    }
                }
            }
        }
    }
}
