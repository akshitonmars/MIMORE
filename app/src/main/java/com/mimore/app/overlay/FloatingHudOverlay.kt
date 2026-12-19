package com.mimore.app.overlay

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.ThemeMode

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

    val syncedMode = if (MimoreColors.activePalette.isDark) ThemeMode.WARM_DARK else ThemeMode.WARM_LIGHT
    MimoreTheme(themeMode = syncedMode) {
        val dragModifier = Modifier.pointerInput(Unit) {
            detectDragGestures { change, dragAmount ->
                change.consume()
                onDrag(dragAmount.x, dragAmount.y)
            }
        }

        when (mode) {
            HudViewMode.LOGO_ONLY -> LogoMedallionHud(
                state = state,
                modifier = dragModifier,
                onExpand = { mode = HudViewMode.RECTANGLE },
            )
            HudViewMode.RECTANGLE -> RectangleHud(
                state = state,
                modifier = dragModifier,
                onCollapseToLogo = { mode = HudViewMode.LOGO_ONLY },
                onExpandFull = { mode = HudViewMode.EXPANDED },
                onKillSwitch = onKillSwitch,
                onDismiss = onDismiss,
            )
            HudViewMode.EXPANDED -> ExpandedHudCard(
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

@Composable
private fun LogoMedallionHud(
    state: AgentRuntimeState,
    modifier: Modifier = Modifier,
    onExpand: () -> Unit,
) {
    val p = MimoreTheme.palette
    val progress = (state as? AgentRuntimeState.Running)?.let {
        (it.step.toFloat() / it.maxSteps.coerceAtLeast(1)).coerceIn(0.08f, 1f)
    } ?: 0f

    Surface(
        modifier = modifier
            .size(52.dp)
            .clickable(onClick = onExpand),
        color = p.surface,
        shape = CircleShape,
        border = BorderStroke(0.7.dp, p.border),
        shadowElevation = 4.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (progress > 0f) {
                Canvas(modifier = Modifier.size(46.dp)) {
                    drawArc(
                        color = p.primaryText,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            MimorePorcupineMark(size = 24.dp, tint = p.primaryText)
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
    val p = MimoreTheme.palette
    val isActiveRun = state is AgentRuntimeState.Running || state is AgentRuntimeState.WaitingConfirmation

    Surface(
        modifier = modifier.widthIn(min = 264.dp, max = 332.dp),
        color = p.surface,
        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
        border = BorderStroke(0.7.dp, p.border),
        shadowElevation = 4.dp,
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
                        .size(28.dp)
                        .background(p.secondaryBackground, CircleShape)
                        .clickable(onClick = onCollapseToLogo),
                    contentAlignment = Alignment.Center,
                ) {
                    MimorePorcupineMark(size = 16.dp, tint = p.primaryText)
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
                        color = p.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = compactSubline(state),
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Surface(
                    color = p.secondaryBackground,
                    shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                    modifier = Modifier.clickable(onClick = onExpandFull),
                ) {
                    Text(
                        text = "Details",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.secondaryText,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    )
                }

                Surface(
                    color = if (isActiveRun) p.danger else p.accent,
                    shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                    modifier = Modifier.clickable {
                        if (isActiveRun) onKillSwitch() else onDismiss()
                    },
                ) {
                    Text(
                        text = if (isActiveRun) "Stop" else "Hide",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = p.onAccent,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    )
                }
            }

            if (state is AgentRuntimeState.Running) {
                LinearProgressIndicator(
                    progress = { (state.step.toFloat() / state.maxSteps.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = p.primaryText,
                    trackColor = p.secondaryBackground,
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
    val p = MimoreTheme.palette
    val isActiveRun = state is AgentRuntimeState.Running || state is AgentRuntimeState.WaitingConfirmation

    Surface(
        modifier = modifier.widthIn(min = 290.dp, max = 348.dp),
        color = p.surface,
        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
        border = BorderStroke(0.7.dp, p.border),
        shadowElevation = 6.dp,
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
                        .size(28.dp)
                        .background(p.secondaryBackground, CircleShape)
                        .clickable(onClick = onCollapseToLogo),
                    contentAlignment = Alignment.Center,
                ) {
                    MimorePorcupineMark(size = 16.dp, tint = p.primaryText)
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = compactHeadline(state),
                        style = MaterialTheme.typography.titleSmall,
                        color = p.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = compactSubline(state),
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                        maxLines = 1,
                    )
                }

                Surface(
                    color = p.secondaryBackground,
                    shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                    modifier = Modifier.clickable(onClick = onCollapseToRectangle),
                ) {
                    Text(
                        text = "Mini",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.secondaryText,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    )
                }

                Surface(
                    color = if (isActiveRun) p.danger else p.accent,
                    shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                    modifier = Modifier.clickable {
                        if (isActiveRun) onKillSwitch() else onDismiss()
                    },
                ) {
                    Text(
                        text = if (isActiveRun) "Stop" else "Hide",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = p.onAccent,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    )
                }
            }

            if (state is AgentRuntimeState.Running) {
                LinearProgressIndicator(
                    progress = { (state.step.toFloat() / state.maxSteps.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = p.primaryText,
                    trackColor = p.secondaryBackground,
                )
            } else {
                HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
            }

            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (state) {
                    is AgentRuntimeState.Running -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Current step",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                            )
                            Text(
                                text = state.lastThought.ifBlank { "Reading screen and choosing the next action…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = p.primaryText,
                            )
                            if (state.activeProvider.isNotBlank()) {
                                Text(
                                    text = state.activeProvider,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.secondaryText,
                                )
                            }
                        }
                    }
                    is AgentRuntimeState.WaitingConfirmation -> {
                        Text(
                            text = state.prompt,
                            style = MaterialTheme.typography.titleMedium,
                            color = p.primaryText,
                        )
                        Text(
                            text = state.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MimoreSecondaryButton(
                                text = "Cancel",
                                onClick = onCancelConfirm,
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
                        Text(
                            text = state.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.primaryText,
                        )
                        state.summaryCards.take(3).forEachIndexed { idx, card ->
                            if (idx > 0) HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = card.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = p.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (card.subtitle.isNotBlank()) {
                                        Text(
                                            text = card.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = p.secondaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (card.meta.isNotBlank()) {
                                        Text(
                                            text = card.meta,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = p.mutedText,
                                        )
                                    }
                                }
                                Text(
                                    text = card.actionLabel.ifBlank { "Open" },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.primaryText,
                                    modifier = Modifier
                                        .clickable { onOpenCardTarget(card) }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    is AgentRuntimeState.PausedBlocked -> {
                        Text(
                            text = "Paused on ${state.packageName.ifBlank { "protected app" }}. Nothing was sent.",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                    }
                    is AgentRuntimeState.Failed -> {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                    }
                    else -> Unit
                }
            }
        }
    }
}

private fun compactHeadline(state: AgentRuntimeState): String = when (state) {
    AgentRuntimeState.Idle -> "Ready"
    is AgentRuntimeState.Running -> state.statusLabel.ifBlank { "Working" }
    is AgentRuntimeState.WaitingConfirmation -> "Approval needed"
    is AgentRuntimeState.PausedBlocked -> "Blocked app"
    is AgentRuntimeState.Completed -> "Done"
    is AgentRuntimeState.Cancelled -> "Stopped"
    is AgentRuntimeState.Failed -> "Stopped"
}

private fun compactSubline(state: AgentRuntimeState): String = when (state) {
    AgentRuntimeState.Idle -> "Mimore"
    is AgentRuntimeState.Running -> "Step ${state.step} of ${state.maxSteps}"
    is AgentRuntimeState.WaitingConfirmation -> "Step ${state.step} of ${state.maxSteps}"
    is AgentRuntimeState.PausedBlocked -> "Protected"
    is AgentRuntimeState.Completed -> "${state.summaryCards.size} result(s)"
    is AgentRuntimeState.Cancelled -> state.message
    is AgentRuntimeState.Failed -> "Didn't finish"
}
