package com.mimore.app.overlay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.ui.components.EditorialStamp
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme

@Composable
fun FloatingHudOverlay(
    state: AgentRuntimeState,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onKillSwitch: () -> Unit,
    onConfirm: () -> Unit,
    onCancelConfirm: () -> Unit,
    onOpenCardTarget: (SummaryCard) -> Unit,
    onDismiss: () -> Unit,
) {
    var telemetryExpanded by remember { mutableStateOf(false) }

    MimoreTheme {
        val isActiveRun = state is AgentRuntimeState.Running || state is AgentRuntimeState.WaitingConfirmation
        val hasDrawer = state is AgentRuntimeState.WaitingConfirmation ||
            state is AgentRuntimeState.Completed ||
            state is AgentRuntimeState.PausedBlocked ||
            state is AgentRuntimeState.Failed ||
            (state is AgentRuntimeState.Running && telemetryExpanded)

        Surface(
            modifier = Modifier
                .widthIn(min = 264.dp, max = 340.dp)
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount.x, dragAmount.y)
                    }
                },
            color = MimoreColors.PaperWhite,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.5.dp, MimoreColors.InkBlack),
            shadowElevation = 6.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header instrument bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MimorePorcupineMark(size = 22.dp)

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = state is AgentRuntimeState.Running) {
                                telemetryExpanded = !telemetryExpanded
                            },
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = headerCodeLine(state),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MimoreColors.InkBlack,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = headerSubLine(state),
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.GraphiteGray,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (state is AgentRuntimeState.Running) {
                        EditorialStamp(
                            text = if (telemetryExpanded) "-" else "+",
                            onClick = { telemetryExpanded = !telemetryExpanded },
                        )
                    }

                    Surface(
                        color = MimoreColors.InkBlack,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.clickable {
                            if (isActiveRun) onKillSwitch() else onDismiss()
                        },
                    ) {
                        Text(
                            text = if (isActiveRun) "STOP" else "HIDE",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MimoreColors.PaperWhite,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                if (state is AgentRuntimeState.Running) {
                    LinearProgressIndicator(
                        progress = { (state.step.toFloat() / state.maxSteps.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = MimoreColors.InkBlack,
                        trackColor = MimoreColors.WarmLinen,
                    )
                }

                AnimatedVisibility(visible = hasDrawer) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                        when (state) {
                            is AgentRuntimeState.Running -> {
                                RunningTelemetryBody(state)
                            }
                            is AgentRuntimeState.WaitingConfirmation -> {
                                ConfirmationDrawerBody(
                                    prompt = state.prompt,
                                    detail = state.detail,
                                    onConfirm = onConfirm,
                                    onCancel = onCancelConfirm,
                                )
                            }
                            is AgentRuntimeState.Completed -> {
                                CompletedDrawerBody(
                                    summary = state.summary,
                                    cards = state.summaryCards,
                                    capturedCount = state.capturedCount,
                                    onOpenTarget = onOpenCardTarget,
                                    onDismiss = onDismiss,
                                )
                            }
                            is AgentRuntimeState.PausedBlocked -> {
                                NoticeDrawerBody(
                                    badge = "LEVEL 4 · PROTECTED APP",
                                    body = "Perception blinded for ${state.packageName.ifBlank { "protected app" }}.",
                                    onDismiss = onDismiss,
                                )
                            }
                            is AgentRuntimeState.Failed -> {
                                NoticeDrawerBody(
                                    badge = "EXECUTION STOPPED",
                                    body = state.message,
                                    onDismiss = onDismiss,
                                )
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

private fun headerCodeLine(state: AgentRuntimeState): String = when (state) {
    AgentRuntimeState.Idle -> "MIMORE · STANDBY"
    is AgentRuntimeState.Running -> {
        val stepStr = state.step.toString().padStart(2, '0')
        val maxStr = state.maxSteps.toString().padStart(2, '0')
        "$stepStr/$maxStr · ${state.statusLabel}"
    }
    is AgentRuntimeState.WaitingConfirmation -> "LEVEL 3 · APPROVAL REQUIRED"
    is AgentRuntimeState.PausedBlocked -> "PAUSED · PROTECTED APP"
    is AgentRuntimeState.Completed -> "COMPLETED · RESULTS"
    is AgentRuntimeState.Cancelled -> "STOPPED · KILL SWITCH"
    is AgentRuntimeState.Failed -> "STOPPED · NOTICE"
}

private fun headerSubLine(state: AgentRuntimeState): String = when (state) {
    AgentRuntimeState.Idle -> "Ready for your command"
    is AgentRuntimeState.Running -> state.lastThought.ifBlank { state.goal }
    is AgentRuntimeState.WaitingConfirmation -> state.prompt
    is AgentRuntimeState.PausedBlocked -> state.message
    is AgentRuntimeState.Completed -> state.summary
    is AgentRuntimeState.Cancelled -> state.message
    is AgentRuntimeState.Failed -> state.message
}

@Composable
private fun RunningTelemetryBody(state: AgentRuntimeState.Running) {
    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "GOAL: ${state.goal}",
            style = MaterialTheme.typography.bodySmall,
            color = MimoreColors.CharcoalInk,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.activeProvider.isNotBlank()) {
            EditorialStamp(text = "MODEL · ${state.activeProvider}")
        }
    }
}

@Composable
private fun ConfirmationDrawerBody(
    prompt: String,
    detail: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = prompt, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkBlack)
        Text(text = detail, style = MaterialTheme.typography.bodySmall, color = MimoreColors.GraphiteGray)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, MimoreColors.InkBlack),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                shape = RoundedCornerShape(6.dp),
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
                shape = RoundedCornerShape(6.dp),
            ) {
                Text("Confirm", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun CompletedDrawerBody(
    summary: String,
    cards: List<SummaryCard>,
    capturedCount: Int,
    onOpenTarget: (SummaryCard) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = summary, style = MaterialTheme.typography.bodySmall, color = MimoreColors.CharcoalInk)
        if (capturedCount > 0) {
            Text(
                text = "Filed $capturedCount entry to Library.",
                style = MaterialTheme.typography.labelSmall,
                color = MimoreColors.GraphiteGray,
            )
        }
        cards.take(3).forEach { card ->
            Surface(
                color = MimoreColors.WarmLinen,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MimoreColors.SubtleInkBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = card.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MimoreColors.InkBlack,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (card.subtitle.isNotBlank()) {
                            Text(
                                text = card.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.GraphiteGray,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (card.meta.isNotBlank()) {
                            Text(
                                text = card.meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.InkBlack,
                                maxLines = 1,
                            )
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
        OutlinedButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MimoreColors.SubtleInkBorder),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
            shape = RoundedCornerShape(6.dp),
        ) {
            Text("Dismiss", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun NoticeDrawerBody(
    badge: String,
    body: String,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorialStamp(text = badge, filled = true)
        Text(text = body, style = MaterialTheme.typography.bodySmall, color = MimoreColors.CharcoalInk)
        OutlinedButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, MimoreColors.InkBlack),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
            shape = RoundedCornerShape(6.dp),
        ) {
            Text("Close", style = MaterialTheme.typography.labelMedium)
        }
    }
}
