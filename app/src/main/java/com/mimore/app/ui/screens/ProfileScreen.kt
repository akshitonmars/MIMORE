package com.mimore.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.ui.components.MimoreAvatar
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreConfirmDialog
import com.mimore.app.ui.components.MimoreErrorBanner
import com.mimore.app.ui.components.MimoreGroupDivider
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSettingsGroup
import com.mimore.app.ui.components.MimoreSettingsRow
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreSubpageHeader
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.components.MimoreUsageProgressBar
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.viewmodel.AuthUiState

@Composable
fun ProfileScreen(
    preferences: AppPreferencesState,
    authState: AuthUiState,
    usageSnapshot: UsageSnapshot,
    onBack: () -> Unit,
    onOpenAuth: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenPro: () -> Unit,
    onOpenSettings: () -> Unit,
    onSaveProfile: (displayName: String, username: String) -> Unit,
    onUpdatePhoto: (Uri) -> Unit,
    onSendPasswordReset: (String) -> Unit,
    onSignOut: () -> Unit,
    onDeleteAccount: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    var draftName by remember(preferences.profileDisplayName) { mutableStateOf(preferences.profileDisplayName) }
    var draftUsername by remember(preferences.profileUsername) { mutableStateOf(preferences.profileUsername) }
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            onUpdatePhoto(uri)
        }
    }

    if (showSignOutConfirm) {
        MimoreConfirmDialog(
            title = "Sign out?",
            message = "Your local Library and task history stay on this device.",
            confirmLabel = "Sign out",
            onConfirm = {
                showSignOutConfirm = false
                onSignOut()
            },
            onDismiss = { showSignOutConfirm = false },
        )
    }

    if (showDeleteConfirm) {
        MimoreConfirmDialog(
            title = "Delete account?",
            message = if (preferences.isSignedIn) {
                "Permanently deletes your account, profile, usage history, and waitlist spot. This cannot be undone."
            } else {
                "You're not signed into an online account. Sign in first to delete one."
            },
            confirmLabel = "Delete",
            dangerous = true,
            onConfirm = {
                showDeleteConfirm = false
                if (preferences.isSignedIn) onDeleteAccount()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        MimoreSubpageHeader(
            title = "Profile",
            onBack = onBack,
            trailing = {
                Text(
                    text = if (editing) "Cancel" else "Edit",
                    style = MaterialTheme.typography.labelLarge,
                    color = p.primaryText,
                    modifier = Modifier
                        .clickable {
                            editing = !editing
                            if (editing) {
                                draftName = preferences.profileDisplayName
                                draftUsername = preferences.profileUsername
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            // Warm centred identity header
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MimoreAvatar(
                    displayName = preferences.effectiveDisplayName,
                    photoUriOrUrl = preferences.profilePhotoUri.ifBlank { null },
                    size = 76.dp,
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                )
                Text(
                    text = preferences.effectiveDisplayName,
                    style = MaterialTheme.typography.headlineLarge,
                    color = p.primaryText,
                )
                if (preferences.profileUsername.isNotBlank()) {
                    Text(
                        text = "@${preferences.profileUsername}",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                    )
                }
                MimoreStatusBadge(
                    label = if (!preferences.isSignedIn) "Local profile" else if (usageSnapshot.plan.equals("pro", ignoreCase = true)) "Mimore Pro" else "Free plan",
                    tone = MimoreBadgeTone.ACCENT,
                )
            }

            AnimatedVisibility(visible = !authState.profileError.isNullOrBlank()) {
                MimoreErrorBanner(message = authState.profileError.orEmpty())
            }
            AnimatedVisibility(visible = !authState.profileMessage.isNullOrBlank()) {
                Surface(
                    color = p.successSubtle,
                    shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = authState.profileMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = p.primaryText,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            AnimatedVisibility(visible = editing) {
                MimoreSurfaceCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        MimoreTextField(
                            value = draftName,
                            onValueChange = { draftName = it },
                            label = "Display name",
                            placeholder = "Your name",
                        )
                        MimoreTextField(
                            value = draftUsername,
                            onValueChange = { draftUsername = it },
                            label = "Username",
                            placeholder = "Optional",
                        )
                        MimorePrimaryButton(
                            text = "Save",
                            loading = authState.profileSaving,
                            onClick = {
                                onSaveProfile(draftName, draftUsername)
                                editing = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (!preferences.isSignedIn) {
                MimoreSurfaceCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Sync your account",
                            style = MaterialTheme.typography.titleMedium,
                            color = p.primaryText,
                        )
                        Text(
                            text = "Sign in with email or Google to keep your profile, usage limits, and waitlist spot in sync.",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                        MimorePrimaryButton(
                            text = "Sign in",
                            onClick = onOpenAuth,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // Plan & usage readout
            MimoreSurfaceCard(onClick = onOpenUsage) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (usageSnapshot.plan.equals("pro", ignoreCase = true)) "Mimore Pro" else "Free plan",
                            style = MaterialTheme.typography.titleMedium,
                            color = p.primaryText,
                        )
                        Text(
                            text = "${usageSnapshot.dailyUsed} / ${usageSnapshot.dailyLimit} today",
                            style = MaterialTheme.typography.labelMedium,
                            color = p.secondaryText,
                        )
                    }
                    MimoreUsageProgressBar(
                        progress = usageSnapshot.dailyUsed.toFloat() / usageSnapshot.dailyLimit.coerceAtLeast(1),
                    )
                    Text(
                        text = "${usageSnapshot.hourlyLimit} tasks/hour · ${usageSnapshot.dailyLimit} tasks/day · up to ${usageSnapshot.maxStepsPerTask} steps/task",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                    )
                }
            }

            MimoreSettingsGroup(header = "Account") {
                MimoreSettingsRow(
                    title = "Email",
                    trailing = preferences.profileEmail.ifBlank { "Not linked" },
                    onClick = if (preferences.isSignedIn) ({}) else onOpenAuth,
                )
                if (preferences.authCreatedAt.isNotBlank()) {
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Joined",
                        trailing = preferences.authCreatedAt.take(10),
                        onClick = {},
                    )
                }
                MimoreGroupDivider()
                MimoreSettingsRow(
                    title = "Usage",
                    trailing = "${usageSnapshot.dailyRemaining} left",
                    onClick = onOpenUsage,
                )
                MimoreGroupDivider()
                MimoreSettingsRow(
                    title = "Mimore Pro",
                    trailing = if (usageSnapshot.plan.equals("pro", ignoreCase = true)) "Active" else if (preferences.proWaitlistJoined) "Joined" else "Waitlist",
                    trailingTone = if (usageSnapshot.plan.equals("pro", ignoreCase = true) || preferences.proWaitlistJoined) MimoreBadgeTone.SUCCESS else MimoreBadgeTone.NEUTRAL,
                    onClick = onOpenPro,
                )
                MimoreGroupDivider()
                MimoreSettingsRow(
                    title = "Settings",
                    onClick = onOpenSettings,
                )
                if (preferences.isSignedIn && preferences.authProvider.equals("email", ignoreCase = true)) {
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Reset password",
                        onClick = { onSendPasswordReset(preferences.profileEmail) },
                    )
                }
            }

            if (preferences.isSignedIn) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MimoreSecondaryButton(
                        text = "Sign out",
                        onClick = { showSignOutConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    MimoreSecondaryButton(
                        text = "Delete account",
                        danger = true,
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
