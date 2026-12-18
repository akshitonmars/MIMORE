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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.LibraryItemEntity
import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.MimorePulseDot
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreColors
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
                    text = "Library",
                    style = MaterialTheme.typography.displaySmall,
                    color = MimoreColors.InkPrimary,
                )
                Text(
                    text = if (showAddComposer) "Close" else "+ Add note",
                    style = MaterialTheme.typography.labelMedium,
                    color = MimoreColors.InkPrimary,
                    modifier = Modifier.clickable { showAddComposer = !showAddComposer },
                )
            }
        }

        // Single-row clean consent strip
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MimoreColors.SurfaceWell,
                shape = RoundedCornerShape(14.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Save useful info automatically",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkPrimary,
                    )
                    Switch(
                        checked = preferences.allowLibraryCapture,
                        onCheckedChange = onToggleLibraryCapture,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MimoreColors.SurfaceCard,
                            checkedTrackColor = MimoreColors.InkPrimary,
                            uncheckedThumbColor = MimoreColors.InkSecondary,
                            uncheckedTrackColor = MimoreColors.CardBorder,
                        ),
                    )
                }
            }
        }

        item {
            AnimatedVisibility(
                visible = showAddComposer,
                enter = expandVertically(tween(240)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MimoreColors.SurfaceCard,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = noteTitle,
                            onValueChange = { noteTitle = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Title") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MimoreColors.InkPrimary,
                                unfocusedBorderColor = MimoreColors.CardBorder,
                            ),
                            shape = RoundedCornerShape(10.dp),
                        )
                        OutlinedTextField(
                            value = noteBody,
                            onValueChange = { noteBody = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Details to keep in Library...") },
                            minLines = 2,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MimoreColors.InkPrimary,
                                unfocusedBorderColor = MimoreColors.CardBorder,
                            ),
                            shape = RoundedCornerShape(10.dp),
                        )
                        Button(
                            onClick = {
                                onAddManualNote(noteTitle, noteBody)
                                noteTitle = ""
                                noteBody = ""
                                showAddComposer = false
                            },
                            enabled = noteTitle.isNotBlank() && noteBody.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MimoreColors.InkPrimary,
                                contentColor = MimoreColors.SurfaceCard,
                            ),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Save note", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        // Borderless rounded search bar
        item {
            Surface(
                color = MimoreColors.SurfaceWell,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search saved items...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MimoreColors.InkMuted,
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MimoreColors.InkPrimary),
                        cursorBrush = SolidColor(MimoreColors.InkPrimary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Clean underline filter tabs
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    listOf("All", "Prices", "Files", "Notes", "Memories").forEach { tab ->
                        val active = selectedTab == tab
                        val showPendingDot = tab == "Memories" && pendingMemories.isNotEmpty()
                        val tabColor by animateColorAsState(
                            targetValue = if (active) MimoreColors.InkPrimary else MimoreColors.InkMuted,
                            animationSpec = tween(180),
                            label = "lib_tab_color",
                        )
                        val barWidth by animateDpAsState(
                            targetValue = if (active) 18.dp else 0.dp,
                            animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            label = "lib_tab_bar",
                        )
                        Column(
                            modifier = Modifier.clickable { selectedTab = tab },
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
                                    MimorePulseDot(active = true, color = MimoreColors.StatusGreen)
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .width(barWidth)
                                    .height(2.dp)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(MimoreColors.InkPrimary),
                            )
                        }
                    }
                }
                if (selectedTab != "Memories" && items.isNotEmpty()) {
                    Text(
                        text = "Clear all",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkMuted,
                        modifier = Modifier.clickable(onClick = onClearAll),
                    )
                }
            }
        }

        if (pendingMemories.isNotEmpty() && selectedTab != "Memories") {
            item {
                val latestPending = pendingMemories.first()
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MimoreColors.SurfaceCard,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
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
                                text = "Memory approval requested (${pendingMemories.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MimoreColors.InkPrimary,
                            )
                            Text(
                                text = MemoryCategory.fromWire(latestPending.category).label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.InkMuted,
                            )
                        }
                        Text(
                            text = latestPending.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MimoreColors.InkPrimary,
                        )
                        Text(
                            text = latestPending.content,
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "Approve",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MimoreColors.StatusGreen,
                                modifier = Modifier.clickable { onApproveMemory(latestPending.id) },
                            )
                            Text(
                                text = "Dismiss",
                                style = MaterialTheme.typography.labelMedium,
                                color = MimoreColors.InkMuted,
                                modifier = Modifier.clickable { onRejectMemory(latestPending.id) },
                            )
                            Text(
                                text = "Review all",
                                style = MaterialTheme.typography.labelMedium,
                                color = MimoreColors.InkSecondary,
                                modifier = Modifier.clickable { selectedTab = "Memories" },
                            )
                        }
                    }
                }
            }
        }

        if (selectedTab == "Memories") {
            if (filteredMemories.isEmpty()) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MimoreColors.SurfaceWell,
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(
                            text = "No structured memories saved yet. Approved workflows, device patterns, and corrections will appear here so you can inspect, edit, or delete them.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MimoreColors.InkSecondary,
                            modifier = Modifier.padding(18.dp),
                        )
                    }
                }
            } else {
                items(filteredMemories, key = { "mem-${it.id}" }) { mem ->
                    CleanMemoryCard(
                        memory = mem,
                        onApprove = { onApproveMemory(mem.id) },
                        onReject = { onRejectMemory(mem.id) },
                        onUpdate = { newTitle, newContent -> onUpdateMemory(mem.id, newTitle, newContent) },
                        onDelete = { onDeleteMemory(mem.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        } else if (filtered.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MimoreColors.SurfaceWell,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text(
                        text = if (items.isEmpty()) {
                            "Nothing saved yet. Useful price comparisons, files, and facts will appear here."
                        } else {
                            "No saved items match \"$searchQuery\"."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkSecondary,
                        modifier = Modifier.padding(18.dp),
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                CleanLibraryCard(
                    item = item,
                    onCopy = { clipboard.setText(AnnotatedString("${item.title}\n${item.content}")) },
                    onDelete = { onDeleteItem(item.id) },
                    modifier = Modifier.animateItem(),
                )
            }
        }

        item { Spacer(modifier = Modifier.height(100.dp)) }
    }
}

@Composable
private fun CleanLibraryCard(
    item: LibraryItemEntity,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardInteraction = remember { MutableInteractionSource() }
    val categoryLabel = when (item.category.lowercase()) {
        "comparison", "prices" -> "Prices"
        "file" -> "Files"
        else -> "Notes"
    }
    val metaLine = if (item.sourceApp.isNotBlank()) {
        "$categoryLabel from ${item.sourceApp.replaceFirstChar { it.uppercase() }}"
    } else {
        categoryLabel
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .springyPressScale(cardInteraction, pressedScale = 0.985f)
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
        color = MimoreColors.SurfaceCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.InkMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = "Copy",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkSecondary,
                        modifier = Modifier.clickable(onClick = onCopy),
                    )
                    Text(
                        text = "Delete",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkMuted,
                        modifier = Modifier.clickable(onClick = onDelete),
                    )
                }
            }

            Text(
                text = item.title.replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, lineHeight = 24.sp),
                color = MimoreColors.InkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.content,
                style = MaterialTheme.typography.bodySmall,
                color = MimoreColors.InkSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CleanMemoryCard(
    memory: MemoryRecordEntity,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onUpdate: (String, String) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardInteraction = remember { MutableInteractionSource() }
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

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .springyPressScale(cardInteraction, pressedScale = 0.985f)
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
        color = MimoreColors.SurfaceCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = if (isPending) 1.dp else 0.8.dp,
            color = if (isPending) MimoreColors.InkPrimary else MimoreColors.CardBorder,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "$categoryLabel · $scopeLabel · ${confPct}% confidence",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isPending) MimoreColors.InkPrimary else MimoreColors.InkMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = if (editing) "Cancel" else "Edit",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkSecondary,
                        modifier = Modifier.clickable { editing = !editing },
                    )
                    Text(
                        text = "Delete",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkMuted,
                        modifier = Modifier.clickable(onClick = onDelete),
                    )
                }
            }

            if (editing) {
                OutlinedTextField(
                    value = editTitle,
                    onValueChange = { editTitle = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Title") },
                )
                OutlinedTextField(
                    value = editContent,
                    onValueChange = { editContent = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    label = { Text("Remembered detail or workflow") },
                )
                Button(
                    onClick = {
                        onUpdate(editTitle, editContent)
                        editing = false
                    },
                    enabled = editTitle.isNotBlank() && editContent.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MimoreColors.InkPrimary,
                        contentColor = MimoreColors.SurfaceCard,
                    ),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Save correction", style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Text(
                    text = memory.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MimoreColors.InkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = memory.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = MimoreColors.InkSecondary,
                )
                if (isPending) {
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Approve & activate",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MimoreColors.StatusGreen,
                            modifier = Modifier.clickable(onClick = onApprove),
                        )
                        Text(
                            text = "Reject",
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.InkMuted,
                            modifier = Modifier.clickable(onClick = onReject),
                        )
                    }
                }
            }
        }
    }
}
