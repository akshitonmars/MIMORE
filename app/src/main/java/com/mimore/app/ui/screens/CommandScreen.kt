package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.MicOutlineIcon
import com.mimore.app.ui.components.MimoreAvatar
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreBreathingDot
import com.mimore.app.ui.components.MimoreClockIcon
import com.mimore.app.ui.components.MimoreFolderIcon
import com.mimore.app.ui.components.MimoreImageIcon
import com.mimore.app.ui.components.MimoreMenuHistoryIcon
import com.mimore.app.ui.components.MimorePinIcon
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimorePromoBanner
import com.mimore.app.ui.components.MimoreSearchIcon
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreTagIcon
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.viewmodel.TaskSessionUi
import com.mimore.app.ui.viewmodel.UsageLimitNotice
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class SuggestedActionItem(
    val label: String,
    val prompt: String,
    val kind: String,
)

private fun suggestedActionsFromHistory(sessions: List<TaskSessionUi>): List<SuggestedActionItem> =
    sessions.asSequence()
        .mapNotNull { session ->
            val prompt = session.goal.trim()
            if (prompt.isBlank()) return@mapNotNull null
            val normalized = prompt.lowercase(Locale.ROOT)
            val kind = when {
                listOf("file", "download", "pdf", "document", "receipt").any { keyword -> normalized.contains(keyword) } -> "folder"
                listOf("compare", "price", "cost", "cheaper", "deal").any { keyword -> normalized.contains(keyword) } -> "price"
                listOf("share", "send", "whatsapp", "message").any { keyword -> normalized.contains(keyword) } -> "image"
                listOf("map", "nearby", "location", "route", "restaurant", "coffee").any { keyword -> normalized.contains(keyword) } -> "pin"
                else -> "search"
            }
            val label = when (kind) {
                "folder" -> "Find a file"
                "price" -> "Compare prices"
                "image" -> "Share or message"
                "pin" -> "Explore nearby"
                else -> prompt.take(24).let { if (prompt.length > 24) "$it…" else it }
            }
            SuggestedActionItem(label = label, prompt = prompt, kind = kind)
        }
        .distinctBy { it.prompt.lowercase(Locale.ROOT) }
        .take(5)
        .toList()

