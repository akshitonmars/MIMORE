package com.mimore.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mimore.app.data.usage.LimitReason
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreDiamondGemIcon
import com.mimore.app.ui.components.MimoreEmptyState
import com.mimore.app.ui.components.MimoreSettingsGroup
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreSubpageHeader
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.components.MimoreUsageProgressBar
import com.mimore.app.ui.theme.MimoreTheme

@Composable
fun UsageDashboardScreen(
    usageSnapshot: UsageSnapshot,
    usageLoading: Boolean = false,
    currentTaskStepsUsed: Int,
    onRefresh: () -> Unit,
    onOpenPro: () -> Unit,
    onBack: () -> Unit,
) {
    val p = MimoreTheme.palette
    val resetTime = if (usageSnapshot.dailyResetAtMs > 0L) {
        UsagePolicy.formatClockTime(usageSnapshot.dailyResetAtMs)
    } else {
        "Midnight"
    }
    val nextEligibleTime = usageSnapshot.nextEligibleAtMs?.let { UsagePolicy.formatClockTime(it) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        MimoreSubpageHeader(
            title = "Usage",
            onBack = onBack,
            trailing = {
                Text(
                    text = "Refresh",
                    style = MaterialTheme.typography.labelLarge,
                    color = p.primaryText,
                    modifier = Modifier
                        .clickable(onClick = onRefresh)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val isPro = usageSnapshot.plan.equals("pro", ignoreCase = true)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isPro) {
                            MimoreDiamondGemIcon(tint = p.success, size = 22.dp)
                        }
                        Text(
                            text = if (isPro) "Mimore Pro" else "Free plan",
                            style = MaterialTheme.typography.headlineLarge,
                            color = if (isPro) p.success else p.primaryText,
                        )
                    }
                    Text(
                        text = when {
                            usageLoading && !usageSnapshot.syncedWithServer -> "Syncing with server…"
                            usageSnapshot.syncedWithServer -> "Synced with server"
                            else -> "Tap Refresh to sync"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                    )
                }
                MimoreStatusBadge(
                    label = if (usageSnapshot.canStartTask) "Ready" else "Limited",
                    tone = if (usageSnapshot.canStartTask) MimoreBadgeTone.SUCCESS else MimoreBadgeTone.WARNING,
                )
            }

            Text(
                text = "${usageSnapshot.hourlyLimit} tasks/hour · ${usageSnapshot.dailyLimit} tasks/day · ${usageSnapshot.maxStepsPerTask} steps/task",
                style = MaterialTheme.typography.bodySmall,
                color = p.secondaryText,
            )

            // Tactile quota cards
            val dailyUsedClamped = usageSnapshot.dailyUsed.coerceIn(0, usageSnapshot.dailyLimit.coerceAtLeast(1))
            val hourlyUsedClamped = usageSnapshot.hourlyUsed.coerceIn(0, usageSnapshot.hourlyLimit.coerceAtLeast(1))
            MimoreSurfaceCard {
                Column {
                    QuotaRow(
                        title = "Daily tasks",
                        counter = "$dailyUsedClamped / ${usageSnapshot.dailyLimit}",
                        progress = (dailyUsedClamped.toFloat() / usageSnapshot.dailyLimit.coerceAtLeast(1)).coerceIn(0f, 1f),
                        note = if (usageSnapshot.limitReason == LimitReason.DAILY_LIMIT) {
                            "Limit reached. Resets at midnight ($resetTime)."
                        } else {
                            "${(usageSnapshot.dailyLimit - dailyUsedClamped).coerceAtLeast(0)} left · resets at $resetTime. Retries don't count."
                        },
                    )
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

                    QuotaRow(
                        title = "Rolling hour",
                        counter = "$hourlyUsedClamped / ${usageSnapshot.hourlyLimit}",
                        progress = (hourlyUsedClamped.toFloat() / usageSnapshot.hourlyLimit.coerceAtLeast(1)).coerceIn(0f, 1f),
                        note = if (usageSnapshot.limitReason == LimitReason.HOURLY_LIMIT && nextEligibleTime != null) {
                            "Next task unlocks at $nextEligibleTime."
                        } else {
                            "Measured over the last 60 minutes."
                        },
                    )
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

                    QuotaRow(
                        title = "Steps per task",
                        counter = if (currentTaskStepsUsed > 0) {
                            "$currentTaskStepsUsed / ${usageSnapshot.maxStepsPerTask}"
                        } else {
                            "Max ${usageSnapshot.maxStepsPerTask}"
                        },
                        progress = if (currentTaskStepsUsed > 0) {
                            (currentTaskStepsUsed.toFloat() / usageSnapshot.maxStepsPerTask.coerceAtLeast(1)).coerceIn(0f, 1f)
                        } else {
                            null
                        },
                        note = "Individual screen actions inside one task.",
                    )
                }
            }

            // Tactile summary strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SummaryStat(label = "This month", value = "${usageSnapshot.monthlyTasks}", modifier = Modifier.weight(1f))
                SummaryStat(label = "Completed", value = "${usageSnapshot.completedTasks}", modifier = Modifier.weight(1f))
                SummaryStat(label = "Stopped", value = "${usageSnapshot.failedTasks}", modifier = Modifier.weight(1f))
            }

            if (usageSnapshot.dailyHistory.isEmpty()) {
                MimoreEmptyState(
                    title = "No history yet",
                    description = "Daily task and step totals will appear after your first command.",
                )
            } else {
                MimoreSettingsGroup(header = "Daily history") {
                    usageSnapshot.dailyHistory.forEachIndexed { idx, bucket ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = bucket.localDate,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                                Text(
                                    text = "${bucket.completed} done · ${bucket.failed} stopped",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.mutedText,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "${bucket.tasks} tasks",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = p.primaryText,
                                )
                                Text(
                                    text = "${bucket.steps} steps",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.secondaryText,
                                )
                            }
                        }
                        if (idx < usageSnapshot.dailyHistory.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                thickness = 0.6.dp,
                                color = p.hairline,
                            )
                        }
                    }
                }
            }

            val onProGreen = if (p.isDark) Color(0xFF0E1B14) else Color(0xFFFFFEFA)
            Button(
                onClick = onOpenPro,
                colors = ButtonDefaults.buttonColors(
                    containerColor = p.success,
                    contentColor = onProGreen,
                ),
                elevation = ButtonDefaults.buttonElevation(
                    defaultElevation = if (p.isDark) 0.dp else 1.dp,
                    pressedElevation = 0.dp,
                ),
                shape = RoundedCornerShape(MimoreSpacing.buttonRadius),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    MimoreDiamondGemIcon(tint = onProGreen, size = 16.dp)
                    Text(
                        text = "View Mimore Pro",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun QuotaRow(
    title: String,
    counter: String,
    progress: Float?,
    note: String,
) {
    val p = MimoreTheme.palette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = p.primaryText,
            )
            Text(
                text = counter,
                style = MaterialTheme.typography.titleMedium,
                color = p.primaryText,
            )
        }
        if (progress != null) {
            MimoreUsageProgressBar(progress = progress)
        }
        Text(
            text = note,
            style = MaterialTheme.typography.bodySmall,
            color = p.secondaryText,
        )
    }
}

@Composable
private fun SummaryStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    MimoreSurfaceCard(modifier = modifier, subtle = true) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineLarge,
                color = p.primaryText,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
            )
        }
    }
}
