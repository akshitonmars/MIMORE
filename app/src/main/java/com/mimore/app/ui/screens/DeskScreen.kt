package com.mimore.app.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.DeskMessageEntity
import com.mimore.app.desk.DeskLiveFrame
import com.mimore.app.desk.DeskSourceLink
import com.mimore.app.desk.DeskStepRecord
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.desk.DeskVisitedTab
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.DeskIcon
import com.mimore.app.ui.components.MicOutlineIcon
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.components.mimoreSoftShadow
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pure Chat-First "Desk" workspace powered by server-side Cloudflare Browser Run:
 * - Strict minimal top bar with soft vertical vignette: [←]   Desk   [+] (n)
 * - Continuous multi-turn conversation thread with collapsible Activity Cards
 * - Lightweight Live Screenshot Monitor (compressed JPEG crossfade, zero WebView leaks)
 * - 1-tap Chrome Custom Tab / external browser handoff for visited tabs, sources, & login/CAPTCHA
 * - Floating bottom input bar matched to the main Command composer
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeskScreen(
    messages: List<DeskMessageEntity>,
    visitedTabs: List<DeskVisitedTab>,
    liveFrames: Map<Long, DeskLiveFrame>,
    isTurnRunning: Boolean,
    decodeSteps: (String) -> List<DeskStepRecord>,
    decodeSources: (String) -> List<DeskSourceLink>,
    onBack: () -> Unit,
    onNewChat: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopTurn: () -> Unit,
    onOpenExternalUrl: (String) -> Unit,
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
                    text = "Visited pages (${visitedTabs.size})",
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 22.sp,
                    color = p.primaryText,
                )
                if (visitedTabs.isEmpty()) {
                    Text(
                        text = "No pages visited in this chat yet. Ask Desk to look something up to stream live previews.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                    )
                } else {
                    visitedTabs.forEach { tab ->
                        Surface(
                            color = p.surface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(0.7.dp, p.hairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showTabsSheet = false
                                    onOpenExternalUrl(tab.url)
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
                                NorthEastArrowIcon(tint = p.mutedText, size = 13.dp)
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
                            text = "Browse, compare prices, or check live pages — streamed right inside one chat.",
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
                        val liveFrame = liveFrames[msg.id]
                        DeskAssistantMessage(
                            message = msg,
                            liveFrame = liveFrame,
                            steps = remember(msg.stepsJson) { decodeSteps(msg.stepsJson) },
                            sources = remember(msg.sourcesJson) { decodeSources(msg.sourcesJson) },
                            onOpenExternalUrl = onOpenExternalUrl,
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

        // 3. Strict minimal top bar: [←]    Desk    [+] (n)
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

            // Right: ONLY [+] and (n) matching circles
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
    liveFrame: DeskLiveFrame?,
    steps: List<DeskStepRecord>,
    sources: List<DeskSourceLink>,
    onOpenExternalUrl: (String) -> Unit,
) {
    val p = MimoreTheme.palette
    val frameBase64 = liveFrame?.screenshotBase64?.takeIf { it.isNotBlank() }
        ?: message.lastFrameBase64?.takeIf { it.isNotBlank() }
    val frameUrl = liveFrame?.url?.takeIf { it.isNotBlank() } ?: message.lastFrameUrl
    val hasFrame = !frameBase64.isNullOrBlank()
    val hasActivity = message.isRunning || steps.isNotEmpty() || hasFrame

    // Auto-expand while streaming; smoothly auto-collapse when event: done lands.
    var cardExpanded by remember(message.id, message.isRunning) { mutableStateOf(message.isRunning) }

    val decodedBitmap by produceState<Bitmap?>(initialValue = null, key1 = frameBase64) {
        if (frameBase64.isNullOrBlank()) {
            value = null
        } else {
            value = withContext(Dispatchers.Default) { decodeBase64Bitmap(frameBase64) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 360f)),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Collapsible Activity Card (Steps header + Live Screenshot Monitor)
        if (hasActivity) {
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
                            .clickable { cardExpanded = !cardExpanded },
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
                        val headerText = remember(message.isRunning, message.statusLine, steps) {
                            when {
                                message.isRunning -> message.statusLine.ifBlank { "Working…" }
                                message.statusLine.isNotBlank() -> message.statusLine
                                else -> {
                                    val pages = steps.map { it.url }.filter { it.startsWith("http", true) }.distinct().size
                                    if (pages > 0) "Browsed $pages ${if (pages == 1) "page" else "pages"} · ${steps.size} ${if (steps.size == 1) "step" else "steps"}"
                                    else "Checked ${steps.size} ${if (steps.size == 1) "step" else "steps"}"
                                }
                            }
                        }
                        Text(
                            text = headerText,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = if (message.handoffUrl != null) p.warning else p.secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (cardExpanded) "⌃" else "⌄",
                            color = p.mutedText,
                            fontSize = 14.sp,
                        )
                    }

                    // Live Screenshot Monitor (~210dp, rounded, clipped, smooth Crossfade)
                    AnimatedVisibility(
                        visible = hasFrame && (cardExpanded || message.isRunning || message.handoffUrl != null),
                        enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                        exit = shrinkVertically(tween(220)) + fadeOut(tween(150)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(210.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(p.secondaryBackground)
                                .border(0.6.dp, p.hairline, RoundedCornerShape(12.dp))
                                .clickable(enabled = frameUrl.startsWith("http", ignoreCase = true)) {
                                    onOpenExternalUrl(frameUrl)
                                },
                        ) {
                            Crossfade(
                                targetState = decodedBitmap,
                                animationSpec = tween(durationMillis = 260),
                                label = "desk_live_frame",
                            ) { bmp ->
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = DeskUrlHelper.extractDomain(frameUrl),
                                        contentScale = ContentScale.Crop,
                                        alignment = Alignment.TopCenter,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        if (message.isRunning) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.dp,
                                                color = p.mutedText,
                                            )
                                        }
                                    }
                                }
                            }

                            // Subtle domain pill in the corner
                            if (frameUrl.isNotBlank()) {
                                Surface(
                                    color = p.elevatedSurface.copy(alpha = 0.92f),
                                    shape = CircleShape,
                                    border = BorderStroke(0.6.dp, p.hairline),
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (message.isRunning) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(p.success),
                                            )
                                        }
                                        Text(
                                            text = DeskUrlHelper.extractDomain(frameUrl),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 11.sp,
                                            ),
                                            color = p.primaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        NorthEastArrowIcon(tint = p.mutedText, size = 9.dp)
                                    }
                                }
                            }
                        }
                    }

                    // Collapsible step-by-step log
                    AnimatedVisibility(visible = cardExpanded && steps.isNotEmpty()) {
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

        // 1-tap login / CAPTCHA browser handoff CTA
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

        // Final conversational markdown reply (suppress duplicate handoff text when the banner is shown)
        if (message.content.isNotBlank() && handoffUrl.isNullOrBlank()) {
            DeskMarkdownText(
                markdown = message.content,
                textColor = p.primaryText,
                accentColor = p.accent,
                codeBgColor = p.secondaryBackground,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }

        // Clickable source pills (omit duplicate link chip pointing at the handoff URL/domain)
        val visibleSources = remember(sources, handoffUrl) {
            if (handoffUrl.isNullOrBlank()) {
                sources
            } else {
                val handoffHost = DeskUrlHelper.extractDomain(handoffUrl).lowercase()
                sources.filterNot { src ->
                    src.url.equals(handoffUrl, ignoreCase = true) ||
                        DeskUrlHelper.extractDomain(src.url).lowercase() == handoffHost
                }
            }
        }
        if (visibleSources.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                visibleSources.forEach { src ->
                    Surface(
                        color = p.surface,
                        shape = CircleShape,
                        border = BorderStroke(0.7.dp, p.hairline),
                        modifier = Modifier.clickable { onOpenExternalUrl(src.url) },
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

private fun decodeBase64Bitmap(rawBase64: String): Bitmap? = runCatching {
    val clean = rawBase64.substringAfter(',', rawBase64)
    val bytes = Base64.decode(clean, Base64.DEFAULT)
    if (bytes.isEmpty()) return@runCatching null
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()

@Composable
private fun DeskMarkdownText(
    markdown: String,
    textColor: Color,
    accentColor: Color,
    codeBgColor: Color,
    modifier: Modifier = Modifier,
) {
    val lines = remember(markdown) { markdown.replace("\r\n", "\n").split('\n') }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        lines.forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                Spacer(Modifier.height(2.dp))
                return@forEach
            }
            when {
                trimmed.startsWith("### ") || trimmed.startsWith("## ") || trimmed.startsWith("# ") -> {
                    val heading = trimmed.trimStart('#').trim()
                    Text(
                        text = formatInlineMarkdown(heading, accentColor, codeBgColor),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 21.sp,
                        ),
                        color = textColor,
                    )
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    val item = trimmed.drop(2).trim()
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            color = accentColor,
                        )
                        Text(
                            text = formatInlineMarkdown(item, accentColor, codeBgColor),
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                            color = textColor,
                        )
                    }
                }
                else -> {
                    Text(
                        text = formatInlineMarkdown(trimmed, accentColor, codeBgColor),
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                        color = textColor,
                    )
                }
            }
        }
    }
}

private fun formatInlineMarkdown(
    text: String,
    accentColor: Color,
    codeBgColor: Color,
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    val startIdx = length
                    append(text.substring(i + 2, end))
                    addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), startIdx, length)
                    i = end + 2
                } else {
                    append('*')
                    i += 1
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    val startIdx = length
                    append(text.substring(i + 1, end))
                    addStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBgColor,
                            fontSize = 12.5.sp,
                        ),
                        startIdx,
                        length,
                    )
                    i = end + 1
                } else {
                    append('`')
                    i += 1
                }
            }
            text[i] == '[' -> {
                val closeBracket = text.indexOf("](", i + 1)
                val closeParen = if (closeBracket > 0) text.indexOf(')', closeBracket + 2) else -1
                if (closeBracket > i + 1 && closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    val startIdx = length
                    append(label)
                    addStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Medium), startIdx, length)
                    i = closeParen + 1
                } else {
                    append('[')
                    i += 1
                }
            }
            else -> {
                append(text[i])
                i += 1
            }
        }
    }
}
