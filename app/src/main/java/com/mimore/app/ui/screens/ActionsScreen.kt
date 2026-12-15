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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.ui.components.EditorialStamp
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
    var filter by remember { mutableStateOf("ALL") }
    var expandedTaskId by remember { mutableStateOf<Long?>(null) }

    val filtered = remember(sessions, filter) {
        sessions.filter { session ->
            when (filter) {
                "DONE" -> session.status == "COMPLETED"
                "STOPPED" -> session.status != "COMPLETED" && session.status != "RUNNING"
                "VIP" -> session.goal.contains("VIP", ignoreCase = true)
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
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "ACTIONS · EXECUTION LEDGER",
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.GraphiteGray,
                    )
                    Text(
                        text = "Every step on record.",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MimoreColors.InkBlack,
                    )
                }
                if (sessions.isNotEmpty()) {
                    Text(
                        text = "CLEAR ALL",
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.GraphiteGray,
                        modifier = Modifier.clickable(onClick = onClearLogs),
                    )
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL", "DONE", "STOPPED", "VIP").forEach { tag ->
                    EditorialStamp(
                        text = tag,
                        filled = filter == tag,
                        onClick = { filter = tag },
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MimoreColors.WarmLinen,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = "No execution logs yet. Every prompt and individual tap, type, or Tier 0 action appears here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.GraphiteGray,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(filtered, key = { it.taskId }) { session ->
                val isExpanded = expandedTaskId == session.taskId || (expandedTaskId == null && session == filtered.firstOrNull())
                SessionLedgerCard(
                    session = session,
                    expanded = isExpanded,
                    onToggleExpand = {
                        expandedTaskId = if (isExpanded) -1L else session.taskId
                    },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun SessionLedgerCard(
    session: TaskSessionUi,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val timeText = remember(session.startedAtMs) {
        SimpleDateFormat("MMM d · HH:mm:ss", Locale.getDefault()).format(Date(session.startedAtMs))
    }
    val statusFilled = session.status == "COMPLETED"

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpand),
        color = MimoreColors.PaperWhite,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (statusFilled) MimoreColors.InkBlack else MimoreColors.SubtleInkBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EditorialStamp(
                    text = session.status.replace('_', ' '),
                    filled = statusFilled,
                )
                Text(
                    text = "$timeText · ${session.steps.size} step(s)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.GraphiteGray,
                )
            }

            Text(
                text = session.goal,
                style = MaterialTheme.typography.titleMedium,
                color = MimoreColors.InkBlack,
            )

            Text(
                text = session.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MimoreColors.GraphiteGray,
                maxLines = if (expanded) 4 else 2,
                overflow = TextOverflow.Ellipsis,
            )

            AnimatedVisibility(visible = expanded && session.steps.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                    session.steps.forEach { step ->
                        StepTimelineRow(step = step)
                    }
                }
            }

            if (session.steps.isNotEmpty()) {
                Text(
                    text = if (expanded) "HIDE STEPS ^" else "INSPECT ${session.steps.size} STEPS v",
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.InkBlack,
                )
            }
        }
    }
}

@Composable
private fun StepTimelineRow(step: TaskLogEntity) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(MimoreColors.InkBlack, RoundedCornerShape(50)),
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(28.dp)
                    .background(MimoreColors.SubtleInkBorder),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "STEP ${step.step.toString().padStart(2, '0')} · ${step.action.uppercase()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.InkBlack,
                )
                Text(
                    text = step.provider,
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.GraphiteGray,
                )
            }
            if (step.thought.isNotBlank()) {
                Text(
                    text = step.thought,
                    style = MaterialTheme.typography.bodySmall,
                    color = MimoreColors.CharcoalInk,
                )
            }
            if (step.result.isNotBlank()) {
                Text(
                    text = step.result,
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.GraphiteGray,
                )
            }
        }
    }
}
