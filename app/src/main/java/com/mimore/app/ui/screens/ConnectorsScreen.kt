package com.mimore.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.R
import com.mimore.app.muse.BrowserProfileStatus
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
    browserProfile: BrowserProfileStatus = BrowserProfileStatus(),
    onOpenBrowserSignIn: (isAddingSites: Boolean) -> Unit = {},
    onResetBrowserProfile: () -> Unit = {},
    onBack: () -> Unit,
    onConnect: (String) -> Unit,
    onDisconnect: (String) -> Unit,
) {
    val p = MimoreTheme.palette
    var confirmReset by remember { mutableStateOf(false) }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = p.elevatedSurface,
            title = {
                Text(
                    text = "Reset browser logins?",
                    fontFamily = NewsreaderFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 20.sp,
                    color = p.primaryText,
                )
            },
            text = {
                Text(
                    text = "This unlinks your saved Google and website cookies from Mimore. Your next browser session will start completely signed out.",
                    fontFamily = FigtreeFontFamily,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = p.secondaryText,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        onResetBrowserProfile()
                    },
                ) {
                    Text(
                        text = "Reset",
                        fontFamily = FigtreeFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        color = p.accent,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) {
                    Text(
                        text = "Cancel",
                        fontFamily = FigtreeFontFamily,
                        color = p.secondaryText,
                    )
                }
            },
        )
    }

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
                        modifier = Modifier.padding(bottom = 14.dp),
                    )
                }

                // Featured top row: persistent per-user Steel browser sign-in (frameless, zero dots/borders)
                item(key = "browser_profile_row") {
                    val isConnected = browserProfile.connected && browserProfile.status == "ready"
                    val isUploading = browserProfile.status == "uploading"
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ConnectorBrandIcon(
                                id = "google",
                                fallbackLabel = "G",
                                contentDescription = "Google",
                                isConnected = isConnected,
                                containerSize = 40.dp,
                                iconSize = 24.dp,
                            )

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = "Browser Sign-In (Google & Sites)",
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = p.primaryText,
                                    maxLines = 2,
                                )
                                Text(
                                    text = "Sign into Google once so Desk stays logged in and can click 'Continue with Google' on websites.",
                                    fontFamily = FigtreeFontFamily,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    color = p.mutedText,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 52.dp, bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when {
                                isConnected -> {
                                    Text(
                                        text = "Connected",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = p.primaryText,
                                    )
                                    Surface(
                                        color = p.surface,
                                        shape = CircleShape,
                                        modifier = Modifier.clickable { onOpenBrowserSignIn(true) },
                                    ) {
                                        Text(
                                            text = "Add sites",
                                            fontFamily = FigtreeFontFamily,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = p.primaryText,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                        )
                                    }
                                    Text(
                                        text = "Reset",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = p.mutedText,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { confirmReset = true }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                    )
                                }
                                isUploading -> {
                                    Text(
                                        text = "Saving session…",
                                        fontFamily = FigtreeFontFamily,
                                        fontSize = 12.5.sp,
                                        color = p.secondaryText,
                                    )
                                }
                                else -> {
                                    Surface(
                                        color = p.accent,
                                        shape = CircleShape,
                                        modifier = Modifier.clickable { onOpenBrowserSignIn(false) },
                                    ) {
                                        Text(
                                            text = "Sign in",
                                            fontFamily = FigtreeFontFamily,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = p.onAccent,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(thickness = 0.8.dp, color = p.hairline)
                    }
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
                            ConnectorBrandIcon(
                                id = item.id,
                                fallbackLabel = item.name.take(1).uppercase(),
                                contentDescription = item.name,
                                isConnected = item.status == "connected",
                                containerSize = 38.dp,
                                iconSize = 24.dp,
                            )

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

@Composable
private fun ConnectorBrandIcon(
    id: String,
    fallbackLabel: String,
    contentDescription: String,
    isConnected: Boolean,
    containerSize: Dp,
    iconSize: Dp,
) {
    val p = MimoreTheme.palette
    val key = id.trim().lowercase()
    val resId = when (key) {
        "google", "browser_profile" -> R.drawable.ic_connector_google
        "gmail" -> R.drawable.ic_connector_gmail
        "calendar", "google_calendar" -> R.drawable.ic_connector_calendar
        "drive", "google_drive" -> R.drawable.ic_connector_drive
        "github" -> R.drawable.ic_connector_github
        "notion" -> R.drawable.ic_connector_notion
        "spotify" -> R.drawable.ic_connector_spotify
        "slack" -> R.drawable.ic_connector_slack
        "todoist" -> R.drawable.ic_connector_todoist
        else -> 0
    }
    val tint = if (key == "github") ColorFilter.tint(p.primaryText) else null

    Box(
        modifier = Modifier
            .size(containerSize)
            .clip(RoundedCornerShape(11.dp))
            .background(p.surface),
        contentAlignment = Alignment.Center,
    ) {
        if (resId != 0) {
            Image(
                painter = painterResource(id = resId),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                colorFilter = tint,
                modifier = Modifier.size(iconSize),
            )
        } else {
            Text(
                text = fallbackLabel,
                fontFamily = FigtreeFontFamily,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isConnected) p.accent else p.secondaryText,
            )
        }
    }
}
