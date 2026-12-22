package com.mimore.app.ui.screens

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.SensitiveTapLevel
import com.mimore.app.data.usage.MemoryStorageStats
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.perception.HardBlockGuard
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.OemRestrictedHint
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreConfirmDialog
import com.mimore.app.ui.components.MimoreGroupDivider
import com.mimore.app.ui.components.MimorePermissionRow
import com.mimore.app.ui.components.MimoreSearchIcon
import com.mimore.app.ui.components.MimoreSettingsGroup
import com.mimore.app.ui.components.MimoreSettingsRow
import com.mimore.app.ui.components.MimoreSettingsToggleRow
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val icon: Bitmap?,
    val alwaysProtected: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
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
    memoryStorage: MemoryStorageStats = MemoryStorageStats(),
    onOpenMemory: () -> Unit = {},
    bottomOverlayDp: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    var confirmClearHistory by remember { mutableStateOf(false) }
    var confirmClearLibrary by remember { mutableStateOf(false) }
    var confirmClearVoiceprint by remember { mutableStateOf(false) }
    var showProtectedAppsSheet by remember { mutableStateOf(false) }
    var showSensitiveTapsSheet by remember { mutableStateOf(false) }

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

    if (showProtectedAppsSheet) {
        ProtectedAppsSheet(
            selectedPackages = preferences.protectedAppPackages,
            onTogglePackage = { pkg, blocked ->
                onUpdatePreferences { current ->
                    val next = current.protectedAppPackages.toMutableSet()
                    if (blocked) next.add(pkg) else next.remove(pkg)
                    current.copy(protectedAppPackages = next)
                }
            },
            onDismiss = { showProtectedAppsSheet = false },
        )
    }

    if (showSensitiveTapsSheet) {
        SensitiveTapsSheet(
            preferences = preferences,
            onUpdatePreferences = onUpdatePreferences,
            onDismiss = { showSensitiveTapsSheet = false },
        )
    }

    val protectedCount = preferences.protectedAppPackages.size
    val protectedBadge = if (protectedCount > 0) "$protectedCount blocked" else "Banking only"
    val sensitiveSummary = if (preferences.sensitiveTapLevel == SensitiveTapLevel.OFF || !preferences.strictLevel3Confirm) {
        "Off"
    } else {
        "${preferences.sensitiveTapLevel.label} · ${preferences.activeSensitiveGuardCount}"
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = MimoreSpacing.screenMargin,
            end = MimoreSpacing.screenMargin,
            top = 18.dp,
            bottom = bottomOverlayDp + 24.dp,
        ),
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
                text = "Control protected apps, tap confirmations, permissions, and data.",
                style = MaterialTheme.typography.bodyMedium,
                color = p.secondaryText,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }

        // 1. Protection (top)
        item {
            MimoreSettingsGroup(header = "Protection") {
                MimoreSettingsRow(
                    title = "Protected apps",
                    subtitle = "Choose installed apps Mimore is not allowed to open or read.",
                    trailing = protectedBadge,
                    trailingTone = if (protectedCount > 0) MimoreBadgeTone.SUCCESS else MimoreBadgeTone.NEUTRAL,
                    onClick = { showProtectedAppsSheet = true },
                )
                MimoreGroupDivider()
                MimoreSettingsToggleRow(
                    title = "Confirm sensitive taps",
                    subtitle = "Pause before high-impact actions on screen.",
                    checked = preferences.strictLevel3Confirm && preferences.sensitiveTapLevel != SensitiveTapLevel.OFF,
                    onCheckedChange = { enabled ->
                        onUpdatePreferences { current ->
                            current.copy(
                                strictLevel3Confirm = enabled,
                                sensitiveTapLevel = if (enabled) {
                                    if (current.sensitiveTapLevel == SensitiveTapLevel.OFF) SensitiveTapLevel.STANDARD
                                    else current.sensitiveTapLevel
                                } else {
                                    SensitiveTapLevel.OFF
                                },
                            )
                        }
                    },
                )
                MimoreGroupDivider()
                MimoreSettingsRow(
                    title = "Sensitive tap options",
                    subtitle = "Adjust sensitivity level and guarded action types.",
                    trailing = sensitiveSummary,
                    trailingTone = if (preferences.strictLevel3Confirm && preferences.sensitiveTapLevel != SensitiveTapLevel.OFF) {
                        MimoreBadgeTone.ACCENT
                    } else {
                        MimoreBadgeTone.WARNING
                    },
                    onClick = { showSensitiveTapsSheet = true },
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

        // 2. Saved data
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
                MimoreSettingsRow(
                    title = "Memory space",
                    subtitle = "${memoryStorage.itemCount} saved",
                    trailing = "${memoryStorage.usedPercent}%",
                    trailingTone = when {
                        memoryStorage.usedPercent >= 95 -> MimoreBadgeTone.DANGER
                        memoryStorage.usedPercent >= 80 -> MimoreBadgeTone.WARNING
                        else -> MimoreBadgeTone.NEUTRAL
                    },
                    onClick = onOpenMemory,
                )
            }
        }

        // 3. Permissions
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
                    explanation = "Reads notification context when needed for supported features.",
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

        // 4. Delete data (bottom)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProtectedAppsSheet(
    selectedPackages: Set<String>,
    onTogglePackage: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var installedApps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val guard = HardBlockGuard()
            val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching { pm.queryIntentActivities(launchIntent, 0) }.getOrDefault(emptyList())
            val seen = HashSet<String>()
            resolved.mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName || !seen.add(pkg)) return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                val iconBitmap = runCatching { drawableToIconBitmap(info.loadIcon(pm)) }.getOrNull()
                val alwaysBlocked = guard.evaluate(pkg).isBlocked
                InstalledAppItem(
                    packageName = pkg,
                    label = label,
                    icon = iconBitmap,
                    alwaysProtected = alwaysBlocked,
                )
            }
        }
        loading = false
    }

    val filtered = remember(installedApps, selectedPackages, search) {
        installedApps
            .filter {
                search.isBlank() ||
                    it.label.contains(search, ignoreCase = true) ||
                    it.packageName.contains(search, ignoreCase = true)
            }
            .sortedWith(
                compareByDescending<InstalledAppItem> { it.alwaysProtected || it.packageName in selectedPackages }
                    .thenBy { it.label.lowercase() },
            )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.background,
        contentColor = p.primaryText,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .padding(horizontal = MimoreSpacing.screenMargin),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Protected apps",
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.primaryText,
                    )
                    Text(
                        text = "Mimore won't open or read selected apps. Banking & payment apps stay locked on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(p.surface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreCloseIcon(size = 13.dp, tint = p.primaryText)
                }
            }

            MimoreTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = "Search installed apps",
                trailing = {
                    if (search.isNotEmpty()) {
                        MimoreCloseIcon(
                            tint = p.mutedText,
                            size = 13.dp,
                            modifier = Modifier
                                .clickable { search = "" }
                                .padding(4.dp),
                        )
                    } else {
                        MimoreSearchIcon(tint = p.mutedText, size = 15.dp)
                    }
                },
            )

            if (loading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = p.accent,
                    )
                }
            } else if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No installed apps match \"$search\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.mutedText,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        val isBlocked = app.alwaysProtected || app.packageName in selectedPackages
                        Surface(
                            color = p.surface,
                            shape = RoundedCornerShape(16.dp),
                            border = if (isBlocked) {
                                BorderStroke(0.8.dp, p.success.copy(alpha = 0.32f))
                            } else {
                                null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !app.alwaysProtected) {
                                    onTogglePackage(app.packageName, !isBlocked)
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (app.icon != null) {
                                    Image(
                                        bitmap = app.icon.asImageBitmap(),
                                        contentDescription = app.label,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(9.dp)),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(p.secondaryBackground),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = app.label.take(1).uppercase(),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = p.secondaryText,
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(1.dp),
                                ) {
                                    Text(
                                        text = app.label,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        color = p.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.mutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                if (app.alwaysProtected) {
                                    MimoreStatusBadge(label = "Always on", tone = MimoreBadgeTone.SUCCESS)
                                } else {
                                    Switch(
                                        checked = isBlocked,
                                        onCheckedChange = { onTogglePackage(app.packageName, it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = p.background,
                                            checkedTrackColor = p.success,
                                            uncheckedThumbColor = p.secondaryText,
                                            uncheckedTrackColor = p.secondaryBackground,
                                            uncheckedBorderColor = p.border,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SensitiveTapsSheet(
    preferences: AppPreferencesState,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    val currentLevel = if (!preferences.strictLevel3Confirm) SensitiveTapLevel.OFF else preferences.sensitiveTapLevel

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.background,
        contentColor = p.primaryText,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Sensitive taps",
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.primaryText,
                    )
                    Text(
                        text = "Choose how strictly Mimore pauses before acting.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(p.surface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreCloseIcon(size = 13.dp, tint = p.primaryText)
                }
            }

            // Sensitivity level selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Sensitivity level",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.secondaryText,
                )
                Surface(
                    color = p.secondaryBackground,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SensitiveTapLevel.entries.forEach { level ->
                            val selected = currentLevel == level
                            Surface(
                                color = if (selected) p.surface else p.secondaryBackground,
                                shape = RoundedCornerShape(11.dp),
                                border = if (selected) BorderStroke(0.8.dp, p.accent.copy(alpha = 0.45f)) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        onUpdatePreferences { current ->
                                            current.copy(
                                                sensitiveTapLevel = level,
                                                strictLevel3Confirm = level != SensitiveTapLevel.OFF,
                                                confirmPermissionsAndSettings = when (level) {
                                                    SensitiveTapLevel.STRICT, SensitiveTapLevel.PARANOID -> true
                                                    else -> current.confirmPermissionsAndSettings
                                                },
                                                confirmLoginsAndAccounts = when (level) {
                                                    SensitiveTapLevel.STRICT, SensitiveTapLevel.PARANOID -> true
                                                    else -> current.confirmLoginsAndAccounts
                                                },
                                            )
                                        }
                                    },
                            ) {
                                Text(
                                    text = level.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (selected) p.accent else p.secondaryText,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 9.dp),
                                )
                            }
                        }
                    }
                }
                Text(
                    text = currentLevel.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = p.mutedText,
                )
            }

            if (currentLevel != SensitiveTapLevel.OFF && currentLevel != SensitiveTapLevel.PARANOID) {
                MimoreSettingsGroup(header = "Ask before tapping") {
                    MimoreSettingsToggleRow(
                        title = "Payments & orders",
                        subtitle = "Pay, checkout, buy now, place order, transfer.",
                        checked = preferences.confirmPaymentsAndOrders,
                        onCheckedChange = { enabled ->
                            onUpdatePreferences { it.copy(confirmPaymentsAndOrders = enabled) }
                        },
                    )
                    MimoreGroupDivider()
                    MimoreSettingsToggleRow(
                        title = "Messages & posts",
                        subtitle = "Send, reply, post, publish, submit.",
                        checked = preferences.confirmMessagesAndPosts,
                        onCheckedChange = { enabled ->
                            onUpdatePreferences { it.copy(confirmMessagesAndPosts = enabled) }
                        },
                    )
                    MimoreGroupDivider()
                    MimoreSettingsToggleRow(
                        title = "Delete & remove",
                        subtitle = "Delete, remove, clear all, uninstall, reset.",
                        checked = preferences.confirmDeleteAndRemove,
                        onCheckedChange = { enabled ->
                            onUpdatePreferences { it.copy(confirmDeleteAndRemove = enabled) }
                        },
                    )
                    MimoreGroupDivider()
                    MimoreSettingsToggleRow(
                        title = "Permissions & system settings",
                        subtitle = "Allow, grant, install, disable, factory reset.",
                        checked = preferences.confirmPermissionsAndSettings,
                        onCheckedChange = { enabled ->
                            onUpdatePreferences { it.copy(confirmPermissionsAndSettings = enabled) }
                        },
                    )
                    MimoreGroupDivider()
                    MimoreSettingsToggleRow(
                        title = "Logins & accounts",
                        subtitle = "Sign in, sign out, password, link account.",
                        checked = preferences.confirmLoginsAndAccounts,
                        onCheckedChange = { enabled ->
                            onUpdatePreferences { it.copy(confirmLoginsAndAccounts = enabled) }
                        },
                    )
                    MimoreGroupDivider()
                    MimoreSettingsToggleRow(
                        title = "File shares",
                        subtitle = "Confirm before sharing local documents to apps.",
                        checked = preferences.confirmFileShares,
                        onCheckedChange = { enabled ->
                            onUpdatePreferences { it.copy(confirmFileShares = enabled) }
                        },
                    )
                }
            } else if (currentLevel == SensitiveTapLevel.PARANOID) {
                Surface(
                    color = p.accentSubtle,
                    shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Maximum mode pauses before every tap and file share so you approve each action manually.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.primaryText,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

private fun drawableToIconBitmap(drawable: Drawable, sizePx: Int = 72): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp
}
