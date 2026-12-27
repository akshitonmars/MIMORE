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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mimore.app.data.db.LibraryItemEntity
import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.db.RoomLibrarySink
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.usage.MemoryStorageStats
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreDiamondGemIcon
import com.mimore.app.ui.components.MimoreEmptyState
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSearchIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.components.MimoreUsageProgressBar
import com.mimore.app.ui.components.mimoreSoftShadow
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import kotlin.math.roundToInt

enum class LibrarySection {
    SAVED,
    MEMORY,
}

@Composable
fun LibraryScreen(
    items: List<LibraryItemEntity>,
    preferences: AppPreferencesState,
    onToggleLibraryCapture: (Boolean) -> Unit,
    onAddManualNote: (String, String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearAll: () -> Unit,
    memories: List<MemoryRecordEntity> = emptyList(),
    memoryStorage: MemoryStorageStats = MemoryStorageStats(),
    initialSection: LibrarySection = LibrarySection.SAVED,
    onSectionChanged: (LibrarySection) -> Unit = {},
    onApproveMemory: (Long) -> Unit = {},
    onRejectMemory: (Long) -> Unit = {},
    onUpdateMemory: (Long, String, String) -> Unit = { _, _, _ -> },
    onDeleteMemory: (Long) -> Unit = {},
    onOpenPro: () -> Unit = {},
    bottomOverlayDp: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    var activeSection by remember { mutableStateOf(initialSection) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("All") }
    var showAddComposer by remember { mutableStateOf(false) }
    var noteTitle by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(initialSection) {
        activeSection = initialSection
    }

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

    // Files are reserved for Mimore Pro — exclude them from Library completely.
    val categorizedLibraryItems = remember(items) {
        items
            .filterNot { it.category.equals("file", ignoreCase = true) || it.category.equals("files", ignoreCase = true) }
            .map { item ->
                val displayCategory = RoomLibrarySink.normalizeCategory(
                    raw = item.category,
                    goal = item.promptGoal.ifBlank { item.title },
                    content = item.content,
                )
                item to displayCategory
            }
    }

    val dynamicFilterTabs = remember(categorizedLibraryItems) {
        val cats = categorizedLibraryItems.map { it.second }.distinct().sorted()
        listOf("All") + cats
    }

    LaunchedEffect(dynamicFilterTabs) {
        if (selectedFilter !in dynamicFilterTabs) {
            selectedFilter = "All"
        }
    }

    val filteredItems = remember(categorizedLibraryItems, searchQuery, selectedFilter) {
        categorizedLibraryItems.filter { (item, category) ->
            val tabOk = selectedFilter == "All" || category.equals(selectedFilter, ignoreCase = true)
            val queryOk = searchQuery.isBlank() ||
                item.title.contains(searchQuery, ignoreCase = true) ||
                item.content.contains(searchQuery, ignoreCase = true) ||
                item.sourceApp.contains(searchQuery, ignoreCase = true) ||
                category.contains(searchQuery, ignoreCase = true)
            tabOk && queryOk
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = MimoreSpacing.screenMargin,
            end = MimoreSpacing.screenMargin,
            top = 18.dp,
            bottom = bottomOverlayDp + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text(
                    text = if (activeSection == LibrarySection.MEMORY) "Memory" else "Library",
                    style = MaterialTheme.typography.displaySmall,
                    color = p.primaryText,
                    modifier = Modifier.align(Alignment.Center),
                )
                if (activeSection == LibrarySection.SAVED) {
                    Text(
                        text = if (showAddComposer) "Cancel" else "+ Add note",
                        style = MaterialTheme.typography.labelLarge,
                        color = p.accent,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .clickable { showAddComposer = !showAddComposer }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Dedicated top-level tab layer separating Saved from Memory
        item {
            Surface(
                color = p.secondaryBackground,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(LibrarySection.SAVED, LibrarySection.MEMORY).forEach { section ->
                        val active = activeSection == section
                        val bg by animateColorAsState(
                            targetValue = if (active) p.surface else p.secondaryBackground,
                            animationSpec = tween(160),
                            label = "library_section_bg",
                        )
                        val labelColor by animateColorAsState(
                            targetValue = if (active) p.primaryText else p.mutedText,
                            animationSpec = tween(160),
                            label = "library_section_fg",
                        )
                        val label = when (section) {
                            LibrarySection.SAVED -> "Saved"
                            LibrarySection.MEMORY -> if (pendingMemories.isNotEmpty()) {
                                "Memory (${pendingMemories.size})"
                            } else {
                                "Memory"
                            }
                        }
                        Surface(
                            color = bg,
                            shape = RoundedCornerShape(11.dp),
                            shadowElevation = if (active && !p.isDark) 1.dp else 0.dp,
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    activeSection = section
                                    showAddComposer = false
                                    searchQuery = ""
                                    onSectionChanged(section)
                                },
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = labelColor,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }

        if (activeSection == LibrarySection.SAVED) {
            item {
                MimoreSurfaceCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleLibraryCapture(!preferences.allowLibraryCapture) },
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
            }

            item {
                AnimatedVisibility(
                    visible = showAddComposer,
                    enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(160)) + fadeOut(tween(130)),
                ) {
                    MimoreSurfaceCard(elevated = true) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            MimoreTextField(
                                value = noteTitle,
                                onValueChange = { noteTitle = it },
                                placeholder = "Title",
                            )
                            MimoreTextField(
                                value = noteBody,
                                onValueChange = { noteBody = it },
                                placeholder = "Details to keep in your Library",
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

            item {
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

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        dynamicFilterTabs.forEach { tab ->
                            val active = selectedFilter == tab
                            val tabColor by animateColorAsState(
                                targetValue = if (active) p.primaryText else p.mutedText,
                                animationSpec = tween(160),
                                label = "lib_filter_color",
                            )
                            val barWidth by animateDpAsState(
                                targetValue = if (active) 20.dp else 0.dp,
                                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                                label = "lib_filter_bar",
                            )
                            Column(
                                modifier = Modifier
                                    .clickable { selectedFilter = tab }
                                    .padding(top = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = tab,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = tabColor,
                                )
                                Spacer(Modifier.height(5.dp))
                                Box(
                                    modifier = Modifier
                                        .width(barWidth)
                                        .height(2.5.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(p.accent),
                                )
                            }
                        }
                    }

                    if (categorizedLibraryItems.isNotEmpty()) {
                        Text(
                            text = "Clear all",
                            style = MaterialTheme.typography.labelMedium,
                            color = p.mutedText,
                            modifier = Modifier
                                .clickable(onClick = onClearAll)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            if (filteredItems.isEmpty()) {
                item {
                    MimoreEmptyState(
                        title = if (categorizedLibraryItems.isEmpty()) "Nothing saved yet" else "No matches",
                        description = if (categorizedLibraryItems.isEmpty()) {
                            "Saved insights and notes will be organized automatically into categories here."
                        } else {
                            "No saved items match \"$searchQuery\"."
                        },
                    )
                }
            } else {
                items(filteredItems, key = { it.first.id }) { (item, categoryLabel) ->
                    LibraryItemCard(
                        item = item,
                        categoryLabel = categoryLabel,
                        onCopy = { clipboard.setText(AnnotatedString("${item.title}\n${item.content}")) },
                        onDelete = { onDeleteItem(item.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        } else {
            // Dedicated Memory tab with storage meter
            item {
                MimoreSurfaceCard(
                    onClick = if (!memoryStorage.isPro) onOpenPro else null,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Memory space",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = p.primaryText,
                            )
                            Text(
                                text = "${memoryStorage.usedPercent}% used",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = when {
                                    memoryStorage.usedPercent >= 95 -> p.danger
                                    memoryStorage.usedPercent >= 80 -> p.warning
                                    memoryStorage.isPro -> p.success
                                    else -> p.primaryText
                                },
                            )
                        }
                        MimoreUsageProgressBar(
                            progress = memoryStorage.usedRatio,
                            highlightColor = if (memoryStorage.isPro && memoryStorage.usedPercent < 80) p.success else null,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${memoryStorage.itemCount} items",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                            )
                            if (!memoryStorage.isPro) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    MimoreDiamondGemIcon(tint = p.success, size = 12.dp)
                                    Text(
                                        text = "More in Pro",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = p.success,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                MimoreTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Search memories",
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

            if (filteredMemories.isEmpty()) {
                item {
                    MimoreEmptyState(
                        title = "No memories yet",
                        description = "Approved workflows, device habits, and corrections appear here so you can review, edit, or delete them.",
                    )
                }
            } else {
                items(filteredMemories, key = { "mem-${it.id}" }) { mem ->
                    LibraryMemoryCard(
                        memory = mem,
                        onApprove = { onApproveMemory(mem.id) },
                        onReject = { onRejectMemory(mem.id) },
                        onUpdate = { newTitle, newContent -> onUpdateMemory(mem.id, newTitle, newContent) },
                        onDelete = { onDeleteMemory(mem.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryItemCard(
    item: LibraryItemEntity,
    categoryLabel: String,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    val metaLine = if (item.sourceApp.isNotBlank()) {
        "$categoryLabel · ${item.sourceApp.replaceFirstChar { it.uppercase() }}"
    } else {
        categoryLabel
    }

    val shape = RoundedCornerShape(MimoreSpacing.cardRadius)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .springyPressScale(interaction, pressedScale = 0.985f)
            .mimoreSoftShadow(
                shape = shape,
                elevation = if (p.isDark) 1.dp else 4.dp,
                isDark = p.isDark,
                tint = p.primaryText,
            )
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
        color = p.surface,
        shape = shape,
        shadowElevation = 0.dp,
        border = BorderStroke(0.6.dp, if (p.isDark) p.hairline else p.border),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = p.accent,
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
}

@Composable
private fun LibraryMemoryCard(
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

    MimoreSurfaceCard(
        modifier = modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
        borderColor = if (isPending) p.warning.copy(alpha = 0.4f) else null,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "$categoryLabel · $scopeLabel · $confPct%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isPending) p.warning else p.accent,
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
}
