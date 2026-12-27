package com.mimore.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.auth.AvatarUtils
import com.mimore.app.data.auth.UserSession
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.ui.components.UserAvatar
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreConfirmDialog
import com.mimore.app.ui.components.MimoreDiamondGemIcon
import com.mimore.app.ui.components.MimoreErrorBanner
import com.mimore.app.ui.components.MimoreGroupDivider
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSettingsRow
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.components.MimoreUsageProgressBar
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.viewmodel.AuthUiState

@Composable
fun ProfileScreen(
    preferences: AppPreferencesState,
    currentUser: UserSession? = null,
    authState: AuthUiState,
    usageSnapshot: UsageSnapshot,
    usageLoading: Boolean = false,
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

    val activeName = currentUser?.displayName.orEmpty()
    val activeUsername = currentUser?.username.orEmpty()
    val activeEmail = currentUser?.email.orEmpty()
    val isSignedIn = currentUser != null

    var draftName by remember(currentUser?.uid, activeName) {
        mutableStateOf(activeName)
    }
    var draftUsername by remember(currentUser?.uid, activeUsername) {
        mutableStateOf(activeUsername)
    }
    var showSavedFeedback by remember { mutableStateOf(false) }
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val isDirty = draftName.trim() != activeName.trim() ||
        draftUsername.trim() != activeUsername.trim()
    val hasPhoto = AvatarUtils.normalizePhotoUrl(currentUser?.photoUrl) != null
    val isPro = usageSnapshot.plan.equals("pro", ignoreCase = true)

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

    val performSave = {
        onSaveProfile(draftName.trim(), draftUsername.trim())
        showSavedFeedback = true
    }

    val performReset = {
        draftName = activeName
        draftUsername = activeUsername
        showSavedFeedback = false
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
            message = if (isSignedIn) {
                "Permanently deletes your account, profile, usage history, and waitlist spot. This cannot be undone."
            } else {
                "You're not signed into an online account. Sign in first to delete one."
            },
            confirmLabel = "Delete",
            dangerous = true,
            onConfirm = {
                showDeleteConfirm = false
                if (isSignedIn) onDeleteAccount()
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
        // Editorial Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val backInteraction = remember { MutableInteractionSource() }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.8.dp, p.hairline),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .size(40.dp)
                    .springyPressScale(backInteraction, pressedScale = 0.94f)
                    .clickable(
                        interactionSource = backInteraction,
                        indication = null,
                        onClick = onBack,
                    ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        val strokeWidth = 1.9.dp.toPx()
                        val path = Path().apply {
                            moveTo(size.width * 0.65f, size.height * 0.18f)
                            lineTo(size.width * 0.30f, size.height * 0.50f)
                            lineTo(size.width * 0.65f, size.height * 0.82f)
                        }
                        drawPath(
                            path = path,
                            color = p.primaryText,
                            style = Stroke(
                                width = strokeWidth,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }
            }

            Text(
                text = "Edit Profile",
                fontFamily = NewsreaderFontFamily,
                fontSize = 26.sp,
                fontWeight = FontWeight.Medium,
                color = p.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            )

            val savePillInteraction = remember { MutableInteractionSource() }
            Surface(
                shape = CircleShape,
                color = if (isDirty) p.accent else MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    width = 0.8.dp,
                    color = if (isDirty) p.accent else p.hairline,
                ),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .springyPressScale(savePillInteraction, pressedScale = 0.95f)
                    .clickable(
                        interactionSource = savePillInteraction,
                        indication = null,
                        enabled = isDirty && !authState.profileSaving,
                        onClick = performSave,
                    ),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (authState.profileSaving) "Saving" else "Save",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = if (isDirty) Color.White else p.mutedText,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Interactive Avatar & Live Greeting Preview Card
            MimoreSurfaceCard(
                elevated = false,
                cornerRadius = 22.dp,
                borderColor = p.hairline,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    UserAvatar(
                        user = currentUser,
                        displayNameOverride = draftName.ifBlank { activeName },
                        size = 84.dp,
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                    )

                    // Change / Remove photo buttons
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val changeInteraction = remember { MutableInteractionSource() }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = p.background,
                            border = BorderStroke(0.8.dp, p.hairline),
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .springyPressScale(changeInteraction, pressedScale = 0.96f)
                                .clickable(
                                    interactionSource = changeInteraction,
                                    indication = null,
                                    onClick = {
                                        photoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                        )
                                    },
                                ),
                        ) {
                            Text(
                                text = "Change photo",
                                style = MaterialTheme.typography.labelMedium,
                                color = p.primaryText,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }

                        if (hasPhoto) {
                            val removeInteraction = remember { MutableInteractionSource() }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color.Transparent,
                                border = BorderStroke(0.8.dp, p.hairline),
                                shadowElevation = 0.dp,
                                modifier = Modifier
                                    .springyPressScale(removeInteraction, pressedScale = 0.96f)
                                    .clickable(
                                        interactionSource = removeInteraction,
                                        indication = null,
                                        onClick = { onUpdatePhoto(Uri.EMPTY) },
                                    ),
                            ) {
                                Text(
                                    text = "Remove",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = p.secondaryText,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }

                    // Live editorial greeting preview
                    Text(
                        text = "Hello, ${draftName.ifBlank { "there" }}.",
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Normal,
                        color = p.primaryText,
                        textAlign = TextAlign.Center,
                    )

                    if (draftUsername.isNotBlank()) {
                        Text(
                            text = "@${draftUsername.trim()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                    }

                    MimoreStatusBadge(
                        label = if (isSignedIn) "Signed in" else "Signed out",
                        tone = if (isSignedIn) MimoreBadgeTone.SUCCESS else MimoreBadgeTone.ACCENT,
                    )
                }
            }

            // Status / Error / Saved Banners
            AnimatedVisibility(visible = !authState.profileError.isNullOrBlank()) {
                MimoreErrorBanner(message = authState.profileError.orEmpty())
            }

            AnimatedVisibility(
                visible = (showSavedFeedback && !isDirty && authState.profileError.isNullOrBlank()) ||
                    !authState.profileMessage.isNullOrBlank(),
            ) {
                Surface(
                    color = p.successSubtle,
                    border = BorderStroke(0.8.dp, p.success.copy(alpha = 0.3f)),
                    shape = RoundedCornerShape(14.dp),
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = authState.profileMessage?.takeIf { it.isNotBlank() } ?: "Profile saved",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = p.primaryText,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            // Full Profile Details Edit Form Card
            MimoreSurfaceCard(
                elevated = false,
                cornerRadius = 22.dp,
                borderColor = p.hairline,
                contentPadding = PaddingValues(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        text = "Profile details",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = p.primaryText,
                    )

                    MimoreTextField(
                        value = draftName,
                        onValueChange = {
                            draftName = it
                            showSavedFeedback = false
                        },
                        label = "Display name",
                        placeholder = "Your name",
                    )

                    MimoreTextField(
                        value = draftUsername,
                        onValueChange = {
                            draftUsername = it
                            showSavedFeedback = false
                        },
                        label = "Username",
                        placeholder = "Optional handle",
                    )

                    if (activeEmail.isNotBlank() || !isSignedIn) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = p.background,
                            border = BorderStroke(0.8.dp, p.hairline),
                            shadowElevation = 0.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Email",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                )
                                Text(
                                    text = activeEmail.ifBlank { "Not linked" },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = p.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Primary Save changes button
                    val saveBtnInteraction = remember { MutableInteractionSource() }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isDirty || authState.profileSaving) p.accent else p.accent.copy(alpha = 0.45f),
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .springyPressScale(saveBtnInteraction, pressedScale = 0.98f)
                            .clickable(
                                interactionSource = saveBtnInteraction,
                                indication = null,
                                enabled = isDirty && !authState.profileSaving,
                                onClick = performSave,
                            ),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (authState.profileSaving) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Text(
                                    text = "Save changes",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White,
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = isDirty && !authState.profileSaving) {
                        MimoreSecondaryButton(
                            text = "Reset",
                            onClick = performReset,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // Account & Plan Card
            MimoreSurfaceCard(
                elevated = false,
                cornerRadius = 22.dp,
                borderColor = p.hairline,
                contentPadding = PaddingValues(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Account & plan",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = p.primaryText,
                        )
                        Surface(
                            shape = CircleShape,
                            color = if (isPro || preferences.proWaitlistJoined) {
                                p.successSubtle
                            } else {
                                p.background
                            },
                            border = BorderStroke(
                                width = 0.8.dp,
                                color = if (isPro || preferences.proWaitlistJoined) {
                                    p.success.copy(alpha = 0.35f)
                                } else {
                                    p.hairline
                                },
                            ),
                            shadowElevation = 0.dp,
                            modifier = Modifier.clickable(onClick = onOpenPro),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (isPro || preferences.proWaitlistJoined) {
                                    MimoreDiamondGemIcon(tint = p.success, size = 12.dp)
                                }
                                Text(
                                    text = when {
                                        isPro -> "Mimore Pro"
                                        preferences.proWaitlistJoined -> "Pro Waitlist"
                                        else -> "Free plan"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isPro || preferences.proWaitlistJoined) p.success else p.secondaryText,
                                )
                            }
                        }
                    }

                    // Usage progress summary
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenUsage)
                            .padding(vertical = 2.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = when {
                                    usageLoading && !usageSnapshot.syncedWithServer -> "Loading usage…"
                                    usageSnapshot.syncedWithServer -> "${usageSnapshot.dailyUsed} / ${usageSnapshot.dailyLimit} tasks today"
                                    else -> "Usage unavailable"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = p.primaryText,
                            )
                            Text(
                                text = if (usageSnapshot.syncedWithServer) "${usageSnapshot.dailyRemaining} left" else "—",
                                style = MaterialTheme.typography.labelSmall,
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

                    MimoreGroupDivider()

                    MimoreSettingsRow(
                        title = "Account connection",
                        trailing = if (preferences.isSignedIn) "Connected" else "Sign in",
                        trailingTone = if (preferences.isSignedIn) MimoreBadgeTone.SUCCESS else MimoreBadgeTone.NEUTRAL,
                        onClick = if (preferences.isSignedIn) ({ showSignOutConfirm = true }) else onOpenAuth,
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
                        title = "Mimore Pro",
                        leadingIcon = { _ ->
                            MimoreDiamondGemIcon(tint = p.success, size = 16.dp)
                        },
                        trailing = when {
                            isPro -> "Active"
                            preferences.proWaitlistJoined -> "Joined"
                            else -> "Waitlist"
                        },
                        trailingTone = MimoreBadgeTone.SUCCESS,
                        onClick = onOpenPro,
                    )

                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Usage details",
                        trailing = "${usageSnapshot.dailyRemaining} left",
                        onClick = onOpenUsage,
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

                    Spacer(Modifier.height(2.dp))

                    if (!preferences.isSignedIn) {
                        MimorePrimaryButton(
                            text = "Sign in to sync",
                            onClick = onOpenAuth,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MimoreSecondaryButton(
                                text = "Sign out",
                                onClick = { showSignOutConfirm = true },
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(2.dp))
                            MimoreSecondaryButton(
                                text = "Delete account",
                                danger = true,
                                onClick = { showDeleteConfirm = true },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}
