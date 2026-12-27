package com.mimore.app.web.ui

import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.NorthEastArrowIcon
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.web.BrowserSheetState
import com.mimore.app.web.MimoreWebViewController

@Composable
fun MimoreBrowserSheet(
    state: BrowserSheetState,
    controller: MimoreWebViewController,
    onTakeOver: () -> Unit,
    onClose: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current

    BackHandler(enabled = state.isOpen) {
        if (state.canGoBack) controller.goBack() else onClose()
    }

    AnimatedVisibility(
        visible = state.isOpen,
        enter = fadeIn() + slideInVertically { it / 3 },
        exit = fadeOut() + slideOutVertically { it / 3 },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(p.scrim.copy(alpha = 0.45f))
                .statusBarsPadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val domainLabel = remember(state.url, state.title) {
                runCatching {
                    val host = Uri.parse(state.url).host?.removePrefix("www.").orEmpty()
                    host.ifBlank { state.title.ifBlank { "Browser" } }
                }.getOrDefault(state.title.ifBlank { "Browser" })
            }

            Surface(
                color = p.background,
                shape = RoundedCornerShape(topStart = MimoreSpacing.sheetRadius, topEnd = MimoreSpacing.sheetRadius),
                border = BorderStroke(0.8.dp, p.hairline),
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.95f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                ) {
                    // Minimal top chrome
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BrowserIconButton(
                            enabled = state.canGoBack,
                            onClick = { controller.goBack() },
                        ) { tint ->
                            MimoreBackIcon(tint = tint, size = 16.dp)
                        }

                        BrowserIconButton(
                            enabled = state.canGoForward,
                            onClick = { controller.goForward() },
                        ) { tint ->
                            BrowserForwardIcon(tint = tint)
                        }

                        Surface(
                            color = p.elevatedSurface,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(0.7.dp, p.hairline),
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = domainLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = p.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "↻",
                                    color = p.secondaryText,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { controller.reload() }
                                        .padding(horizontal = 4.dp),
                                )
                            }
                        }

                        BrowserIconButton(
                            enabled = state.url.startsWith("http"),
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(state.url))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                        ) { tint ->
                            NorthEastArrowIcon(tint = tint, size = 14.dp)
                        }

                        BrowserIconButton(enabled = true, onClick = onClose) { tint ->
                            MimoreCloseIcon(tint = tint, size = 14.dp)
                        }
                    }

                    if (state.isLoading) {
                        LinearProgressIndicator(
                            progress = { (state.progress / 100f).coerceIn(0.05f, 1f) },
                            color = p.accent,
                            trackColor = p.hairline,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                        )
                    } else {
                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    }

                    // WebView host
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val webView = remember { controller.ensureWebView() }
                        AndroidView(
                            factory = {
                                (webView.parent as? ViewGroup)?.removeView(webView)
                                webView
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        DisposableEffect(Unit) {
                            onDispose {
                                (webView.parent as? ViewGroup)?.removeView(webView)
                            }
                        }

                        // Compact bottom live agent status pill
                        if (state.isAgentDriving || !state.finalAnswer.isNullOrBlank()) {
                            Surface(
                                color = p.surface.copy(alpha = 0.96f),
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(0.9.dp, p.hairline),
                                shadowElevation = 4.dp,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = if (state.isAgentDriving) {
                                            state.statusLabel.ifBlank { "Working in browser…" }
                                        } else {
                                            state.finalAnswer.orEmpty()
                                        },
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = p.primaryText,
                                        maxLines = if (state.isAgentDriving) 1 else 4,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (state.isAgentDriving) {
                                        Surface(
                                            color = p.elevatedSurface,
                                            shape = RoundedCornerShape(999.dp),
                                            border = BorderStroke(0.8.dp, p.hairline),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .clickable(onClick = onTakeOver),
                                        ) {
                                            Text(
                                                text = "Take over",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = p.primaryText,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserIconButton(
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    val p = MimoreTheme.palette
    val tint = if (enabled) p.primaryText else p.mutedText.copy(alpha = 0.45f)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        icon(tint)
    }
}

@Composable
private fun BrowserForwardIcon(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.35f, h * 0.22f)
            lineTo(w * 0.65f, h * 0.50f)
            lineTo(w * 0.35f, h * 0.78f)
        }
        drawPath(path, color = tint, style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
