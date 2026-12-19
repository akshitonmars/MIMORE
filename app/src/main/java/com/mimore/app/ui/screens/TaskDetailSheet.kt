package com.mimore.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.theme.MimoreMonoIndexStyle
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.viewmodel.TaskSessionUi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailSheet(
    session: TaskSessionUi,
    onRunAgain: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    val timeText = remember(session.startedAtMs) {
        SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(session.startedAtMs))
    }
    val (statusLabel, tone) = when (session.status) {
        "COMPLETED" -> "Done" to MimoreBadgeTone.SUCCESS
        "RUNNING" -> "Running" to MimoreBadgeTone.ACCENT
        "CANCELLED" -> "Stopped" to MimoreBadgeTone.WARNING
        else -> "Stopped" to MimoreBadgeTone.DANGER
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.background,
        contentColor = p.primaryText,
        shape = RoundedCornerShape(topStart = MimoreSpacing.sheetRadius, topEnd = MimoreSpacing.sheetRadius),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MimoreSpacing.screenMargin)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MimoreStatusBadge(label = statusLabel, tone = tone)
                Text(
                    text = "$timeText · ${session.steps.size} steps",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.mutedText,
                )
            }

            Text(
                text = session.goal,
                style = MaterialTheme.typography.headlineMedium,
                color = p.primaryText,
            )

            if (session.summary.isNotBlank()) {
                Text(
                    text = session.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.secondaryText,
                )
            }

            if (session.steps.isNotEmpty()) {
                Text(
                    text = "Steps",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.secondaryText,
                )
                Surface(
                    color = p.surface,
                    shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((session.steps.size * 64).coerceIn(72, 280).dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(session.steps) { idx, step ->
                            StepTraceRow(step = step, isLast = idx == session.steps.lastIndex)
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            MimorePrimaryButton(
                text = "Run again",
                onClick = {
                    onDismiss()
                    onRunAgain(session.goal)
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun StepTraceRow(
    step: TaskLogEntity,
    isLast: Boolean,
) {
    val p = MimoreTheme.palette
    val indexLabel = step.step.coerceAtLeast(0).toString().padStart(2, '0')
    val title = step.shortLabel.ifBlank {
        step.action.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
    val provider = step.provider.substringBefore(" (").ifBlank { "Mimore" }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = indexLabel,
                style = MimoreMonoIndexStyle,
                color = p.mutedText,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = provider,
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
            )
        }
        if (step.result.isNotBlank()) {
            Text(
                text = step.result,
                style = MaterialTheme.typography.bodySmall,
                color = p.secondaryText,
                modifier = Modifier.padding(start = 26.dp),
            )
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
