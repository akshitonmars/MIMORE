package com.mimore.app.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.components.EditorialStamp
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.viewmodel.BackendHealthUi

@Composable
fun CommandScreen(
    goalInput: String,
    agentState: AgentRuntimeState,
    permissions: MimorePermissionsSnapshot,
    preferences: AppPreferencesState,
    backendHealth: BackendHealthUi,
    onGoalChange: (String) -> Unit,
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

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MimorePorcupineMark(size = 34.dp)
                    Column {
                        Text(
                            text = "Mimore",
                            style = MaterialTheme.typography.headlineLarge,
                            color = MimoreColors.InkBlack,
                        )
                        Text(
                            text = "PHONE OPERATOR",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.GraphiteGray,
                        )
                    }
                }

                val statusText = when {
                    !permissions.coreReady -> "SETUP NEEDED"
                    backendHealth is BackendHealthUi.Connected -> "ONLINE"
                    !preferences.hasBackendUrl -> "NO BACKEND"
                    else -> "READY"
                }
                EditorialStamp(
                    text = statusText,
                    filled = permissions.coreReady && preferences.hasBackendUrl,
                    onClick = onOpenSettingsTab,
                )
            }
        }

        if (!permissions.coreReady || !preferences.hasBackendUrl) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSettingsTab() },
                    color = MimoreColors.WarmLinen,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MimoreColors.InkBlack),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (!permissions.coreReady) "PERMISSIONS INCOMPLETE" else "BACKEND ENDPOINT NEEDED",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkBlack,
                        )
                        Text(
                            text = if (!permissions.coreReady) {
                                "Enable Accessibility and Floating HUD in Settings so Mimore can observe and act on your screen."
                            } else {
                                "Point Mimore to your backend service URL in Settings. All provider API keys stay safely on the server."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.GraphiteGray,
                        )
                        Text(
                            text = "OPEN SETTINGS ->",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkBlack,
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MimoreColors.PaperWhite,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.5.dp, MimoreColors.InkBlack),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "DIRECTIVE",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.GraphiteGray,
                        )
                        Text(
                            text = if (preferences.allowLibraryCapture) "LIB CAPTURE: ON" else "LIB CAPTURE: OFF",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.GraphiteGray,
                        )
                    }

                    OutlinedTextField(
                        value = goalInput,
                        onValueChange = onGoalChange,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                "Tell Mimore what to check, open, find, or handle…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MimoreColors.GraphiteGray,
                            )
                        },
                        minLines = 3,
                        maxLines = 5,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MimoreColors.WarmLinen,
                            unfocusedContainerColor = MimoreColors.WarmLinen,
                            focusedBorderColor = MimoreColors.InkBlack,
                            unfocusedBorderColor = MimoreColors.SubtleInkBorder,
                            focusedTextColor = MimoreColors.InkBlack,
                            unfocusedTextColor = MimoreColors.InkBlack,
                            cursorColor = MimoreColors.InkBlack,
                        ),
                        shape = RoundedCornerShape(8.dp),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { if (isRunning) onKillSwitch() else onRunGoal(null) },
                            enabled = isRunning || goalInput.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MimoreColors.InkBlack,
                                contentColor = MimoreColors.PaperWhite,
                                disabledContainerColor = MimoreColors.CardStock,
                                disabledContentColor = MimoreColors.GraphiteGray,
                            ),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = if (isRunning) "EMERGENCY STOP" else "EXECUTE",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }

                        if (!isRunning && goalInput.isNotBlank()) {
                            OutlinedButton(
                                onClick = { onGoalChange("") },
                                modifier = Modifier.height(46.dp),
                                border = BorderStroke(1.dp, MimoreColors.SubtleInkBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.GraphiteGray),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("CLEAR", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }

        if (agentState !is AgentRuntimeState.Idle) {
            item {
                LiveExecutionCard(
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

        item {
            Text(
                text = "QUICK CAPABILITIES",
                style = MaterialTheme.typography.labelMedium,
                color = MimoreColors.GraphiteGray,
            )
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MimoreColors.WarmLinen, RoundedCornerShape(10.dp)),
            ) {
                CapabilityRow(
                    tag = "RESEARCH",
                    title = "Compare rasgulla prices & delivery times nearby",
                    subtitle = "Opens Zomato, clears promos, searches & compares top 3",
                    onClick = { onRunGoal("Check rasgulla prices and delivery times on Zomato nearby.") },
                )
                HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                CapabilityRow(
                    tag = "TIER 0",
                    title = "Find latest train tickets PDF & share to WhatsApp",
                    subtitle = "Searches Downloads/Documents directly without file manager",
                    onClick = { onRunGoal("Find my latest train tickets pdf and share it via WhatsApp.") },
                )
                HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                CapabilityRow(
                    tag = "SYSTEM",
                    title = "Open Wi-Fi & network settings",
                    subtitle = "Jumps directly via OS intent without multi-tap navigation",
                    onClick = { onRunGoal("Open Wi-Fi settings so I can switch networks.") },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun CapabilityRow(
    tag: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EditorialStamp(text = tag)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MimoreColors.InkBlack,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MimoreColors.GraphiteGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "->",
            style = MaterialTheme.typography.labelMedium,
            color = MimoreColors.InkBlack,
        )
    }
}

@Composable
private fun LiveExecutionCard(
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
        color = MimoreColors.CardStock,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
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
                    ) {
                        Text(
                            text = "STEP ${state.step}/${state.maxSteps} · ${state.statusLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkBlack,
                        )
                        if (state.activeProvider.isNotBlank()) {
                            Text(
                                text = state.activeProvider,
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.GraphiteGray,
                            )
                        }
                    }
                    LinearProgressIndicator(
                        progress = { (state.step.toFloat() / state.maxSteps.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = MimoreColors.InkBlack,
                        trackColor = MimoreColors.SubtleInkBorder,
                    )
                    if (state.lastThought.isNotBlank()) {
                        Text(
                            text = state.lastThought,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MimoreColors.CharcoalInk,
                        )
                    }
                    OutlinedButton(
                        onClick = onKillSwitch,
                        border = BorderStroke(1.dp, MimoreColors.InkBlack),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("STOP NOW", style = MaterialTheme.typography.labelMedium)
                    }
                }
                is AgentRuntimeState.WaitingConfirmation -> {
                    Text(
                        text = "LEVEL 3 CONFIRMATION · STEP ${state.step}/${state.maxSteps}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkBlack,
                    )
                    Text(
                        text = state.detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkBlack,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, MimoreColors.InkBlack),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                        ) {
                            Text("Cancel", style = MaterialTheme.typography.labelMedium)
                        }
                        Button(
                            onClick = onConfirm,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MimoreColors.InkBlack,
                                contentColor = MimoreColors.PaperWhite,
                            ),
                        ) {
                            Text("Confirm", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                is AgentRuntimeState.Completed -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EditorialStamp(text = "DONE", filled = true)
                        Text(
                            text = "VIEW TRACE ->",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkBlack,
                            modifier = Modifier.clickable(onClick = onViewTrace),
                        )
                    }
                    Text(
                        text = state.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkBlack,
                    )
                    if (state.capturedCount > 0) {
                        Text(
                            text = "Saved ${state.capturedCount} item(s) to Library.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.GraphiteGray,
                        )
                    }
                    state.summaryCards.take(3).forEach { card ->
                        Surface(
                            color = MimoreColors.PaperWhite,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, MimoreColors.SubtleInkBorder),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(card.title, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkBlack)
                                    if (card.subtitle.isNotBlank()) {
                                        Text(card.subtitle, style = MaterialTheme.typography.bodySmall, color = MimoreColors.GraphiteGray)
                                    }
                                    if (card.meta.isNotBlank()) {
                                        Text(card.meta, style = MaterialTheme.typography.labelSmall, color = MimoreColors.InkBlack)
                                    }
                                }
                                EditorialStamp(
                                    text = card.actionLabel.ifBlank { "OPEN" }.uppercase(),
                                    filled = true,
                                    onClick = { onOpenTarget(card) },
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (allowLibrarySave && state.summaryCards.isNotEmpty() && state.capturedCount == 0) {
                            OutlinedButton(
                                onClick = { onSaveToLibrary(state.goal, state.summaryCards) },
                                border = BorderStroke(1.dp, MimoreColors.InkBlack),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                            ) {
                                Text("Save to Library", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        OutlinedButton(
                            onClick = onDismiss,
                            border = BorderStroke(1.dp, MimoreColors.GraphiteGray),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                        ) {
                            Text("Dismiss", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                is AgentRuntimeState.PausedBlocked -> {
                    EditorialStamp(text = "LEVEL 4 · PROTECTED", filled = true)
                    Text(state.message, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkBlack)
                    Text(
                        "Perception blinded for ${state.packageName}. Zero data sent.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.GraphiteGray,
                    )
                }
                is AgentRuntimeState.Cancelled -> {
                    Text(state.message, style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkBlack)
                }
                is AgentRuntimeState.Failed -> {
                    EditorialStamp(text = "STOPPED")
                    Text(state.message, style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkBlack)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "VIEW TRACE ->",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkBlack,
                            modifier = Modifier.clickable(onClick = onViewTrace),
                        )
                        Text(
                            text = "DISMISS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.GraphiteGray,
                            modifier = Modifier.clickable(onClick = onDismiss),
                        )
                    }
                }
                AgentRuntimeState.Idle -> Unit
            }
        }
    }
}
