package com.mimore.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.OemRestrictedHint
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreConfirmDialog
import com.mimore.app.ui.components.MimoreGroupDivider
import com.mimore.app.ui.components.MimorePermissionRow
import com.mimore.app.ui.components.MimoreSettingsGroup
import com.mimore.app.ui.components.MimoreSettingsRow
import com.mimore.app.ui.components.MimoreSettingsToggleRow
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.theme.MimoreTheme

@Composable
fun PrivacyScreen(
    permissions: MimorePermissionsSnapshot,
    preferences: AppPreferencesState,
    oemHint: OemRestrictedHint,
    onRequestAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onPickSafFolder: () -> Unit,
    onRequestDefaultAssistant: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onClearHistory: () -> Unit,
    onClearLibrary: () -> Unit,
    onDeleteVoiceprint: () -> Unit,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    var confirmClearHistory by remember { mutableStateOf(false) }
    var confirmClearLibrary by remember { mutableStateOf(false) }
    var confirmClearVoiceprint by remember { mutableStateOf(false) }

    val alertsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { onRefreshPermissions() }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { onRefreshPermissions() }

    if (confirmClearHistory) {
        MimoreConfirmDialog(
            title = "Clear task history?",
            message = "Deletes saved command logs and step traces from this device.",
            confirmLabel = "Clear",
            dangerous = true,
            onConfirm = {
                confirmClearHistory = false
                onClearHistory()
            },
            onDismiss = { confirmClearHistory = false },
        )
    }

    if (confirmClearLibrary) {
        MimoreConfirmDialog(
            title = "Clear Library?",
            message = "Deletes all saved notes, comparisons, and captures permanently.",
            confirmLabel = "Clear",
            dangerous = true,
            onConfirm = {
                confirmClearLibrary = false
                onClearLibrary()
            },
            onDismiss = { confirmClearLibrary = false },
        )
    }

    if (confirmClearVoiceprint) {
        MimoreConfirmDialog(
            title = "Delete voiceprint?",
            message = "Removes your on-device voice match profile.",
            confirmLabel = "Delete",
            dangerous = true,
            onConfirm = {
                confirmClearVoiceprint = false
                onDeleteVoiceprint()
            },
            onDismiss = { confirmClearVoiceprint = false },
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = MimoreSpacing.screenMargin),
        contentPadding = PaddingValues(top = 18.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        item {
            Text(
                text = "Privacy",
                style = MaterialTheme.typography.displaySmall,
                color = p.primaryText,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Manage what Mimore can access and delete stored data anytime.",
                style = MaterialTheme.typography.bodyMedium,
                color = p.secondaryText,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }

        item {
            MimoreSettingsGroup(header = "Permissions") {
                MimorePermissionRow(
                    title = "Accessibility",
                    explanation = "Reads the screen and taps only during tasks you start.",
                    granted = permissions.accessibilityEnabled && !permissions.accessibilityNeedsRebind,
                    needsAttentionLabel = if (permissions.accessibilityNeedsRebind) "Reconnect" else null,
                    actionLabel = "Set up",
                    onClick = onRequestAccessibility,
                )
                if (!permissions.accessibilityEnabled) {
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Allow restricted settings",
                        subtitle = "Needed once on ${oemHint.manufacturerLabel} before turning on Accessibility.",
                        trailing = "App Info",
                        onClick = onOpenAppInfo,
                    )
                }
                MimoreGroupDivider()
                MimorePermissionRow(
                    title = "Notification access",
                    explanation = "Matches incoming messages against your VIP contact rules.",
                    granted = permissions.notificationListenerEnabled,
                    actionLabel = "Allow",
                    onClick = onOpenNotificationListener,
                )
                MimoreGroupDivider()
                MimorePermissionRow(
                    title = "Display over apps",
                    explanation = "Shows task progress and a Stop button over other apps.",
                    granted = permissions.overlayEnabled,
                    actionLabel = "Allow",
                    onClick = onOpenOverlay,
                )
                MimoreGroupDivider()
                MimorePermissionRow(
                    title = "Microphone",
                    explanation = "Used for voice commands and optional wake word.",
                    granted = permissions.recordAudioEnabled,
                    actionLabel = "Allow",
                    onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    MimoreGroupDivider()
                    MimorePermissionRow(
                        title = "Notifications",
                        explanation = "Shows active task status and completion alerts.",
                        granted = permissions.postNotificationsEnabled,
                        actionLabel = "Allow",
                        onClick = { alertsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    )
                }
                MimoreGroupDivider()
                MimorePermissionRow(
                    title = "Downloads folder",
                    explanation = "Lets Mimore locate files you ask it to open or share.",
                    granted = permissions.filesAccessEnabled,
                    actionLabel = "Choose",
                    onClick = onPickSafFolder,
                )
                MimoreGroupDivider()
                MimorePermissionRow(
                    title = "Default assistant",
                    explanation = "Launch Mimore from the power button or corner swipe.",
                    granted = permissions.defaultAssistantHeld,
                    actionLabel = "Set",
                    onClick = onRequestDefaultAssistant,
                )
            }
        }

        item {
            MimoreSettingsGroup(header = "Saved data") {
                MimoreSettingsToggleRow(
                    title = "Save results to Library",
                    subtitle = "Store price checks, notes, and approved facts.",
                    checked = preferences.allowLibraryCapture,
                    onCheckedChange = { enabled ->
                        onUpdatePreferences { it.copy(allowLibraryCapture = enabled) }
                    },
                )
                MimoreGroupDivider()
                MimoreSettingsToggleRow(
                    title = "Ask before saving",
                    subtitle = "Review items before keeping them in Library.",
                    checked = preferences.askBeforeSavingToLibrary,
                    onCheckedChange = { enabled ->
                        onUpdatePreferences { it.copy(askBeforeSavingToLibrary = enabled) }
                    },
                )
                MimoreGroupDivider()
                MimoreSettingsToggleRow(
                    title = "Confirm sensitive actions",
                    subtitle = "Pause before sending messages, ordering, or deleting.",
                    checked = preferences.strictLevel3Confirm,
                    onCheckedChange = { enabled ->
                        onUpdatePreferences { it.copy(strictLevel3Confirm = enabled) }
                    },
                )
            }
        }

        item {
            MimoreSettingsGroup(header = "Protection") {
                MimoreSettingsRow(
                    title = "Banking & payments",
                    subtitle = "Banking, UPI, and password apps are always blocked.",
                    trailing = "Protected",
                    trailingTone = MimoreBadgeTone.SUCCESS,
                    onClick = {},
                )
                MimoreGroupDivider()
                MimoreSettingsRow(
                    title = "Account & sync",
                    subtitle = if (preferences.isSignedIn) {
                        "Signed in as ${preferences.profileEmail}."
                    } else {
                        "Local-only mode on this device."
                    },
                    trailing = if (preferences.isSignedIn) "Manage" else "Sign in",
                    onClick = onOpenAccount,
                )
            }
        }

        item {
            MimoreSettingsGroup(header = "Delete data") {
                MimoreSettingsRow(
                    title = "Clear task history",
                    subtitle = "Removes local action traces and logs.",
                    danger = true,
                    onClick = { confirmClearHistory = true },
                )
                MimoreGroupDivider()
                MimoreSettingsRow(
                    title = "Clear Library",
                    subtitle = "Deletes saved notes and captures.",
                    danger = true,
                    onClick = { confirmClearLibrary = true },
                )
                if (preferences.hasVoiceprint) {
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Delete voiceprint",
                        subtitle = "Removes your local voice match profile.",
                        danger = true,
                        onClick = { confirmClearVoiceprint = true },
                    )
                }
            }
        }
    }
}
