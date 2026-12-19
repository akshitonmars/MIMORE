package com.mimore.app.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.OemRestrictedHint
import com.mimore.app.ui.components.MimoreAvatar
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreGroupDivider
import com.mimore.app.ui.components.MimorePaperBackdrop
import com.mimore.app.ui.components.MimorePermissionRow
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSettingsGroup
import com.mimore.app.ui.components.MimoreSettingsToggleRow
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.ThemeMode
import com.mimore.app.ui.viewmodel.AuthUiState

private const val TOTAL_ONBOARDING_STEPS = 6

@Composable
fun AppOnboardingScreen(
    preferences: AppPreferencesState,
    authState: AuthUiState,
    permissions: MimorePermissionsSnapshot,
    oemHint: OemRestrictedHint,
    onSignIn: (String, String, () -> Unit) -> Unit,
    onSignUp: (String, String, String, () -> Unit) -> Unit,
    onRecoverPassword: (String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onContinueLocal: () -> Unit,
    onClearAuthMessages: () -> Unit,
    onSaveProfile: (String, String) -> Unit,
    onUpdatePhoto: (Uri) -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onRequestAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onPickSafFolder: () -> Unit,
    onRequestDefaultAssistant: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onComplete: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    var step by remember { mutableIntStateOf(0) }

    var authMode by remember { mutableStateOf(AuthMode.SIGN_IN) }
    var email by remember { mutableStateOf(preferences.profileEmail) }
    var password by remember { mutableStateOf("") }
    var authName by remember { mutableStateOf(preferences.profileDisplayName) }
    var revealPassword by remember { mutableStateOf(false) }

    var profileName by remember(preferences.profileDisplayName) { mutableStateOf(preferences.profileDisplayName) }
    var profileUsername by remember(preferences.profileUsername) { mutableStateOf(preferences.profileUsername) }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        onRefreshPermissions()
    }
    val alertsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        onRefreshPermissions()
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            onUpdatePhoto(uri)
        }
    }

    val progress by animateFloatAsState(
        targetValue = (step + 1).toFloat() / TOTAL_ONBOARDING_STEPS,
        animationSpec = tween(220),
        label = "onb_progress",
    )

    Box(modifier = Modifier.fillMaxSize()) {
        MimorePaperBackdrop(animated = false)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
        ) {
            // Minimal step header with thin linear bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MimorePorcupineMark(size = 20.dp, tint = p.accent)
                    Text(
                        text = "Mimore",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = p.primaryText,
                    )
                }
                Text(
                    text = "${step + 1} of $TOTAL_ONBOARDING_STEPS",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.mutedText,
                )
            }

            Spacer(Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(p.hairline),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .background(p.accent),
                )
            }

            Spacer(Modifier.height(18.dp))

            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    val forward = targetState >= initialState
                    (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { if (forward) it / 12 else -it / 12 })
                        .togetherWith(fadeOut(tween(130)) + slideOutHorizontally(tween(160)) { if (forward) -it / 16 else it / 16 })
                },
                modifier = Modifier.weight(1f),
                label = "onboarding_step",
            ) { currentStep ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = when (currentStep) {
                        0, 5 -> Arrangement.Center
                        else -> Arrangement.spacedBy(18.dp)
                    },
                ) {
                    when (currentStep) {
                        0 -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                MimorePorcupineMark(size = 56.dp, tint = p.accent)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Meet Mimore.",
                                    style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp, lineHeight = 42.sp),
                                    color = p.primaryText,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = "An assistant that uses your phone for you, only when you ask.",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = p.secondaryText,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }

                        1 -> {
                            if (preferences.isSignedIn) {
                                MimoreSurfaceCard {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MimoreStatusBadge(label = "Signed in", tone = MimoreBadgeTone.SUCCESS)
                                        Text(
                                            text = preferences.effectiveDisplayName,
                                            style = MaterialTheme.typography.titleLarge,
                                            color = p.primaryText,
                                        )
                                        Text(
                                            text = preferences.profileEmail,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = p.secondaryText,
                                        )
                                    }
                                }
                            } else {
                                AuthFormContent(
                                    preferences = preferences,
                                    authState = authState,
                                    mode = authMode,
                                    email = email,
                                    password = password,
                                    displayName = authName,
                                    revealPassword = revealPassword,
                                    onModeChange = {
                                        onClearAuthMessages()
                                        authMode = it
                                    },
                                    onEmailChange = { email = it },
                                    onPasswordChange = { password = it },
                                    onDisplayNameChange = { authName = it },
                                    onToggleReveal = { revealPassword = !revealPassword },
                                    onSignIn = { onSignIn(email, password) { step = 2 } },
                                    onSignUp = { onSignUp(email, password, authName) { step = 2 } },
                                    onRecoverPassword = { onRecoverPassword(email) },
                                    onGoogleSignIn = onGoogleSignIn,
                                    onContinueLocal = {
                                        onContinueLocal()
                                        step = 2
                                    },
                                )
                            }
                        }

                        2 -> {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Profile",
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = p.primaryText,
                                )
                                Text(
                                    text = "Optional. You can change this later in Settings.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = p.secondaryText,
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                MimoreAvatar(
                                    displayName = profileName.ifBlank { preferences.effectiveDisplayName },
                                    photoUriOrUrl = preferences.profilePhotoUri.ifBlank { null },
                                    size = 64.dp,
                                    onClick = {
                                        photoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                        )
                                    },
                                )
                                Text(
                                    text = "Choose photo",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = p.primaryText,
                                    modifier = Modifier
                                        .clickable {
                                            photoPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                            )
                                        }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                )
                            }

                            MimoreTextField(
                                value = profileName,
                                onValueChange = { profileName = it },
                                label = "Display name",
                                placeholder = "Your name",
                            )
                            MimoreTextField(
                                value = profileUsername,
                                onValueChange = { profileUsername = it },
                                label = "Username",
                                placeholder = "Optional",
                            )
                            if (preferences.profileEmail.isNotBlank()) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Email",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = p.secondaryText,
                                    )
                                    Text(
                                        text = preferences.profileEmail,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = p.primaryText,
                                    )
                                }
                            }
                        }

                        3 -> {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Permissions",
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = p.primaryText,
                                )
                                Text(
                                    text = "Turn on only what you need now. Change these anytime in Privacy.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = p.secondaryText,
                                )
                            }

                            MimoreSettingsGroup(header = "Core") {
                                MimorePermissionRow(
                                    title = "Accessibility",
                                    explanation = "Reads screen layout and taps during tasks you start. Banking apps stay blocked.",
                                    granted = permissions.accessibilityEnabled,
                                    actionLabel = "Set up",
                                    onClick = onRequestAccessibility,
                                )
                                if (!permissions.accessibilityEnabled) {
                                    MimoreGroupDivider()
                                    Text(
                                        text = "Grayed out on ${oemHint.manufacturerLabel}? Open App Info to allow restricted settings.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.secondaryText,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(onClick = onOpenAppInfo)
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                    )
                                }
                                MimoreGroupDivider()
                                MimorePermissionRow(
                                    title = "Display over apps",
                                    explanation = "Shows progress and a Stop button above other apps.",
                                    granted = permissions.overlayEnabled,
                                    actionLabel = "Allow",
                                    onClick = onOpenOverlay,
                                )
                            }

                            MimoreSettingsGroup(header = "Optional") {
                                MimorePermissionRow(
                                    title = "Microphone",
                                    explanation = "For voice commands and optional wake word.",
                                    granted = permissions.recordAudioEnabled,
                                    actionLabel = "Allow",
                                    onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                )
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    MimoreGroupDivider()
                                    MimorePermissionRow(
                                        title = "Notifications",
                                        explanation = "Shows active task status alerts.",
                                        granted = permissions.postNotificationsEnabled,
                                        actionLabel = "Allow",
                                        onClick = { alertsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                    )
                                }
                                MimoreGroupDivider()
                                MimorePermissionRow(
                                    title = "Notification access",
                                    explanation = "Handles VIP contact message rules.",
                                    granted = permissions.notificationListenerEnabled,
                                    actionLabel = "Allow",
                                    onClick = onOpenNotificationListener,
                                )
                                MimoreGroupDivider()
                                MimorePermissionRow(
                                    title = "Downloads folder",
                                    explanation = "Finds PDFs or files you ask to open or share.",
                                    granted = permissions.filesAccessEnabled,
                                    actionLabel = "Choose",
                                    onClick = onPickSafFolder,
                                )
                                MimoreGroupDivider()
                                MimorePermissionRow(
                                    title = "Default assistant",
                                    explanation = "Open Mimore from the power button or corner swipe.",
                                    granted = permissions.defaultAssistantHeld,
                                    actionLabel = "Set",
                                    onClick = onRequestDefaultAssistant,
                                )
                            }
                        }

                        4 -> {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Preferences",
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = p.primaryText,
                                )
                                Text(
                                    text = "Pick a theme and voice. Changes apply immediately.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = p.secondaryText,
                                )
                            }

                            MimoreSettingsGroup(header = "Appearance") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp)
                                        .background(p.secondaryBackground, RoundedCornerShape(MimoreSpacing.fieldRadius))
                                        .padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    ThemeMode.entries.forEach { mode ->
                                        val selected = preferences.themeMode == mode
                                        Surface(
                                            color = if (selected) p.surface else Color.Transparent,
                                            shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { onSelectTheme(mode) },
                                        ) {
                                            Text(
                                                text = mode.label,
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                ),
                                                color = if (selected) p.primaryText else p.secondaryText,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 10.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            MimoreSettingsGroup(header = "Behavior") {
                                MimoreSettingsToggleRow(
                                    title = "Task notifications",
                                    subtitle = "Alerts when tasks finish or pause.",
                                    checked = preferences.notificationsEnabled,
                                    onCheckedChange = { enabled ->
                                        onUpdatePreferences { it.copy(notificationsEnabled = enabled) }
                                    },
                                )
                                MimoreGroupDivider()
                                MimoreSettingsToggleRow(
                                    title = "Confirm sensitive taps",
                                    subtitle = "Ask before sending messages, ordering, or deleting.",
                                    checked = preferences.strictLevel3Confirm,
                                    onCheckedChange = { enabled ->
                                        onUpdatePreferences { it.copy(strictLevel3Confirm = enabled) }
                                    },
                                )
                            }

                            MimoreSettingsGroup(header = "Voice") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf(VoiceProfile.ARIA, VoiceProfile.ROHAN, VoiceProfile.MEERA).forEach { profile ->
                                        val selected = preferences.voiceProfile == profile
                                        Surface(
                                            color = if (selected) p.accent else p.secondaryBackground,
                                            shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    onUpdatePreferences { it.copy(voiceProfile = profile) }
                                                },
                                        ) {
                                            Text(
                                                text = profile.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (selected) p.onAccent else p.primaryText,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.padding(vertical = 10.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                MimorePorcupineMark(size = 48.dp, tint = p.accent)
                                MimoreStatusBadge(label = "Free plan ready", tone = MimoreBadgeTone.SUCCESS)
                                Text(
                                    text = "Ready to start.",
                                    style = MaterialTheme.typography.displaySmall,
                                    color = p.primaryText,
                                    textAlign = TextAlign.Center,
                                )
                                MimoreSurfaceCard {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        AllowanceRow("Rolling hour", "1 task / hour")
                                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                                        AllowanceRow("Daily cap", "5 tasks / day")
                                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                                        AllowanceRow("Steps per task", "Up to 20")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) {
                    MimoreSecondaryButton(
                        text = "Back",
                        onClick = { step = (step - 1).coerceAtLeast(0) },
                        modifier = Modifier.weight(0.35f),
                    )
                }

                when (step) {
                    0 -> MimorePrimaryButton(
                        text = "Get started",
                        onClick = { step = 1 },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    1 -> MimorePrimaryButton(
                        text = if (preferences.isSignedIn) "Continue" else "Skip for now",
                        onClick = {
                            if (!preferences.isSignedIn) onContinueLocal()
                            step = 2
                        },
                        useAccent = preferences.isSignedIn,
                        modifier = Modifier.weight(1f),
                    )
                    2 -> MimorePrimaryButton(
                        text = if (profileName.isNotBlank() || profileUsername.isNotBlank()) "Continue" else "Skip",
                        onClick = {
                            onSaveProfile(profileName, profileUsername)
                            step = 3
                        },
                        modifier = Modifier.weight(1f),
                    )
                    3 -> MimorePrimaryButton(
                        text = "Continue",
                        onClick = { step = 4 },
                        modifier = Modifier.weight(1f),
                    )
                    4 -> MimorePrimaryButton(
                        text = "Continue",
                        onClick = { step = 5 },
                        modifier = Modifier.weight(1f),
                    )
                    else -> MimorePrimaryButton(
                        text = "Open Mimore",
                        onClick = onComplete,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun AllowanceRow(label: String, value: String) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = p.secondaryText)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = p.primaryText,
        )
    }
}
