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
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.ChevronRightIcon
import com.mimore.app.ui.components.MimoreAvatar
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimoreSearchIcon
import com.mimore.app.ui.components.MimoreSlidersIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.viewmodel.TaskSessionUi
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val drawerSectionOrder = listOf("Today", "Yesterday", "Previous 7 days", "Earlier")
private val drawerStarterPrompts = listOf(
    "Find a PDF in Downloads",
    "Compare prices for headphones",
    "Summarise my latest notifications",
)

@Composable
fun ActionsHistoryDrawer(
    sessions: List<TaskSessionUi>,
    preferences: AppPreferencesState,
    onNewCommand: (String?) -> Unit,
    onClose: () -> Unit,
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
    val groupedSessions = remember(filtered) {
        val now = System.currentTimeMillis()
        val today = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val weekAgo = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -7) }

        filtered
            .sortedByDescending { it.startedAtMs }
            .groupBy { session ->
                when {
                    session.startedAtMs >= today.timeInMillis -> "Today"
                    session.startedAtMs >= yesterday.timeInMillis -> "Yesterday"
                    session.startedAtMs >= weekAgo.timeInMillis -> "Previous 7 days"
                    else -> "Earlier"
                }
            }
    }

    ModalDrawerSheet(
        modifier = Modifier
            .fillMaxHeight()
            .widthIn(max = 304.dp),
        drawerContainerColor = p.background,
        drawerContentColor = p.primaryText,
        drawerShape = RoundedCornerShape(
            topEnd = MimoreSpacing.sheetRadius,
            bottomEnd = MimoreSpacing.sheetRadius,
        ),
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
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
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
                Surface(
                    color = p.secondaryBackground,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(36.dp)
                        .clickable(onClick = onClose),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        MimoreCloseIcon(tint = p.secondaryText, size = 15.dp)
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            Surface(
                color = p.accent,
                shape = RoundedCornerShape(16.dp),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clickable { onNewCommand(null) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    MimorePlusIcon(tint = p.onAccent, size = 17.dp)
                    Text(
                        text = "New command",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = p.onAccent,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Surface(
                color = p.secondaryBackground,
                shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MimoreSearchIcon(tint = p.mutedText, size = 16.dp)
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search history",
                                style = MaterialTheme.typography.bodyMedium,
                                color = p.mutedText,
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { searchQuery = "" },
                            contentAlignment = Alignment.Center,
                        ) {
                            MimoreCloseIcon(tint = p.mutedText, size = 13.dp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Recent commands",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.secondaryText,
                )
                if (searchQuery.isBlank() && filtered.isNotEmpty()) {
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.mutedText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onClearHistory)
                            .padding(horizontal = 5.dp, vertical = 3.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (filtered.isEmpty() && searchQuery.isBlank()) {
                    item(key = "empty-state") {
                        Column(
                            modifier = Modifier.padding(start = 4.dp, end = 8.dp, top = 22.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Text(
                                text = "A fresh start.",
                                style = MaterialTheme.typography.titleMedium,
                                color = p.primaryText,
                            )
                            Text(
                                text = "Try one of these commands to get going.",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.mutedText,
                            )
                        }
                    }
                    items(drawerStarterPrompts, key = { "starter-$it" }) { prompt ->
                        DrawerSuggestionRow(
                            prompt = prompt,
                            onClick = { onNewCommand(prompt) },
                        )
                    }
                } else if (filtered.isEmpty()) {
                    item(key = "no-results") {
                        Text(
                            text = "No matching commands.",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.mutedText,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 18.dp),
                        )
                    }
                } else {
                    drawerSectionOrder.forEach { section ->
                        val sectionSessions = groupedSessions[section].orEmpty()
                        if (sectionSessions.isNotEmpty()) {
                            item(key = "section-$section") {
                                Text(
                                    text = section,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.mutedText,
                                    modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 5.dp),
                                )
                            }
                            items(sectionSessions, key = { it.taskId }) { session ->
                                DrawerTaskRow(
                                    session = session,
                                    onClick = { onOpenTask(session) },
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(thickness = 0.7.dp, color = p.hairline)
            Spacer(Modifier.height(10.dp))

            Surface(
                color = p.accentSubtle,
                shape = CircleShape,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onOpenPro),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = "PRO",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = p.accent,
                    )
                    Text(
                        text = if (preferences.proWaitlistJoined) "On waitlist" else "Explore Pro",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.secondaryText,
                    )
                    ChevronRightIcon(tint = p.accent, size = 11.dp)
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(MimoreSpacing.fieldRadius))
                        .clickable(onClick = onOpenProfile)
                        .padding(horizontal = 5.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MimoreAvatar(
                        displayName = preferences.effectiveDisplayName,
                        photoUriOrUrl = preferences.profilePhotoUri.ifBlank { null },
                        size = 36.dp,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = preferences.effectiveDisplayName,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = p.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (preferences.isSignedIn) "Signed in" else "Local profile",
                            style = MaterialTheme.typography.labelSmall,
                            color = p.mutedText,
                            maxLines = 1,
                        )
                    }
                }

                Surface(
                    color = p.secondaryBackground,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(42.dp)
                        .clickable(onClick = onOpenSettings),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        MimoreSlidersIcon(tint = p.secondaryText, size = 17.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerSuggestionRow(
    prompt: String,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(p.accent.copy(alpha = 0.8f)),
        )
        Text(
            text = prompt,
            style = MaterialTheme.typography.bodySmall,
            color = p.primaryText,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        ChevronRightIcon(tint = p.mutedText, size = 12.dp)
    }
}

@Composable
private fun DrawerTaskRow(
    session: TaskSessionUi,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    val timeText = remember(session.startedAtMs) {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(session.startedAtMs))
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
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 11.dp),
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
                text = timeText + " · " + session.steps.size + " steps",
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
            )
        }
    }
}
