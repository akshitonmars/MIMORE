package com.mimore.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.DeskMessageEntity
import com.mimore.app.desk.DeskLiveFrame
import com.mimore.app.desk.DeskStepRecord
import com.mimore.app.desk.DeskTaskMode
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.ui.theme.MimoreTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Overhauled Live Web Activity Card & Browser Monitor:
 * - Expanded live state while researching: pulsing dot, status, live elapsed timer, mode pill,
 *   mini browser chrome strip, 16:10 Steel JPEG Crossfade(350ms) with shimmer placeholder,
 *   tap-to-expand fullscreen viewer, and compact vertical step timeline with connector line.
 * - Auto-collapses cleanly when done to a minimal disclosure row; tapping expands timeline +
 *   horizontal strip of all captured live screenshots.
 */
@Composable
fun DeskActivityCard(
    message: DeskMessageEntity,
    latestFrame: DeskLiveFrame?,
    capturedFrames: List<DeskLiveFrame>,
    steps: List<DeskStepRecord>,
    activeTurnStartedAtMs: Long,
    onOpenExternalUrl: (String) -> Unit,
    onExpandImage: (DeskLiveFrame) -> Unit,
) {
    val p = MimoreTheme.palette
    val mode = DeskTaskMode.fromWire(message.taskMode)
    val frameBase64 = latestFrame?.screenshotBase64?.takeIf { it.isNotBlank() }
        ?: message.lastFrameBase64?.takeIf { it.isNotBlank() }
    val frameUrl = latestFrame?.url?.takeIf { it.isNotBlank() } ?: message.lastFrameUrl
    val frameTitle = latestFrame?.title?.takeIf { it.isNotBlank() } ?: message.lastFrameTitle
    val hasFrame = !frameBase64.isNullOrBlank()

    var expanded by remember(message.id, message.isRunning) { mutableStateOf(message.isRunning) }
    var showAllSteps by remember(message.id) { mutableStateOf(false) }

    // Live ticking elapsed timer while streaming.
    var liveElapsedMs by remember(message.id, activeTurnStartedAtMs) { mutableLongStateOf(0L) }
    LaunchedEffect(message.isRunning, activeTurnStartedAtMs) {
        if (message.isRunning && activeTurnStartedAtMs > 0L) {
            while (true) {
                liveElapsedMs = (System.currentTimeMillis() - activeTurnStartedAtMs).coerceAtLeast(0L)
                delay(1000)
            }
        }
    }

    val decodedBitmap by produceState<Bitmap?>(initialValue = null, key1 = frameBase64) {
        value = if (frameBase64.isNullOrBlank()) null else withContext(Dispatchers.Default) {
            decodeDeskBase64Bitmap(frameBase64)
        }
    }

    val summaryHeader = remember(message.isRunning, message.statusLine, message.elapsedMs, message.sourcesCount, message.livePagesCount, steps.size) {
        when {
            message.isRunning -> message.statusLine.ifBlank {
                if (mode == DeskTaskMode.DEEP) "Deep Research · sweeping sources…" else "Planning research strategy…"
            }
            message.statusLine.isNotBlank() -> message.statusLine
            else -> {
                val secs = (message.elapsedMs / 1000L).toInt()
                val timePart = if (secs >= 60) "${secs / 60}m ${secs % 60}s" else if (secs > 0) "${secs}s" else ""
                listOfNotNull(
                    if (message.sourcesCount > 0) "Researched ${message.sourcesCount} sources" else if (steps.isNotEmpty()) "Checked ${steps.size} steps" else null,
                    if (message.livePagesCount > 0) "${message.livePagesCount} live ${if (message.livePagesCount == 1) "page" else "pages"}" else null,
                    timePart.takeIf { it.isNotEmpty() },
                ).joinToString(" · ").ifBlank { "Research complete" }
            }
        }
    }

    // Minimal collapsed disclosure pill when complete
    if (!message.isRunning && !expanded && message.handoffUrl == null) {
        Surface(
            color = p.surface,
            shape = CircleShape,
            border = BorderStroke(0.7.dp, p.hairline),
            modifier = Modifier.clickable { expanded = true },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                DeskGlobeIcon(tint = p.secondaryText, accentTint = p.accent, size = 14.dp)
                Text(
                    text = summaryHeader,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                    ),
                    color = p.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ModePill(mode = mode)
                DeskChevronDownIcon(tint = p.mutedText, flipped = false, size = 12.dp)
            }
        }
        return
    }

    // Full expanded Live Browser & Activity Card (no animateContentSize fighting LazyColumn scroll!)
    Surface(
        color = p.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(0.75.dp, if (message.isRunning) p.accent.copy(alpha = 0.28f) else p.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Card Header Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (message.isRunning) {
                    MimorePulseDot(active = true, color = p.accent)
                } else {
                    DeskGlobeIcon(tint = p.secondaryText, accentTint = p.accent, size = 15.dp)
                }
                Text(
                    text = summaryHeader,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.5.sp,
                    ),
                    color = if (message.handoffUrl != null) p.warning else p.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (message.isRunning && liveElapsedMs >= 1000L) {
                    Text(
                        text = formatTimer(liveElapsedMs),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp,
                        ),
                        color = p.mutedText,
                    )
                }
                ModePill(mode = mode)
                DeskChevronDownIcon(tint = p.mutedText, flipped = expanded, size = 13.dp)
            }

            // Show full 16:10 browser monitor only when a real frame exists (avoids 220dp collapse jump on pure chat/search turns!)
            AnimatedVisibility(
                visible = hasFrame,
                enter = expandVertically(tween(220)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
            ) {
                val activeDomain = if (frameUrl.isNotBlank()) DeskUrlHelper.extractDomain(frameUrl) else "Live browser"
                Surface(
                    color = p.secondaryBackground,
                    shape = RoundedCornerShape(13.dp),
                    border = BorderStroke(0.65.dp, p.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        // Mini browser top chrome strip
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(p.elevatedSurface.copy(alpha = 0.85f))
                                .clickable(enabled = frameUrl.startsWith("http", ignoreCase = true)) {
                                    onOpenExternalUrl(frameUrl)
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (message.isRunning) p.success else p.mutedText.copy(alpha = 0.6f)),
                            )
                            Text(
                                text = activeDomain,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 11.sp,
                                ),
                                color = p.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (message.isRunning) {
                                Surface(
                                    color = p.successSubtle,
                                    shape = CircleShape,
                                ) {
                                    Text(
                                        text = "Live",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        ),
                                        color = p.success,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            if (frameUrl.startsWith("http", ignoreCase = true)) {
                                NorthEastArrowIcon(tint = p.mutedText, size = 10.dp)
                            }
                        }

                        // 16:10 JPEG Monitor (tap to expand fullscreen)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 10f)
                                .background(p.secondaryBackground)
                                .clickable(enabled = hasFrame) {
                                    frameBase64?.let { b64 ->
                                        onExpandImage(
                                            DeskLiveFrame(
                                                url = frameUrl,
                                                title = frameTitle.ifBlank { activeDomain },
                                                screenshotBase64 = b64,
                                            ),
                                        )
                                    }
                                },
                        ) {
                            Crossfade(
                                targetState = decodedBitmap,
                                animationSpec = tween(durationMillis = 350),
                                label = "desk_browser_frame",
                            ) { bmp ->
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = activeDomain,
                                        contentScale = ContentScale.Crop,
                                        alignment = Alignment.TopCenter,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    DeskFrameShimmer(
                                        label = if (message.isRunning) "Opening live browser snapshot…" else "No snapshot captured",
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Subtle slim shimmer progress strip while running before Frame 1 arrives
            if (message.isRunning && !hasFrame) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape),
                ) {
                    DeskFrameShimmer(label = "")
                }
            }

            // Horizontal strip of all captured screenshots (when completed & expanded with >1 frame)
            if (!message.isRunning && expanded && capturedFrames.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    capturedFrames.forEach { fr ->
                        val bmp by produceState<Bitmap?>(initialValue = null, key1 = fr.screenshotBase64) {
                            value = withContext(Dispatchers.Default) { decodeDeskBase64Bitmap(fr.screenshotBase64) }
                        }
                        Box(
                            modifier = Modifier
                                .width(110.dp)
                                .height(68.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(p.secondaryBackground)
                                .border(0.6.dp, p.hairline, RoundedCornerShape(9.dp))
                                .clickable { onExpandImage(fr) },
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp!!.asImageBitmap(),
                                    contentDescription = fr.title,
                                    contentScale = ContentScale.Crop,
                                    alignment = Alignment.TopCenter,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Surface(
                                color = Color(0xAA161513),
                                shape = CircleShape,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(4.dp),
                            ) {
                                Text(
                                    text = DeskUrlHelper.extractDomain(fr.url).take(14),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.5.sp),
                                    color = Color(0xFFF2EFE9),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Compact vertical step timeline (max 4 visible by default, expandable)
            if (expanded && steps.isNotEmpty()) {
                val visibleSteps = if (showAllSteps || steps.size <= 4) {
                    steps
                } else {
                    steps.takeLast(4)
                }
                Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    if (!showAllSteps && steps.size > 4) {
                        Text(
                            text = "Show ${steps.size - 4} earlier steps",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = p.accent,
                            modifier = Modifier
                                .clickable { showAllSteps = true }
                                .padding(bottom = 6.dp),
                        )
                    }
                    visibleSteps.forEachIndexed { idx, st ->
                        val isLast = idx == visibleSteps.lastIndex
                        val isActive = message.isRunning && isLast
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 4.dp)
                                        .size(if (isActive) 8.dp else 7.dp)
                                        .clip(CircleShape)
                                        .background(if (isActive) p.accent else p.success.copy(alpha = 0.78f)),
                                )
                                if (!isLast) {
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .height(14.dp)
                                            .background(p.hairline),
                                    )
                                }
                            }
                            Text(
                                text = st.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                                ),
                                color = if (isActive) p.primaryText else p.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(bottom = if (isLast) 0.dp else 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModePill(mode: DeskTaskMode) {
    val p = MimoreTheme.palette
    val isDeep = mode == DeskTaskMode.DEEP
    Surface(
        color = if (isDeep) p.accentSubtle else p.secondaryBackground,
        shape = CircleShape,
    ) {
        Text(
            text = mode.label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = if (isDeep) p.accent else p.mutedText,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun DeskFrameShimmer(label: String) {
    val p = MimoreTheme.palette
    val transition = rememberInfiniteTransition(label = "desk_frame_shimmer")
    val shift by transition.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(
            animation = tween(1350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer_x",
    )
    val base = p.secondaryBackground
    val hi = if (p.isDark) p.elevatedSurface else Color(0xFFFFFFFF)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(base, hi, base),
                    start = Offset(shift, 0f),
                    end = Offset(shift + 300f, 180f),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = p.mutedText,
        )
    }
}

private fun formatTimer(elapsedMs: Long): String {
    val totalSecs = (elapsedMs / 1000L).toInt().coerceAtLeast(0)
    val mins = totalSecs / 60
    val secs = totalSecs % 60
    return "$mins:${secs.toString().padStart(2, '0')}"
}
