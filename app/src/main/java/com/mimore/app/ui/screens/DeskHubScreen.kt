package com.mimore.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.DeskBookmarkEntity
import com.mimore.app.data.db.DeskTabEntity
import com.mimore.app.data.db.DeskTaskEntity
import com.mimore.app.desk.DeskSourceLink
import com.mimore.app.desk.DeskTaskStatus
import com.mimore.app.desk.DeskTaskType
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.desk.DeskWatchInterval
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreDeskIcon
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeskHubScreen(
    tabs: List<DeskTabEntity>,
    bookmarks: List<DeskBookmarkEntity>,
    tasks: List<DeskTaskEntity>,
    decodeHighlights: (String) -> List<String>,
    decodeSources: (String) -> List<DeskSourceLink>,
    onBack: () -> Unit,
    onOpenUrlInTab: (String) -> Unit,
    onSelectTab: (DeskTabEntity) -> Unit,
    onCloseTab: (Long) -> Unit,
    onStartBackgroundTask: (type: DeskTaskType, goal: String, targetUrl: String, condition: String, intervalMinutes: Int) -> Unit,
    onStopTask: (DeskTaskEntity) -> Unit,
    onTogglePauseWatch: (DeskTaskEntity) -> Unit,
    onCheckWatchNow: (DeskTaskEntity) -> Unit,
    onViewLiveTask: (DeskTaskEntity) -> Unit,
    onDeleteTask: (Long) -> Unit,
) {
    val p = MimoreTheme.palette
    var inputText by remember { mutableStateOf("") }
    var showNewTaskSheet by remember { mutableStateOf(false) }
    var selectedTaskMode by remember { mutableStateOf(DeskTaskType.ONE_SHOT) }
    var sheetGoal by remember { mutableStateOf("") }
    var sheetUrl by remember { mutableStateOf("") }
    var sheetCondition by remember { mutableStateOf("") }
    var sheetInterval by remember { mutableStateOf(DeskWatchInterval.ONE_HOUR) }

    val activeRuns = remember(tasks) {
        tasks.filter {
            it.status == DeskTaskStatus.RUNNING.wire || it.status == DeskTaskStatus.NEEDS_USER.wire
        }
    }
    val watches = remember(tasks) {
        tasks.filter {
            (it.type == DeskTaskType.WATCH.wire || it.type == DeskTaskType.SCHEDULED.wire) &&
                it.status != DeskTaskStatus.RUNNING.wire &&
                it.status != DeskTaskStatus.NEEDS_USER.wire
        }
    }
    val completed = remember(tasks) {
        tasks.filter {
            it.type == DeskTaskType.ONE_SHOT.wire &&
                (it.status == DeskTaskStatus.DONE.wire || it.status == DeskTaskStatus.FAILED.wire || it.status == DeskTaskStatus.PAUSED.wire)
        }
    }
    val hasLiveRun = activeRuns.any { it.status == DeskTaskStatus.RUNNING.wire }

    if (showNewTaskSheet) {
        ModalBottomSheet(
            onDismissRequest = { showNewTaskSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.elevatedSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "New Desk Task",
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 22.sp,
                    color = p.primaryText,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        DeskTaskType.ONE_SHOT to "Background",
                        DeskTaskType.WATCH to "Watch page",
                        DeskTaskType.SCHEDULED to "Schedule",
                    ).forEach { (type, label) ->
                        val active = selectedTaskMode == type
                        Surface(
                            color = if (active) p.accentSubtle else p.surface,
                            shape = CircleShape,
                            border = BorderStroke(0.8.dp, if (active) p.accent else p.hairline),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { selectedTaskMode = type },
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (active) p.accent else p.secondaryText,
                                )
                            }
                        }
                    }
                }
                MimoreTextField(
                    value = sheetGoal,
                    onValueChange = { sheetGoal = it },
                    label = if (selectedTaskMode == DeskTaskType.WATCH) "What are you watching?" else "Goal",
                    placeholder = when (selectedTaskMode) {
                        DeskTaskType.WATCH -> "Alert if price drops under ₹25,000"
                        DeskTaskType.SCHEDULED -> "Summarize daily AI headlines"
                        else -> "Compare Redmi Note vs Moto Edge under ₹25k"
                    },
                )
                MimoreTextField(
                    value = sheetUrl,
                    onValueChange = { sheetUrl = it },
                    label = "Target URL (optional for search)",
                    placeholder = "https://…",
                )
                if (selectedTaskMode != DeskTaskType.ONE_SHOT) {
                    if (selectedTaskMode == DeskTaskType.WATCH) {
                        MimoreTextField(
                            value = sheetCondition,
                            onValueChange = { sheetCondition = it },
                            label = "Trigger condition",
                            placeholder = "Price below ₹25,000 or back in stock",
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DeskWatchInterval.entries.forEach { iv ->
                            val active = sheetInterval == iv
                            Surface(
                                color = if (active) p.accentSubtle else p.surface,
                                shape = CircleShape,
                                border = BorderStroke(0.8.dp, if (active) p.accent else p.hairline),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { sheetInterval = iv },
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = iv.label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        ),
                                        color = if (active) p.accent else p.secondaryText,
                                    )
                                }
                            }
                        }
                    }
                }
                val canSubmit = sheetGoal.isNotBlank() &&
                    (selectedTaskMode == DeskTaskType.ONE_SHOT || sheetUrl.isNotBlank())
                Surface(
                    color = if (canSubmit) p.accent else p.secondaryBackground,
                    shape = RoundedCornerShape(MimoreSpacing.buttonRadius),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clickable(enabled = canSubmit) {
                            val g = sheetGoal.trim()
                            val u = if (sheetUrl.isNotBlank()) DeskUrlHelper.normalizeUrl(sheetUrl) else ""
                            val c = sheetCondition.trim().ifBlank { g }
                            sheetGoal = ""
                            sheetUrl = ""
                            sheetCondition = ""
                            showNewTaskSheet = false
                            onStartBackgroundTask(selectedTaskMode, g, u, c, sheetInterval.minutes)
                        },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = when (selectedTaskMode) {
                                DeskTaskType.ONE_SHOT -> "Run in background"
                                DeskTaskType.WATCH -> "Start watching"
                                DeskTaskType.SCHEDULED -> "Schedule digest"
                            },
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (canSubmit) p.onAccent else p.mutedText,
                        )
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(p.surface)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                MimoreBackIcon(tint = p.primaryText, size = 16.dp)
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MimoreDeskIcon(isActiveRunning = hasLiveRun, tint = p.primaryText, size = 20.dp)
                Text(
                    text = "Mimore Desk",
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                color = p.surface,
                shape = CircleShape,
                border = BorderStroke(0.7.dp, p.hairline),
                modifier = Modifier.clickable { onOpenUrlInTab("https://duckduckgo.com/") },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MimorePlusIcon(tint = p.primaryText, size = 12.dp)
                    Text(
                        text = "Tab",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = p.primaryText,
                    )
                }
            }
            Surface(
                color = p.accentSubtle,
                shape = CircleShape,
                border = BorderStroke(0.7.dp, p.accent.copy(alpha = 0.35f)),
                modifier = Modifier.clickable {
                    selectedTaskMode = DeskTaskType.ONE_SHOT
                    showNewTaskSheet = true
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MimorePlusIcon(tint = p.accent, size = 12.dp)
                    Text(
                        text = "Task",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = p.accent,
                    )
                }
            }
        }

        // Sectioned feed
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = MimoreSpacing.screenMargin,
                vertical = 8.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Active Runs (RUNNING / NEEDS_USER)
            if (activeRuns.isNotEmpty()) {
                item(key = "sec_active") {
                    DeskSectionLabel("ACTIVE RUNS")
                }
                items(activeRuns, key = { "active_${it.id}" }) { task ->
                    val needsUser = task.status == DeskTaskStatus.NEEDS_USER.wire
                    Surface(
                        color = p.surface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(0.8.dp, if (needsUser) p.warning.copy(alpha = 0.45f) else p.accent.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MimoreDeskIcon(isActiveRunning = !needsUser, tint = if (needsUser) p.warning else p.primaryText, size = 16.dp)
                                Text(
                                    text = task.goal,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Text(
                                text = task.pauseReason?.takeIf { needsUser }
                                    ?: task.statusLine.ifBlank { "Working in background…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (needsUser) p.warning else p.secondaryText,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Surface(
                                    color = p.elevatedSurface,
                                    shape = CircleShape,
                                    border = BorderStroke(0.7.dp, p.hairline),
                                    modifier = Modifier.clickable { onViewLiveTask(task) },
                                ) {
                                    Text(
                                        text = if (needsUser) "Open & tap" else "View Live",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = p.primaryText,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                                Surface(
                                    color = p.secondaryBackground,
                                    shape = CircleShape,
                                    modifier = Modifier.clickable { onStopTask(task) },
                                ) {
                                    Text(
                                        text = "Stop",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = p.danger,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Open Tabs Strip
            if (tabs.isNotEmpty()) {
                item(key = "sec_tabs") {
                    DeskSectionLabel("OPEN TABS (${tabs.size})")
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(tabs, key = { "tab_${it.id}" }) { tab ->
                            Surface(
                                color = p.surface,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(0.7.dp, p.hairline),
                                modifier = Modifier
                                    .width(176.dp)
                                    .clickable { onSelectTab(tab) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = tab.title.ifBlank { DeskUrlHelper.extractDomain(tab.url) },
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = p.primaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = DeskUrlHelper.extractDomain(tab.url),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = p.mutedText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(p.secondaryBackground)
                                            .clickable { onCloseTab(tab.id) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MimoreCloseIcon(tint = p.secondaryText, size = 9.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Watching & Scheduled
            if (watches.isNotEmpty()) {
                item(key = "sec_watches") {
                    DeskSectionLabel("WATCHING & SCHEDULED")
                }
                items(watches, key = { "watch_${it.id}" }) { task ->
                    val paused = task.status == DeskTaskStatus.PAUSED.wire
                    val checkedText = remember(task.lastCheckedAt) {
                        if (task.lastCheckedAt <= 0L) "Pending"
                        else SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(task.lastCheckedAt))
                    }
                    Surface(
                        color = p.surface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(0.7.dp, p.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = task.goal,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = DeskWatchInterval.fromMinutes(task.intervalMinutes).label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (paused) p.mutedText else p.accent,
                                )
                            }
                            Text(
                                text = "${DeskUrlHelper.extractDomain(task.targetUrl)} · $checkedText · ${task.statusLine}",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.secondaryText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (task.resultSummary.isNotBlank()) {
                                Text(
                                    text = task.resultSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.primaryText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Surface(
                                    color = p.secondaryBackground,
                                    shape = CircleShape,
                                    modifier = Modifier.clickable { onCheckWatchNow(task) },
                                ) {
                                    Text(
                                        text = "Check now",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = p.primaryText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                                Surface(
                                    color = p.secondaryBackground,
                                    shape = CircleShape,
                                    modifier = Modifier.clickable { onTogglePauseWatch(task) },
                                ) {
                                    Text(
                                        text = if (paused) "Resume" else "Pause",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = p.secondaryText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                                Surface(
                                    color = p.secondaryBackground,
                                    shape = CircleShape,
                                    modifier = Modifier.clickable { onDeleteTask(task.id) },
                                ) {
                                    Text(
                                        text = "Remove",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.danger,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Completed Result Cards
            if (completed.isNotEmpty()) {
                item(key = "sec_completed") {
                    DeskSectionLabel("COMPLETED")
                }
                items(completed, key = { "done_${it.id}" }) { task ->
                    val highlights = remember(task.resultHighlightsJson) { decodeHighlights(task.resultHighlightsJson) }
                    val sources = remember(task.resultSourcesJson) { decodeSources(task.resultSourcesJson) }
                    Surface(
                        color = p.surface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(0.7.dp, p.hairline),
                        modifier = Modifier.fillMaxWidth(),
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
                                Text(
                                    text = task.resultTitle.ifBlank { task.goal },
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.primaryText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = if (task.status == DeskTaskStatus.FAILED.wire) "Failed" else "Done",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (task.status == DeskTaskStatus.FAILED.wire) p.danger else p.success,
                                )
                            }
                            if (task.resultSummary.isNotBlank()) {
                                Text(
                                    text = task.resultSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                )
                            }
                            if (highlights.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    highlights.take(5).forEach { b ->
                                        Text(
                                            text = "• $b",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = p.primaryText,
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (task.targetUrl.startsWith("http")) {
                                    Surface(
                                        color = p.elevatedSurface,
                                        shape = CircleShape,
                                        border = BorderStroke(0.7.dp, p.hairline),
                                        modifier = Modifier.clickable { onOpenUrlInTab(task.targetUrl) },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text("Open tab", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = p.primaryText)
                                            NorthEastArrowIcon(tint = p.secondaryText, size = 10.dp)
                                        }
                                    }
                                }
                                sources.take(3).forEach { src ->
                                    Surface(
                                        color = p.secondaryBackground,
                                        shape = CircleShape,
                                        modifier = Modifier.clickable { onOpenUrlInTab(src.url) },
                                    ) {
                                        Text(
                                            text = src.title.ifBlank { DeskUrlHelper.extractDomain(src.url) },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = p.secondaryText,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bookmarks quick strip
            if (bookmarks.isNotEmpty()) {
                item(key = "sec_bookmarks") {
                    DeskSectionLabel("BOOKMARKS")
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        bookmarks.take(8).forEach { bm ->
                            Surface(
                                color = p.secondaryBackground,
                                shape = CircleShape,
                                modifier = Modifier.clickable { onOpenUrlInTab(bm.url) },
                            ) {
                                Text(
                                    text = bm.title.ifBlank { DeskUrlHelper.extractDomain(bm.url) },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.primaryText,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Empty editorial welcome state
            if (activeRuns.isEmpty() && tabs.isEmpty() && watches.isEmpty() && completed.isEmpty()) {
                item(key = "desk_empty") {
                    Surface(
                        color = p.surface,
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(0.7.dp, p.hairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 18.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MimoreDeskIcon(isActiveRunning = false, tint = p.accent, size = 28.dp)
                            Text(
                                text = "Your standalone AI browser & background desk.",
                                fontFamily = NewsreaderFontFamily,
                                fontSize = 22.sp,
                                color = p.primaryText,
                            )
                            Text(
                                text = "Open tabs with lightweight ad blocking, compare products across open tabs, run web research in the background, or watch pages with zero-token change checks.",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.secondaryText,
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(8.dp)) }
        }

        // Unified Command / URL Bar + Quick Chips at bottom
        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(p.background)
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                listOf(
                    "Browse" to {
                        val q = inputText.trim()
                        onOpenUrlInTab(DeskUrlHelper.normalizeUrl(q))
                        inputText = ""
                    },
                    "Run in background" to {
                        val q = inputText.trim()
                        if (q.isNotBlank()) {
                            onStartBackgroundTask(DeskTaskType.ONE_SHOT, q, "", q, 60)
                            inputText = ""
                        } else {
                            selectedTaskMode = DeskTaskType.ONE_SHOT
                            showNewTaskSheet = true
                        }
                    },
                    "Watch page" to {
                        selectedTaskMode = DeskTaskType.WATCH
                        sheetUrl = if (DeskUrlHelper.looksLikeUrl(inputText)) inputText.trim() else ""
                        sheetGoal = if (!DeskUrlHelper.looksLikeUrl(inputText)) inputText.trim() else ""
                        showNewTaskSheet = true
                    },
                    "Schedule" to {
                        selectedTaskMode = DeskTaskType.SCHEDULED
                        sheetUrl = if (DeskUrlHelper.looksLikeUrl(inputText)) inputText.trim() else ""
                        sheetGoal = if (!DeskUrlHelper.looksLikeUrl(inputText)) inputText.trim() else ""
                        showNewTaskSheet = true
                    },
                ).forEach { (label, action) ->
                    Surface(
                        color = p.surface,
                        shape = CircleShape,
                        border = BorderStroke(0.7.dp, p.hairline),
                        modifier = Modifier.clickable(onClick = action),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = p.secondaryText,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            Surface(
                color = p.elevatedSurface,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(0.85.dp, p.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (inputText.isEmpty()) {
                            Text(
                                text = "Enter URL or research goal…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = p.mutedText,
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val canGo = inputText.isNotBlank()
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (canGo) p.accent else p.secondaryBackground)
                            .clickable(enabled = canGo) {
                                val raw = inputText.trim()
                                inputText = ""
                                if (DeskUrlHelper.looksLikeUrl(raw)) {
                                    onOpenUrlInTab(DeskUrlHelper.normalizeUrl(raw))
                                } else {
                                    onStartBackgroundTask(DeskTaskType.ONE_SHOT, raw, "", raw, 60)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        ArrowUpwardIcon(
                            tint = if (canGo) p.onAccent else p.mutedText,
                            size = 15.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeskSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
        ),
        color = MimoreTheme.palette.mutedText,
        modifier = Modifier.padding(horizontal = 2.dp),
    )
}
