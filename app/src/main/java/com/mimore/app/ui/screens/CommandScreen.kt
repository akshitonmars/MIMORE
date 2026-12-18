package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePulseDot
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.NewsreaderFontFamily
import kotlinx.coroutines.delay

@Composable
fun CommandScreen(
    goalInput: String,
    agentState: AgentRuntimeState,
    preferences: AppPreferencesState,
    suggestions: List<String>,
    hasHistorySuggestions: Boolean,
    onGoalChange: (String) -> Unit,
    onToggleMemory: (Boolean) -> Unit,
    onRunGoal: (String?) -> Unit,
    onKillSwitch: () -> Unit,
    onConfirmLevel3: (Boolean) -> Unit,
    onDismissResult: () -> Unit,
    onOpenSummaryTarget: (SummaryCard) -> Unit,
    onSaveToLibrary: (String, List<SummaryCard>) -> Unit,
    onOpenActionsTab: () -> Unit,
    showVoiceSetupCard: Boolean = false,
    onOpenVoiceSetup: () -> Unit = {},
    onDismissVoiceSetup: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val isRunning = agentState is AgentRuntimeState.Running || agentState is AgentRuntimeState.WaitingConfirmation
    var isComposerFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    // Auto-dismiss transient cancellation notice after 3 seconds.
    LaunchedEffect(agentState) {
        if (agentState is AgentRuntimeState.Cancelled) {
            delay(3000L)
            onDismissResult()
        }
    }

    val cardElevation by animateDpAsState(
        targetValue = if (isComposerFocused) 10.dp else 1.dp,
        animationSpec = tween(220),
        label = "composer_elev",
    )
    val cardBorderColor by animateColorAsState(
        targetValue = if (isComposerFocused) MimoreColors.InkPrimary else MimoreColors.CardBorder,
        animationSpec = tween(220),
        label = "composer_border",
    )
    val composerMinHeight by animateDpAsState(
        targetValue = if (isComposerFocused) 128.dp else 72.dp,
        animationSpec = tween(220),
        label = "composer_height",
    )
    val backgroundDimAlpha by animateFloatAsState(
        targetValue = if (isComposerFocused) 0.28f else 1f,
        animationSpec = tween(220),
        label = "bg_dim",
    )

    val brandPulseTransition = rememberInfiniteTransition(label = "brand_breath")
    val brandBreathScale by brandPulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = if (isRunning) 1.07f else 1.025f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isRunning) 900 else 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "brand_scale",
    )
    val sendBtnInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (isComposerFocused) focusManager.clearFocus()
            },
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Prominent Mimore Brand Header (lively subtle breathing emblem)
            item {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (isComposerFocused) 0.55f else 1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MimorePorcupineMark(
                        size = 38.dp,
                        modifier = Modifier.graphicsLayer {
                            scaleX = brandBreathScale
                            scaleY = brandBreathScale
                        },
                    )
                    Text(
                        text = "Mimore",
                        fontFamily = NewsreaderFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 30.sp,
                        lineHeight = 34.sp,
                        letterSpacing = (-0.6).sp,
                        color = MimoreColors.InkPrimary,
                    )
                    if (isRunning) {
                        MimorePulseDot(active = true, color = MimoreColors.StatusGreen)
                    }
                }
            }

            // Hero Headline (collapses gently when typing so input box takes primary focus)
            item {
                AnimatedVisibility(
                    visible = !isComposerFocused,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Text(
                        text = "What should I handle?",
                        style = MaterialTheme.typography.displaySmall,
                        color = MimoreColors.InkPrimary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            // Primary-Focus Hero Composer Card
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { /* keep clicks inside composer */ },
                    color = MimoreColors.SurfaceCard,
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(if (isComposerFocused) 1.2.dp else 0.8.dp, cardBorderColor),
                    shadowElevation = cardElevation,
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = composerMinHeight),
                        ) {
                            if (goalInput.isEmpty()) {
                                Text(
                                    text = "Ask Mimore to check, find, or send something...",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MimoreColors.InkMuted,
                                )
                            }
                            BasicTextField(
                                value = goalInput,
                                onValueChange = onGoalChange,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MimoreColors.InkPrimary,
                                ),
                                cursorBrush = SolidColor(MimoreColors.InkPrimary),
                                minLines = if (isComposerFocused) 4 else 2,
                                maxLines = 6,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isComposerFocused = it.isFocused },
                            )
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
                                Surface(
                                    color = MimoreColors.SurfaceWell,
                                    shape = RoundedCornerShape(100.dp),
                                    modifier = Modifier.clickable {
                                        onToggleMemory(!preferences.allowLibraryCapture)
                                    },
                                ) {
                                    Text(
                                        text = if (preferences.allowLibraryCapture) "Memory on" else "Memory off",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (preferences.allowLibraryCapture) MimoreColors.InkPrimary else MimoreColors.InkMuted,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                }

                                if (isComposerFocused) {
                                    Text(
                                        text = "Done",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MimoreColors.InkSecondary,
                                        modifier = Modifier
                                            .clickable { focusManager.clearFocus() }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                    )
                                }
                            }

                            val canSend = isRunning || goalInput.isNotBlank()
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .springyPressScale(sendBtnInteraction, pressedScale = 0.90f)
                                    .alpha(if (canSend) 1f else 0.35f)
                                    .background(MimoreColors.InkPrimary, CircleShape)
                                    .clickable(
                                        interactionSource = sendBtnInteraction,
                                        indication = null,
                                        enabled = canSend,
                                    ) {
                                        focusManager.clearFocus()
                                        if (isRunning) onKillSwitch() else onRunGoal(null)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isRunning) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .background(MimoreColors.SurfaceCard, RoundedCornerShape(2.dp)),
                                    )
                                } else {
                                    ArrowUpwardIcon(tint = MimoreColors.SurfaceCard, size = 18.dp)
                                }
                            }
                        }
                    }
                }
            }

            // Transient 3-second cancel banner & Live status card with smooth transitions
            item {
                AnimatedVisibility(
                    visible = agentState is AgentRuntimeState.Cancelled,
                    enter = fadeIn(tween(200)) + expandVertically(tween(220)),
                    exit = fadeOut(tween(180)) + shrinkVertically(tween(200)),
                ) {
                    val cancelMsg = (agentState as? AgentRuntimeState.Cancelled)?.message.orEmpty()
                    Surface(
                        color = MimoreColors.SurfaceWell,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = cancelMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            // Live status card (hidden when Idle or Cancelled)
            item {
                AnimatedVisibility(
                    visible = agentState !is AgentRuntimeState.Idle && agentState !is AgentRuntimeState.Cancelled,
                    enter = fadeIn(tween(240)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                    exit = fadeOut(tween(180)) + shrinkVertically(tween(200)),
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
                        onViewTrace = onOpenActionsTab,
                    )
                }

                AnimatedVisibility(
                    visible = (agentState is AgentRuntimeState.Idle || agentState is AgentRuntimeState.Cancelled) &&
                        showVoiceSetupCard && !isComposerFocused,
                    enter = fadeIn(tween(240)) + expandVertically(tween(240)),
                    exit = fadeOut(tween(180)) + shrinkVertically(tween(200)),
                ) {
                    val setupInteraction = remember { MutableInteractionSource() }
                    Surface(
                        color = MimoreColors.SurfaceCard,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .springyPressScale(setupInteraction, pressedScale = 0.985f)
                            .alpha(backgroundDimAlpha)
                            .clickable(
                                interactionSource = setupInteraction,
                                indication = null,
                                onClick = onOpenVoiceSetup,
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Wake Mimore hands-free",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MimoreColors.InkPrimary,
                                )
                                Text(
                                    text = "Assign power shortcut & \"Hey Mimore\" voice match",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MimoreColors.InkSecondary,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Dismiss",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MimoreColors.InkMuted,
                                    modifier = Modifier.clickable(onClick = onDismissVoiceSetup),
                                )
                                NorthEastArrowIcon(tint = MimoreColors.InkPrimary, size = 16.dp)
                            }
                        }
                    }
                }
            }

            // Dynamic suggestions driven by user history
            item {
                Column(
                    modifier = Modifier.alpha(backgroundDimAlpha),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (hasHistorySuggestions) "RECENT & SUGGESTED" else "SUGGESTIONS",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = MimoreColors.InkMuted,
                    )

                    Column {
                        suggestions.forEachIndexed { idx, promptText ->
                            SuggestionRow(
                                title = promptText,
                                onClick = {
                                    focusManager.clearFocus()
                                    onRunGoal(promptText)
                                },
                            )
                            if (idx < suggestions.lastIndex) {
                                HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(104.dp)) }
        }
    }
}

