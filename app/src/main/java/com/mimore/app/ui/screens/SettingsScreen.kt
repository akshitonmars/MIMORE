package com.mimore.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.VipRuleEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.OemRestrictedHint
import com.mimore.app.ui.components.ChevronRightIcon
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.viewmodel.BackendHealthUi
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: AppPreferencesState,
    backendHealth: BackendHealthUi,
    permissions: MimorePermissionsSnapshot,
    oemHint: OemRestrictedHint,
    vipRules: List<VipRuleEntity>,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onCheckBackendHealth: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onPickSafFolder: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onAddVipRule: (String, String, String, String, Boolean) -> Unit,
    onToggleVipEnabled: (VipRuleEntity) -> Unit,
    onToggleVipAutoSend: (VipRuleEntity) -> Unit,
    onDeleteVipRule: (Long) -> Unit,
    onOpenVoiceSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var backendUrlInput by remember(preferences.backendBaseUrl) { mutableStateOf(preferences.backendBaseUrl) }
    var clientTokenInput by remember(preferences.clientAccessToken) { mutableStateOf(preferences.clientAccessToken) }
    var revealToken by remember { mutableStateOf(false) }

    var showServerSection by remember { mutableStateOf(false) }
    var showVipSheet by remember { mutableStateOf(false) }
    var showAddVip by remember { mutableStateOf(false) }
    var vipSender by remember { mutableStateOf("") }
    var vipTrigger by remember { mutableStateOf("") }
    var vipReply by remember { mutableStateOf("Okay, finding it") }
    var vipFileKeyword by remember { mutableStateOf("") }
    var vipAutoSend by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        onRefreshPermissions()
    }

    if (showVipSheet) {
        ModalBottomSheet(
            onDismissRequest = { showVipSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MimoreColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "VIP Contacts",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MimoreColors.InkPrimary,
                    )
                    Text(
                        text = if (showAddVip) "Cancel" else "+ Add",
                        style = MaterialTheme.typography.labelLarge,
                        color = MimoreColors.InkPrimary,
                        modifier = Modifier.clickable { showAddVip = !showAddVip },
                    )
                }

                AnimatedVisibility(visible = showAddVip) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = vipSender,
                            onValueChange = { vipSender = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Sender name (e.g., Mom)") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = vipTrigger,
                            onValueChange = { vipTrigger = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Trigger keyword (e.g., ticket)") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = vipReply,
                            onValueChange = { vipReply = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Quiet reply") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = vipFileKeyword,
                            onValueChange = { vipFileKeyword = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("PDF keyword (optional)") },
                            singleLine = true,
                        )
                        Button(
                            onClick = {
                                onAddVipRule(vipSender, vipTrigger, vipReply, vipFileKeyword, vipAutoSend)
                                vipSender = ""
                                vipTrigger = ""
                                vipFileKeyword = ""
                                vipAutoSend = false
                                showAddVip = false
                            },
                            enabled = vipSender.isNotBlank() && vipTrigger.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MimoreColors.InkPrimary,
                                contentColor = MimoreColors.SurfaceCard,
                            ),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Save contact rule", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }

                if (vipRules.isEmpty()) {
                    Text(
                        text = "No VIP contacts configured yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkSecondary,
                    )
                } else {
                    vipRules.forEach { rule ->
                        Surface(
                            color = MimoreColors.SurfaceWell,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${rule.senderPattern} — \"${rule.triggerKeyword}\"",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MimoreColors.InkPrimary,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Text(
                                            text = if (rule.autoSendWhenUnlocked) "Auto-send" else "Ask first",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MimoreColors.InkSecondary,
                                            modifier = Modifier.clickable { onToggleVipAutoSend(rule) },
                                        )
                                        Text(
                                            text = "Remove",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MimoreColors.InkMuted,
                                            modifier = Modifier.clickable { onDeleteVipRule(rule.id) },
                                        )
                                    }
                                }
                                Switch(
                                    checked = rule.enabled,
                                    onCheckedChange = { onToggleVipEnabled(rule) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = MimoreColors.SurfaceCard,
                                        checkedTrackColor = MimoreColors.InkPrimary,
                                    ),
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Settings",
                style = MaterialTheme.typography.displaySmall,
                color = MimoreColors.InkPrimary,
            )
        }

        // 1. PERMISSIONS (clean single-line rows)
        item {
            SettingsGroup(header = "PERMISSIONS") {
                CleanNavRow(
                    title = "Accessibility",
                    trailing = when {
                        permissions.accessibilityNeedsRebind -> "Reconnect"
                        permissions.accessibilityEnabled -> "Active"
                        else -> "Set up"
                    },
                    trailingActive = permissions.accessibilityEnabled && !permissions.accessibilityNeedsRebind,
                    onClick = onRequestAccessibility,
                )
                if (permissions.accessibilityNeedsRebind) {
                    GroupDivider()
                    CleanNavRow(
                        title = "Toggle Accessibility Off & On",
                        trailing = "Fix",
                        trailingActive = false,
                        onClick = onRequestAccessibility,
                    )
                }
                if (!permissions.accessibilityEnabled) {
                    GroupDivider()
                    CleanNavRow(
                        title = "Unlock restricted settings (${oemHint.manufacturerLabel})",
                        trailing = "App Info",
                        trailingActive = false,
                        onClick = onOpenAppInfo,
                    )
                }
                GroupDivider()
                CleanNavRow(
                    title = "Floating HUD",
                    trailing = if (permissions.overlayEnabled) "Active" else "Set up",
                    trailingActive = permissions.overlayEnabled,
                    onClick = onOpenOverlay,
                )
                GroupDivider()
                CleanNavRow(
                    title = "Notifications",
                    trailing = if (permissions.notificationListenerEnabled) "Active" else "Set up",
                    trailingActive = permissions.notificationListenerEnabled,
                    onClick = onOpenNotificationListener,
                )
                GroupDivider()
                CleanNavRow(
                    title = "Downloads Folder",
                    trailing = if (permissions.filesAccessEnabled) "Selected" else "Choose",
                    trailingActive = permissions.filesAccessEnabled,
                    onClick = onPickSafFolder,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    GroupDivider()
                    CleanNavRow(
                        title = "Alerts",
                        trailing = if (permissions.postNotificationsEnabled) "Active" else "Allow",
                        trailingActive = permissions.postNotificationsEnabled,
                        onClick = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    )
                }
            }
        }

        // 1.5 VOICE & SHORTCUTS
        item {
            val wakeSummary = buildString {
                append(preferences.voiceProfile.label)
                if (preferences.wakeWordMode.wireValue != "off") {
                    append(" · Hey Mimore")
                } else if (permissions.defaultAssistantHeld) {
                    append(" · Shortcut on")
                }
                if (preferences.hasVoiceprint && preferences.voiceMatchEnabled) {
                    append(" · Voice Match")
                }
            }
            SettingsGroup(header = "VOICE & ASSISTANT") {
                CleanNavRow(
                    title = "Voice & Personalities",
                    trailing = wakeSummary,
                    trailingActive = permissions.defaultAssistantHeld || preferences.hasVoiceprint || preferences.wakeWordMode.wireValue != "off",
                    onClick = onOpenVoiceSettings,
                )
            }
        }

        // 2. SAFETY & CONTROLS
        item {
            SettingsGroup(header = "SAFETY & CONTROLS") {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Max steps per task",
                            style = MaterialTheme.typography.titleSmall,
                            color = MimoreColors.InkPrimary,
                        )
                        Text(
                            text = "${preferences.maxStepsCap}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkSecondary,
                        )
                    }
                    Slider(
                        value = preferences.maxStepsCap.toFloat(),
                        onValueChange = { v ->
                            onUpdatePreferences { it.copy(maxStepsCap = v.roundToInt().coerceIn(5, 20)) }
                        },
                        valueRange = 5f..20f,
                        thumb = {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .background(MimoreColors.InkPrimary, CircleShape),
                            )
                        },
                        track = { sliderState ->
                            SliderDefaults.Track(
                                sliderState = sliderState,
                                modifier = Modifier.height(4.dp),
                                thumbTrackGapSize = 0.dp,
                                drawStopIndicator = null,
                                colors = SliderDefaults.colors(
                                    activeTrackColor = MimoreColors.InkPrimary,
                                    inactiveTrackColor = MimoreColors.SurfaceWell,
                                ),
                            )
                        },
                    )
                }

                GroupDivider()
                CompactToggleRow(
                    title = "Confirm sensitive taps",
                    checked = preferences.strictLevel3Confirm,
                    onCheckedChange = { checked ->
                        onUpdatePreferences { it.copy(strictLevel3Confirm = checked) }
                    },
                )

                GroupDivider()
                CompactToggleRow(
                    title = "Save useful info to Library",
                    checked = preferences.allowLibraryCapture,
                    onCheckedChange = { checked ->
                        onUpdatePreferences { it.copy(allowLibraryCapture = checked) }
                    },
                )

                GroupDivider()
                CleanNavRow(
                    title = "VIP Contacts",
                    trailing = "${vipRules.count { it.enabled }} active",
                    trailingActive = false,
                    onClick = { showVipSheet = true },
                )

                GroupDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Protected apps (Banking & UPI)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MimoreColors.InkPrimary,
                    )
                    Text(
                        text = "Blocked",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.StatusGreen,
                    )
                }
            }
        }

        // 3. SERVER & ENGINE (tucked cleanly at very bottom)
        item {
            SettingsGroup(header = "ENGINE") {
                CleanNavRow(
                    title = "Server & Engine",
                    trailing = when (backendHealth) {
                        is BackendHealthUi.Connected -> "Connected"
                        BackendHealthUi.Checking -> "Checking"
                        is BackendHealthUi.Error -> "Offline"
                        BackendHealthUi.Idle -> "Managed"
                    },
                    trailingActive = backendHealth is BackendHealthUi.Connected,
                    onClick = { showServerSection = !showServerSection },
                )

                AnimatedVisibility(
                    visible = showServerSection,
                    enter = expandVertically(animationSpec = tween(220)) + fadeIn(tween(200)),
                    exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(tween(150)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MimoreColors.SurfaceWell)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = backendUrlInput,
                            onValueChange = { backendUrlInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Server URL") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MimoreColors.InkPrimary,
                                unfocusedBorderColor = MimoreColors.CardBorder,
                            ),
                        )
                        OutlinedTextField(
                            value = clientTokenInput,
                            onValueChange = { clientTokenInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Client access token (optional)") },
                            singleLine = true,
                            visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Text(
                                    text = if (revealToken) "Hide" else "Show",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MimoreColors.InkSecondary,
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .clickable { revealToken = !revealToken },
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MimoreColors.InkPrimary,
                                unfocusedBorderColor = MimoreColors.CardBorder,
                            ),
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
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
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MimoreColors.InkPrimary,
                                    contentColor = MimoreColors.SurfaceCard,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Save", style = MaterialTheme.typography.labelLarge)
                            }
                            OutlinedButton(
                                onClick = onCheckBackendHealth,
                                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = MimoreColors.SurfaceCard,
                                    contentColor = MimoreColors.InkPrimary,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Ping", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        if (backendHealth is BackendHealthUi.Connected) {
                            val p = backendHealth.health.providers
                            val activeList = buildList {
                                if (p.gemini) add("Gemini")
                                if (p.groq) add("Groq")
                                if (p.cloudflare) add("Cloudflare")
                                if (p.nvidia) add("NIM")
                                if (p.openrouter) add("OpenRouter")
                            }.joinToString(", ")
                            Text(
                                text = "Active engines: ${activeList.ifEmpty { "None" }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.InkSecondary,
                            )
                        } else if (backendHealth is BackendHealthUi.Error) {
                            Text(
                                text = backendHealth.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.InkSecondary,
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(104.dp)) }
    }
}

@Composable
private fun SettingsGroup(
    header: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = header,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = MimoreColors.InkMuted,
            modifier = Modifier.padding(start = 4.dp),
        )
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
            color = MimoreColors.SurfaceCard,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.8.dp,
        color = MimoreColors.Hairline,
    )
}

@Composable
private fun CleanNavRow(
    title: String,
    trailing: String,
    trailingActive: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MimoreColors.InkPrimary,
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelMedium,
                color = if (trailingActive) MimoreColors.StatusGreen else MimoreColors.InkSecondary,
            )
            ChevronRightIcon(tint = MimoreColors.InkMuted, size = 14.dp)
        }
    }
}

@Composable
private fun CompactToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MimoreColors.InkPrimary,
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MimoreColors.SurfaceCard,
                checkedTrackColor = MimoreColors.InkPrimary,
                uncheckedThumbColor = MimoreColors.InkSecondary,
                uncheckedTrackColor = MimoreColors.SurfaceWell,
            ),
        )
    }
}
