package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.auth.UserSession
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.context.ContextPulseState
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.ContextDualPulseMark
import com.mimore.app.ui.components.MicOutlineIcon
import com.mimore.app.ui.components.contextSageInk
import com.mimore.app.ui.components.UserAvatar
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreBreathingDot
import com.mimore.app.ui.components.MimoreClockIcon
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreDiamondGemIcon
import com.mimore.app.ui.components.MimoreFolderIcon
import com.mimore.app.ui.components.MimoreImageIcon
import com.mimore.app.ui.components.MimoreMenuHistoryIcon
import com.mimore.app.ui.components.MimorePinIcon
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimorePromoBanner
import com.mimore.app.ui.components.MimoreSearchIcon
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreTagIcon
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.components.mimoreSoftShadow
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.viewmodel.TaskSessionUi
import com.mimore.app.ui.viewmodel.UsageLimitNotice
import com.mimore.app.web.WebAnswerResponse
import com.mimore.app.web.ui.MimoreLiveInfoCard
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

internal data class SuggestedActionItem(
    val label: String,
    val prompt: String,
    val kind: String,
)

private val CURATED_SUGGESTIONS = listOf(
    SuggestedActionItem(label = "Find a PDF", prompt = "Find my latest PDF in Downloads", kind = "folder"),
    SuggestedActionItem(label = "Compare prices", prompt = "Compare milk prices on Blinkit and Zepto", kind = "price"),
    SuggestedActionItem(label = "Play music", prompt = "Play chill music on YouTube", kind = "search"),
    SuggestedActionItem(label = "Navigate nearby", prompt = "Find coffee shops nearby on Maps", kind = "pin"),
    SuggestedActionItem(label = "Share a file", prompt = "Find my latest screenshot and share on WhatsApp", kind = "image"),
    SuggestedActionItem(label = "Set an alarm", prompt = "Set an alarm for 7 AM", kind = "search"),
    SuggestedActionItem(label = "Wi-Fi settings", prompt = "Open Wi-Fi settings", kind = "search"),
)

private fun normalizeCommandKey(raw: String): String =
    raw.trim()
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")
        .trimEnd('.', '!', '?', ',', ';', ':')

private fun classifyCommandKind(normalized: String): String = when {
    listOf("file", "download", "pdf", "document", "receipt", "screenshot").any { normalized.contains(it) } -> "folder"
    listOf("compare", "price", "cost", "cheaper", "deal", "milk", "bread", "blinkit", "zepto").any { normalized.contains(it) } -> "price"
    listOf("share", "send", "whatsapp", "message").any { normalized.contains(it) } -> "image"
    listOf("map", "nearby", "location", "route", "restaurant", "coffee", "navigate").any { normalized.contains(it) } -> "pin"
    else -> "search"
}

private fun conciseTopicLabel(prompt: String, kind: String): String? {
    val norm = normalizeCommandKey(prompt)
    return when {
        norm.contains("pdf") -> "Find a PDF"
        norm.contains("screenshot") -> "Latest screenshot"
        norm.contains("ticket") -> "Train tickets"
        norm.contains("alarm") -> "Set an alarm"
        norm.contains("timer") -> "Set a timer"
        norm.contains("wi-fi") || norm.contains("wifi") -> "Wi-Fi settings"
        norm.contains("bluetooth") -> "Bluetooth"
        norm.contains("weather") -> "Check weather"
        norm.contains("youtube") && (norm.contains("play") || norm.contains("music") || norm.contains("song")) -> "Play on YouTube"
        norm.contains("spotify") -> "Play on Spotify"
        norm.contains("whatsapp") -> "WhatsApp chat"
        norm.contains("zomato") -> "Order on Zomato"
        norm.contains("swiggy") -> "Order on Swiggy"
        norm.contains("blinkit") -> "Shop on Blinkit"
        norm.contains("zepto") -> "Shop on Zepto"
        norm.contains("amazon") -> "Shop on Amazon"
        norm.contains("flipkart") -> "Shop on Flipkart"
        norm.contains("map") || norm.contains("navigate") || norm.contains("directions") -> "Navigate nearby"
        kind == "folder" -> "Find a file"
        kind == "price" -> "Compare prices"
        kind == "image" -> "Share a file"
        kind == "pin" -> "Explore nearby"
        else -> null
    }
}

