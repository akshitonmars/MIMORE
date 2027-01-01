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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.muse.MonitorItem
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily

@Composable
fun MonitorsScreen(
    monitors: List<MonitorItem>,
    onBack: () -> Unit,
    onCreate: (title: String, prompt: String, frequency: String) -> Unit,
    onToggle: (monitorId: String, active: Boolean) -> Unit,
    onDelete: (monitorId: String) -> Unit,
) {
    val p = MimoreTheme.palette
    var draftPrompt by remember { mutableStateOf("") }
    var selectedFreq by remember { mutableStateOf("daily") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding(),
    ) {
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
                text = "Monitors",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 25.sp,
                letterSpacing = (-0.4).sp,
                color = p.primaryText,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = MimoreSpacing.screenMargin,
                vertical = 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Get notified when something changes on the web.",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 14.sp,
                        color = p.secondaryText,
                    )

                    Surface(
                        color = p.elevatedSurface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(0.75.dp, p.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                if (draftPrompt.isEmpty()) {
                                    Text(
                                        text = "e.g., Alert me if JEE Main admit card is out",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 14.sp,
                                        color = p.mutedText,
                                    )
                                }
                                BasicTextField(
                                    value = draftPrompt,
                                    onValueChange = { draftPrompt = it },
                                    textStyle = TextStyle(
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 14.sp,
                                        color = p.primaryText,
                                    ),
                                    cursorBrush = SolidColor(p.accent),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("6h" to "6h", "daily" to "Daily", "weekly" to "Weekly").forEach { (wire, label) ->
                                        val sel = selectedFreq == wire
                                        Surface(
                                            color = if (sel) p.accentSubtle else p.secondaryBackground,
                                            shape = CircleShape,
                                            modifier = Modifier.clickable { selectedFreq = wire },
                                        ) {
                                            Text(
                                                text = label,
                                                fontFamily = FigtreeFontFamily,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (sel) p.accent else p.secondaryText,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    color = if (draftPrompt.isNotBlank()) p.accent else p.secondaryBackground,
                                    shape = CircleShape,
                                    modifier = Modifier.clickable(enabled = draftPrompt.isNotBlank()) {
                                        val pText = draftPrompt.trim()
                                        draftPrompt = ""
                                        onCreate(pText.take(56), pText, selectedFreq)
                                    },
                                ) {
                                    Text(
                                        text = "Add",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (draftPrompt.isNotBlank()) p.onAccent else p.mutedText,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (monitors.isEmpty()) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "No active monitors yet.",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 13.5.sp,
                        color = p.mutedText,
                    )
                }
            } else {
                items(monitors, key = { it.monitorId }) { mon ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = mon.title,
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = p.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = mon.lastSummary.ifBlank { "Checks ${mon.frequency}" },
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 12.5.sp,
                                    color = p.mutedText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Delete",
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 11.5.sp,
                                    color = p.danger,
                                    modifier = Modifier
                                        .padding(top = 4.dp)
                                        .clickable { onDelete(mon.monitorId) },
                                )
                            }
                            Switch(
                                checked = mon.isActive,
                                onCheckedChange = { onToggle(mon.monitorId, it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = p.onAccent,
                                    checkedTrackColor = p.accent,
                                ),
                            )
                        }
                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    }
                }
            }
        }
    }
}
