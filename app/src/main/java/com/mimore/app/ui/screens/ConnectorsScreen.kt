package com.mimore.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.muse.ConnectorInfo
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily

@Composable
fun ConnectorsScreen(
    connectors: List<ConnectorInfo>,
    isLoading: Boolean,
    onBack: () -> Unit,
    onConnect: (String) -> Unit,
    onDisconnect: (String) -> Unit,
) {
    val p = MimoreTheme.palette

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding(),
    ) {
        // Minimal editorial top bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = MimoreSpacing.screenMargin),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(p.elevatedSurface)
                    .border(1.dp, if (p.isDark) Color(0x26F2EFE9) else p.border, CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                MimoreBackIcon(tint = p.primaryText, size = 18.dp)
            }
            Text(
                text = "Connectors",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 25.sp,
                letterSpacing = (-0.4).sp,
                color = p.primaryText,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        if (isLoading && connectors.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    horizontal = MimoreSpacing.screenMargin,
                    vertical = 12.dp,
                ),
            ) {
                item {
                    Text(
                        text = "Connect the apps you use every day so Mimore can search, summarize, and draft actions with your approval.",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = p.secondaryText,
                        modifier = Modifier.padding(bottom = 18.dp),
                    )
                }

                items(connectors, key = { it.id }) { item ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(p.surface),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = item.name.take(1).uppercase(),
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (item.status == "connected") p.accent else p.secondaryText,
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = item.name,
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = p.primaryText,
                                    maxLines = 1,
                                )
                                Text(
                                    text = if (item.status == "connected" && item.accountLabel.isNotBlank()) {
                                        item.accountLabel
                                    } else {
                                        item.summary
                                    },
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    color = p.mutedText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            when (item.status) {
                                "connected" -> {
                                    Text(
                                        text = "Disconnect",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = p.secondaryText,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { onDisconnect(item.id) }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                                "available" -> {
                                    Surface(
                                        color = p.accent,
                                        shape = CircleShape,
                                        modifier = Modifier.clickable { onConnect(item.id) },
                                    ) {
                                        Text(
                                            text = "Connect",
                                            fontFamily = FigtreeFontFamily,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = p.onAccent,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                                else -> {
                                    Text(
                                        text = "Coming soon",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 12.sp,
                                        color = p.mutedText,
                                    )
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    }
                }
            }
        }
    }
}
