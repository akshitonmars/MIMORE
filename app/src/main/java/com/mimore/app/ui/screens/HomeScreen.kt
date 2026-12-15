package com.mimore.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.data.prefs.ModelRouterConfig
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.theme.MimoreColors

@Composable
fun HomeScreen(
    goalInput: String,
    agentState: AgentRuntimeState,
    permissions: MimorePermissionsSnapshot,
    routerConfig: ModelRouterConfig,
    recentLogs: List<TaskLogEntity>,
    onGoalChange: (String) -> Unit,
    onRunGoal: (String?) -> Unit,
    onKillSwitch: () -> Unit,
    onConfirmLevel3: (Boolean) -> Unit,
    onDismissResult: () -> Unit,
    onOpenSummaryTarget: (SummaryCard) -> Unit,
    onClearLogs: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenVipRules: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isRunning = agentState is AgentRuntimeState.Running || agentState is AgentRuntimeState.WaitingConfirmation
    val hasAnyModelKey = routerConfig.hasGeminiKey || routerConfig.hasFastProvider

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "MIMORE",
                        style = MaterialTheme.typography.headlineLarge,
                        color = MimoreColors.InkBlack,
                    )
                    Text(
                        text = if (permissions.coreReady) "OS OPERATOR · ONLINE" else "SETUP REQUIRED",
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.GraphiteGray,
                        modifier = Modifier.clickable { onOpenOnboarding() },
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NavStampButton(label = "SETUP", onClick = onOpenOnboarding)
                    NavStampButton(label = "VIP", onClick = onOpenVipRules)
                    NavStampButton(label = "KEYS", onClick = onOpenSettings)
                }
            }
        }

        if (!hasAnyModelKey) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSettings() },
                    color = MimoreColors.CardStock,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MimoreColors.InkBlack),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "NO API KEY YET",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkBlack,
                        )
                        Text(
                            text = "Tap KEYS to add a Gemini or Groq/NIM key. Stored encrypted on this phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.GraphiteGray,
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MimoreColors.PaperWhite,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MimoreColors.InkBlack),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "COMMAND BAR",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.GraphiteGray,
                    )
                    OutlinedTextField(
                        value = goalInput,
                        onValueChange = onGoalChange,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                "e.g., Check rasgulla prices and delivery times on Zomato nearby",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MimoreColors.GraphiteGray,
                            )
                        },
                        minLines = 2,
                        maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MimoreColors.InkBlack,
                            unfocusedBorderColor = MimoreColors.SubtleInkBorder,
                            focusedTextColor = MimoreColors.InkBlack,
                            unfocusedTextColor = MimoreColors.InkBlack,
                            cursorColor = MimoreColors.InkBlack,
                        ),
                        shape = RoundedCornerShape(10.dp),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                if (isRunning) onKillSwitch() else onRunGoal(null)
                            },
                            enabled = isRunning || goalInput.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MimoreColors.InkBlack,
                                contentColor = MimoreColors.PaperWhite,
                                disabledContainerColor = MimoreColors.CardStock,
                                disabledContentColor = MimoreColors.GraphiteGray,
                            ),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                text = if (isRunning) "KILL SWITCH" else "RUN GOAL",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }

                    HorizontalDivider(color = MimoreColors.SubtleInkBorder)

                    Text(
                        text = "FLAGSHIP SHORTCUTS",
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.GraphiteGray,
                    )

                    WorkflowPresetChip(
                        title = "Zomato Rasgulla Check",
                        prompt = "Check rasgulla prices and delivery times on Zomato nearby.",
                        onClick = { onRunGoal("Check rasgulla prices and delivery times on Zomato nearby.") },
                    )
                    WorkflowPresetChip(
                        title = "Share Local Tickets PDF",
                        prompt = "Find my latest train tickets pdf and open WhatsApp share.",
                        onClick = { onRunGoal("Find my latest train tickets pdf and open WhatsApp share.") },
                    )
                }
            }
        }

        if (agentState !is AgentRuntimeState.Idle) {
            item {
                LiveStatusSection(
                    state = agentState,
                    onKillSwitch = onKillSwitch,
                    onConfirm = { onConfirmLevel3(true) },
                    onCancel = { onConfirmLevel3(false) },
                    onOpenTarget = onOpenSummaryTarget,
                    onDismiss = onDismissResult,
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "ACTION LOG",
                    style = MaterialTheme.typography.labelMedium,
                    color = MimoreColors.GraphiteGray,
                )
                if (recentLogs.isNotEmpty()) {
                    Text(
                        text = "CLEAR",
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.InkBlack,
                        modifier = Modifier.clickable { onClearLogs() },
                    )
                }
            }
        }

        if (recentLogs.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MimoreColors.CardStock,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = "No steps logged yet. Everything Mimore taps or sends appears here in plain ink.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.GraphiteGray,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(recentLogs, key = { it.id }) { log ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MimoreColors.CardStock,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (log.step > 0) "STEP ${log.step} · ${log.action.uppercase()}" else log.status,
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.InkBlack,
                            )
                            Text(
                                text = log.provider,
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.GraphiteGray,
                            )
                        }
                        if (log.thought.isNotBlank()) {
                            Text(
                                text = log.thought,
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.InkBlack,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (log.result.isNotBlank()) {
                            Text(
                                text = log.result,
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.GraphiteGray,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun NavStampButton(label: String, onClick: () -> Unit) {
    Surface(
        color = MimoreColors.CardStock,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MimoreColors.InkBlack,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun WorkflowPresetChip(
    title: String,
    prompt: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        color = MimoreColors.CardStock,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MimoreColors.SubtleInkBorder),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MimoreColors.InkBlack,
            )
            Text(
                text = prompt,
                style = MaterialTheme.typography.bodySmall,
                color = MimoreColors.GraphiteGray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LiveStatusSection(
    state: AgentRuntimeState,
    onKillSwitch: () -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onOpenTarget: (SummaryCard) -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MimoreColors.CardStock,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (state) {
                is AgentRuntimeState.Running -> {
                    Text(
                        text = "STEP ${state.step}/${state.maxSteps} · ${state.statusLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkBlack,
                    )
                    if (state.lastThought.isNotBlank()) {
                        Text(
                            text = state.lastThought,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MimoreColors.GraphiteGray,
                        )
                    }
                    OutlinedButton(
                        onClick = onKillSwitch,
                        border = BorderStroke(1.dp, MimoreColors.InkBlack),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Kill Switch", style = MaterialTheme.typography.labelMedium)
                    }
                }
                is AgentRuntimeState.WaitingConfirmation -> {
                    Text(
                        text = "LEVEL 3 CONFIRMATION · STEP ${state.step}/${state.maxSteps}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkBlack,
                    )
                    Text(text = state.detail, style = MaterialTheme.typography.bodyMedium, color = MimoreColors.InkBlack)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    Text(
                        text = "COMPLETED",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkBlack,
                    )
                    Text(text = state.summary, style = MaterialTheme.typography.bodyMedium, color = MimoreColors.InkBlack)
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
                                NavStampButton(label = card.actionLabel.ifBlank { "Open" }, onClick = { onOpenTarget(card) })
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        border = BorderStroke(1.dp, MimoreColors.GraphiteGray),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                    ) {
                        Text("Done", style = MaterialTheme.typography.labelMedium)
                    }
                }
                is AgentRuntimeState.PausedBlocked -> {
                    Text(text = state.message, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkBlack)
                    Text(
                        text = "Protected app (${state.packageName}). Zero screen context shared.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.GraphiteGray,
                    )
                }
                is AgentRuntimeState.Cancelled -> {
                    Text(text = state.message, style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkBlack)
                }
                is AgentRuntimeState.Failed -> {
                    Text(text = "STOPPED · ${state.message}", style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkBlack)
                }
                AgentRuntimeState.Idle -> Unit
            }
        }
    }
}
