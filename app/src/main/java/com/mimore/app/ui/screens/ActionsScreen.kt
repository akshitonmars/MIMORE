package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.ui.components.MimoreEmptyState
import com.mimore.app.ui.components.MimorePulseDot
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.theme.MimoreMonoIndexStyle
import com.mimore.app.ui.theme.MimoreTheme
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
    val p = MimoreTheme.palette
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
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MimoreSpacing.screenMargin)
                    .padding(top = 18.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Actions",
                    style = MaterialTheme.typography.displaySmall,
                    color = p.primaryText,
                )
                if (sessions.isNotEmpty()) {
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.mutedText,
                        modifier = Modifier
                            .clickable(onClick = onClearLogs)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
        }

        item {
            Column {
                Row(
                    modifier = Modifier.padding(horizontal = MimoreSpacing.screenMargin),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    listOf("All", "Completed", "Stopped").forEach { tab ->
                        val active = filter == tab
                        val labelColor by animateColorAsState(
                            targetValue = if (active) p.primaryText else p.mutedText,
                            animationSpec = tween(160),
                            label = "actions_tab_color",
                        )
                        val barWidth by animateDpAsState(
                            targetValue = if (active) 20.dp else 0.dp,
                            animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            label = "actions_tab_bar",
                        )
                        Column(
                            modifier = Modifier
                                .clickable { filter = tab }
                                .padding(top = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = tab,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = labelColor,
                            )
                            Spacer(Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .width(barWidth)
                                    .height(2.dp)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(p.primaryText),
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
            }
        }

        if (filtered.isEmpty()) {
            item {
                Box(modifier = Modifier.padding(horizontal = MimoreSpacing.screenMargin)) {
                    MimoreEmptyState(
                        title = "No activity yet",
                        description = "Tasks you run will appear here with step details.",
                    )
                }
            }
        } else {
            itemsIndexed(filtered, key = { _, it -> it.taskId }) { idx, session ->
                val isExpanded = expandedTaskId == session.taskId
                ActionSessionRow(
                    session = session,
                    expanded = isExpanded,
                    onToggleExpand = {
                        expandedTaskId = if (isExpanded) null else session.taskId
                    },
                    modifier = Modifier.animateItem(),
                )
                if (idx < filtered.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = MimoreSpacing.screenMargin),
                        thickness = 0.6.dp,
                        color = p.hairline,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionSessionRow(
    session: TaskSessionUi,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val timeText = remember(session.startedAtMs) {
        SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(session.startedAtMs))
    }
    val statusLabel = when (session.status) {
        "COMPLETED" -> "Done"
        "RUNNING" -> "Running"
        "CANCELLED" -> "Stopped"
        else -> "Failed"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .clickable(onClick = onToggleExpand)
            .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                if (session.status == "RUNNING") {
                    MimorePulseDot(active = true, color = p.success)
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (session.status == "COMPLETED" || session.status == "RUNNING") {
                        p.success
                    } else {
                        p.secondaryText
                    },
                )
            }
            Text(
                text = "$timeText · ${session.steps.size} steps",
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = session.goal,
                style = MaterialTheme.typography.titleMedium,
                color = p.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
            )
            Text(
                text = if (expanded) "Hide" else "Steps",
                style = MaterialTheme.typography.labelMedium,
                color = p.secondaryText,
            )
        }

        AnimatedVisibility(
            visible = expanded && session.steps.isNotEmpty(),
            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(160)) + fadeOut(tween(130)),
        ) {
            Surface(
                color = p.surface,
                shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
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

@Composable
private fun CleanStepRow(
    step: TaskLogEntity,
    isLast: Boolean,
) {
    val p = MimoreTheme.palette
    var showDetails by remember { mutableStateOf(false) }
    val shortTitle = step.shortLabel.ifBlank {
        step.action.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
    val stepIndex = step.step.coerceAtLeast(0).toString().padStart(2, '0')
    val shortProvider = step.provider.substringBefore(" (").ifBlank { "Mimore" }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stepIndex,
                style = MimoreMonoIndexStyle,
                color = p.mutedText,
            )
            Text(
                text = shortTitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = shortProvider,
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
            )
        }

        if (step.thought.isNotBlank() || step.result.isNotBlank()) {
            Text(
                text = if (showDetails) "Hide details" else "Details",
                style = MaterialTheme.typography.labelSmall,
                color = p.secondaryText,
                modifier = Modifier
                    .padding(start = 26.dp)
                    .clickable { showDetails = !showDetails }
                    .padding(vertical = 2.dp),
            )
            AnimatedVisibility(visible = showDetails) {
                Column(
                    modifier = Modifier.padding(start = 26.dp, top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (step.thought.isNotBlank()) {
                        Text(
                            text = step.thought,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                    }
                    if (step.result.isNotBlank()) {
                        Text(
                            text = step.result,
                            style = MaterialTheme.typography.labelSmall,
                            color = p.mutedText,
                        )
                    }
                }
            }
        }

        if (!isLast) {
            HorizontalDivider(
                modifier = Modifier.padding(top = 6.dp),
                thickness = 0.6.dp,
                color = p.hairline,
            )
        }
    }
}
