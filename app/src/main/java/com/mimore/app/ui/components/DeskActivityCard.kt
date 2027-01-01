package com.mimore.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import com.mimore.app.desk.DeskChallengeNotice
import com.mimore.app.desk.DeskLiveFrame
import com.mimore.app.desk.DeskLiveSession
import com.mimore.app.desk.DeskStepRecord
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Frameless editorial activity disclosure rendered directly on the canvas (like Claude & Gemini):
 * - Zero outer card/border, zero colored status dots, zero Live/Deep pills, zero nested browser chrome.
 * - Quiet 14sp muted header with subtle left-to-right text shimmer while actively running.
 * - Indented completed steps beside a subtle 1dp hairline (15% alpha), never duplicating the active header.
 * - Bare rounded 16:10 screenshot preview directly on the canvas with only a quiet `domain ↗` row.
 */
@Composable
fun DeskActivityCard(
    message: DeskMessageEntity,
    latestFrame: DeskLiveFrame?,
    liveSession: DeskLiveSession? = null,
    liveWebViewHandle: DeskLiveWebViewHandle? = null,
    challengeNotice: DeskChallengeNotice? = null,
    isControlExpanded: Boolean = false,
    capturedFrames: List<DeskLiveFrame>,
    steps: List<DeskStepRecord>,
    activeTurnStartedAtMs: Long,
    onTakeControl: () -> Unit = {},
    onOpenExternalUrl: (String) -> Unit,
    onExpandImage: (DeskLiveFrame) -> Unit,
) {
    val p = MimoreTheme.palette
    val frameBase64 = latestFrame?.screenshotBase64?.takeIf { it.isNotBlank() }
        ?: message.lastFrameBase64?.takeIf { it.isNotBlank() }
    val frameUrl = latestFrame?.url?.takeIf { it.isNotBlank() }
        ?: steps.lastOrNull { it.url.startsWith("http", ignoreCase = true) }?.url.orEmpty()
        .ifBlank { message.lastFrameUrl }
    val frameTitle = latestFrame?.title?.takeIf { it.isNotBlank() } ?: message.lastFrameTitle
    val hasFrame = !frameBase64.isNullOrBlank()
    val hasLiveVideo = liveSession != null && liveWebViewHandle != null && message.isRunning && !isControlExpanded

    var expanded by remember(message.id, message.isRunning) { mutableStateOf(message.isRunning) }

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

    val summaryHeader = remember(
        message.isRunning,
        message.statusLine,
        message.elapsedMs,
        message.sourcesCount,
        steps.size,
    ) {
        val raw = when {
            message.isRunning -> message.statusLine.ifBlank { "Thinking" }
            message.statusLine.isNotBlank() -> message.statusLine
            else -> {
                val secs = (message.elapsedMs / 1000L).toInt()
                val timePart = if (secs >= 60) "${secs / 60}m ${secs % 60}s" else if (secs > 0) "${secs}s" else ""
                listOfNotNull(
                    if (message.sourcesCount > 0) {
                        "Read ${message.sourcesCount} ${if (message.sourcesCount == 1) "page" else "pages"}"
                    } else if (steps.isNotEmpty()) {
                        "Checked ${steps.size} ${if (steps.size == 1) "step" else "steps"}"
                    } else {
                        null
                    },
                    timePart.takeIf { it.isNotEmpty() },
                ).joinToString(" · ").ifBlank { "Done" }
            }
        }
        sanitizeDisplayStepLabel(raw)
    }

    // Deduplicate steps against the active header text and drop repeats so copy stays calm and quiet.
    val visibleCompletedSteps = remember(steps, summaryHeader) {
        val normalizedHeader = normalizeStepKey(summaryHeader)
        val cleaned = steps
            .map { it.copy(label = sanitizeDisplayStepLabel(it.label)) }
            .filter { it.label.isNotBlank() }
        val deduped = mutableListOf<DeskStepRecord>()
        for (st in cleaned) {
            if (deduped.lastOrNull()?.label.equals(st.label, ignoreCase = true)) continue
            deduped.add(st)
        }
        deduped
            .filterNot { normalizeStepKey(it.label) == normalizedHeader }
            .takeLast(12)
    }

    val hasExpandableDetails = visibleCompletedSteps.isNotEmpty() || hasFrame || hasLiveVideo || capturedFrames.size > 1

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Single frameless disclosure header row directly on canvas background
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = hasExpandableDetails) { expanded = !expanded }
                .padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (message.isRunning) {
                ShimmeringStatusText(
                    text = summaryHeader,
                    baseColor = p.secondaryText,
                    highlightColor = if (p.isDark) Color(0xFFF2EFE9) else Color(0xFF1A1916),
                    modifier = Modifier.weight(1f, fill = false),
                )
            } else {
                Text(
                    text = summaryHeader,
                    fontFamily = FigtreeFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 20.sp,
                    color = if (message.handoffUrl != null) p.warning else p.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }

            if (message.isRunning && liveElapsedMs >= 1000L) {
                Text(
                    text = formatTimer(liveElapsedMs),
                    fontFamily = FigtreeFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = p.mutedText,
                )
            }

            if (hasExpandableDetails) {
                DeskChevronDownIcon(
                    tint = p.mutedText,
                    flipped = expanded,
                    size = 12.dp,
                )
            }
        }

        // Expanded quiet step list (indented muted text beside 1dp 15%-alpha hairline, zero dots)
        AnimatedVisibility(
            visible = expanded && visibleCompletedSteps.isNotEmpty(),
            enter = expandVertically(tween(180)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(start = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(p.primaryText.copy(alpha = 0.15f)),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 1.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    visibleCompletedSteps.forEach { st ->
                        Text(
                            text = st.label,
                            fontFamily = FigtreeFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Normal,
                            color = p.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Clean floating live 20 FPS WebRTC viewport (while active) OR static JPEG thumbnail (after done)
        AnimatedVisibility(
            visible = (expanded && (hasFrame || hasLiveVideo)) || hasLiveVideo,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
        ) {
            val activeDomain = if (frameUrl.isNotBlank()) DeskUrlHelper.extractDomain(frameUrl) else ""
            val captionText = when {
                hasLiveVideo && activeDomain.isNotBlank() -> activeDomain
                hasLiveVideo -> summaryHeader
                else -> activeDomain
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 10f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.secondaryBackground)
                        .clickable(enabled = !hasLiveVideo && hasFrame) {
                            frameBase64?.let { b64 ->
                                onExpandImage(
                                    DeskLiveFrame(
                                        url = frameUrl,
                                        title = frameTitle.ifBlank { activeDomain.ifBlank { "Preview" } },
                                        screenshotBase64 = b64,
                                    ),
                                )
                            }
                        },
                ) {
                    if (hasLiveVideo && liveWebViewHandle != null) {
                        DeskLiveBrowserViewport(
                            handle = liveWebViewHandle,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Crossfade(
                            targetState = decodedBitmap,
                            animationSpec = tween(durationMillis = 320),
                            label = "desk_browser_frame",
                        ) { bmp ->
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = activeDomain.ifBlank { "Page preview" },
                                    contentScale = ContentScale.Crop,
                                    alignment = Alignment.TopCenter,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                DeskFrameShimmer()
                            }
                        }
                    }
                }

                // Quiet Cloudflare / bot-check handoff caption (zero loud warning boxes or dots)
                if (hasLiveVideo && challengeNotice != null) {
                    Text(
                        text = challengeNotice.message,
                        fontFamily = FigtreeFontFamily,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = p.warning,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }

                // Quiet controls bar directly beneath the viewport (plain text/icons, zero loud pills)
                if (hasLiveVideo) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = frameUrl.startsWith("http", ignoreCase = true)) {
                                    onOpenExternalUrl(frameUrl)
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = captionText.ifBlank { "Live view" },
                                fontFamily = FigtreeFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Normal,
                                color = p.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (frameUrl.startsWith("http", ignoreCase = true)) {
                                NorthEastArrowIcon(tint = p.mutedText, size = 10.dp)
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Take control",
                                fontFamily = FigtreeFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = p.secondaryText,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(onClick = onTakeControl)
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(onClick = onTakeControl),
                                contentAlignment = Alignment.Center,
                            ) {
                                DeskExpandIcon(tint = p.mutedText, size = 13.dp)
                            }
                        }
                    }
                } else if (activeDomain.isNotBlank() && frameUrl.startsWith("http", ignoreCase = true)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onOpenExternalUrl(frameUrl) }
                            .padding(vertical = 2.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = activeDomain,
                            fontFamily = FigtreeFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Normal,
                            color = p.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        NorthEastArrowIcon(tint = p.mutedText, size = 10.dp)
                    }
                }
            }
        }

        // Clean frameless thumbnail strip when completed & expanded with multiple captured frames
        if (!message.isRunning && expanded && capturedFrames.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                capturedFrames.forEach { fr ->
                    val bmp by produceState<Bitmap?>(initialValue = null, key1 = fr.screenshotBase64) {
                        value = withContext(Dispatchers.Default) { decodeDeskBase64Bitmap(fr.screenshotBase64) }
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .width(108.dp)
                            .clickable { onExpandImage(fr) },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(68.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(p.secondaryBackground),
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
                        }
                        Text(
                            text = DeskUrlHelper.extractDomain(fr.url),
                            fontFamily = FigtreeFontFamily,
                            fontSize = 10.5.sp,
                            color = p.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ShimmeringStatusText(
    text: String,
    baseColor: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "desk_text_shimmer")
    val progress by transition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "desk_text_shimmer_x",
    )
    val startPx = progress * 520f
    val brush = Brush.linearGradient(
        colors = listOf(baseColor, highlightColor, baseColor),
        start = Offset(startPx - 140f, 0f),
        end = Offset(startPx + 140f, 0f),
    )
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontFamily = FigtreeFontFamily,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            lineHeight = 20.sp,
            brush = brush,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun DeskFrameShimmer() {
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
    )
}

private fun sanitizeDisplayStepLabel(raw: String): String {
    var s = raw.trim().trimEnd('…', '.')
    val lower = s.lowercase()
    return when {
        lower.startsWith("wave 1") && lower.contains("search") -> "Searching the web"
        lower.startsWith("wave 1") && lower.contains("sweep") -> "Reading top pages"
        lower.startsWith("wave 2") || lower.contains("cross-check") || lower.contains("auditing findings") -> "Double-checking details"
        lower.startsWith("quick scan") -> "Searching the web"
        lower.startsWith("deep research") || lower.startsWith("planning research") -> "Thinking"
        lower.startsWith("analyzing image") || lower.startsWith("analyzing ") && lower.contains("image") -> "Looking at your image"
        lower.startsWith("drafting analyst") || lower.startsWith("synthesizing executive") -> "Writing response"
        lower.startsWith("inspecting ") -> "Reading " + s.removePrefix("Inspecting ").trim()
        lower.startsWith("verifying ") -> "Reading " + s.removePrefix("Verifying ").trim()
        lower.startsWith("researched ") -> s.replaceFirst(Regex("(?i)^Researched "), "Read ").replace(Regex("\\bsources\\b"), "pages").replace(Regex("\\bsource\\b"), "page")
        else -> s.replace(Regex("·\\s*\\d+\\s+live\\s+pages?\\s*"), "").replace(Regex("\\s{2,}"), " ").trim()
    }
}

private fun normalizeStepKey(raw: String): String =
    sanitizeDisplayStepLabel(raw).lowercase().trim()

private fun formatTimer(elapsedMs: Long): String {
    val totalSecs = (elapsedMs / 1000L).toInt().coerceAtLeast(0)
    val mins = totalSecs / 60
    val secs = totalSecs % 60
    return "$mins:${secs.toString().padStart(2, '0')}"
}
