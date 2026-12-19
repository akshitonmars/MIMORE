package com.mimore.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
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
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.ChevronRightIcon
import com.mimore.app.ui.components.MimoreAvatar
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimoreSearchIcon
import com.mimore.app.ui.components.MimoreSlidersIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.viewmodel.TaskSessionUi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActionsHistoryDrawer(
    sessions: List<TaskSessionUi>,
    preferences: AppPreferencesState,
    onNewCommand: () -> Unit,
    onOpenTask: (TaskSessionUi) -> Unit,
    onClearHistory: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPro: () -> Unit,
) {
    val p = MimoreTheme.palette
    var searchQuery by remember { mutableStateOf("") }

    val filtered = remember(sessions, searchQuery) {
        val base = sessions.filter { !it.goal.startsWith("VIP Notification", ignoreCase = true) }
        if (searchQuery.isBlank()) base
        else base.filter {
            it.goal.contains(searchQuery, ignoreCase = true) ||
                it.summary.contains(searchQuery, ignoreCase = true)
        }
    }

    ModalDrawerSheet(
        modifier = Modifier
            .fillMaxHeight()
            .widthIn(max = 304.dp),
        drawerContainerColor = p.background,
        drawerContentColor = p.primaryText,
        drawerShape = RoundedCornerShape(topEnd = MimoreSpacing.sheetRadius, bottomEnd = MimoreSpacing.sheetRadius),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MimorePorcupineMark(size = 22.dp, tint = p.accent)
                Text(
                    text = "Mimore",
                    fontFamily = NewsreaderFontFamily,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.headlineMedium,
                    color = p.primaryText,
                )
            }

            Spacer(Modifier.height(14.dp))

            Surface(
                color = p.surface,
                shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                shadowElevation = if (p.isDark) 0.dp else 1.5.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onNewCommand),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MimorePlusIcon(tint = p.accent, size = 16.dp)
                    Text(
                        text = "New command",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        color = p.primaryText,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            MimoreTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "Search history",
                trailing = {
                    MimoreSearchIcon(tint = p.mutedText, size = 15.dp)
                },
            )

            Spacer(Modifier.height(18.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Recent tasks",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.secondaryText,
                )
                if (sessions.isNotEmpty()) {
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.mutedText,
                        modifier = Modifier
                            .clickable(onClick = onClearHistory)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (filtered.isEmpty()) {
                    item {
                        Text(
                            text = if (searchQuery.isBlank()) {
                                "Commands you run will show up here."
                            } else {
                                "No matching tasks."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = p.mutedText,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 16.dp),
                        )
                    }
                } else {
                    items(filtered.take(40), key = { it.taskId }) { session ->
                        DrawerTaskRow(session = session, onClick = { onOpenTask(session) })
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
            Spacer(Modifier.height(6.dp))

            Surface(
                color = p.accentSubtle,
                shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenPro),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "Mimore Pro",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = p.primaryText,
                        )
                        Text(
                            text = if (preferences.proWaitlistJoined) "On waitlist" else "Join waitlist",
                            style = MaterialTheme.typography.labelSmall,
                            color = p.accent,
                        )
                    }
                    ChevronRightIcon(tint = p.accent, size = 13.dp)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(MimoreSpacing.fieldRadius))
                    .clickable(onClick = onOpenProfile)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MimoreAvatar(
                    displayName = preferences.effectiveDisplayName,
                    photoUriOrUrl = preferences.profilePhotoUri.ifBlank { null },
                    size = 30.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preferences.effectiveDisplayName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = p.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (preferences.isSignedIn) preferences.profileEmail else "Local profile",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(MimoreSpacing.fieldRadius))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MimoreSlidersIcon(tint = p.secondaryText, size = 17.dp)
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.primaryText,
                    modifier = Modifier.weight(1f),
                )
                ChevronRightIcon(tint = p.mutedText, size = 13.dp)
            }
        }
    }
}

@Composable
private fun DrawerTaskRow(
    session: TaskSessionUi,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    val timeText = remember(session.startedAtMs) {
        SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(session.startedAtMs))
    }
    val statusDotColor = when (session.status) {
        "COMPLETED" -> p.success
        "RUNNING" -> p.primaryText
        "CANCELLED" -> p.warning
        else -> p.danger
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MimoreSpacing.chipRadius))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(statusDotColor),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = session.goal,
                style = MaterialTheme.typography.bodyMedium,
                color = p.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$timeText · ${session.steps.size} steps",
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
            )
        }
    }
}
