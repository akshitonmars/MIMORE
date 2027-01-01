package com.mimore.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.R
import com.mimore.app.muse.BrowserProfileStatus
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily

/**
 * Frameless universal Browser Sign-In screen powered by per-user Steel.dev persistent profiles.
 * Replaces separate OAuth API connectors with a single Google & website login session.
 */
@Composable
fun BrowserSignInScreen(
    browserProfile: BrowserProfileStatus,
    onOpenSignIn: (isAddingSites: Boolean) -> Unit,
    onResetProfile: () -> Unit,
    onBack: () -> Unit,
) {
    val p = MimoreTheme.palette
    var confirmReset by remember { mutableStateOf(false) }

    val isConnected = browserProfile.connected && browserProfile.status == "ready"
    val isUploading = browserProfile.status == "uploading"

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = p.elevatedSurface,
            title = {
                Text(
                    text = "Sign out & reset?",
                    fontFamily = NewsreaderFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 20.sp,
                    color = p.primaryText,
                )
            },
            text = {
                Text(
                    text = "This unlinks your saved Google and website logins from Mimore. Your next browser session will start completely signed out.",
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
                        onResetProfile()
                    },
                ) {
                    Text(
                        text = "Sign out & reset",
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
            .statusBarsPadding()
            .navigationBarsPadding(),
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
                text = "Browser Sign-In",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 24.sp,
                letterSpacing = (-0.4).sp,
                color = p.primaryText,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MimoreSpacing.screenMargin + 4.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(p.surface),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_connector_google),
                    contentDescription = "Google",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(34.dp),
                )
            }

            Spacer(Modifier.height(18.dp))

            Text(
                text = "Browser Sign-In",
                fontFamily = NewsreaderFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 26.sp,
                letterSpacing = (-0.4).sp,
                color = p.primaryText,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = "Sign into Google and your favorite sites once in a clean browser. Your login stays encrypted and works across Desk runs.",
                fontFamily = FigtreeFontFamily,
                fontSize = 14.5.sp,
                lineHeight = 21.sp,
                color = p.secondaryText,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(26.dp))

            when {
                isUploading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 8.dp),
                    ) {
                        CircularProgressIndicator(
                            color = p.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Saving session…",
                            fontFamily = FigtreeFontFamily,
                            fontSize = 14.sp,
                            color = p.secondaryText,
                        )
                    }
                }
                isConnected -> {
                    Text(
                        text = "Saved",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.primaryText,
                    )

                    Spacer(Modifier.height(18.dp))

                    Surface(
                        color = p.accent,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSignIn(true) },
                    ) {
                        Text(
                            text = "Add / update sites",
                            fontFamily = FigtreeFontFamily,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.onAccent,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 13.dp),
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = "Sign out & reset",
                        fontFamily = FigtreeFontFamily,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.mutedText,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { confirmReset = true }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
                else -> {
                    Surface(
                        color = p.accent,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSignIn(false) },
                    ) {
                        Text(
                            text = "Sign in with Google",
                            fontFamily = FigtreeFontFamily,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = p.onAccent,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 13.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(28.dp))
            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
            Spacer(Modifier.height(18.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "How it works",
                    fontFamily = FigtreeFontFamily,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = p.mutedText,
                )
                Text(
                    text = "Your session is stored privately for your account and only attached to your Desk runs. Mimore pauses for your approval before sending emails, deleting items, submitting forms, or completing purchases.",
                    fontFamily = FigtreeFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = p.secondaryText,
                )
            }
        }
    }
}
