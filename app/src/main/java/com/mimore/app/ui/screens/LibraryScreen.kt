package com.mimore.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.mimore.app.data.db.LibraryItemEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.EditorialStamp
import com.mimore.app.ui.theme.MimoreColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(
    items: List<LibraryItemEntity>,
    preferences: AppPreferencesState,
    onToggleLibraryCapture: (Boolean) -> Unit,
    onToggleCaptureComparisons: (Boolean) -> Unit,
    onToggleCaptureFacts: (Boolean) -> Unit,
    onTogglePin: (LibraryItemEntity) -> Unit,
    onAddManualNote: (String, String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("all") }
    var showAddComposer by remember { mutableStateOf(false) }
    var noteTitle by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current

    val filtered = remember(items, searchQuery, selectedCategory) {
        items.filter { item ->
            val catOk = selectedCategory == "all" || item.category.equals(selectedCategory, ignoreCase = true)
            val queryOk = searchQuery.isBlank() ||
                item.title.contains(searchQuery, ignoreCase = true) ||
                item.content.contains(searchQuery, ignoreCase = true) ||
                item.sourceApp.contains(searchQuery, ignoreCase = true)
            catOk && queryOk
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
                        text = "LIBRARY · CAPTURED MEMORY",
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.GraphiteGray,
                    )
                    Text(
                        text = "What Mimore remembers.",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MimoreColors.InkBlack,
                    )
                }
                EditorialStamp(
                    text = if (showAddComposer) "CLOSE" else "+ NOTE",
                    filled = !showAddComposer,
                    onClick = { showAddComposer = !showAddComposer },
                )
            }
        }

        // Strict user consent controls for AI device capture
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = if (preferences.allowLibraryCapture) MimoreColors.PaperWhite else MimoreColors.WarmLinen,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MimoreColors.InkBlack),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Allow AI to save device info",
                                style = MaterialTheme.typography.titleSmall,
                                color = MimoreColors.InkBlack,
                            )
                            Text(
                                text = if (preferences.allowLibraryCapture) {
                                    "On: Mimore can save comparisons and facts locally on-device."
                                } else {
                                    "Off: Mimore will never store any captured screen info."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.GraphiteGray,
                            )
                        }
                        Switch(
                            checked = preferences.allowLibraryCapture,
                            onCheckedChange = onToggleLibraryCapture,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MimoreColors.PaperWhite,
                                checkedTrackColor = MimoreColors.InkBlack,
                                uncheckedThumbColor = MimoreColors.InkBlack,
                                uncheckedTrackColor = MimoreColors.CardStock,
                            ),
                        )
                    }

                    if (preferences.allowLibraryCapture) {
                        HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            EditorialStamp(
                                text = if (preferences.allowCaptureComparisons) "COMPARISONS: ON" else "COMPARISONS: OFF",
                                filled = preferences.allowCaptureComparisons,
                                onClick = { onToggleCaptureComparisons(!preferences.allowCaptureComparisons) },
                            )
                            EditorialStamp(
                                text = if (preferences.allowCaptureFacts) "FACTS: ON" else "FACTS: OFF",
                                filled = preferences.allowCaptureFacts,
                                onClick = { onToggleCaptureFacts(!preferences.allowCaptureFacts) },
                            )
                        }
                    }
                }
            }
        }

        if (showAddComposer) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MimoreColors.WarmLinen,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MimoreColors.InkBlack),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "ADD PERSONAL REFERENCE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.GraphiteGray,
                        )
                        OutlinedTextField(
                            value = noteTitle,
                            onValueChange = { noteTitle = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Title (e.g., Home address or preferred sweet shop)") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MimoreColors.InkBlack,
                                unfocusedBorderColor = MimoreColors.SubtleInkBorder,
                            ),
                        )
                        OutlinedTextField(
                            value = noteBody,
                            onValueChange = { noteBody = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Details you want in your Library…") },
                            minLines = 2,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MimoreColors.InkBlack,
                                unfocusedBorderColor = MimoreColors.SubtleInkBorder,
                            ),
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
                                containerColor = MimoreColors.InkBlack,
                                contentColor = MimoreColors.PaperWhite,
                            ),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("Save to Library", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Filter saved items…", style = MaterialTheme.typography.bodyMedium) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MimoreColors.WarmLinen,
                    unfocusedContainerColor = MimoreColors.WarmLinen,
                    focusedBorderColor = MimoreColors.InkBlack,
                    unfocusedBorderColor = MimoreColors.SubtleInkBorder,
                ),
                shape = RoundedCornerShape(8.dp),
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("all" to "ALL", "comparison" to "COMPARE", "fact" to "FACTS", "note" to "NOTES").forEach { (cat, label) ->
                        EditorialStamp(
                            text = label,
                            filled = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                        )
                    }
                }
                if (items.isNotEmpty()) {
                    Text(
                        text = "WIPE ALL",
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.GraphiteGray,
                        modifier = Modifier.clickable(onClick = onClearAll),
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
                        text = if (items.isEmpty()) {
                            "Library is empty. When capture is allowed, Mimore files price comparisons and key discoveries here."
                        } else {
                            "No Library items match your current filter."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.GraphiteGray,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                LibraryEntryCard(
                    item = item,
                    onTogglePin = { onTogglePin(item) },
                    onCopy = { clipboard.setText(AnnotatedString("${item.title}\n${item.content}")) },
                    onDelete = { onDeleteItem(item.id) },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun LibraryEntryCard(
    item: LibraryItemEntity,
    onTogglePin: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    val dateLabel = remember(item.createdAtMs) {
        SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date(item.createdAtMs))
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (item.pinned) MimoreColors.CardStock else MimoreColors.PaperWhite,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (item.pinned) MimoreColors.InkBlack else MimoreColors.SubtleInkBorder),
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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EditorialStamp(text = item.category.uppercase(), filled = item.pinned)
                    if (item.sourceApp.isNotBlank()) {
                        EditorialStamp(text = item.sourceApp.uppercase())
                    }
                }
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.GraphiteGray,
                )
            }

            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = MimoreColors.InkBlack,
            )
            Text(
                text = item.content,
                style = MaterialTheme.typography.bodySmall,
                color = MimoreColors.CharcoalInk,
            )

            HorizontalDivider(color = MimoreColors.SubtleInkBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = if (item.pinned) "UNPIN" else "PIN",
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.InkBlack,
                    modifier = Modifier.clickable(onClick = onTogglePin),
                )
                Text(
                    text = "COPY",
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.InkBlack,
                    modifier = Modifier.clickable(onClick = onCopy),
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "DELETE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.GraphiteGray,
                    modifier = Modifier.clickable(onClick = onDelete),
                )
            }
        }
    }
}
