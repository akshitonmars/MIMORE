package com.mimore.app.overlay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme

enum class HudViewMode {
    LOGO_ONLY,
    RECTANGLE,
    EXPANDED,
}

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
    var mode by remember { mutableStateOf(HudViewMode.RECTANGLE) }

    // Automatically surface full sheet when user confirmation or final results arrive.
    LaunchedEffect(state) {
        when (state) {
            is AgentRuntimeState.WaitingConfirmation,
            is AgentRuntimeState.Completed,
            is AgentRuntimeState.PausedBlocked,
            is AgentRuntimeState.Failed -> mode = HudViewMode.EXPANDED
            is AgentRuntimeState.Running -> {
                if (state.step <= 1 && mode != HudViewMode.LOGO_ONLY) {
                    mode = HudViewMode.RECTANGLE
                }
            }
            else -> Unit
        }
    }

    MimoreTheme {
        val dragModifier = Modifier.pointerInput(Unit) {
            detectDragGestures { change, dragAmount ->
                change.consume()
                onDrag(dragAmount.x, dragAmount.y)
            }
        }

        AnimatedContent(
            targetState = mode,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "hud_mode_anim",
        ) { activeMode ->
            when (activeMode) {
                HudViewMode.LOGO_ONLY -> {
                    LogoMedallionHud(
                        state = state,
                        modifier = dragModifier,
                        onExpand = { mode = HudViewMode.RECTANGLE },
                    )
                }
                HudViewMode.RECTANGLE -> {
                    RectangleHud(
                        state = state,
                        modifier = dragModifier,
                        onCollapseToLogo = { mode = HudViewMode.LOGO_ONLY },
                        onExpandFull = { mode = HudViewMode.EXPANDED },
                        onKillSwitch = onKillSwitch,
                        onDismiss = onDismiss,
                    )
                }
                HudViewMode.EXPANDED -> {
                    ExpandedHudCard(
                        state = state,
                        modifier = dragModifier,
                        onCollapseToLogo = { mode = HudViewMode.LOGO_ONLY },
                        onCollapseToRectangle = { mode = HudViewMode.RECTANGLE },
                        onKillSwitch = onKillSwitch,
                        onConfirm = onConfirm,
                        onCancelConfirm = onCancelConfirm,
                        onOpenCardTarget = onOpenCardTarget,
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
private fun LogoMedallionHud(
    state: AgentRuntimeState,
    modifier: Modifier = Modifier,
    onExpand: () -> Unit,
) {
    val progress = (state as? AgentRuntimeState.Running)?.let {
        (it.step.toFloat() / it.maxSteps.coerceAtLeast(1)).coerceIn(0.08f, 1f)
    } ?: 0f

    Surface(
        modifier = modifier
            .size(54.dp)
            .clickable(onClick = onExpand),
        color = MimoreColors.SurfaceCard,
        shape = CircleShape,
        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
        shadowElevation = 8.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (progress > 0f) {
                Canvas(modifier = Modifier.size(48.dp)) {
                    drawArc(
                        color = MimoreColors.InkPrimary,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            MimorePorcupineMark(size = 26.dp)
        }
    }
}

@Composable
private fun RectangleHud(
    state: AgentRuntimeState,
    modifier: Modifier = Modifier,
    onCollapseToLogo: () -> Unit,
    onExpandFull: () -> Unit,
    onKillSwitch: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isActiveRun = state is AgentRuntimeState.Running || state is AgentRuntimeState.WaitingConfirmation

    Surface(
        modifier = modifier
            .widthIn(min = 264.dp, max = 328.dp)
            .animateContentSize(),
        color = MimoreColors.SurfaceCard,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
        shadowElevation = 8.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(MimoreColors.SurfaceWell, CircleShape)
                        .clickable(onClick = onCollapseToLogo),
                    contentAlignment = Alignment.Center,
                ) {
                    MimorePorcupineMark(size = 18.dp)
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onExpandFull),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = compactHeadline(state),
                        style = MaterialTheme.typography.titleSmall,
                        color = MimoreColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = compactSubline(state),
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Surface(
                    color = MimoreColors.SurfaceWell,
                    shape = RoundedCornerShape(100.dp),
                    modifier = Modifier.clickable(onClick = onExpandFull),
                ) {
                    Text(
                        text = "Think",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }

                Surface(
                    color = MimoreColors.InkPrimary,
                    shape = RoundedCornerShape(100.dp),
                    modifier = Modifier.clickable {
                        if (isActiveRun) onKillSwitch() else onDismiss()
                    },
                ) {
                    Text(
                        text = if (isActiveRun) "Stop" else "Hide",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MimoreColors.SurfaceCard,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            if (state is AgentRuntimeState.Running) {
                LinearProgressIndicator(
                    progress = { (state.step.toFloat() / state.maxSteps.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = MimoreColors.InkPrimary,
                    trackColor = MimoreColors.SurfaceWell,
                )
            }
        }
    }
}

@Composable
private fun ExpandedHudCard(
    state: AgentRuntimeState,
    modifier: Modifier = Modifier,
    onCollapseToLogo: () -> Unit,
    onCollapseToRectangle: () -> Unit,
    onKillSwitch: () -> Unit,
    onConfirm: () -> Unit,
    onCancelConfirm: () -> Unit,
    onOpenCardTarget: (SummaryCard) -> Unit,
    onDismiss: () -> Unit,
) {
    val isActiveRun = state is AgentRuntimeState.Running || state is AgentRuntimeState.WaitingConfirmation

    Surface(
        modifier = modifier
            .widthIn(min = 290.dp, max = 348.dp)
            .animateContentSize(),
        color = MimoreColors.SurfaceCard,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
        shadowElevation = 10.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(MimoreColors.SurfaceWell, CircleShape)
                        .clickable(onClick = onCollapseToLogo),
                    contentAlignment = Alignment.Center,
                ) {
                    MimorePorcupineMark(size = 18.dp)
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = compactHeadline(state),
                        style = MaterialTheme.typography.titleSmall,
                        color = MimoreColors.InkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = compactSubline(state),
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.InkMuted,
                        maxLines = 1,
                    )
                }

                Surface(
                    color = MimoreColors.SurfaceWell,
                    shape = RoundedCornerShape(100.dp),
                    modifier = Modifier.clickable(onClick = onCollapseToRectangle),
                ) {
                    Text(
                        text = "Mini",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }

                Surface(
                    color = MimoreColors.InkPrimary,
                    shape = RoundedCornerShape(100.dp),
                    modifier = Modifier.clickable {
                        if (isActiveRun) onKillSwitch() else onDismiss()
                    },
                ) {
                    Text(
                        text = if (isActiveRun) "Stop" else "Hide",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MimoreColors.SurfaceCard,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            if (state is AgentRuntimeState.Running) {
                LinearProgressIndicator(
                    progress = { (state.step.toFloat() / state.maxSteps.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = MimoreColors.InkPrimary,
                    trackColor = MimoreColors.SurfaceWell,
                )
            } else {
                HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)
            }

            // Expanded body (Thinking / Confirm / Results / Notice)
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (state) {
                    is AgentRuntimeState.Running -> {
                        Surface(
                            color = MimoreColors.SurfaceWell,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "THINKING",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MimoreColors.InkMuted,
                                )
                                Text(
                                    text = state.lastThought.ifBlank { "Reading screen layout and choosing next step..." },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MimoreColors.InkPrimary,
                                )
                                if (state.activeProvider.isNotBlank()) {
                                    Text(
                                        text = state.activeProvider,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MimoreColors.InkSecondary,
                                    )
                                }
                            }
                        }
                    }
                    is AgentRuntimeState.WaitingConfirmation -> {
                        Text(
                            text = state.prompt,
                            style = MaterialTheme.typography.titleMedium,
                            color = MimoreColors.InkPrimary,
                        )
                        Text(
                            text = state.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = onCancelConfirm,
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
                        Text(
                            text = state.summary,
                            style = MaterialTheme.typography.bodySmall,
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
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = card.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MimoreColors.InkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (card.subtitle.isNotBlank()) {
                                            Text(
                                                text = card.subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MimoreColors.InkSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (card.meta.isNotBlank()) {
                                            Text(
                                                text = card.meta,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MimoreColors.InkPrimary,
                                            )
                                        }
                                    }
                                    Surface(
                                        color = MimoreColors.InkPrimary,
                                        shape = RoundedCornerShape(100.dp),
                                        modifier = Modifier.clickable { onOpenCardTarget(card) },
                                    ) {
                                        Text(
                                            text = card.actionLabel.ifBlank { "Open" },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MimoreColors.SurfaceCard,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    is AgentRuntimeState.PausedBlocked -> {
                        Surface(
                            color = MimoreColors.SurfaceWell,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Perception paused on protected app (${state.packageName.ifBlank { "protected" }}). Nothing was sent.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.InkSecondary,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    is AgentRuntimeState.Failed -> {
                        Surface(
                            color = MimoreColors.SurfaceWell,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.InkSecondary,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
    }
}

private fun compactHeadline(state: AgentRuntimeState): String = when (state) {
    AgentRuntimeState.Idle -> "Mimore standing by"
    is AgentRuntimeState.Running -> state.statusLabel.ifBlank { "Working on it" }
    is AgentRuntimeState.WaitingConfirmation -> "Approval needed"
    is AgentRuntimeState.PausedBlocked -> "Paused on protected app"
    is AgentRuntimeState.Completed -> "Done"
    is AgentRuntimeState.Cancelled -> "Stopped"
    is AgentRuntimeState.Failed -> "Couldn't finish"
}

private fun compactSubline(state: AgentRuntimeState): String = when (state) {
    AgentRuntimeState.Idle -> "Ready"
    is AgentRuntimeState.Running -> "Step ${state.step} of ${state.maxSteps}"
    is AgentRuntimeState.WaitingConfirmation -> "Step ${state.step} of ${state.maxSteps}"
    is AgentRuntimeState.PausedBlocked -> "Safety lock active"
    is AgentRuntimeState.Completed -> "${state.summaryCards.size} result(s)"
    is AgentRuntimeState.Cancelled -> state.message
    is AgentRuntimeState.Failed -> "Stopped safely"
}
