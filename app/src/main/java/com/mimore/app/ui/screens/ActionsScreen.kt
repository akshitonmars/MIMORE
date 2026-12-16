package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.ui.components.LiveStatusDot
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.viewmodel.TaskSessionUi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActionsScreen(
    sessions: List<TaskSessionUi>,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var filter by remember { mutableStateOf("All") }
    var expandedTaskId by remember { mutableStateOf<Long?>(null) }

    val filtered = remember(sessions, filter) {
        sessions.filter { session ->
            when (filter) {
                "Completed" -> session.status == "COMPLETED"
                "Stopped" -> session.status != "COMPLETED" && session.status != "RUNNING"
                else -> true
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = "Actions",
                    style = MaterialTheme.typography.displaySmall,
                    color = MimoreColors.InkPrimary,
                )
                if (sessions.isNotEmpty()) {
                    Text(
                        text = "Clear all",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkMuted,
                        modifier = Modifier.clickable(onClick = onClearLogs),
                    )
                }
            }
        }

        // Clean underline text tabs
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                listOf("All", "Completed", "Stopped").forEach { tab ->
                    val active = filter == tab
                    Column(
                        modifier = Modifier.clickable { filter = tab },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = tab,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (active) MimoreColors.InkPrimary else MimoreColors.InkMuted,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .width(20.dp)
                                .height(2.dp)
                                .background(if (active) MimoreColors.InkPrimary else androidx.compose.ui.graphics.Color.Transparent),
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MimoreColors.SurfaceWell,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(
                        text = "No activity yet. Every prompt you run appears here as a clean timeline.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkSecondary,
                        modifier = Modifier.padding(18.dp),
                    )
                }
            }
        } else {
            items(filtered, key = { it.taskId }) { session ->
                // Collapsed by default so history stays scannable
                val isExpanded = expandedTaskId == session.taskId
                PromptRunCard(
                    session = session,
                    expanded = isExpanded,
                    onToggleExpand = {
                        expandedTaskId = if (isExpanded) null else session.taskId
                    },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(100.dp)) }
    }
}

@Composable
private fun PromptRunCard(
    session: TaskSessionUi,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val timeText = remember(session.startedAtMs) {
        SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(session.startedAtMs))
    }
    val (statusLabel, dotColor) = when (session.status) {
        "COMPLETED" -> "Completed" to MimoreColors.StatusGreen
        "RUNNING" -> "Running" to MimoreColors.StatusGreen
        "CANCELLED" -> "Stopped" to MimoreColors.InkMuted
        else -> "Failed" to MimoreColors.InkSecondary
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpand),
        color = MimoreColors.SurfaceCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LiveStatusDot(color = dotColor, size = 6.dp)
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkSecondary,
                    )
                }
                Text(
                    text = "$timeText · ${session.steps.size} steps",
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.InkMuted,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = session.goal,
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, lineHeight = 25.sp),
                    color = MimoreColors.InkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                )
                Text(
                    text = if (expanded) "Hide" else "Steps",
                    style = MaterialTheme.typography.labelMedium,
                    color = MimoreColors.InkMuted,
                )
            }

            AnimatedVisibility(visible = expanded && session.steps.isNotEmpty()) {
                Surface(
                    color = MimoreColors.SurfaceWell,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        session.steps.forEachIndexed { idx, step ->
                            CleanStepRow(step = step, isLast = idx == session.steps.lastIndex)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanStepRow(
    step: TaskLogEntity,
    isLast: Boolean,
) {
    var showDetails by remember { mutableStateOf(false) }
    val shortTitle = step.shortLabel.ifBlank {
        step.action.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
    val stepIndex = step.step.coerceAtLeast(0).toString().padStart(2, '0')
    val shortProvider = step.provider.substringBefore(" (").ifBlank { "Mimore" }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stepIndex,
                style = MaterialTheme.typography.labelSmall,
                color = MimoreColors.InkMuted,
            )
            Text(
                text = shortTitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MimoreColors.InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = shortProvider,
                style = MaterialTheme.typography.labelSmall,
                color = MimoreColors.InkMuted,
            )
        }

        if (step.thought.isNotBlank() || step.result.isNotBlank()) {
            Text(
                text = if (showDetails) "Hide details" else "Show details",
                style = MaterialTheme.typography.labelSmall,
                color = MimoreColors.InkSecondary,
                modifier = Modifier
                    .padding(start = 24.dp)
                    .clickable { showDetails = !showDetails },
            )
            AnimatedVisibility(visible = showDetails) {
                Column(
                    modifier = Modifier.padding(start = 24.dp, top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (step.thought.isNotBlank()) {
                        Text(
                            text = step.thought,
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                        )
                    }
                    if (step.result.isNotBlank()) {
                        Text(
                            text = step.result,
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkMuted,
                        )
                    }
                }
            }
        }

        if (!isLast) {
            HorizontalDivider(
                modifier = Modifier.padding(top = 4.dp),
                thickness = 0.8.dp,
                color = MimoreColors.Hairline,
            )
        }
    }
}
