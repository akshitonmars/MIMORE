package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.BuildConfig
import com.mimore.app.data.db.VipRuleEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.VoiceLanguageStyle
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.components.ChevronRightIcon
import com.mimore.app.ui.components.MimoreAvatar
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreConfirmDialog
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.theme.ThemeMode
import com.mimore.app.ui.viewmodel.BackendHealthUi
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: AppPreferencesState,
    backendHealth: BackendHealthUi,
    permissions: MimorePermissionsSnapshot,
    usageSnapshot: UsageSnapshot,
    vipRules: List<VipRuleEntity>,
    onBack: () -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onCheckBackendHealth: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenAuth: () -> Unit,
    onSignOut: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenPro: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onAddVipRule: (String, String, String, String, Boolean) -> Unit,
    onToggleVipEnabled: (VipRuleEntity) -> Unit,
    onToggleVipAutoSend: (VipRuleEntity) -> Unit,
    onDeleteVipRule: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    var showServerSection by remember { mutableStateOf(false) }
    var showVipSheet by remember { mutableStateOf(false) }
    var showAddVip by remember { mutableStateOf(false) }
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showAboutNote by remember { mutableStateOf<String?>(null) }

    var backendUrlInput by remember(preferences.backendBaseUrl) { mutableStateOf(preferences.backendBaseUrl) }
    var clientTokenInput by remember(preferences.clientAccessToken) { mutableStateOf(preferences.clientAccessToken) }
    var revealToken by remember { mutableStateOf(false) }

    var vipSender by remember { mutableStateOf("") }
    var vipTrigger by remember { mutableStateOf("") }
    var vipReply by remember { mutableStateOf("Okay, finding it") }
    var vipFileKeyword by remember { mutableStateOf("") }
    var vipAutoSend by remember { mutableStateOf(false) }

    val isPro = usageSnapshot.plan.equals("pro", ignoreCase = true)
    val maxStepsLimit = usageSnapshot.maxStepsPerTask.coerceAtLeast(10)
    val effectiveSteps = preferences.maxStepsCap.coerceIn(5, maxStepsLimit)

    val dailyRatio = if (usageSnapshot.dailyLimit > 0) {
        (usageSnapshot.dailyUsed.toFloat() / usageSnapshot.dailyLimit.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedDailyProgress by animateFloatAsState(
        targetValue = dailyRatio,
        animationSpec = tween(durationMillis = 520),
        label = "daily_usage_progress",
    )
    val serverChevronRotation by animateFloatAsState(
        targetValue = if (showServerSection) 90f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "server_chevron_rotation",
    )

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

    if (showAboutNote != null) {
        MimoreConfirmDialog(
            title = "About Mimore",
            message = showAboutNote.orEmpty(),
            confirmLabel = "Close",
            dismissLabel = "",
            onConfirm = { showAboutNote = null },
            onDismiss = { showAboutNote = null },
        )
    }

    if (showVipSheet) {
        ModalBottomSheet(
            onDismissRequest = { showVipSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.background,
            contentColor = p.primaryText,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = MimoreSpacing.screenMargin, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "VIP Contacts",
                            fontFamily = NewsreaderFontFamily,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = (-0.4).sp,
                            color = p.primaryText,
                        )
                        Text(
                            text = "Auto-respond when priority senders message you.",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.mutedText,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val addInteraction = remember { MutableInteractionSource() }
                        Surface(
                            color = if (showAddVip) p.elevatedSurface else p.accentSubtle,
                            shape = CircleShape,
                            border = BorderStroke(0.8.dp, if (showAddVip) p.hairline else p.accent.copy(alpha = 0.25f)),
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .springyPressScale(addInteraction)
                                .clickable(
                                    interactionSource = addInteraction,
                                    indication = null,
                                    onClick = { showAddVip = !showAddVip },
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (!showAddVip) {
                                    MimorePlusIcon(size = 13.dp, tint = p.accent)
                                }
                                Text(
                                    text = if (showAddVip) "Cancel" else "Add",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (showAddVip) p.secondaryText else p.accent,
                                )
                            }
                        }

                        val closeInteraction = remember { MutableInteractionSource() }
                        Surface(
                            color = p.elevatedSurface,
                            shape = CircleShape,
                            border = BorderStroke(0.8.dp, p.hairline),
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .size(34.dp)
                                .springyPressScale(closeInteraction)
                                .clickable(
                                    interactionSource = closeInteraction,
                                    indication = null,
                                    onClick = { showVipSheet = false },
                                ),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                MimoreCloseIcon(size = 14.dp, tint = p.primaryText)
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showAddVip,
                    enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
                ) {
                    Surface(
                        color = p.elevatedSurface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(0.8.dp, p.hairline),
                        shadowElevation = 0.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MimoreTextField(value = vipSender, onValueChange = { vipSender = it }, placeholder = "Sender name (e.g., Mom)")
                            MimoreTextField(value = vipTrigger, onValueChange = { vipTrigger = it }, placeholder = "Trigger keyword (e.g., ticket)")
                            MimoreTextField(value = vipReply, onValueChange = { vipReply = it }, placeholder = "Quick reply")
                            MimoreTextField(value = vipFileKeyword, onValueChange = { vipFileKeyword = it }, placeholder = "PDF keyword (optional)")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Auto-send when unlocked",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                                Switch(
                                    checked = vipAutoSend,
                                    onCheckedChange = { vipAutoSend = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = p.onAccent,
                                        checkedTrackColor = p.accent,
                                        uncheckedThumbColor = p.mutedText,
                                        uncheckedTrackColor = p.secondaryBackground,
                                        uncheckedBorderColor = p.hairline,
                                    ),
                                )
                            }
                            MimorePrimaryButton(
                                text = "Save rule",
                                enabled = vipSender.isNotBlank() && vipTrigger.isNotBlank(),
                                onClick = {
                                    onAddVipRule(vipSender, vipTrigger, vipReply, vipFileKeyword, vipAutoSend)
                                    vipSender = ""
                                    vipTrigger = ""
                                    vipFileKeyword = ""
                                    vipAutoSend = false
                                    showAddVip = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                if (vipRules.isEmpty()) {
                    Surface(
                        color = p.elevatedSurface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(0.8.dp, p.hairline),
                        shadowElevation = 0.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "No VIP rules yet",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = p.primaryText,
                            )
                            Text(
                                text = "Tap Add to create a priority sender shortcut.",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.mutedText,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        vipRules.forEach { rule ->
                            Surface(
                                color = p.elevatedSurface,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(0.8.dp, p.hairline),
                                shadowElevation = 0.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = "${rule.senderPattern} · \"${rule.triggerKeyword}\"",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = p.primaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Surface(
                                                color = if (rule.autoSendWhenUnlocked) p.accentSubtle else p.secondaryBackground,
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.clickable { onToggleVipAutoSend(rule) },
                                            ) {
                                                Text(
                                                    text = if (rule.autoSendWhenUnlocked) "Auto-send" else "Ask first",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                                    color = if (rule.autoSendWhenUnlocked) p.accent else p.secondaryText,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                            Surface(
                                                color = p.secondaryBackground,
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.clickable { onDeleteVipRule(rule.id) },
                                            ) {
                                                Text(
                                                    text = "Remove",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                                    color = p.danger,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                    Switch(
                                        checked = rule.enabled,
                                        onCheckedChange = { onToggleVipEnabled(rule) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = p.onAccent,
                                            checkedTrackColor = p.accent,
                                            uncheckedThumbColor = p.mutedText,
                                            uncheckedTrackColor = p.secondaryBackground,
                                            uncheckedBorderColor = p.hairline,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        SettingsTopBar(
            isPro = isPro,
            onBack = onBack,
            onOpenPro = onOpenPro,
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = MimoreSpacing.screenMargin),
            contentPadding = PaddingValues(top = 8.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            // Identity & Plan Hero Card
            item {
                SettingsCard {
                    val profileInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .springyPressScale(profileInteraction)
                            .clickable(
                                interactionSource = profileInteraction,
                                indication = null,
                                onClick = onOpenProfile,
                            )
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        MimoreAvatar(preferences.effectiveDisplayName, preferences.profilePhotoUri, 50.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = preferences.effectiveDisplayName,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (preferences.isSignedIn && preferences.profileEmail.isNotBlank()) {
                                    preferences.profileEmail
                                } else {
                                    "Local profile · Tap to personalize"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = p.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            color = p.secondaryBackground,
                            shape = CircleShape,
                            shadowElevation = 0.dp,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                ChevronRightIcon(size = 14.dp, tint = p.secondaryText)
                            }
                        }
                    }

                    SettingsHairline()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val usageInteraction = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .springyPressScale(usageInteraction)
                                .clickable(
                                    interactionSource = usageInteraction,
                                    indication = null,
                                    onClick = onOpenUsage,
                                ),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Today's usage",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.secondaryText,
                                )
                                Text(
                                    text = "${usageSnapshot.dailyUsed} / ${usageSnapshot.dailyLimit}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (dailyRatio >= 0.85f) p.warning else p.primaryText,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(p.secondaryBackground),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(animatedDailyProgress)
                                        .clip(CircleShape)
                                        .background(if (dailyRatio >= 0.85f) p.warning else p.accent),
                                )
                            }
                            Text(
                                text = "${usageSnapshot.hourlyUsed}/${usageSnapshot.hourlyLimit} this hour · Tap for details",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val proInteraction = remember { MutableInteractionSource() }
                        val proLabel = when {
                            isPro -> "Pro"
                            preferences.proWaitlistJoined -> "Waitlist"
                            else -> "Upgrade"
                        }
                        Surface(
                            color = if (isPro) p.accentSubtle else if (preferences.proWaitlistJoined) p.secondaryBackground else p.accent,
                            shape = RoundedCornerShape(12.dp),
                            border = if (isPro || preferences.proWaitlistJoined) BorderStroke(0.8.dp, p.hairline) else null,
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .springyPressScale(proInteraction)
                                .clickable(
                                    interactionSource = proInteraction,
                                    indication = null,
                                    onClick = onOpenPro,
                                ),
                        ) {
                            Text(
                                text = proLabel,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isPro) p.accent else if (preferences.proWaitlistJoined) p.secondaryText else p.onAccent,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                maxLines = 1,
                            )
                        }
                    }

                    if (!preferences.isSignedIn) {
                        SettingsHairline(inset = 0.dp)
                        val authInteraction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(p.accentSubtle.copy(alpha = 0.45f))
                                .springyPressScale(authInteraction)
                                .clickable(
                                    interactionSource = authInteraction,
                                    indication = null,
                                    onClick = onOpenAuth,
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Sign in to sync profile & limits",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                color = p.accent,
                            )
                            ChevronRightIcon(size = 14.dp, tint = p.accent)
                        }
                    }
                }
            }

            // Appearance — 3-column Visual Theme Picker
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("APPEARANCE")
                    SettingsCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ThemeMode.entries.forEach { mode ->
                                ThemePreviewTile(
                                    mode = mode,
                                    selected = preferences.themeMode == mode,
                                    onClick = { onSelectTheme(mode) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // Assistant & Autonomy
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("ASSISTANT & AUTONOMY")
                    SettingsCard {
                        SettingsEditorialRow(
                            title = "Voice & shortcuts",
                            subtitle = "Trigger phrase, tone, and quick actions.",
                            badgeText = preferences.voiceProfile.label,
                            badgeTextColor = p.secondaryText,
                            badgeBgColor = p.secondaryBackground,
                            onClick = onOpenVoiceSettings,
                        )
                        SettingsHairline()
                        // Language 3-segment pill control
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Response language",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(p.secondaryBackground, RoundedCornerShape(14.dp))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                VoiceLanguageStyle.entries.forEach { style ->
                                    val selected = preferences.voiceLanguageStyle == style
                                    val pillBg by animateColorAsState(
                                        targetValue = if (selected) p.elevatedSurface else Color.Transparent,
                                        animationSpec = tween(180),
                                        label = "lang_pill_bg",
                                    )
                                    val pillText by animateColorAsState(
                                        targetValue = if (selected) p.accent else p.secondaryText,
                                        animationSpec = tween(180),
                                        label = "lang_pill_text",
                                    )
                                    val interaction = remember { MutableInteractionSource() }
                                    Surface(
                                        color = pillBg,
                                        shape = RoundedCornerShape(11.dp),
                                        border = if (selected) BorderStroke(0.8.dp, p.hairline) else null,
                                        shadowElevation = 0.dp,
                                        modifier = Modifier
                                            .weight(1f)
                                            .springyPressScale(interaction)
                                            .clickable(
                                                interactionSource = interaction,
                                                indication = null,
                                                onClick = {
                                                    onUpdatePreferences { it.copy(voiceLanguageStyle = style) }
                                                },
                                            ),
                                    ) {
                                        Text(
                                            text = when (style) {
                                                VoiceLanguageStyle.ENGLISH -> "English"
                                                VoiceLanguageStyle.HINDI -> "Hindi"
                                                VoiceLanguageStyle.HINGLISH -> "Hinglish"
                                            },
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            ),
                                            color = pillText,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                        SettingsHairline()
                        // Max steps slider
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Max steps per task",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                                SettingsPillBadge(
                                    text = "$effectiveSteps steps",
                                    textColor = p.accent,
                                    backgroundColor = p.accentSubtle,
                                )
                            }
                            Slider(
                                value = effectiveSteps.toFloat(),
                                onValueChange = { v ->
                                    onUpdatePreferences {
                                        it.copy(maxStepsCap = v.roundToInt().coerceIn(5, maxStepsLimit))
                                    }
                                },
                                valueRange = 5f..maxStepsLimit.toFloat(),
                                thumb = {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .background(p.accent, CircleShape)
                                            .border(2.dp, p.elevatedSurface, CircleShape),
                                    )
                                },
                                track = { sliderState ->
                                    SliderDefaults.Track(
                                        sliderState = sliderState,
                                        modifier = Modifier.height(5.dp),
                                        thumbTrackGapSize = 0.dp,
                                        drawStopIndicator = null,
                                        colors = SliderDefaults.colors(
                                            activeTrackColor = p.accent,
                                            inactiveTrackColor = p.secondaryBackground,
                                        ),
                                    )
                                },
                            )
                        }
                        SettingsHairline()
                        SettingsEditorialToggleRow(
                            title = "Confirm sensitive taps",
                            subtitle = "Pause before sending, ordering, or deleting.",
                            checked = preferences.strictLevel3Confirm,
                            onCheckedChange = { checked ->
                                onUpdatePreferences { it.copy(strictLevel3Confirm = checked) }
                            },
                        )
                        SettingsHairline()
                        SettingsEditorialRow(
                            title = "Privacy & permissions",
                            subtitle = "Manage accessibility, mic, and stored data.",
                            onClick = onOpenPrivacy,
                        )
                    }
                }
            }

            // Notifications & VIP
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("NOTIFICATIONS & VIP")
                    SettingsCard {
                        SettingsEditorialToggleRow(
                            title = "Task alerts",
                            subtitle = "Completion and status notifications.",
                            checked = preferences.notificationsEnabled,
                            onCheckedChange = { enabled ->
                                onUpdatePreferences { it.copy(notificationsEnabled = enabled) }
                            },
                        )
                        SettingsHairline()
                        SettingsEditorialRow(
                            title = "Notification access",
                            subtitle = "Read incoming messages for VIP rules.",
                            badgeText = if (permissions.notificationListenerEnabled) "Active" else "Enable",
                            badgeTextColor = if (permissions.notificationListenerEnabled) p.success else p.warning,
                            badgeBgColor = if (permissions.notificationListenerEnabled) {
                                p.success.copy(alpha = 0.14f)
                            } else {
                                p.warning.copy(alpha = 0.14f)
                            },
                            onClick = onOpenNotificationListener,
                        )
                        SettingsHairline()
                        SettingsEditorialRow(
                            title = "VIP contacts",
                            subtitle = "Priority sender replies and file triggers.",
                            badgeText = if (vipRules.isNotEmpty()) "${vipRules.size} rules" else "Set up",
                            badgeTextColor = if (vipRules.isNotEmpty()) p.accent else p.secondaryText,
                            badgeBgColor = if (vipRules.isNotEmpty()) p.accentSubtle else p.secondaryBackground,
                            onClick = { showVipSheet = true },
                        )
                    }
                }
            }

            // System & Developer
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("SYSTEM & DEVELOPER")
                    SettingsCard {
                        val serverDotColor = when (backendHealth) {
                            is BackendHealthUi.Connected -> p.success
                            BackendHealthUi.Checking -> p.accent
                            is BackendHealthUi.Error -> p.danger
                            BackendHealthUi.Idle -> p.mutedText
                        }
                        val serverStatusLabel = when (backendHealth) {
                            is BackendHealthUi.Connected -> "Connected"
                            BackendHealthUi.Checking -> "Checking"
                            is BackendHealthUi.Error -> "Offline"
                            BackendHealthUi.Idle -> "Default"
                        }
                        val serverInteraction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .springyPressScale(serverInteraction)
                                .clickable(
                                    interactionSource = serverInteraction,
                                    indication = null,
                                    onClick = { showServerSection = !showServerSection },
                                )
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(serverDotColor),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "Backend server",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                                Text(
                                    text = serverStatusLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.mutedText,
                                )
                            }
                            Box(modifier = Modifier.rotate(serverChevronRotation)) {
                                ChevronRightIcon(
                                size = 15.dp,
                                tint = p.mutedText,
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = showServerSection,
                            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(p.secondaryBackground.copy(alpha = 0.65f))
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                MimoreTextField(
                                    value = backendUrlInput,
                                    onValueChange = { backendUrlInput = it },
                                    label = "Server URL",
                                    placeholder = "https://...",
                                )
                                MimoreTextField(
                                    value = clientTokenInput,
                                    onValueChange = { clientTokenInput = it },
                                    label = "Access token (optional)",
                                    placeholder = "Shared secret",
                                    visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailing = {
                                        Text(
                                            text = if (revealToken) "Hide" else "Show",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = p.accent,
                                            modifier = Modifier.clickable { revealToken = !revealToken },
                                        )
                                    },
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MimorePrimaryButton(
                                        text = "Save",
                                        onClick = {
                                            onUpdatePreferences {
                                                it.copy(
                                                    backendBaseUrl = backendUrlInput,
                                                    clientAccessToken = clientTokenInput,
                                                )
                                            }
                                            onCheckBackendHealth()
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    MimoreSecondaryButton(text = "Check", onClick = onCheckBackendHealth)
                                }
                                if (backendHealth is BackendHealthUi.Connected) {
                                    val h = backendHealth.health
                                    val engines = buildList {
                                        if (h.providers.gemini) add("Gemini")
                                        if (h.providers.groq) add("Groq")
                                        if (h.providers.cloudflare) add("Cloudflare")
                                        if (h.providers.nvidia) add("NIM")
                                        if (h.providers.openrouter) add("OpenRouter")
                                    }
                                    if (engines.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            engines.forEach { name ->
                                                SettingsPillBadge(
                                                    text = name,
                                                    textColor = p.success,
                                                    backgroundColor = p.success.copy(alpha = 0.14f),
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "Providers: ${engines.joinToString(", ").ifEmpty { "None" }} · Firebase Auth: ${if (h.neonAuthReady) "Ready" else "Missing configuration"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.secondaryText,
                                    )
                                } else if (backendHealth is BackendHealthUi.Error) {
                                    Text(
                                        text = backendHealth.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.danger,
                                    )
                                }
                            }
                        }

                        SettingsHairline()
                        SettingsEditorialRow(
                            title = "Firebase Authentication",
                            subtitle = "Google and email accounts are managed securely by Firebase.",
                            badgeText = if (preferences.hasFirebaseAuthConfig) "Configured" else "Unavailable",
                            badgeTextColor = if (preferences.hasFirebaseAuthConfig) p.success else p.warning,
                            badgeBgColor = if (preferences.hasFirebaseAuthConfig) {
                                p.success.copy(alpha = 0.14f)
                            } else {
                                p.warning.copy(alpha = 0.14f)
                            },
                            showChevron = false,
                            onClick = {},
                        )
                    }
                }
            }

            // About
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("ABOUT")
                    SettingsCard {
                        SettingsEditorialRow(
                            title = "Feedback & support",
                            onClick = {
                                showAboutNote = "No support URL is configured in this build yet. Share feedback directly with the Mimore team or repository."
                            },
                        )
                        SettingsHairline()
                        SettingsEditorialRow(
                            title = "Privacy policy & terms",
                            onClick = {
                                showAboutNote = "Hosted legal pages are not linked in this build yet. Review live permissions and delete stored data anytime in the Privacy tab."
                            },
                        )
                        if (preferences.isSignedIn) {
                            SettingsHairline()
                            SettingsEditorialRow(
                                title = "Sign out",
                                titleColor = p.danger,
                                showChevron = false,
                                onClick = { showSignOutConfirm = true },
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MimorePorcupineMark(24.dp, p.mutedText)
                        Text(
                            text = "Mimore · v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.labelSmall,
                            color = p.mutedText,
                            letterSpacing = 0.3.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTopBar(
    isPro: Boolean,
    onBack: () -> Unit,
    onOpenPro: () -> Unit,
) {
    val p = MimoreTheme.palette
    val backInteraction = remember { MutableInteractionSource() }
    val proInteraction = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MimoreSpacing.screenMargin, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = p.elevatedSurface,
                shape = CircleShape,
                border = BorderStroke(0.8.dp, p.hairline),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .size(40.dp)
                    .springyPressScale(backInteraction)
                    .clickable(
                        interactionSource = backInteraction,
                        indication = null,
                        onClick = onBack,
                    ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        val path = Path().apply {
                            moveTo(size.width * 0.65f, size.height * 0.16f)
                            lineTo(size.width * 0.28f, size.height * 0.50f)
                            lineTo(size.width * 0.65f, size.height * 0.84f)
                        }
                        drawPath(
                            path = path,
                            color = p.primaryText,
                            style = Stroke(
                                width = 1.9.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }
            }

            Text(
                text = "Settings",
                fontFamily = NewsreaderFontFamily,
                fontSize = 26.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = (-0.5).sp,
                color = p.primaryText,
            )
        }

        Surface(
            color = if (isPro) p.accentSubtle else p.elevatedSurface,
            shape = CircleShape,
            border = BorderStroke(
                width = 0.8.dp,
                color = if (isPro) p.accent.copy(alpha = 0.35f) else p.hairline,
            ),
            shadowElevation = 0.dp,
            modifier = Modifier
                .springyPressScale(proInteraction)
                .clickable(
                    interactionSource = proInteraction,
                    indication = null,
                    onClick = onOpenPro,
                ),
        ) {
            Text(
                text = if (isPro) "PRO" else "FREE",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.9.sp,
                ),
                color = if (isPro) p.accent else p.secondaryText,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    val p = MimoreTheme.palette
    Text(
        text = title,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.1.sp,
        color = p.mutedText,
        modifier = Modifier.padding(start = 6.dp),
    )
}

@Composable
private fun SettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = MimoreTheme.palette
    Surface(
        color = p.elevatedSurface,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(0.8.dp, p.hairline),
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingsHairline(inset: Dp = 16.dp) {
    val p = MimoreTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = inset)
            .height(0.75.dp)
            .background(p.hairline),
    )
}

@Composable
private fun SettingsPillBadge(
    text: String,
    textColor: Color,
    backgroundColor: Color,
) {
    Surface(
        color = backgroundColor,
        shape = CircleShape,
        shadowElevation = 0.dp,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = textColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun SettingsEditorialRow(
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    titleColor: Color? = null,
    badgeText: String? = null,
    badgeTextColor: Color? = null,
    badgeBgColor: Color? = null,
    showChevron: Boolean = true,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .springyPressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = titleColor ?: p.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = p.mutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!badgeText.isNullOrBlank()) {
            SettingsPillBadge(
                text = badgeText,
                textColor = badgeTextColor ?: p.secondaryText,
                backgroundColor = badgeBgColor ?: p.secondaryBackground,
            )
        }
        if (showChevron) {
            ChevronRightIcon(size = 15.dp, tint = p.mutedText)
        }
    }
}

@Composable
private fun SettingsEditorialToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = p.mutedText,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = p.onAccent,
                checkedTrackColor = p.accent,
                uncheckedThumbColor = p.mutedText,
                uncheckedTrackColor = p.secondaryBackground,
                uncheckedBorderColor = p.hairline,
            ),
        )
    }
}

@Composable
private fun ThemePreviewTile(
    mode: ThemeMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val borderColor by animateColorAsState(
        targetValue = if (selected) p.accent else p.hairline,
        animationSpec = tween(180),
        label = "theme_tile_border",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) p.accent else p.secondaryText,
        animationSpec = tween(180),
        label = "theme_tile_label",
    )
    val tileBg by animateColorAsState(
        targetValue = if (selected) p.accentSubtle.copy(alpha = 0.35f) else p.secondaryBackground.copy(alpha = 0.5f),
        animationSpec = tween(180),
        label = "theme_tile_bg",
    )
    val interaction = remember { MutableInteractionSource() }

    Surface(
        color = tileBg,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (selected) 1.5.dp else 0.8.dp, borderColor),
        shadowElevation = 0.dp,
        modifier = modifier
            .springyPressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(48.dp)
                    .height(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(0.8.dp, p.hairline, RoundedCornerShape(8.dp)),
            ) {
                when (mode) {
                    ThemeMode.WARM_LIGHT -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFFF5F2EB)),
                        )
                    }
                    ThemeMode.WARM_DARK -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF1B1A18)),
                        )
                    }
                    ThemeMode.SYSTEM -> {
                        Row(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(Color(0xFFF5F2EB)),
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(Color(0xFF1B1A18)),
                            )
                        }
                    }
                }
                // Mini terracotta accent bar at bottom
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 5.dp)
                        .width(24.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(p.accent),
                )
            }

            Text(
                text = mode.label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = labelColor,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}