/**
 * Builds concise 2–3 word suggestion pills that are ALWAYS distinct from [visibleRecents].
 * Never truncates full sentences with ellipses.
 */
internal fun buildDistinctSuggestedActions(
    allSessions: List<TaskSessionUi>,
    visibleRecents: List<TaskSessionUi>,
    maxCount: Int = 4,
): List<SuggestedActionItem> {
    val recentKeys = visibleRecents.map { normalizeCommandKey(it.goal) }.toSet()
    val recentLabels = visibleRecents.mapNotNull {
        val norm = normalizeCommandKey(it.goal)
        conciseTopicLabel(it.goal, classifyCommandKind(norm))?.lowercase(Locale.ROOT)
    }.toSet()
    val recentWords = recentKeys.flatMap { it.split(' ') }.filter { it.length >= 4 }.toSet()

    val usedLabels = LinkedHashSet<String>()
    val usedPrompts = LinkedHashSet<String>()
    val result = mutableListOf<SuggestedActionItem>()

    fun tryAdd(item: SuggestedActionItem) {
        if (result.size >= maxCount) return
        val promptKey = normalizeCommandKey(item.prompt)
        val labelKey = item.label.trim().lowercase(Locale.ROOT)
        if (promptKey in recentKeys || promptKey in usedPrompts) return
        if (labelKey in recentLabels || labelKey in usedLabels) return
        // Avoid echoing the same core subject word from any visible recent task.
        val labelWords = labelKey.split(' ').filter { it.length >= 4 }
        if (labelWords.any { it in recentWords }) return
        usedLabels += labelKey
        usedPrompts += promptKey
        result += item
    }

    // 1. Prefer concise topic pills derived from older (non-visible) history entries.
    allSessions
        .sortedByDescending { it.startedAtMs }
        .forEach { session ->
            val prompt = session.goal.trim()
            if (prompt.isBlank()) return@forEach
            val norm = normalizeCommandKey(prompt)
            if (norm in recentKeys) return@forEach
            val kind = classifyCommandKind(norm)
            val label = conciseTopicLabel(prompt, kind) ?: return@forEach
            tryAdd(SuggestedActionItem(label = label, prompt = prompt, kind = kind))
        }

    // 2. Fill remaining slots from curated concise suggestions guaranteed distinct from recents.
    CURATED_SUGGESTIONS.forEach { tryAdd(it) }

    return result
}

