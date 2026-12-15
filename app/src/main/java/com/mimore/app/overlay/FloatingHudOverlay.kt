package com.mimore.app.overlay

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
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
    MimoreTheme {
        Column(
            modifier = Modifier
                .widthIn(min = 240.dp, max = 336.dp)
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount.x, dragAmount.y)
                    }
                },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactStatusPill(
                state = state,
                onKillSwitch = onKillSwitch,
                onDismiss = onDismiss,
            )

            when (state) {
                is AgentRuntimeState.WaitingConfirmation -> {
                    ConfirmationSheetCard(
                        prompt = state.prompt,
                        detail = state.detail,
                        onConfirm = onConfirm,
                        onCancel = onCancelConfirm,
                    )
                }
                is AgentRuntimeState.Completed -> {
                    ResultComparisonCard(
                        summary = state.summary,
                        cards = state.summaryCards,
                        onOpenTarget = onOpenCardTarget,
                        onDismiss = onDismiss,
                    )
                }
                is AgentRuntimeState.PausedBlocked -> {
                    NoticeCard(
                        title = state.message,
                        subtitle = "Perception blinded for ${state.packageName.ifBlank { "protected app" }}.",
                        onDismiss = onDismiss,
                    )
                }
                is AgentRuntimeState.Failed -> {
                    NoticeCard(
                        title = "Stopped",
                        subtitle = state.message,
                        onDismiss = onDismiss,
                    )
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun CompactStatusPill(
    state: AgentRuntimeState,
    onKillSwitch: () -> Unit,
    onDismiss: () -> Unit,
) {
    val label = when (state) {
        AgentRuntimeState.Idle -> "MIMORE · STANDBY"
        is AgentRuntimeState.Running -> "STEP ${state.step}/${state.maxSteps} · ${state.statusLabel}"
        is AgentRuntimeState.WaitingConfirmation -> "STEP ${state.step}/${state.maxSteps} · CONFIRM"
        is AgentRuntimeState.PausedBlocked -> "PAUSED · PROTECTED APP"
        is AgentRuntimeState.Completed -> "DONE · RESULTS READY"
        is AgentRuntimeState.Cancelled -> "STOPPED · KILL SWITCH"
        is AgentRuntimeState.Failed -> "STOPPED · ERROR"
    }

    val isActiveRun = state is AgentRuntimeState.Running || state is AgentRuntimeState.WaitingConfirmation

    Surface(
        color = MimoreColors.PaperWhite,
        shape = RoundedCornerShape(100.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(
                        color = if (isActiveRun) MimoreColors.InkBlack else MimoreColors.GraphiteGray,
                        shape = RoundedCornerShape(50),
                    ),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MimoreColors.InkBlack,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )

            Surface(
                color = MimoreColors.InkBlack,
                shape = RoundedCornerShape(100.dp),
                modifier = Modifier.clickable {
                    if (isActiveRun) onKillSwitch() else onDismiss()
                },
            ) {
                Text(
                    text = if (isActiveRun) "STOP" else "HIDE",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MimoreColors.PaperWhite,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ConfirmationSheetCard(
    prompt: String,
    detail: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        color = MimoreColors.PaperWhite,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "LEVEL 3 · APPROVAL REQUIRED",
                style = MaterialTheme.typography.labelSmall,
                color = MimoreColors.GraphiteGray,
            )
            Text(
                text = prompt,
                style = MaterialTheme.typography.titleMedium,
                color = MimoreColors.InkBlack,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MimoreColors.GraphiteGray,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, MimoreColors.InkBlack),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text("Cancel", style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MimoreColors.InkBlack,
                        contentColor = MimoreColors.PaperWhite,
                    ),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text("Confirm", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun ResultComparisonCard(
    summary: String,
    cards: List<SummaryCard>,
    onOpenTarget: (SummaryCard) -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MimoreColors.PaperWhite,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "RESULT SHEET",
                style = MaterialTheme.typography.labelSmall,
                color = MimoreColors.GraphiteGray,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MimoreColors.InkBlack,
            )

            if (cards.isNotEmpty()) {
                HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                cards.take(3).forEach { item ->
                    Surface(
                        color = MimoreColors.CardStock,
                        shape = RoundedCornerShape(8.dp),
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
                                    text = item.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MimoreColors.InkBlack,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.subtitle.isNotBlank()) {
                                    Text(
                                        text = item.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MimoreColors.GraphiteGray,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (item.meta.isNotBlank()) {
                                    Text(
                                        text = item.meta,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MimoreColors.InkBlack,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Surface(
                                color = MimoreColors.InkBlack,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.clickable { onOpenTarget(item) },
                            ) {
                                Text(
                                    text = item.actionLabel.ifBlank { "Open" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MimoreColors.PaperWhite,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, MimoreColors.GraphiteGray),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("Dismiss", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun NoticeCard(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
) {
    Surface(
        color = MimoreColors.PaperWhite,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkBlack)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MimoreColors.GraphiteGray)
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, MimoreColors.InkBlack),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("Close", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
