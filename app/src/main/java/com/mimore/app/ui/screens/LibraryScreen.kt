package com.mimore.app.ui.screens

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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.LibraryItemEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.theme.MimoreColors

@Composable
fun LibraryScreen(
    items: List<LibraryItemEntity>,
    preferences: AppPreferencesState,
    onToggleLibraryCapture: (Boolean) -> Unit,
    onAddManualNote: (String, String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf("All") }
    var showAddComposer by remember { mutableStateOf(false) }
    var noteTitle by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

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

        if (showAddComposer) {
            item {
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
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    listOf("All", "Prices", "Files", "Notes").forEach { tab ->
                        val active = selectedTab == tab
                        Column(
                            modifier = Modifier.clickable { selectedTab = tab },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = tab,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (active) MimoreColors.InkPrimary else MimoreColors.InkMuted,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .width(18.dp)
                                    .height(2.dp)
                                    .background(if (active) MimoreColors.InkPrimary else androidx.compose.ui.graphics.Color.Transparent),
                            )
                        }
                    }
                }
                if (items.isNotEmpty()) {
                    Text(
                        text = "Clear all",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.InkMuted,
                        modifier = Modifier.clickable(onClick = onClearAll),
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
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
) {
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
        modifier = Modifier.fillMaxWidth(),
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
