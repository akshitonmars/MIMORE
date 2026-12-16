package com.mimore.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mimore.app.ui.OemRestrictedHint
import com.mimore.app.ui.theme.MimoreColors

/**
 * Google Play-compliant Prominent Disclosure shown before redirecting
 * the user to Android Accessibility Settings.
 */
@Composable
fun AccessibilityDisclosureDialog(
    oemHint: OemRestrictedHint,
    onAllow: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MimoreColors.CanvasPaper)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                MimorePorcupineMark(size = 34.dp)

                Text(
                    text = "Accessibility permission",
                    style = MaterialTheme.typography.displaySmall,
                    color = MimoreColors.InkPrimary,
                )

                Surface(
                    color = MimoreColors.SurfaceCard,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Mimore uses Android's Accessibility Service to read screen elements and tap/type on your behalf only when you trigger a task. Banking apps and passwords are always blocked and never sent off-device.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MimoreColors.InkPrimary,
                        )
                        Text(
                            text = "You can pause or turn this off anytime with the floating Stop button or in Android Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                        )
                    }
                }

                Surface(
                    color = MimoreColors.SurfaceWell,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "RESTRICTED SETTINGS ON ${oemHint.manufacturerLabel.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkSecondary,
                        )
                        Text(
                            text = "If Accessibility is grayed out on Android 13+, unlock it once in App Info: ${oemHint.steps}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkPrimary,
                        )
                        OutlinedButton(
                            onClick = onOpenAppInfo,
                            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MimoreColors.SurfaceCard,
                                contentColor = MimoreColors.InkPrimary,
                            ),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Open App Info", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onAllow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MimoreColors.InkPrimary,
                        contentColor = MimoreColors.SurfaceCard,
                    ),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Allow", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MimoreColors.SurfaceCard,
                        contentColor = MimoreColors.InkSecondary,
                    ),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Not now", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
}