@Composable
fun CommandScreen(
    goalInput: String,
    agentState: AgentRuntimeState,
    preferences: AppPreferencesState,
    currentUser: UserSession? = null,
    recentSessions: List<TaskSessionUi>,
    usageSnapshot: UsageSnapshot,
    usageLoading: Boolean = false,
    usageLimitNotice: UsageLimitNotice?,
    liveWebAnswer: WebAnswerResponse? = null,
    liveWebLoading: Boolean = false,
    onOpenUrlInBrowser: (String) -> Unit = {},
    onDismissLiveWebAnswer: () -> Unit = {},
    onGoalChange: (String) -> Unit,
    onToggleMemory: (Boolean) -> Unit,
    onRunGoal: (String?) -> Unit,
    onKillSwitch: () -> Unit,
    onConfirmLevel3: (Boolean) -> Unit,
    onDismissResult: () -> Unit,
    onOpenSummaryTarget: (SummaryCard) -> Unit,
    onSaveToLibrary: (String, List<SummaryCard>) -> Unit,
    onOpenHistoryDrawer: () -> Unit,
    onOpenTaskDetail: (TaskSessionUi) -> Unit,
    onOpenProfile: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenPro: () -> Unit,
    onDismissProBanner: () -> Unit,
    onDismissUsageLimit: () -> Unit,
    onOpenVoiceAssist: () -> Unit,
    onOpenContext: () -> Unit = {},
    bottomOverlayDp: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var isComposerFocused by remember { mutableStateOf(false) }
    val isRunning = agentState is AgentRuntimeState.Running || agentState is AgentRuntimeState.WaitingConfirmation

    LaunchedEffect(agentState) {
        if (agentState is AgentRuntimeState.Cancelled) {
            delay(3000L)
            onDismissResult()
        }
    }

    val visibleRecents = remember(recentSessions) {
        recentSessions
            .filter { !it.goal.startsWith("VIP Notification", ignoreCase = true) }
            .sortedByDescending { it.startedAtMs }
            .distinctBy { normalizeCommandKey(it.goal) }
            .take(3)
    }

    val heroGreeting = remember {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        when (hour) {
            in 5..11 -> "Good morning."
            in 12..16 -> "Good afternoon."
            in 17..21 -> "Good evening."
            else -> "Up late?"
        }
    }
    val heroSubtitles = remember {
        listOf(
            "What should we handle on your phone?",
            "One thought is enough. Just ask.",
            "Find it, compare it, send it.",
            "Your phone, ready when you are.",
        )
    }
    var heroSubtitleIndex by remember { mutableIntStateOf(0) }
    var quickSettingsExpanded by remember { mutableStateOf(false) }
    val suggestedActions = remember(recentSessions, visibleRecents) {
        buildDistinctSuggestedActions(
            allSessions = recentSessions,
            visibleRecents = visibleRecents,
        )
    }

    LaunchedEffect(heroSubtitles) {
        while (true) {
            delay(4200L)
            heroSubtitleIndex = (heroSubtitleIndex + 1) % heroSubtitles.size
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (isComposerFocused) focusManager.clearFocus()
            },
    ) {
        // Unified 3-circle top header aligned with bottom composer margins & mathematically centered wordmark
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = MimoreSpacing.screenMargin),
        ) {
            val headerBtnSize = 40.dp
            val headerBorderColor = p.hairline
            val headerFillColor = p.elevatedSurface

            // Left Circle (Menu)
            val menuInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(headerBtnSize)
                    .springyPressScale(menuInteraction, pressedScale = 0.92f)
                    .clip(CircleShape)
                    .background(headerFillColor)
                    .border(1.dp, headerBorderColor, CircleShape)
                    .clickable(
                        interactionSource = menuInteraction,
                        indication = ripple(bounded = true),
                        onClick = {
                            keyboardController?.hide()
                            focusManager.clearFocus(force = true)
                            onOpenHistoryDrawer()
                        },
                    )
                    .semantics { contentDescription = "Open history" },
                contentAlignment = Alignment.Center,
            ) {
                MimoreMenuHistoryIcon(tint = p.primaryText, size = 18.dp)
            }

            // True screen-centered wordmark scaled down ~12% (30.sp -> 26.5.sp)
            Text(
                text = "Mimore",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 26.5.sp,
                letterSpacing = (-0.4).sp,
                color = p.primaryText,
                modifier = Modifier.align(Alignment.Center),
            )

            // Right Cluster: Upgrade Diamond Circle + Profile Avatar Circle (identical outer shells)
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val upgradeInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(headerBtnSize)
                        .springyPressScale(upgradeInteraction, pressedScale = 0.92f)
                        .clip(CircleShape)
                        .background(headerFillColor)
                        .border(1.dp, headerBorderColor, CircleShape)
                        .clickable(
                            interactionSource = upgradeInteraction,
                            indication = ripple(bounded = true),
                            onClick = onOpenPro,
                        )
                        .semantics { contentDescription = "Upgrade" },
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreDiamondGemIcon(
                        tint = p.success,
                        size = 18.dp,
                    )
                }

                Box(
                    modifier = Modifier.semantics { contentDescription = "Open profile" },
                    contentAlignment = Alignment.Center,
                ) {
                    UserAvatar(
                        user = currentUser,
                        size = headerBtnSize,
                        backgroundColor = headerFillColor,
                        borderWidth = 1.dp,
                        borderColor = headerBorderColor,
                        onClick = onOpenProfile,
                    )
                }
            }
        }

        // Main scrollable workspace — layout stays stable on focus so IME glides smoothly
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(modifier = Modifier.weight(0.65f).height(20.dp))

            // Calm centred hero with orange porcupine mark (no circle behind logo)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MimoreSpacing.screenMargin)
                    .padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = heroGreeting,
                    fontFamily = NewsreaderFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 34.sp,
                    lineHeight = 40.sp,
                    letterSpacing = (-0.6).sp,
                    color = p.primaryText,
                    textAlign = TextAlign.Center,
                )

                // Fixed-height slot eliminates vertical jump/glitch when subtitles swap
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    AnimatedContent(
                        targetState = heroSubtitles[heroSubtitleIndex],
                        transitionSpec = {
                            (fadeIn(tween(380)) + slideInVertically(tween(380)) { 10 })
                                .togetherWith(fadeOut(tween(240)) + slideOutVertically(tween(240)) { -8 })
                        },
                        label = "hero_subheading",
                    ) { subtitle ->
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = p.secondaryText,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // Quiet tactile Pro waitlist notice
            AnimatedVisibility(
                visible = !preferences.proBannerDismissed &&
                    agentState is AgentRuntimeState.Idle &&
                    usageLimitNotice == null,
                enter = fadeIn(tween(180)) + expandVertically(tween(180)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(140)),
            ) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = MimoreSpacing.screenMargin)
                        .padding(top = 8.dp, bottom = 10.dp),
                ) {
                    MimorePromoBanner(
                        title = "Mimore Pro waitlist is open",
                        subtitle = "Higher hourly and daily task limits when it launches.",
                        ctaLabel = "Join",
                        onExplore = onOpenPro,
                        onDismiss = onDismissProBanner,
                    )
                }
            }

            // Usage limit banner
            AnimatedVisibility(
                visible = usageLimitNotice != null,
                enter = fadeIn(tween(200)) + expandVertically(tween(200)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(160)),
            ) {
                val notice = usageLimitNotice
                if (notice != null) {
                    val resetTimeText = notice.nextEligibleAtMs?.let { UsagePolicy.formatClockTime(it) }
                    Surface(
                        color = p.warningSubtle,
                        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MimoreSpacing.screenMargin, vertical = 6.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Free limit reached",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.primaryText,
                                )
                                Text(
                                    text = "Dismiss",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = p.secondaryText,
                                    modifier = Modifier
                                        .clickable(onClick = onDismissUsageLimit)
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                            Text(
                                text = notice.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = p.secondaryText,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Text(
                                    text = if (resetTimeText != null) "Usage · next at $resetTimeText" else "View usage",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.accent,
                                    modifier = Modifier
                                        .clickable(onClick = onOpenUsage)
                                        .padding(vertical = 2.dp),
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .clickable(onClick = onOpenPro)
                                        .padding(vertical = 2.dp),
                                ) {
                                    MimoreDiamondGemIcon(tint = p.success, size = 13.dp)
                                    Text(
                                        text = "Mimore Pro",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                        color = p.success,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Live Web-Info / Weather card (runs without AccessibilityService)
            AnimatedVisibility(
                visible = liveWebLoading || liveWebAnswer != null,
                enter = fadeIn(tween(200)) + expandVertically(tween(200)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(150)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MimoreSpacing.screenMargin, vertical = 6.dp),
                ) {
                    val ans = liveWebAnswer
                    if (ans != null) {
                        MimoreLiveInfoCard(
                            answer = ans,
                            onOpenUrl = onOpenUrlInBrowser,
                            onDismiss = onDismissLiveWebAnswer,
                        )
                    } else if (liveWebLoading) {
                        Surface(
                            color = p.surface,
                            shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Looking that up…",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.secondaryText,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        }
                    }
                }
            }

            // Cancelled notice
            AnimatedVisibility(
                visible = agentState is AgentRuntimeState.Cancelled,
                enter = fadeIn(tween(180)) + expandVertically(tween(180)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(160)),
            ) {
                val msg = (agentState as? AgentRuntimeState.Cancelled)?.message.orEmpty()
                Surface(
                    color = p.secondaryBackground,
                    shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MimoreSpacing.screenMargin, vertical = 6.dp),
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    )
                }
            }

            // Live execution / result card
            AnimatedVisibility(
                visible = agentState !is AgentRuntimeState.Idle && agentState !is AgentRuntimeState.Cancelled,
                enter = fadeIn(tween(220)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                exit = fadeOut(tween(160)) + shrinkVertically(tween(160)),
            ) {
                Box(
                    modifier = Modifier.padding(
                        horizontal = MimoreSpacing.screenMargin,
                        vertical = 8.dp,
                    ),
                ) {
                    LiveCommandStatusCard(
                        state = agentState,
                        allowLibrarySave = preferences.allowLibraryCapture,
                        onKillSwitch = onKillSwitch,
                        onConfirm = { onConfirmLevel3(true) },
                        onCancel = { onConfirmLevel3(false) },
                        onOpenTarget = onOpenSummaryTarget,
                        onSaveToLibrary = onSaveToLibrary,
                        onDismiss = onDismissResult,
                        onViewTrace = onOpenHistoryDrawer,
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f).height(20.dp))

            // History suggestions are useful when idle; keep the focused composer clean.
            AnimatedVisibility(
                visible = !isComposerFocused,
                enter = fadeIn(tween(180)) + expandVertically(tween(180)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(140)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (visibleRecents.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = MimoreSpacing.screenMargin)
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Recent",
                                style = MaterialTheme.typography.labelMedium,
                                color = p.secondaryText,
                            )
                            Text(
                                text = if (usageLoading && !usageSnapshot.syncedWithServer) {
                                    "Syncing usage…"
                                } else if (usageSnapshot.syncedWithServer) {
                                    "${usageSnapshot.dailyRemaining} of ${usageSnapshot.dailyLimit} left today"
                                } else {
                                    "Usage unavailable"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = p.mutedText,
                                modifier = Modifier
                                    .clickable(onClick = onOpenUsage)
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }

                        val recentShape = RoundedCornerShape(MimoreSpacing.cardRadius)
                        Surface(
                            color = p.surface,
                            shape = recentShape,
                            border = BorderStroke(0.6.dp, if (p.isDark) p.hairline else p.border),
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = MimoreSpacing.screenMargin)
                                .mimoreSoftShadow(
                                    shape = recentShape,
                                    elevation = if (p.isDark) 1.dp else 4.dp,
                                    isDark = p.isDark,
                                    tint = p.primaryText,
                                ),
                        ) {
                            Column {
                                visibleRecents.forEachIndexed { idx, session ->
                                    RecentTaskRow(
                                        session = session,
                                        onClick = { onOpenTaskDetail(session) },
                                    )
                                    if (idx < visibleRecents.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            thickness = 0.6.dp,
                                            color = p.hairline,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = MimoreSpacing.screenMargin, vertical = 6.dp),
                    ) {
                        item(key = "context_handle_chat") {
                            val chipInteraction = remember { MutableInteractionSource() }
                            val sage = contextSageInk(p.isDark)
                            Surface(
                                color = p.surface,
                                shape = CircleShape,
                                border = BorderStroke(0.7.dp, sage.copy(alpha = 0.35f)),
                                shadowElevation = 0.dp,
                                modifier = Modifier
                                    .springyPressScale(chipInteraction, pressedScale = 0.95f)
                                    .mimoreSoftShadow(
                                        shape = CircleShape,
                                        elevation = if (p.isDark) 0.dp else 3.dp,
                                        isDark = p.isDark,
                                        tint = p.primaryText,
                                    )
                                    .clickable(
                                        interactionSource = chipInteraction,
                                        indication = null,
                                        onClick = {
                                            focusManager.clearFocus()
                                            onOpenContext()
                                        },
                                    ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ContextDualPulseMark(state = ContextPulseState.IDLE, size = 14.dp)
                                    Text(
                                        text = "Handle chat",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                        color = p.primaryText,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        items(suggestedActions, key = { "${it.label}:${it.prompt}" }) { item ->
                            SuggestionPill(
                                item = item,
                                onClick = {
                                    focusManager.clearFocus()
                                    onRunGoal(item.prompt)
                                },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

        }

        // ChatGPT-style morphing composer: crisp single-row pill <-> expanded 2-row card.
        // Single spring + custom Layout keeps the exact same BasicTextField alive so focus never drops
        // and eliminates competing layout/shadow passes that cause lag and clipping.
        val isExpanded = isComposerFocused || goalInput.isNotBlank()
        val expandProgress by animateFloatAsState(
            targetValue = if (isExpanded) 1f else 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 380f,
            ),
            label = "composer_morph",
        )
        val plusRotation by animateFloatAsState(
            targetValue = if (quickSettingsExpanded) 45f else 0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
            label = "composer_plus_rotation",
        )
        val plusBg by animateColorAsState(
            targetValue = if (quickSettingsExpanded) p.accentSubtle else p.secondaryBackground,
            animationSpec = tween(160),
            label = "composer_plus_bg",
        )
        val plusTint by animateColorAsState(
            targetValue = if (quickSettingsExpanded) p.accent else p.secondaryText,
            animationSpec = tween(160),
            label = "composer_plus_tint",
        )

        val canSubmit = isRunning || goalInput.isNotBlank()
        val sendBg by animateColorAsState(
            targetValue = when {
                isRunning -> p.danger
                canSubmit -> p.accent
                else -> p.secondaryBackground
            },
            animationSpec = tween(160),
            label = "composer_send_bg",
        )
        val sendTint by animateColorAsState(
            targetValue = if (canSubmit) p.onAccent else p.mutedText,
            animationSpec = tween(160),
            label = "composer_send_tint",
        )

        val addInteraction = remember { MutableInteractionSource() }
        val voiceInteraction = remember { MutableInteractionSource() }
        val sendInteraction = remember { MutableInteractionSource() }
        val collapseInteraction = remember { MutableInteractionSource() }
        val composerShape = RoundedCornerShape(28.dp)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = bottomOverlayDp)
                .padding(horizontal = MimoreSpacing.screenMargin)
                .padding(top = 6.dp, bottom = 10.dp),
        ) {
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
                        // Slot 0: single persistent BasicTextField (never recreated on focus change)
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (goalInput.isEmpty()) {
                                Text(
                                    text = "Ask Mimore…",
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
                                value = goalInput,
                                onValueChange = onGoalChange,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = FontWeight.Normal,
                                    color = p.primaryText,
                                    lineHeight = 22.sp,
                                ),
                                cursorBrush = SolidColor(p.accent),
                                singleLine = false,
                                maxLines = 5,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isComposerFocused = it.isFocused },
                            )
                        }

                        // Slot 1: + quick settings button & dropdown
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
                                        onClick = { quickSettingsExpanded = true },
                                    )
                                    .semantics { contentDescription = "Quick settings" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(modifier = Modifier.rotate(plusRotation)) {
                                    MimorePlusIcon(tint = plusTint, size = 15.dp)
                                }
                            }

                            DropdownMenu(
                                expanded = quickSettingsExpanded,
                                onDismissRequest = { quickSettingsExpanded = false },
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
                                    val isLibraryActive = preferences.allowLibraryCapture
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (isLibraryActive) p.accentSubtle.copy(alpha = 0.45f) else Color.Transparent)
                                            .clickable {
                                                quickSettingsExpanded = false
                                                onToggleMemory(!preferences.allowLibraryCapture)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(if (isLibraryActive) p.accentSubtle else p.surface),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            MimoreFolderIcon(
                                                tint = if (isLibraryActive) p.accent else p.secondaryText,
                                                size = 15.dp,
                                            )
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(1.dp),
                                        ) {
                                            Text(
                                                text = "Save to Library",
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = p.primaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = if (isLibraryActive) "Capturing task context" else "Keep runs out of Library",
                                                fontSize = 11.5.sp,
                                                color = p.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = if (isLibraryActive) "On" else "Off",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isLibraryActive) p.accent else p.mutedText,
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
                                            .padding(horizontal = 10.dp, vertical = 9.dp)
                                            .alpha(0.88f),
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
                                            MimoreTagIcon(
                                                tint = p.secondaryText,
                                                size = 15.dp,
                                            )
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(1.dp),
                                        ) {
                                            Text(
                                                text = "Model",
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = p.primaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "Automatic routing",
                                                fontSize = 11.5.sp,
                                                color = p.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = "Auto",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = p.secondaryText,
                                        )
                                    }
                                }
                            }
                        }

                        // Slot 2: mic + send controls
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
                                    .semantics { contentDescription = if (isRunning) "Stop task" else "Run command" }
                                    .clickable(
                                        interactionSource = sendInteraction,
                                        indication = null,
                                        enabled = canSubmit,
                                    ) {
                                        keyboardController?.hide()
                                        focusManager.clearFocus(force = true)
                                        if (isRunning) onKillSwitch() else onRunGoal(null)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Crossfade(
                                    targetState = isRunning,
                                    animationSpec = tween(150),
                                    label = "composer_send_icon",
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
                                        onGoalChange("")
                                        keyboardController?.hide()
                                        focusManager.clearFocus(force = true)
                                    },
                                )
                                .semantics { contentDescription = "Clear and close input" },
                            contentAlignment = Alignment.Center,
                        ) {
                            MimoreCloseIcon(tint = p.mutedText, size = 13.dp)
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
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentTaskRow(
    session: TaskSessionUi,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    val shortDate = remember(session.startedAtMs) {
        SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(session.startedAtMs))
    }
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .springyPressScale(interaction, pressedScale = 0.985f)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MimoreClockIcon(tint = p.mutedText, size = 15.dp)
        Text(
            text = session.goal,
            style = MaterialTheme.typography.bodyMedium,
            color = p.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = shortDate,
            style = MaterialTheme.typography.labelSmall,
            color = p.mutedText,
            maxLines = 1,
        )
        NorthEastArrowIcon(tint = p.mutedText, size = 13.dp)
    }
}

@Composable
private fun SuggestionPill(
    item: SuggestedActionItem,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    Surface(
        color = p.surface,
        shape = CircleShape,
        border = BorderStroke(0.6.dp, if (p.isDark) p.hairline else p.border),
        shadowElevation = 0.dp,
        modifier = Modifier
            .springyPressScale(interaction, pressedScale = 0.95f)
            .mimoreSoftShadow(
                shape = CircleShape,
                elevation = if (p.isDark) 0.dp else 3.dp,
                isDark = p.isDark,
                tint = p.primaryText,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (item.kind) {
                "search" -> MimoreSearchIcon(tint = p.accent, size = 13.dp)
                "price" -> MimoreTagIcon(tint = p.accent, size = 13.dp)
                "folder" -> MimoreFolderIcon(tint = p.accent, size = 13.dp)
                "image" -> MimoreImageIcon(tint = p.accent, size = 13.dp)
                else -> MimorePinIcon(tint = p.accent, size = 13.dp)
            }
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelMedium,
                color = p.secondaryText,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LiveCommandStatusCard(
    state: AgentRuntimeState,
    allowLibrarySave: Boolean,
    onKillSwitch: () -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onOpenTarget: (SummaryCard) -> Unit,
    onSaveToLibrary: (String, List<SummaryCard>) -> Unit,
    onDismiss: () -> Unit,
    onViewTrace: () -> Unit,
) {
    val p = MimoreTheme.palette
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
        color = p.surface,
        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
        shadowElevation = if (p.isDark) 2.dp else 3.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (state) {
                is AgentRuntimeState.Running -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            MimoreBreathingDot(color = p.accent, active = true)
                            Text(
                                text = "Step ${state.step} of ${state.maxSteps}",
                                style = MaterialTheme.typography.labelMedium,
                                color = p.secondaryText,
                            )
                        }
                        Text(
                            text = "Stop",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = p.danger,
                            modifier = Modifier
                                .clickable(onClick = onKillSwitch)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (state.step.toFloat() / state.maxSteps.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape),
                        color = p.accent,
                        trackColor = p.secondaryBackground,
                    )
                    Text(
                        text = state.lastThought.ifBlank { state.statusLabel },
                        style = MaterialTheme.typography.bodyMedium,
                        color = p.primaryText,
                    )
                }
                is AgentRuntimeState.WaitingConfirmation -> {
                    MimoreStatusBadge(label = "Needs confirmation", tone = MimoreBadgeTone.WARNING)
                    Text(
                        text = state.detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = p.primaryText,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MimoreSecondaryButton(
                            text = "Cancel",
                            onClick = onCancel,
                            modifier = Modifier.weight(1f),
                        )
                        MimorePrimaryButton(
                            text = "Confirm",
                            onClick = onConfirm,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is AgentRuntimeState.Completed -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MimoreStatusBadge(label = "Done", tone = MimoreBadgeTone.SUCCESS)
                        Text(
                            text = "History",
                            style = MaterialTheme.typography.labelMedium,
                            color = p.secondaryText,
                            modifier = Modifier
                                .clickable(onClick = onViewTrace)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        text = state.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = p.primaryText,
                    )
                    state.summaryCards.take(3).forEach { card ->
                        Surface(
                            color = p.secondaryBackground,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(card.title, style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                                    if (card.subtitle.isNotBlank()) {
                                        Text(card.subtitle, style = MaterialTheme.typography.bodySmall, color = p.secondaryText)
                                    }
                                    if (card.meta.isNotBlank()) {
                                        Text(card.meta, style = MaterialTheme.typography.labelSmall, color = p.accent)
                                    }
                                }
                                Text(
                                    text = card.actionLabel.ifBlank { "Open" },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.accent,
                                    modifier = Modifier
                                        .clickable { onOpenTarget(card) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (allowLibrarySave && state.summaryCards.isNotEmpty() && state.capturedCount == 0) {
                            Text(
                                text = "Save to Library",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = p.accent,
                                modifier = Modifier
                                    .clickable { onSaveToLibrary(state.goal, state.summaryCards) }
                                    .padding(vertical = 4.dp),
                            )
                        }
                        Text(
                            text = "Dismiss",
                            style = MaterialTheme.typography.labelMedium,
                            color = p.mutedText,
                            modifier = Modifier
                                .clickable(onClick = onDismiss)
                                .padding(vertical = 4.dp),
                        )
                    }
                }
                is AgentRuntimeState.PausedBlocked -> {
                    MimoreStatusBadge(label = "Blocked app", tone = MimoreBadgeTone.WARNING)
                    Text(text = state.message, style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                    Text(
                        text = "Paused on ${state.packageName.ifBlank { "protected app" }}. Nothing was sent.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                    )
                }
                is AgentRuntimeState.Failed -> {
                    MimoreStatusBadge(label = "Stopped", tone = MimoreBadgeTone.DANGER)
                    Text(text = state.message, style = MaterialTheme.typography.bodySmall, color = p.secondaryText)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            text = "View history",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = p.accent,
                            modifier = Modifier
                                .clickable(onClick = onViewTrace)
                                .padding(vertical = 4.dp),
                        )
                        Text(
                            text = "Dismiss",
                            style = MaterialTheme.typography.labelMedium,
                            color = p.mutedText,
                            modifier = Modifier
                                .clickable(onClick = onDismiss)
                                .padding(vertical = 4.dp),
                        )
                    }
                }
                else -> Unit
            }
        }
    }
}
