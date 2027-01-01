package com.mimore.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.BuildConfig
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.updates.AppUpdateInfo
import com.mimore.app.updates.UpdateDownloadState
import java.util.Locale

/**
 * Non-dismissible full-screen editorial force-update overlay matching Mimore's Light/Dark theme.
 * Intercepts system Back press and consumes all touches so nothing underneath can be interacted with.
 */
@Composable
fun ForceUpdateOverlay(
    updateInfo: AppUpdateInfo,
    downloadState: UpdateDownloadState,
    onPrimaryAction: () -> Unit,
    onDownloadInBrowser: () -> Unit,
) {
    val p = MimoreTheme.palette
    val ctaInteraction = remember { MutableInteractionSource() }

    // Block system back navigation completely while mandatory update is active.
    BackHandler(enabled = true) {}

    val currentVersionLabel = "v${BuildConfig.VERSION_NAME.removePrefix("v")}"
    val nextVersionLabel = if (updateInfo.latestVersionName.isNotBlank()) {
        "v${updateInfo.latestVersionName.removePrefix("v")}"
    } else {
        "build ${updateInfo.latestVersionCode}"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .widthIn(max = 380.dp)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = 380f,
                    ),
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MimorePorcupineMark(
                size = 46.dp,
                tint = p.accent,
            )

            Spacer(Modifier.height(18.dp))

            // Subtle version progression pill
            Surface(
                color = p.elevatedSurface,
                shape = CircleShape,
                border = BorderStroke(0.75.dp, p.border),
            ) {
                Text(
                    text = "$currentVersionLabel  →  $nextVersionLabel",
                    fontFamily = FigtreeFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.secondaryText,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 5.dp),
                )
            }

            Spacer(Modifier.height(20.dp))

            Text(
                text = "Update required",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 32.sp,
                lineHeight = 38.sp,
                letterSpacing = (-0.5).sp,
                color = p.primaryText,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(10.dp))

            Text(
                text = "A newer version of Mimore is out. Update now to keep going.",
                fontFamily = FigtreeFontFamily,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                color = p.secondaryText,
                textAlign = TextAlign.Center,
            )

            val displayNotes = updateInfo.whatsNew.ifEmpty { updateInfo.releaseNotes }
            if (displayNotes.isNotEmpty()) {
                Spacer(Modifier.height(26.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "What's new",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.2.sp,
                        color = p.mutedText,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                    displayNotes.take(6).forEach { note ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "–",
                                fontFamily = FigtreeFontFamily,
                                fontSize = 14.5.sp,
                                lineHeight = 21.sp,
                                fontWeight = FontWeight.Medium,
                                color = p.accent,
                            )
                            Text(
                                text = note,
                                fontFamily = FigtreeFontFamily,
                                fontSize = 14.5.sp,
                                lineHeight = 21.sp,
                                color = p.primaryText,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (downloadState is UpdateDownloadState.Error) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = downloadState.message,
                    fontFamily = FigtreeFontFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = p.danger,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(26.dp))

            // Primary CTA morphs smoothly into live download progress bar
            when (downloadState) {
                is UpdateDownloadState.Downloading -> {
                    val animatedProgress by animateFloatAsState(
                        targetValue = downloadState.progress.coerceIn(0f, 1f),
                        animationSpec = tween(160),
                        label = "ota_progress",
                    )
                    val pct = (downloadState.progress * 100f).toInt().coerceIn(0, 100)
                    val label = if (downloadState.totalMb > 0f) {
                        String.format(
                            Locale.US,
                            "Downloading… %d%% (%.1f / %.1f MB)",
                            pct,
                            downloadState.downloadedMb,
                            downloadState.totalMb,
                        )
                    } else {
                        String.format(Locale.US, "Downloading… %.1f MB", downloadState.downloadedMb)
                    }
                    Surface(
                        color = p.secondaryBackground,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(0.75.dp, p.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (downloadState.totalMb > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(animatedProgress.coerceAtLeast(0.03f))
                                        .background(p.accent.copy(alpha = 0.24f)),
                                )
                            }
                            Text(
                                text = label,
                                fontFamily = FigtreeFontFamily,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.primaryText,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }

                else -> {
                    val btnLabel = when (downloadState) {
                        is UpdateDownloadState.ReadyToInstall -> "Install update"
                        is UpdateDownloadState.Error -> "Retry update"
                        else -> "Update now"
                    }
                    Surface(
                        color = p.accent,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .springyPressScale(ctaInteraction, pressedScale = 0.97f)
                            .clickable(
                                interactionSource = ctaInteraction,
                                indication = null,
                                onClick = onPrimaryAction,
                            ),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = btnLabel,
                                fontFamily = FigtreeFontFamily,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.onAccent,
                            )
                        }
                    }
                }
            }

            if (updateInfo.apkUrl.startsWith("https://", ignoreCase = true)) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDownloadInBrowser)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Download in browser",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.mutedText,
                    )
                    NorthEastArrowIcon(tint = p.mutedText, size = 11.dp)
                }
            }
        }
    }
}
