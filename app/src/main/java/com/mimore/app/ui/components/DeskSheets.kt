package com.mimore.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mimore.app.desk.DeskLiveFrame
import com.mimore.app.desk.DeskSourceLink
import com.mimore.app.desk.DeskTaskMode
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.desk.DeskVisitedTab
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun decodeDeskBase64Bitmap(rawBase64: String?): Bitmap? {
    if (rawBase64.isNullOrBlank()) return null
    return runCatching {
        val clean = rawBase64.substringAfter(',', rawBase64)
        val bytes = Base64.decode(clean, Base64.DEFAULT)
        if (bytes.isEmpty()) return@runCatching null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeskTaskModeSheet(
    selectedMode: DeskTaskMode,
    onSelect: (DeskTaskMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.elevatedSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Research depth",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 23.sp,
                color = p.primaryText,
            )
            Text(
                text = "Choose how thoroughly Desk sweeps the web for this turn.",
                style = MaterialTheme.typography.bodySmall,
                color = p.secondaryText,
            )
            DeskTaskMode.entries.forEach { mode ->
                val isSelected = mode == selectedMode
                Surface(
                    color = if (isSelected) p.accentSubtle else p.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        width = if (isSelected) 1.2.dp else 0.75.dp,
                        color = if (isSelected) p.accent.copy(alpha = 0.65f) else p.hairline,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onSelect(mode)
                            onDismiss()
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 15.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    if (isSelected) p.accent.copy(alpha = 0.18f)
                                    else p.secondaryBackground,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (mode == DeskTaskMode.QUICK) {
                                DeskBoltIcon(
                                    tint = if (isSelected) p.accent else p.secondaryText,
                                    size = 17.dp,
                                )
                            } else {
                                DeskGlobeIcon(
                                    tint = if (isSelected) p.primaryText else p.secondaryText,
                                    accentTint = p.accent,
                                    size = 19.dp,
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.primaryText,
                                )
                                Surface(
                                    color = p.secondaryBackground,
                                    shape = CircleShape,
                                ) {
                                    Text(
                                        text = mode.etaLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                        color = if (isSelected) p.accent else p.mutedText,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = mode.subtitle,
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                                color = p.secondaryText,
                            )
                        }
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(p.accent),
                                contentAlignment = Alignment.Center,
                            ) {
                                DeskCheckIcon(tint = p.onAccent, size = 12.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeskVisitedPagesSheet(
    visitedTabs: List<DeskVisitedTab>,
    tabThumbnails: Map<String, String>,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.elevatedSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Visited pages",
                    fontFamily = NewsreaderFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 23.sp,
                    color = p.primaryText,
                )
                Surface(color = p.accentSubtle, shape = CircleShape) {
                    Text(
                        text = visitedTabs.size.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = p.accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            if (visitedTabs.isEmpty()) {
                Text(
                    text = "No pages inspected in this chat yet. Ask Desk to research a topic or paste a link to stream live snapshots.",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )
            } else {
                visitedTabs.forEach { tab ->
                    val normKey = tab.url.substringBefore('#').lowercase()
                    val thumbB64 = tabThumbnails[normKey]
                    val thumbBmp by produceState<Bitmap?>(initialValue = null, key1 = thumbB64) {
                        value = withContext(Dispatchers.Default) { decodeDeskBase64Bitmap(thumbB64) }
                    }
                    Surface(
                        color = p.surface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.7.dp, p.hairline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onOpenUrl(tab.url)
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(64.dp)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(p.secondaryBackground)
                                    .border(0.6.dp, p.hairline, RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (thumbBmp != null) {
                                    Image(
                                        bitmap = thumbBmp!!.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        alignment = Alignment.TopCenter,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    DeskGlobeIcon(tint = p.mutedText, accentTint = p.accent, size = 18.dp)
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = tab.title.ifBlank { DeskUrlHelper.extractDomain(tab.url) },
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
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
                            NorthEastArrowIcon(tint = p.mutedText, size = 13.dp)
                            Spacer(Modifier.width(2.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeskSourcesSheet(
    sources: List<DeskSourceLink>,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.elevatedSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Sources (${sources.size})",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 23.sp,
                color = p.primaryText,
            )
            sources.forEachIndexed { idx, src ->
                val domain = DeskUrlHelper.extractDomain(src.url)
                Surface(
                    color = p.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.7.dp, p.hairline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            onOpenUrl(src.url)
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(p.accentSubtle),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = (idx + 1).toString(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp,
                                ),
                                color = p.accent,
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = src.title.ifBlank { domain },
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = domain,
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        NorthEastArrowIcon(tint = p.mutedText, size = 12.dp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeskPlusActionSheet(
    onPasteUrl: () -> Unit,
    onAttachImage: () -> Unit,
    onNewChat: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.elevatedSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Desk actions",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 21.sp,
                color = p.primaryText,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            DeskActionSheetRow(
                title = "Paste URL to inspect",
                subtitle = "Open any webpage with live Steel snapshot",
                icon = { DeskLinkIcon(tint = p.accent, size = 17.dp) },
                onClick = {
                    onDismiss()
                    onPasteUrl()
                },
            )
            DeskActionSheetRow(
                title = "Attach image / screenshot",
                subtitle = "Reference a local image inside your prompt",
                icon = { DeskIcon(tint = p.secondaryText, size = 17.dp) },
                onClick = {
                    onDismiss()
                    onAttachImage()
                },
            )
            DeskActionSheetRow(
                title = "Start new Desk chat",
                subtitle = "Begin a fresh research thread",
                icon = { MimorePlusIcon(tint = p.secondaryText, size = 16.dp) },
                onClick = {
                    onDismiss()
                    onNewChat()
                },
            )
        }
    }
}

@Composable
private fun DeskActionSheetRow(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.7.dp, p.hairline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.secondaryBackground),
                contentAlignment = Alignment.Center,
            ) {
                icon()
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = p.primaryText,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = p.mutedText,
                )
            }
        }
    }
}

@Composable
fun DeskPasteUrlDialog(
    onInspect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    var urlInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.elevatedSurface,
        title = {
            Text(
                text = "Paste URL to inspect",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                color = p.primaryText,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Desk will open the page off-device and stream a live preview.",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )
                Surface(
                    color = p.surface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(0.9.dp, p.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp)) {
                        if (urlInput.isEmpty()) {
                            Text(
                                text = "https://example.com",
                                style = MaterialTheme.typography.bodyMedium,
                                color = p.mutedText,
                            )
                        }
                        BasicTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = urlInput.isNotBlank(),
                onClick = {
                    val norm = DeskUrlHelper.normalizeUrl(urlInput.trim())
                    onDismiss()
                    onInspect(norm)
                },
            ) {
                Text("Inspect", color = p.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = p.secondaryText)
            }
        },
    )
}

@Composable
fun DeskFullscreenImageViewer(
    frame: DeskLiveFrame,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val bmp by produceState<Bitmap?>(initialValue = null, key1 = frame.screenshotBase64) {
        value = withContext(Dispatchers.Default) { decodeDeskBase64Bitmap(frame.screenshotBase64) }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xEE0B0A09))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp!!.asImageBitmap(),
                    contentDescription = frame.title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 72.dp),
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    color = Color(0xCC1E1D1A),
                    shape = CircleShape,
                    modifier = Modifier.clickable { onDismiss() },
                ) {
                    Box(modifier = Modifier.padding(10.dp)) {
                        MimoreCloseIcon(tint = Color(0xFFF2EFE9), size = 14.dp)
                    }
                }
                if (frame.url.startsWith("http", ignoreCase = true)) {
                    Surface(
                        color = Color(0xCC1E1D1A),
                        shape = CircleShape,
                        modifier = Modifier.clickable {
                            onDismiss()
                            onOpenUrl(frame.url)
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = DeskUrlHelper.extractDomain(frame.url),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = Color(0xFFF2EFE9),
                            )
                            NorthEastArrowIcon(tint = Color(0xFFEB844B), size = 11.dp)
                        }
                    }
                }
            }
        }
    }
}
