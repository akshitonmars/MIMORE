package com.mimore.app.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.LiveStatusDot
import com.mimore.app.ui.components.MicGlyphIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.theme.MimoreColors
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun CommandScreen(
    goalInput: String,
    agentState: AgentRuntimeState,
    permissions: MimorePermissionsSnapshot,
    preferences: AppPreferencesState,
    onGoalChange: (String) -> Unit,
    onToggleMemory: (Boolean) -> Unit,
    onRunGoal: (String?) -> Unit,
    onKillSwitch: () -> Unit,
    onConfirmLevel3: (Boolean) -> Unit,
    onDismissResult: () -> Unit,
    onOpenSummaryTarget: (SummaryCard) -> Unit,
    onSaveToLibrary: (String, List<SummaryCard>) -> Unit,
    onOpenSettingsTab: () -> Unit,
    onOpenActionsTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isRunning = agentState is AgentRuntimeState.Running || agentState is AgentRuntimeState.WaitingConfirmation

    // Auto-dismiss transient cancellation banner after 3 seconds.
    LaunchedEffect(agentState) {
        if (agentState is AgentRuntimeState.Cancelled) {
            delay(3000L)
            onDismissResult()
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) {
                onGoalChange(spoken)
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Top Bar
        item {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MimorePorcupineMark(size = 26.dp)
                    Text(
                        text = "Mimore",
                        style = MaterialTheme.typography.titleLarge,
                        color = MimoreColors.InkPrimary,
                    )
                }

                Surface(
                    color = MimoreColors.SurfaceWell,
                    shape = RoundedCornerShape(100.dp),
                    modifier = Modifier.clickable { onOpenSettingsTab() },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LiveStatusDot(
                            color = if (permissions.coreReady) MimoreColors.StatusGreen else MimoreColors.InkMuted,
                        )
                        Text(
                            text = if (permissions.coreReady) "Ready" else "Setup",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkPrimary,
                        )
                    }
                }
            }
        }

        // Calm Hero Headline
        item {
            Text(
                text = "What should I handle?",
                style = MaterialTheme.typography.displaySmall,
                color = MimoreColors.InkPrimary,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        // Hero Composer Card (Focal Point)
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MimoreColors.SurfaceCard,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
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
                            minLines = 3,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth(),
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
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clickable {
                                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                            putExtra(
                                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                                            )
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                                            putExtra(RecognizerIntent.EXTRA_PROMPT, "What should Mimore handle?")
                                        }
                                        runCatching { speechLauncher.launch(intent) }
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    MicGlyphIcon(tint = MimoreColors.InkSecondary, size = 17.dp)
                                }
                            }

                            Surface(
                                color = MimoreColors.SurfaceWell,
                                shape = RoundedCornerShape(100.dp),
                                modifier = Modifier.clickable {
                                    onToggleMemory(!preferences.allowLibraryCapture)
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    LiveStatusDot(
                                        color = if (preferences.allowLibraryCapture) MimoreColors.StatusGreen else MimoreColors.InkMuted,
                                        size = 6.dp,
                                    )
                                    Text(
                                        text = if (preferences.allowLibraryCapture) "Memory on" else "Memory off",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MimoreColors.InkSecondary,
                                    )
                                }
                            }
                        }

                        val canSend = isRunning || goalInput.isNotBlank()
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .alpha(if (canSend) 1f else 0.35f)
                                .background(MimoreColors.InkPrimary, CircleShape)
                                .clickable(enabled = canSend) {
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

        // Transient cancellation toast (auto-dismisses after 3s)
        if (agentState is AgentRuntimeState.Cancelled) {
            item {
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Surface(
                        color = MimoreColors.SurfaceWell,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = agentState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }

        // Live active / completed / error status card (hidden when Idle or Cancelled)
        if (agentState !is AgentRuntimeState.Idle && agentState !is AgentRuntimeState.Cancelled) {
            item {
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
        }

        // Suggestions (editorial borderless rows)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "SUGGESTIONS",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = MimoreColors.InkMuted,
                )

                Column {
                    SuggestionRow(
                        title = "Check rasgulla prices & delivery times on Zomato",
                        onClick = { onRunGoal("Check rasgulla prices and delivery times on Zomato nearby.") },
                    )
                    HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)
                    SuggestionRow(
                        title = "Find my latest train tickets PDF and share to WhatsApp",
                        onClick = { onRunGoal("Find my latest train tickets pdf and share it via WhatsApp.") },
                    )
                    HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)
                    SuggestionRow(
                        title = "Open Wi-Fi settings to switch networks",
                        onClick = { onRunGoal("Open Wi-Fi settings so I can switch networks.") },
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(100.dp)) }
    }
}

@Composable
private fun SuggestionRow(
    title: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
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
        modifier = Modifier.fillMaxWidth(),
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            LiveStatusDot()
                            Text(
                                text = "Step ${state.step} of ${state.maxSteps}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.InkSecondary,
                            )
                        }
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            LiveStatusDot()
                            Text("Completed", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                        }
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
