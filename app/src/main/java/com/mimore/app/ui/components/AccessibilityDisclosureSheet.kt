package com.mimore.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mimore.app.ui.OemRestrictedHint
import com.mimore.app.ui.theme.MimoreTheme

/**
 * Prominent disclosure shown before redirecting to Android Accessibility Settings.
 */
@Composable
fun AccessibilityDisclosureDialog(
    oemHint: OemRestrictedHint,
    onAllow: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(p.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                MimorePorcupineMark(size = 32.dp, tint = p.primaryText)

                Text(
                    text = "Accessibility permission",
                    style = MaterialTheme.typography.displaySmall,
                    color = p.primaryText,
                )

                MimoreSurfaceCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Mimore uses Android Accessibility to read on-screen elements and tap or type only during tasks you start. Banking apps and password fields stay blocked and never leave your phone.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = p.primaryText,
                        )
                        Text(
                            text = "You can stop a task anytime with the floating Stop button or turn this off in Android Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                    }
                }

                MimoreSurfaceCard(subtle = true) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Restricted settings on ${oemHint.manufacturerLabel}",
                            style = MaterialTheme.typography.titleSmall,
                            color = p.primaryText,
                        )
                        Text(
                            text = "If Accessibility is grayed out on Android 13+, unlock it once in App Info: ${oemHint.steps}",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                        Spacer(Modifier.height(2.dp))
                        MimoreSecondaryButton(
                            text = "Open App Info",
                            onClick = onOpenAppInfo,
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MimorePrimaryButton(
                    text = "Continue to Settings",
                    onClick = onAllow,
                    modifier = Modifier.fillMaxWidth(),
                )
                MimoreSecondaryButton(
                    text = "Not now",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