@Composable
private fun SuggestionRow(
    title: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .springyPressScale(interaction, pressedScale = 0.985f)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MimoreColors.InkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        )
        NorthEastArrowIcon(tint = MimoreColors.InkMuted, size = 16.dp)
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
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
        color = MimoreColors.SurfaceCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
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
                        Text(
                            text = "Step ${state.step} of ${state.maxSteps}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkSecondary,
                        )
                        Text(
                            text = "Stop",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkPrimary,
                            modifier = Modifier.clickable(onClick = onKillSwitch),
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (state.step.toFloat() / state.maxSteps.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = MimoreColors.InkPrimary,
                        trackColor = MimoreColors.SurfaceWell,
                    )
                    Text(
                        text = state.lastThought.ifBlank { state.statusLabel },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkPrimary,
                    )
                }
                is AgentRuntimeState.WaitingConfirmation -> {
                    Text(
                        text = "Confirm action",
                        style = MaterialTheme.typography.titleLarge,
                        color = MimoreColors.InkPrimary,
                    )
                    Text(
                        text = state.detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkSecondary),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Cancel", style = MaterialTheme.typography.labelLarge)
                        }
                        Button(
                            onClick = onConfirm,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MimoreColors.InkPrimary,
                                contentColor = MimoreColors.SurfaceCard,
                            ),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Confirm", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                is AgentRuntimeState.Completed -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Completed", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                        Text(
                            text = "View trace",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkSecondary,
                            modifier = Modifier.clickable(onClick = onViewTrace),
                        )
                    }
                    Text(
                        text = state.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkPrimary,
                    )
                    if (state.learningNote.isNotBlank()) {
                        Surface(
                            color = MimoreColors.SurfaceWell,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                text = state.learningNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.InkSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                    state.summaryCards.take(3).forEach { card ->
                        Surface(
                            color = MimoreColors.SurfaceWell,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(card.title, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                                    if (card.subtitle.isNotBlank()) {
                                        Text(card.subtitle, style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
                                    }
                                    if (card.meta.isNotBlank()) {
                                        Text(card.meta, style = MaterialTheme.typography.labelSmall, color = MimoreColors.InkPrimary)
                                    }
                                }
                                Text(
                                    text = card.actionLabel.ifBlank { "Open" },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MimoreColors.InkPrimary,
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .clickable { onOpenTarget(card) },
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (allowLibrarySave && state.summaryCards.isNotEmpty() && state.capturedCount == 0) {
                            Text(
                                text = "Save to Library",
                                style = MaterialTheme.typography.labelMedium,
                                color = MimoreColors.InkPrimary,
                                modifier = Modifier.clickable { onSaveToLibrary(state.goal, state.summaryCards) },
                            )
                        }
                        Text(
                            text = "Dismiss",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkMuted,
                            modifier = Modifier.clickable(onClick = onDismiss),
                        )
                    }
                }
                is AgentRuntimeState.PausedBlocked -> {
                    Text(text = state.message, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                    Text(
                        text = "Protected app (${state.packageName}). Screen data stayed on-device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.InkSecondary,
                    )
                }
                is AgentRuntimeState.Failed -> {
                    Text(text = "Couldn't finish", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                    Text(text = state.message, style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "View trace",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkPrimary,
                            modifier = Modifier.clickable(onClick = onViewTrace),
                        )
                        Text(
                            text = "Dismiss",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkMuted,
                            modifier = Modifier.clickable(onClick = onDismiss),
                        )
                    }
                }
                else -> Unit
            }
        }
    }
}
