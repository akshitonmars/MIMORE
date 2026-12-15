package com.mimore.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.theme.MimoreColors

@Composable
fun OnboardingScreen(
    permissions: MimorePermissionsSnapshot,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onOpenAllFiles: () -> Unit,
    onPickSafFolder: () -> Unit,
    onRefresh: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        onRefresh()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "MIMORE · SETUP CHECKLIST",
            style = MaterialTheme.typography.labelMedium,
            color = MimoreColors.GraphiteGray,
        )
        Text(
            text = "Four quiet switches before Mimore takes the wheel.",
            style = MaterialTheme.typography.headlineLarge,
            color = MimoreColors.InkBlack,
        )
        Text(
            text = "No root. No ADB. Banking apps, UPI, and passwords stay hard-blocked at all times.",
            style = MaterialTheme.typography.bodyMedium,
            color = MimoreColors.GraphiteGray,
        )

        PermissionChecklistCard(
            index = "01",
            title = "Accessibility Service",
            description = "Lets Mimore read pruned screen controls and tap or type on your behalf.",
            granted = permissions.accessibilityEnabled,
            actionLabel = if (permissions.accessibilityEnabled) "Enabled" else "Enable",
            onAction = onOpenAccessibility,
        )

        PermissionChecklistCard(
            index = "02",
            title = "Floating Monochrome HUD",
            description = "Keeps the step pill and one-tap kill switch floating over any app.",
            granted = permissions.overlayEnabled,
            actionLabel = if (permissions.overlayEnabled) "Allowed" else "Allow Overlay",
            onAction = onOpenOverlay,
        )

        PermissionChecklistCard(
            index = "03",
            title = "Notification Watch (VIP)",
            description = "Catches VIP WhatsApp asks and sends quiet replies without opening chat.",
            granted = permissions.notificationListenerEnabled,
            actionLabel = if (permissions.notificationListenerEnabled) "Watching" else "Grant Access",
            onAction = onOpenNotificationListener,
        )

        PermissionChecklistCard(
            index = "04",
            title = "Downloads & Documents PDFs",
            description = "Finds requested PDFs locally in milliseconds without opening a file manager.",
            granted = permissions.filesAccessEnabled,
            actionLabel = if (permissions.filesAccessEnabled) "Ready" else "All Files",
            onAction = onOpenAllFiles,
            secondaryActionLabel = "Pick Folder",
            onSecondaryAction = onPickSafFolder,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PermissionChecklistCard(
                index = "05",
                title = "Mimore Alerts",
                description = "Lets Mimore post tap-to-send file alerts when your phone is locked.",
                granted = permissions.postNotificationsEnabled,
                actionLabel = if (permissions.postNotificationsEnabled) "Allowed" else "Allow Alerts",
                onAction = {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                },
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onRefresh,
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, MimoreColors.InkBlack),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("Recheck", style = MaterialTheme.typography.labelLarge)
            }
            Button(
                onClick = onContinue,
                modifier = Modifier.weight(1.4f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MimoreColors.InkBlack,
                    contentColor = MimoreColors.PaperWhite,
                ),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(
                    text = if (permissions.coreReady) "Open Mimore" else "Continue Anyway",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun PermissionChecklistCard(
    index: String,
    title: String,
    description: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (granted) MimoreColors.CardStock else MimoreColors.PaperWhite,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (granted) MimoreColors.InkBlack else MimoreColors.SubtleInkBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "STEP $index",
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.GraphiteGray,
                )
                Surface(
                    color = if (granted) MimoreColors.InkBlack else MimoreColors.CardStock,
                    shape = RoundedCornerShape(100.dp),
                    border = BorderStroke(1.dp, MimoreColors.InkBlack),
                ) {
                    Text(
                        text = if (granted) "READY" else "PENDING",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (granted) MimoreColors.PaperWhite else MimoreColors.InkBlack,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MimoreColors.InkBlack,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MimoreColors.GraphiteGray,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onAction,
                    border = BorderStroke(1.dp, MimoreColors.InkBlack),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelMedium)
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    OutlinedButton(
                        onClick = onSecondaryAction,
                        border = BorderStroke(1.dp, MimoreColors.GraphiteGray),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.GraphiteGray),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(secondaryActionLabel, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
