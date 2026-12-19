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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mimore.app.data.db.LibraryItemEntity
import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreEmptyState
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimorePulseDot
import com.mimore.app.ui.components.MimoreSearchIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.theme.MimoreTheme
import kotlin.math.roundToInt

@Composable
fun LibraryScreen(
    items: List<LibraryItemEntity>,
    preferences: AppPreferencesState,
    onToggleLibraryCapture: (Boolean) -> Unit,
    onAddManualNote: (String, String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearAll: () -> Unit,
    memories: List<MemoryRecordEntity> = emptyList(),
    onApproveMemory: (Long) -> Unit = {},
    onRejectMemory: (Long) -> Unit = {},
    onUpdateMemory: (Long, String, String) -> Unit = { _, _, _ -> },
    onDeleteMemory: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    var searchQuery by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf("All") }
    var showAddComposer by remember { mutableStateOf(false) }
    var noteTitle by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    val pendingMemories = remember(memories) {
        memories.filter { it.approvalStatus == MemoryApprovalStatus.PENDING_APPROVAL.wireValue }
    }
    val filteredMemories = remember(memories, searchQuery) {
        memories.filter { mem ->
            searchQuery.isBlank() ||
                mem.title.contains(searchQuery, ignoreCase = true) ||
                mem.content.contains(searchQuery, ignoreCase = true) ||
                mem.scopePackage.contains(searchQuery, ignoreCase = true)
        }
    }

    val filtered = remember(items, searchQuery, selectedTab) {
        items.filter { item ->
            val tabOk = when (selectedTab) {
                "Prices" -> item.category.equals("comparison", ignoreCase = true) || item.category.equals("prices", ignoreCase = true)
                "Files" -> item.category.equals("file", ignoreCase = true)
                "Notes" -> item.category.equals("note", ignoreCase = true) || item.category.equals("fact", ignoreCase = true)
                else -> true
            }
            val queryOk = searchQuery.isBlank() ||
                item.title.contains(searchQuery, ignoreCase = true) ||
                item.content.contains(searchQuery, ignoreCase = true) ||
                item.sourceApp.contains(searchQuery, ignoreCase = true)
            tabOk && queryOk
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        // Header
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
                    text = "Library",
                    style = MaterialTheme.typography.displaySmall,
                    color = p.primaryText,
                )
                Text(
                    text = if (showAddComposer) "Cancel" else "Add note",
                    style = MaterialTheme.typography.labelLarge,
                    color = p.primaryText,
                    modifier = Modifier
                        .clickable { showAddComposer = !showAddComposer }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }

        // Auto-save toggle strip
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MimoreSpacing.screenMargin),
                color = p.surface,
                shape = RoundedCornerShape(MimoreSpacing.cardRadius),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleLibraryCapture(!preferences.allowLibraryCapture) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Save useful results automatically",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = p.primaryText,
                    )
                    Switch(
                        checked = preferences.allowLibraryCapture,
                        onCheckedChange = onToggleLibraryCapture,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = p.onAccent,
                            checkedTrackColor = p.accent,
                            uncheckedThumbColor = p.secondaryText,
                            uncheckedTrackColor = p.secondaryBackground,
                            uncheckedBorderColor = p.border,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // Expandable add-note composer
        item {
            AnimatedVisibility(
                visible = showAddComposer,
                enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(160)) + fadeOut(tween(130)),
            ) {
                MimoreSurfaceCard(
                    modifier = Modifier
                        .padding(horizontal = MimoreSpacing.screenMargin)
                        .padding(bottom = 12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MimoreTextField(
                            value = noteTitle,
                            onValueChange = { noteTitle = it },
                            placeholder = "Title",
                        )
                        MimoreTextField(
                            value = noteBody,
                            onValueChange = { noteBody = it },
                            placeholder = "Details to keep",
                            singleLine = false,
                            minLines = 2,
                        )
                        MimorePrimaryButton(
                            text = "Save note",
                            enabled = noteTitle.isNotBlank() && noteBody.isNotBlank(),
                            onClick = {
                                onAddManualNote(noteTitle, noteBody)
                                noteTitle = ""
                                noteBody = ""
                                showAddComposer = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // Search input
        item {
            Box(modifier = Modifier.padding(horizontal = MimoreSpacing.screenMargin)) {
                MimoreTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Search saved items",
                    trailing = {
                        if (searchQuery.isNotEmpty()) {
                            MimoreCloseIcon(
                                tint = p.mutedText,
                                size = 14.dp,
                                modifier = Modifier
                                    .clickable { searchQuery = "" }
                                    .padding(4.dp),
                            )
                        } else {
                            MimoreSearchIcon(tint = p.mutedText, size = 15.dp)
                        }
                    },
                )
            }
            Spacer(Modifier.height(14.dp))
        }

        // Scrollable underline filter tabs
        item {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MimoreSpacing.screenMargin),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        listOf("All", "Prices", "Files", "Notes", "Memories").forEach { tab ->
                            val active = selectedTab == tab
                            val showPendingDot = tab == "Memories" && pendingMemories.isNotEmpty()
                            val tabColor by animateColorAsState(
                                targetValue = if (active) p.primaryText else p.mutedText,
                                animationSpec = tween(160),
                                label = "lib_tab_color",
                            )
                            val barWidth by animateDpAsState(
                                targetValue = if (active) 20.dp else 0.dp,
                                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                                label = "lib_tab_bar",
                            )
                            Column(
                                modifier = Modifier
                                    .clickable { selectedTab = tab }
                                    .padding(top = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = tab,
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        ),
                                        color = tabColor,
                                    )
                                    if (showPendingDot) {
                                        MimorePulseDot(active = true, color = p.success)
                                    }
                                }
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

                    if (selectedTab != "Memories" && items.isNotEmpty()) {
                        Text(
                            text = "Clear",
                            style = MaterialTheme.typography.labelMedium,
                            color = p.mutedText,
                            modifier = Modifier
                                .clickable(onClick = onClearAll)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
                HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
            }
        }

        // Pending memory approval notice
        if (pendingMemories.isNotEmpty() && selectedTab != "Memories") {
            item {
                val latestPending = pendingMemories.first()
                MimoreSurfaceCard(
                    modifier = Modifier
                        .padding(horizontal = MimoreSpacing.screenMargin)
                        .padding(top = 14.dp),
                    borderColor = p.warning.copy(alpha = 0.35f),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MimoreStatusBadge(
                                label = "Pending review (${pendingMemories.size})",
                                tone = MimoreBadgeTone.WARNING,
                            )
                            Text(
                                text = MemoryCategory.fromWire(latestPending.category).label,
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                            )
                        }
                        Text(
                            text = latestPending.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = p.primaryText,
                        )
                        Text(
                            text = latestPending.content,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier.padding(top = 2.dp),
                        ) {
                            Text(
                                text = "Approve",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = p.success,
                                modifier = Modifier
                                    .clickable { onApproveMemory(latestPending.id) }
                                    .padding(vertical = 4.dp),
                            )
                            Text(
                                text = "Dismiss",
                                style = MaterialTheme.typography.labelMedium,
                                color = p.mutedText,
                                modifier = Modifier
                                    .clickable { onRejectMemory(latestPending.id) }
                                    .padding(vertical = 4.dp),
                            )
                            Text(
                                text = "Review all",
                                style = MaterialTheme.typography.labelMedium,
                                color = p.secondaryText,
                                modifier = Modifier
                                    .clickable { selectedTab = "Memories" }
                                    .padding(vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }

        // List rows separated by hairlines directly on canvas
        if (selectedTab == "Memories") {
            if (filteredMemories.isEmpty()) {
                item {
                    Box(modifier = Modifier.padding(horizontal = MimoreSpacing.screenMargin)) {
                        MimoreEmptyState(
                            title = "No memories yet",
                            description = "Approved workflows, device habits, and corrections show up here so you can edit or delete them.",
                        )
                    }
                }
            } else {
                itemsIndexed(filteredMemories, key = { _, it -> "mem-${it.id}" }) { idx, mem ->
                    LibraryMemoryRow(
                        memory = mem,
                        onApprove = { onApproveMemory(mem.id) },
                        onReject = { onRejectMemory(mem.id) },
                        onUpdate = { newTitle, newContent -> onUpdateMemory(mem.id, newTitle, newContent) },
                        onDelete = { onDeleteMemory(mem.id) },
                        modifier = Modifier.animateItem(),
                    )
                    if (idx < filteredMemories.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = MimoreSpacing.screenMargin),
                            thickness = 0.6.dp,
                            color = p.hairline,
                        )
                    }
                }
            }
        } else if (filtered.isEmpty()) {
            item {
                Box(modifier = Modifier.padding(horizontal = MimoreSpacing.screenMargin)) {
                    MimoreEmptyState(
                        title = if (items.isEmpty()) "Nothing saved yet" else "No matches",
                        description = if (items.isEmpty()) {
                            "Price comparisons, files, and notes you keep will appear here."
                        } else {
                            "No saved items match \"$searchQuery\"."
                        },
                    )
                }
            }
        } else {
            itemsIndexed(filtered, key = { _, it -> it.id }) { idx, item ->
                LibraryItemRow(
                    item = item,
                    onCopy = { clipboard.setText(AnnotatedString("${item.title}\n${item.content}")) },
                    onDelete = { onDeleteItem(item.id) },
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
private fun LibraryItemRow(
    item: LibraryItemEntity,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val categoryLabel = when (item.category.lowercase()) {
        "comparison", "prices" -> "Price"
        "file" -> "File"
        else -> "Note"
    }
    val metaLine = if (item.sourceApp.isNotBlank()) {
        "$categoryLabel · ${item.sourceApp.replaceFirstChar { it.uppercase() }}"
    } else {
        categoryLabel
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = metaLine,
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Copy",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.secondaryText,
                    modifier = Modifier
                        .clickable(onClick = onCopy)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
                Text(
                    text = "Delete",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.mutedText,
                    modifier = Modifier
                        .clickable(onClick = onDelete)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }

        Text(
            text = item.title.replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.titleMedium,
            color = p.primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.content,
            style = MaterialTheme.typography.bodySmall,
            color = p.secondaryText,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LibraryMemoryRow(
    memory: MemoryRecordEntity,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onUpdate: (String, String) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    var editing by remember { mutableStateOf(false) }
    var editTitle by remember(memory.id, memory.title) { mutableStateOf(memory.title) }
    var editContent by remember(memory.id, memory.content) { mutableStateOf(memory.content) }

    val categoryLabel = MemoryCategory.fromWire(memory.category).label
    val scopeLabel = if (memory.scopePackage == "*" || memory.scopePackage.isBlank()) {
        "All apps"
    } else {
        memory.scopePackage.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }
    val confPct = (memory.confidence * 100f).roundToInt().coerceIn(0, 100)
    val isPending = memory.approvalStatus == MemoryApprovalStatus.PENDING_APPROVAL.wireValue

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$categoryLabel · $scopeLabel · $confPct%",
                style = MaterialTheme.typography.labelSmall,
                color = if (isPending) p.warning else p.mutedText,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (editing) "Cancel" else "Edit",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.secondaryText,
                    modifier = Modifier
                        .clickable { editing = !editing }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
                Text(
                    text = "Delete",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.mutedText,
                    modifier = Modifier
                        .clickable(onClick = onDelete)
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }

        if (editing) {
            MimoreTextField(
                value = editTitle,
                onValueChange = { editTitle = it },
                label = "Title",
                placeholder = "Memory title",
            )
            MimoreTextField(
                value = editContent,
                onValueChange = { editContent = it },
                label = "Details",
                placeholder = "Remembered workflow or detail",
                singleLine = false,
                minLines = 2,
            )
            MimorePrimaryButton(
                text = "Save",
                enabled = editTitle.isNotBlank() && editContent.isNotBlank(),
                onClick = {
                    onUpdate(editTitle, editContent)
                    editing = false
                },
            )
        } else {
            Text(
                text = memory.title,
                style = MaterialTheme.typography.titleMedium,
                color = p.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = memory.content,
                style = MaterialTheme.typography.bodySmall,
                color = p.secondaryText,
            )
            if (isPending) {
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = "Approve",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = p.success,
                        modifier = Modifier
                            .clickable(onClick = onApprove)
                            .padding(vertical = 4.dp),
                    )
                    Text(
                        text = "Reject",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.mutedText,
                        modifier = Modifier
                            .clickable(onClick = onReject)
                            .padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}