@Composable
fun CommandScreen(
    goalInput: String,
    agentState: AgentRuntimeState,
    preferences: AppPreferencesState,
    recentSessions: List<TaskSessionUi>,
    usageSnapshot: UsageSnapshot,
    usageLimitNotice: UsageLimitNotice?,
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
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val focusManager = LocalFocusManager.current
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
            "One thought is enough. Mimore can take it from here.",
            "Find it, compare it, send it — just ask.",
            "Your phone, ready when you are.",
        )
    }
    var heroSubtitleIndex by remember { mutableIntStateOf(0) }
    var quickSettingsExpanded by remember { mutableStateOf(false) }
    val suggestedActions = remember(visibleRecents) {
        suggestedActionsFromHistory(visibleRecents)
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
        // Balanced top bar with mathematically centred Newsreader wordmark
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
        ) {
            val menuInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(44.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = "Open history" }
                    .springyPressScale(menuInteraction, pressedScale = 0.90f)
                    .clickable(
                        interactionSource = menuInteraction,
                        indication = null,
                        onClick = onOpenHistoryDrawer,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                MimoreMenuHistoryIcon(tint = p.primaryText, size = 20.dp)
            }

            Text(
                text = "Mimore",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 30.sp,
                letterSpacing = (-0.4).sp,
                color = p.primaryText,
                modifier = Modifier.align(Alignment.Center),
            )

            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(44.dp)
                    .semantics { contentDescription = "Open profile" },
                contentAlignment = Alignment.Center,
            ) {
                MimoreAvatar(
                    displayName = preferences.effectiveDisplayName,
                    photoUriOrUrl = preferences.profilePhotoUri.ifBlank { null },
                    size = 33.dp,
                    onClick = onOpenProfile,
                )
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

                Crossfade(
                    targetState = heroSubtitles[heroSubtitleIndex],
                    animationSpec = tween(320),
                    label = "hero_subheading",
                ) { subtitle ->
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = p.secondaryText,
                        textAlign = TextAlign.Center,
                    )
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
                                Text(
                                    text = "Mimore Pro",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = p.secondaryText,
                                    modifier = Modifier
                                        .clickable(onClick = onOpenPro)
                                        .padding(vertical = 2.dp),
                                )
                            }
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
                visible = !isComposerFocused && visibleRecents.isNotEmpty(),
                enter = fadeIn(tween(180)) + expandVertically(tween(180)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(140)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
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
                            text = "${usageSnapshot.dailyRemaining} of ${usageSnapshot.dailyLimit} left today",
                            style = MaterialTheme.typography.labelMedium,
                            color = p.mutedText,
                            modifier = Modifier
                                .clickable(onClick = onOpenUsage)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }

                    Surface(
                        color = p.surface,
                        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                        shadowElevation = if (p.isDark) 1.dp else 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MimoreSpacing.screenMargin),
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

                    if (suggestedActions.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = MimoreSpacing.screenMargin),
                        ) {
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
            }

            Spacer(Modifier.height(12.dp))

        }

        // Tactile elevated bottom composer — constant elevation & border width for 0-jank focus
        val borderColor by animateColorAsState(
            targetValue = if (isComposerFocused) p.accent.copy(alpha = 0.72f) else p.border,
            animationSpec = tween(150),
            label = "composer_border",
        )
        val sendInteraction = remember { MutableInteractionSource() }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 8.dp),
        ) {
            Surface(
                color = p.elevatedSurface,
                shape = RoundedCornerShape(24.dp),
                border = BorderStroke(0.9.dp, borderColor),
                shadowElevation = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 12.dp, top = 13.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 4.dp),
                        ) {
                            if (goalInput.isEmpty()) {
                                Text(
                                    text = "Ask Mimore to do something…",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = p.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = goalInput,
                                onValueChange = onGoalChange,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.primaryText),
                                cursorBrush = SolidColor(p.accent),
                                minLines = 1,
                                maxLines = 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isComposerFocused = it.isFocused },
                            )
                        }
                        if (isComposerFocused) {
                            val collapseInteraction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .springyPressScale(collapseInteraction, pressedScale = 0.90f)
                                    .clickable(
                                        interactionSource = collapseInteraction,
                                        indication = null,
                                        onClick = { focusManager.clearFocus() },
                                    )
                                    .semantics { contentDescription = "Hide keyboard" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "⌄",
                                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 25.sp),
                                    color = p.secondaryText,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val addInteraction = remember { MutableInteractionSource() }
                            Box {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(p.secondaryBackground)
                                        .springyPressScale(addInteraction, pressedScale = 0.90f)
                                        .clickable(
                                            interactionSource = addInteraction,
                                            indication = null,
                                            onClick = { quickSettingsExpanded = true },
                                        )
                                        .semantics { contentDescription = "Quick settings" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "+",
                                        style = MaterialTheme.typography.headlineSmall.copy(fontSize = 27.sp),
                                        color = p.primaryText,
                                    )
                                }

                                DropdownMenu(
                                    expanded = quickSettingsExpanded,
                                    onDismissRequest = { quickSettingsExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Save to Library") },
                                        trailingIcon = {
                                            Text(
                                                if (preferences.allowLibraryCapture) "On" else "Off",
                                                color = if (preferences.allowLibraryCapture) p.accent else p.mutedText,
                                            )
                                        },
                                        onClick = {
                                            quickSettingsExpanded = false
                                            onToggleMemory(!preferences.allowLibraryCapture)
                                        },
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = {
                                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                                Text("Model")
                                                Text(
                                                    "Automatic routing",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = p.mutedText,
                                                )
                                            }
                                        },
                                        trailingIcon = {
                                            Text(
                                                "Auto",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = p.secondaryText,
                                            )
                                        },
                                        enabled = false,
                                        onClick = {},
                                    )
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(p.secondaryBackground)
                                    .semantics { contentDescription = "Voice command" }
                                    .clickable(onClick = onOpenVoiceAssist),
                                contentAlignment = Alignment.Center,
                            ) {
                                MicOutlineIcon(tint = p.secondaryText, size = 18.dp)
                            }

                            val canSubmit = isRunning || goalInput.isNotBlank()
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .springyPressScale(sendInteraction, pressedScale = 0.90f)
                                    .alpha(if (canSubmit) 1f else 0.38f)
                                    .clip(CircleShape)
                                    .background(if (isRunning) p.danger else p.accent)
                                    .semantics { contentDescription = if (isRunning) "Stop task" else "Run command" }
                                    .clickable(
                                        interactionSource = sendInteraction,
                                        indication = null,
                                        enabled = canSubmit,
                                    ) {
                                        focusManager.clearFocus()
                                        if (isRunning) onKillSwitch() else onRunGoal(null)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isRunning) {
                                    Box(
                                        modifier = Modifier
                                            .size(11.dp)
                                            .background(p.onAccent, RoundedCornerShape(2.dp)),
                                    )
                                } else {
                                    ArrowUpwardIcon(tint = p.onAccent, size = 18.dp)
                                }
                            }
                        }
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
        shadowElevation = if (p.isDark) 0.dp else 1.5.dp,
        modifier = Modifier
            .springyPressScale(interaction, pressedScale = 0.95f)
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
