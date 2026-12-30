package com.mimore.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.data.auth.AuthState
import com.mimore.app.desk.DeskExternalBrowser
import com.mimore.app.desk.DeskForegroundService
import com.mimore.app.tier0.NotificationHelper
import com.mimore.app.updates.MimoreInstallResult
import com.mimore.app.updates.MimoreUpdate
import com.mimore.app.updates.MimoreUpdateManager
import com.mimore.app.ui.components.AccessibilityDisclosureDialog
import com.mimore.app.ui.components.LocalAvatarImageCache
import com.mimore.app.ui.components.MimoreIconBottomNav
import com.mimore.app.ui.components.MimorePaperBackdrop
import com.mimore.app.ui.components.MimoreTab
import com.mimore.app.ui.components.PushRevealSidebarLayout
import com.mimore.app.ui.components.rememberReducedMotion
import com.mimore.app.ui.screens.ActionsHistoryDrawer
import com.mimore.app.ui.screens.AppOnboardingScreen
import com.mimore.app.ui.screens.AuthScreen
import com.mimore.app.ui.screens.CommandScreen
import com.mimore.app.ui.screens.DeskBrowserScreen
import com.mimore.app.ui.screens.DeskScreen
import com.mimore.app.ui.screens.LibraryScreen
import com.mimore.app.ui.screens.LibrarySection
import com.mimore.app.ui.screens.PrivacyScreen
import com.mimore.app.ui.screens.ProWaitlistScreen
import com.mimore.app.ui.screens.ProfileScreen
import com.mimore.app.ui.screens.SettingsScreen
import com.mimore.app.ui.screens.TaskDetailSheet
import com.mimore.app.ui.screens.UsageDashboardScreen
import com.mimore.app.ui.screens.VoiceOnboardingScreen
import com.mimore.app.ui.screens.VoiceSettingsScreen
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.viewmodel.MimoreMainViewModel
import com.mimore.app.ui.viewmodel.TaskSessionUi
import com.mimore.app.web.ui.MimoreBrowserSheet
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private enum class MimoreSubpage {
    PROFILE,
    SETTINGS,
    USAGE,
    PRO,
    AUTH,
    VOICE_SETTINGS,
    VOICE_ONBOARDING,
    DESK,
    DESK_BROWSER,
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val pendingOAuthCallback = MutableStateFlow<Uri?>(null)
    private val pendingDeskNotification = MutableStateFlow<Pair<Long, Boolean>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        captureOAuthCallback(intent)
        captureDeskNotification(intent)
        enableEdgeToEdge()

        setContent {
            val viewModel: MimoreMainViewModel = hiltViewModel()
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()
            val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
            val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()

            CompositionLocalProvider(LocalAvatarImageCache provides viewModel.avatarImageCache) {
            MimoreTheme(themeMode = preferences.themeMode) {
                val permissions by viewModel.permissions.collectAsStateWithLifecycle()
                val showDisclosure by viewModel.showAccessibilityDisclosure.collectAsStateWithLifecycle()
                val goalInput by viewModel.goalInput.collectAsStateWithLifecycle()
                val agentState by viewModel.agentState.collectAsStateWithLifecycle()
                val backendHealth by viewModel.backendHealth.collectAsStateWithLifecycle()
                val recentRunTelemetry by viewModel.recentRunTelemetry.collectAsStateWithLifecycle()
                val forcedPerceptionMode by viewModel.forcedPerceptionMode.collectAsStateWithLifecycle()
                val libraryItems by viewModel.libraryItems.collectAsStateWithLifecycle()
                val memories by viewModel.memories.collectAsStateWithLifecycle()
                val memoryStorage by viewModel.memoryStorage.collectAsStateWithLifecycle()
                val taskSessions by viewModel.taskSessions.collectAsStateWithLifecycle()
                val recentUniqueSessions by viewModel.recentUniqueSessions.collectAsStateWithLifecycle()
                val usageSnapshot by viewModel.usageSnapshot.collectAsStateWithLifecycle()
                val usageLoading by viewModel.usageLoading.collectAsStateWithLifecycle()
                val usageLimitNotice by viewModel.usageLimitNotice.collectAsStateWithLifecycle()
                val liveWebAnswer by viewModel.liveWebAnswer.collectAsStateWithLifecycle()
                val liveWebLoading by viewModel.liveWebLoading.collectAsStateWithLifecycle()
                val browserState by viewModel.browserState.collectAsStateWithLifecycle()
                val deskTabs by viewModel.deskTabs.collectAsStateWithLifecycle()
                val deskBookmarks by viewModel.deskBookmarks.collectAsStateWithLifecycle()
                val deskTasks by viewModel.deskTasks.collectAsStateWithLifecycle()
                val deskThreads by viewModel.deskThreads.collectAsStateWithLifecycle()
                val deskMessages by viewModel.deskMessages.collectAsStateWithLifecycle()
                val deskVisitedTabs by viewModel.deskVisitedTabs.collectAsStateWithLifecycle()
                val deskLiveFrames by viewModel.deskLiveFrames.collectAsStateWithLifecycle()
                val deskMessageFrames by viewModel.deskMessageFrames.collectAsStateWithLifecycle()
                val deskTabThumbnails by viewModel.deskTabThumbnails.collectAsStateWithLifecycle()
                val deskTurnRunning by viewModel.deskTurnRunning.collectAsStateWithLifecycle()
                val deskActiveTurnStartedAtMs by viewModel.deskActiveTurnStartedAtMs.collectAsStateWithLifecycle()
                val deskTaskMode by viewModel.deskTaskMode.collectAsStateWithLifecycle()
                val deskActiveTabId by viewModel.deskActiveTabId.collectAsStateWithLifecycle()
                val pendingDeskOpen by viewModel.pendingDeskOpen.collectAsStateWithLifecycle()
                val pendingDeskOpenUrl by viewModel.pendingDeskOpenUrl.collectAsStateWithLifecycle()
                val deskNotifLaunch by pendingDeskNotification.collectAsStateWithLifecycle()
                val authState by viewModel.authUiState.collectAsStateWithLifecycle()
                val isSessionSignedIn = sessionState is AuthState.SignedIn
                val voiceEnrollment by viewModel.voiceEnrollment.collectAsStateWithLifecycle()
                val voicePacksStatus by viewModel.voicePacksStatus.collectAsStateWithLifecycle()
                val wakeGuardStatus by viewModel.wakeGuardStatus.collectAsStateWithLifecycle()
                val previewingVoiceProfile by viewModel.previewingVoiceProfile.collectAsStateWithLifecycle()
                val oauthUri by pendingOAuthCallback.collectAsStateWithLifecycle()

                val reducedMotion = rememberReducedMotion()
                val scope = rememberCoroutineScope()
                var sidebarOpen by remember { mutableStateOf(false) }
                var activeTab by remember { mutableStateOf(MimoreTab.COMMANDS) }
                var librarySection by remember { mutableStateOf(LibrarySection.SAVED) }
                val subpageStack = remember { mutableStateListOf<MimoreSubpage>() }
                val topSubpage = subpageStack.lastOrNull()
                var selectedTaskDetail by remember { mutableStateOf<TaskSessionUi?>(null) }
                var pendingUpdate by remember { mutableStateOf<MimoreUpdate?>(null) }
                var updateCheckAt by remember { mutableStateOf(0L) }
                var installingUpdate by remember { mutableStateOf(false) }
                var updateInstallMessage by remember { mutableStateOf<String?>(null) }

                fun pushSubpage(page: MimoreSubpage) {
                    if (subpageStack.lastOrNull() != page) {
                        subpageStack.add(page)
                    }
                }

                fun popSubpage() {
                    if (subpageStack.isNotEmpty()) {
                        subpageStack.removeAt(subpageStack.lastIndex)
                    }
                }

                // Clear navigation back-stack and close sidebar atomically whenever session signs out.
                LaunchedEffect(sessionState) {
                    if (sessionState is AuthState.SignedOut) {
                        subpageStack.clear()
                        selectedTaskDetail = null
                        activeTab = MimoreTab.COMMANDS
                        sidebarOpen = false
                    }
                }

                // Handle Google OAuth PKCE deep-link return
                LaunchedEffect(oauthUri) {
                    val uri = oauthUri ?: return@LaunchedEffect
                    pendingOAuthCallback.value = null
                    viewModel.handleOAuthCallback(uri) {
                        if (subpageStack.lastOrNull() == MimoreSubpage.AUTH) {
                            popSubpage()
                        }
                    }
                }

                LaunchedEffect(pendingDeskOpen) {
                    if (pendingDeskOpen) {
                        viewModel.consumePendingDeskOpen()
                        sidebarOpen = false
                        pushSubpage(MimoreSubpage.DESK)
                    }
                }

                LaunchedEffect(pendingDeskOpenUrl) {
                    val u = pendingDeskOpenUrl ?: return@LaunchedEffect
                    viewModel.consumePendingDeskOpenUrl()
                    sidebarOpen = false
                    DeskExternalBrowser.openUrl(this@MainActivity, u)
                }

                LaunchedEffect(deskNotifLaunch, isSessionSignedIn) {
                    val payload = deskNotifLaunch ?: return@LaunchedEffect
                    if (!isSessionSignedIn) return@LaunchedEffect
                    pendingDeskNotification.value = null
                    val (taskId, openLiveTab) = payload
                    pushSubpage(MimoreSubpage.DESK)
                    if (openLiveTab) {
                        val targetTask = deskTasks.firstOrNull { it.id == taskId }
                        val targetUrl = targetTask?.targetUrl?.takeIf { it.startsWith("http") }
                        if (targetUrl != null) {
                            DeskExternalBrowser.openUrl(this@MainActivity, targetUrl)
                        }
                    }
                }

                // Handle pending voice goal launch intent
                LaunchedEffect(Unit) {
                    val pendingGoal = intent?.getStringExtra(NotificationHelper.EXTRA_RUN_VOICE_GOAL)
                    if (!pendingGoal.isNullOrBlank()) {
                        intent?.removeExtra(NotificationHelper.EXTRA_RUN_VOICE_GOAL)
                        viewModel.runGoal(pendingGoal)
                    }
                }

                val assistantRoleLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult(),
                ) { viewModel.refreshPermissions() }

                val safLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree(),
                ) { uri ->
                    if (uri != null) viewModel.persistSafFolderUri(uri)
                }

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    viewModel.setMainActivityResumed(true)
                    viewModel.refreshPermissions()
                    val now = System.currentTimeMillis()
                    if (pendingUpdate == null && now - updateCheckAt > 6 * 60 * 60 * 1000L) {
                        updateCheckAt = now
                        scope.launch {
                            pendingUpdate = runCatching {
                                MimoreUpdateManager.check(this@MainActivity, preferences.backendBaseUrl)
                            }.getOrNull()
                        }
                    }
                }

                LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
                    viewModel.setMainActivityResumed(false)
                }

                BackHandler(
                    enabled = topSubpage != null || sidebarOpen || selectedTaskDetail != null || activeTab != MimoreTab.COMMANDS,
                ) {
                    when {
                        topSubpage != null -> popSubpage()
                        selectedTaskDetail != null -> selectedTaskDetail = null
                        sidebarOpen -> sidebarOpen = false
                        activeTab != MimoreTab.COMMANDS -> activeTab = MimoreTab.COMMANDS
                    }
                }

                if (showDisclosure) {
                    AccessibilityDisclosureDialog(
                        oemHint = viewModel.oemRestrictedHint,
                        onAllow = viewModel::openAccessibilitySettings,
                        onOpenAppInfo = viewModel::openAppInfoSettings,
                        onDismiss = viewModel::dismissAccessibilityDisclosure,
                    )
                }

                pendingUpdate?.let { update ->
                    AlertDialog(
                        onDismissRequest = {
                            if (!update.forceUpdate && !installingUpdate) pendingUpdate = null
                        },
                        title = {
                            Text(
                                if (update.forceUpdate) "Mimore update required"
                                else "Mimore update available",
                            )
                        },
                        text = {
                            Column {
                                Text(
                                    buildString {
                                        append("Version ")
                                        append(update.latestVersionName.ifBlank { update.latestVersionCode.toString() })
                                        if (update.releaseNotes.isNotBlank()) {
                                            append("\n\n")
                                            append(update.releaseNotes)
                                        }
                                        if (updateInstallMessage != null) {
                                            append("\\n\\n")
                                            append(updateInstallMessage)
                                        }
                                    },
                                )
                                if (installingUpdate) {
                                    androidx.compose.material3.CircularProgressIndicator()
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = !installingUpdate,
                                onClick = {
                                    if (update.distribution == "play") {
                                        MimoreUpdateManager.startPlayUpdate(
                                            this@MainActivity,
                                            update.forceUpdate,
                                            update.playStoreUrl,
                                        )
                                    } else {
                                        installingUpdate = true
                                        updateInstallMessage = null
                                        scope.launch {
                                            try {
                                                val result = MimoreUpdateManager.downloadAndInstall(
                                                    this@MainActivity,
                                                    update,
                                                )
                                                if (result == MimoreInstallResult.PermissionRequired) {
                                                    updateInstallMessage =
                                                        "Allow Mimore to install updates in Android settings, then return and tap Update."
                                                } else {
                                                    pendingUpdate = null
                                                }
                                            } catch (error: Throwable) {
                                                updateInstallMessage = error.message ?: "The update could not be installed."
                                            } finally {
                                                installingUpdate = false
                                            }
                                        }
                                    }
                                },
                            ) {
                                Text(if (installingUpdate) "Downloading…" else "Update")
                            }
                        },
                        dismissButton = {
                            if (!update.forceUpdate) {
                                TextButton(
                                    enabled = !installingUpdate,
                                    onClick = { pendingUpdate = null },
                                ) { Text("Later") }
                            }
                        },
                    )
                }

                val taskDetail = selectedTaskDetail
                if (taskDetail != null) {
                    TaskDetailSheet(
                        session = taskDetail,
                        onRunAgain = { goal ->
                            activeTab = MimoreTab.COMMANDS
                            viewModel.runGoal(goal)
                        },
                        onDismiss = { selectedTaskDetail = null },
                    )
                }

                val density = LocalDensity.current
                val imeBottomPx = WindowInsets.ime.getBottom(density)
                val effectiveImeBottomPx = if (sidebarOpen) 0 else imeBottomPx
                val navBottomPx = WindowInsets.navigationBars.getBottom(density)
                val dockSpacePx = navBottomPx + with(density) { 70.dp.roundToPx() }
                val effectiveBottomDp = with(density) { maxOf(dockSpacePx, effectiveImeBottomPx).toDp() }
                val vignetteHeightDp = with(density) { (navBottomPx + with(density) { 108.dp.roundToPx() }).toDp() }
                val dockFade = (1f - (effectiveImeBottomPx.toFloat() / dockSpacePx.coerceAtLeast(1))).coerceIn(0f, 1f)
                val currentStepCount = (agentState as? AgentRuntimeState.Running)?.step ?: 0

                Box(modifier = Modifier.fillMaxSize()) {
                    MimorePaperBackdrop(animated = !reducedMotion)

                    // Qwen / DeepSeek-style push-reveal sidebar (~80% width, shifts main pane right)
                    PushRevealSidebarLayout(
                        isOpen = sidebarOpen,
                        onOpenChange = { sidebarOpen = it },
                        gesturesEnabled = preferences.appOnboardingCompleted && topSubpage == null && activeTab == MimoreTab.COMMANDS,
                        sidebarContent = {
                            ActionsHistoryDrawer(
                                sessions = taskSessions,
                                preferences = preferences,
                                sidebarOpen = sidebarOpen,
                                deskThreads = deskThreads,
                                deskRunning = deskTurnRunning,
                                onOpenDesk = {
                                    sidebarOpen = false
                                    pushSubpage(MimoreSubpage.DESK)
                                },
                                onOpenDeskThread = { threadId ->
                                    sidebarOpen = false
                                    viewModel.openDeskThread(threadId)
                                    pushSubpage(MimoreSubpage.DESK)
                                },
                                onNewCommand = { prompt ->
                                    sidebarOpen = false
                                    activeTab = MimoreTab.COMMANDS
                                    viewModel.updateGoalInput(prompt.orEmpty())
                                },
                                onClose = { sidebarOpen = false },
                                onOpenTask = { session ->
                                    sidebarOpen = false
                                    selectedTaskDetail = session
                                },
                                onClearHistory = viewModel::clearLogs,
                                onOpenProfile = {
                                    sidebarOpen = false
                                    pushSubpage(MimoreSubpage.PROFILE)
                                },
                                onOpenSettings = {
                                    sidebarOpen = false
                                    pushSubpage(MimoreSubpage.SETTINGS)
                                },
                                onOpenPro = {
                                    sidebarOpen = false
                                    viewModel.refreshProWaitlistStatus()
                                    pushSubpage(MimoreSubpage.PRO)
                                },
                            )
                        },
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .statusBarsPadding(),
                            ) {
                                AnimatedContent(
                                    targetState = activeTab,
                                    transitionSpec = {
                                        if (reducedMotion) {
                                            fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                                        } else {
                                            val forward = targetState.ordinal >= initialState.ordinal
                                            (fadeIn(tween(190)) + slideInHorizontally(tween(210)) {
                                                if (forward) it / 20 else -it / 20
                                            }).togetherWith(
                                                fadeOut(tween(140)) + slideOutHorizontally(tween(170)) {
                                                    if (forward) -it / 28 else it / 28
                                                },
                                            )
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    label = "main_tab_content",
                                ) { tab ->
                                    when (tab) {
                                        MimoreTab.COMMANDS -> CommandScreen(
                                            goalInput = goalInput,
                                            agentState = agentState,
                                            preferences = preferences,
                                            currentUser = currentUser,
                                            recentSessions = recentUniqueSessions,
                                            usageSnapshot = usageSnapshot,
                                            usageLoading = usageLoading,
                                            usageLimitNotice = usageLimitNotice,
                                            liveWebAnswer = liveWebAnswer,
                                            liveWebLoading = liveWebLoading,
                                            onOpenUrlInBrowser = { url -> viewModel.requestOpenDeskTab(url) },
                                            onDismissLiveWebAnswer = viewModel::dismissLiveWebAnswer,
                                            onGoalChange = viewModel::updateGoalInput,
                                            onToggleMemory = viewModel::toggleLibraryCapture,
                                            onRunGoal = viewModel::runGoal,
                                            onKillSwitch = viewModel::triggerKillSwitch,
                                            onConfirmLevel3 = viewModel::confirmLevel3,
                                            onDismissResult = viewModel::dismissAgentResult,
                                            onOpenSummaryTarget = viewModel::openSummaryTarget,
                                            onSaveToLibrary = viewModel::saveSummaryToLibrary,
                                            onOpenHistoryDrawer = { sidebarOpen = true },
                                            onOpenTaskDetail = { selectedTaskDetail = it },
                                            onOpenProfile = { pushSubpage(MimoreSubpage.PROFILE) },
                                            onOpenUsage = {
                                                viewModel.refreshUsage()
                                                pushSubpage(MimoreSubpage.USAGE)
                                            },
                                            onOpenPro = {
                                                viewModel.refreshProWaitlistStatus()
                                                pushSubpage(MimoreSubpage.PRO)
                                            },
                                            onDismissProBanner = viewModel::dismissProBanner,
                                            onDismissUsageLimit = viewModel::dismissUsageLimitNotice,
                                            onOpenVoiceAssist = viewModel::openAssistSheet,
                                            bottomOverlayDp = effectiveBottomDp,
                                            isSidebarOpen = sidebarOpen,
                                        )
                                        MimoreTab.LIBRARY -> LibraryScreen(
                                            items = libraryItems,
                                            preferences = preferences,
                                            onToggleLibraryCapture = viewModel::toggleLibraryCapture,
                                            onAddManualNote = viewModel::addManualLibraryNote,
                                            onDeleteItem = viewModel::deleteLibraryItem,
                                            onClearAll = viewModel::clearLibrary,
                                            memories = memories,
                                            memoryStorage = memoryStorage,
                                            initialSection = librarySection,
                                            onSectionChanged = { librarySection = it },
                                            onApproveMemory = viewModel::approveMemory,
                                            onRejectMemory = viewModel::rejectMemory,
                                            onUpdateMemory = viewModel::updateMemory,
                                            onDeleteMemory = viewModel::deleteMemory,
                                            onOpenPro = {
                                                viewModel.refreshProWaitlistStatus()
                                                pushSubpage(MimoreSubpage.PRO)
                                            },
                                            bottomOverlayDp = effectiveBottomDp,
                                        )
                                        MimoreTab.PRIVACY -> PrivacyScreen(
                                            permissions = permissions,
                                            preferences = preferences,
                                            oemHint = viewModel.oemRestrictedHint,
                                            onRequestAccessibility = viewModel::requestAccessibilitySetup,
                                            onOpenAppInfo = viewModel::openAppInfoSettings,
                                            onOpenOverlay = viewModel::openOverlaySettings,
                                            onOpenNotificationListener = viewModel::openNotificationListenerSettings,
                                            onPickSafFolder = { safLauncher.launch(null) },
                                            onRequestDefaultAssistant = {
                                                runCatching { assistantRoleLauncher.launch(viewModel.buildDefaultAssistantIntent()) }
                                            },
                                            onRefreshPermissions = viewModel::refreshPermissions,
                                            onUpdatePreferences = viewModel::updatePreferences,
                                            onClearHistory = viewModel::clearLogs,
                                            onClearLibrary = viewModel::clearLibrary,
                                            onDeleteVoiceprint = viewModel::deleteVoiceprint,
                                            onOpenAccount = {
                                                if (isSessionSignedIn) {
                                                    pushSubpage(MimoreSubpage.PROFILE)
                                                } else {
                                                    viewModel.clearAuthMessages()
                                                    pushSubpage(MimoreSubpage.AUTH)
                                                }
                                            },
                                            memoryStorage = memoryStorage,
                                            onOpenMemory = {
                                                librarySection = LibrarySection.MEMORY
                                                activeTab = MimoreTab.LIBRARY
                                            },
                                            bottomOverlayDp = effectiveBottomDp,
                                        )
                                    }
                                }
                            }

                            // Linear vignette fading page content smoothly behind the floating pill dock
                            if (dockFade > 0.01f) {
                                val bg = MimoreTheme.palette.background
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(vignetteHeightDp)
                                        .graphicsLayer { alpha = dockFade }
                                        .background(
                                            Brush.verticalGradient(
                                                0.0f to Color.Transparent,
                                                0.40f to bg.copy(alpha = 0.50f),
                                                0.78f to bg.copy(alpha = 0.88f),
                                                1.0f to bg,
                                            ),
                                        ),
                                )
                                MimoreIconBottomNav(
                                    activeTab = activeTab,
                                    onSelectTab = { activeTab = it },
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .graphicsLayer {
                                            alpha = dockFade
                                            translationY = effectiveImeBottomPx * 0.35f
                                        },
                                )
                            }
                        }
                    }

                    // Dedicated subpage overlay stack with subtle native slide-fade transitions
                    AnimatedVisibility(
                        visible = topSubpage != null,
                        enter = if (reducedMotion) fadeIn(tween(1)) else slideInHorizontally(tween(230)) { it / 6 } + fadeIn(tween(200)),
                        exit = if (reducedMotion) fadeOut(tween(1)) else slideOutHorizontally(tween(190)) { it / 8 } + fadeOut(tween(160)),
                    ) {
                        when (topSubpage) {
                            MimoreSubpage.PROFILE -> ProfileScreen(
                                preferences = preferences,
                                currentUser = currentUser,
                                authState = authState,
                                usageSnapshot = usageSnapshot,
                                usageLoading = usageLoading,
                                onBack = ::popSubpage,
                                onOpenAuth = {
                                    viewModel.clearAuthMessages()
                                    pushSubpage(MimoreSubpage.AUTH)
                                },
                                onOpenUsage = {
                                    viewModel.refreshUsage()
                                    pushSubpage(MimoreSubpage.USAGE)
                                },
                                onOpenPro = {
                                    viewModel.refreshProWaitlistStatus()
                                    pushSubpage(MimoreSubpage.PRO)
                                },
                                onOpenSettings = { pushSubpage(MimoreSubpage.SETTINGS) },
                                onSaveProfile = { name, user -> viewModel.updateProfileDetails(name, user) },
                                onUpdatePhoto = viewModel::updateProfilePhoto,
                                onSendPasswordReset = viewModel::sendPasswordRecovery,
                                onSignOut = { viewModel.signOut() },
                                onDeleteAccount = { viewModel.deleteAccount { subpageStack.clear() } },
                            )
                            MimoreSubpage.SETTINGS -> SettingsScreen(
                                preferences = preferences,
                                currentUser = currentUser,
                                backendHealth = backendHealth,
                                permissions = permissions,
                                usageSnapshot = usageSnapshot,
                                usageLoading = usageLoading,
                                memoryStorage = memoryStorage,
                                onBack = ::popSubpage,
                                onSelectTheme = viewModel::setThemeMode,
                                onUpdatePreferences = viewModel::updatePreferences,
                                onCheckBackendHealth = viewModel::checkBackendHealth,
                                onOpenProfile = { pushSubpage(MimoreSubpage.PROFILE) },
                                onOpenAuth = {
                                    viewModel.clearAuthMessages()
                                    pushSubpage(MimoreSubpage.AUTH)
                                },
                                onSignOut = { viewModel.signOut() },
                                onOpenUsage = {
                                    viewModel.refreshUsage()
                                    pushSubpage(MimoreSubpage.USAGE)
                                },
                                onOpenPro = {
                                    viewModel.refreshProWaitlistStatus()
                                    pushSubpage(MimoreSubpage.PRO)
                                },
                                onOpenPrivacy = {
                                    subpageStack.clear()
                                    activeTab = MimoreTab.PRIVACY
                                },
                                onOpenVoiceSettings = { pushSubpage(MimoreSubpage.VOICE_SETTINGS) },
                                onOpenNotificationListener = viewModel::openNotificationListenerSettings,
                                onOpenMemory = {
                                    subpageStack.clear()
                                    librarySection = LibrarySection.MEMORY
                                    activeTab = MimoreTab.LIBRARY
                                },
                                recentTelemetry = recentRunTelemetry,
                                forcedPerceptionMode = forcedPerceptionMode,
                                onSetForcedPerceptionMode = viewModel::setForcedPerceptionMode,
                                onClearTelemetry = viewModel::clearTelemetryRuns,
                                onClearCachedShortcuts = viewModel::clearCachedShortcuts,
                            )
                            MimoreSubpage.USAGE -> UsageDashboardScreen(
                                usageSnapshot = usageSnapshot,
                                usageLoading = usageLoading,
                                currentTaskStepsUsed = currentStepCount,
                                onRefresh = viewModel::refreshUsage,
                                onOpenPro = {
                                    viewModel.refreshProWaitlistStatus()
                                    pushSubpage(MimoreSubpage.PRO)
                                },
                                onBack = ::popSubpage,
                            )
                            MimoreSubpage.PRO -> ProWaitlistScreen(
                                preferences = preferences,
                                authState = authState,
                                onJoinWaitlist = viewModel::joinProWaitlist,
                                onOpenAuth = {
                                    viewModel.clearAuthMessages()
                                    pushSubpage(MimoreSubpage.AUTH)
                                },
                                onBack = ::popSubpage,
                            )
                            MimoreSubpage.AUTH -> AuthScreen(
                                preferences = preferences,
                                authState = authState,
                                onSignIn = { email, pw -> viewModel.signInWithEmail(email, pw) { popSubpage() } },
                                onSignUp = { email, pw, name -> viewModel.signUpWithEmail(email, pw, name) { popSubpage() } },
                                onRecoverPassword = viewModel::sendPasswordRecovery,
                                onClearMessages = viewModel::clearAuthMessages,
                                onBack = ::popSubpage,
                            )
                            MimoreSubpage.VOICE_SETTINGS -> VoiceSettingsScreen(
                                preferences = preferences,
                                permissions = permissions,
                                enrollment = voiceEnrollment,
                                packsStatus = voicePacksStatus,
                                wakeStatusText = wakeGuardStatus.statusText,
                                previewingProfile = previewingVoiceProfile,
                                onClose = ::popSubpage,
                                onOpenOnboarding = { pushSubpage(MimoreSubpage.VOICE_ONBOARDING) },
                                onRequestDefaultAssistant = {
                                    runCatching { assistantRoleLauncher.launch(viewModel.buildDefaultAssistantIntent()) }
                                },
                                onRefreshPermissions = viewModel::refreshPermissions,
                                onTestWakeWord = viewModel::testWakeWord,
                                onDeleteVoiceprint = viewModel::deleteVoiceprint,
                                onPreviewVoice = { profile -> viewModel.previewVoice(profile) },
                                onTestAssistSheet = viewModel::openAssistSheet,
                                onDownloadVoicePack = viewModel::downloadCoreVoicePack,
                                onClearVoicePacks = viewModel::clearVoicePacks,
                                onOpenExtendUnlock = viewModel::openExtendUnlockSettings,
                                onUpdatePreferences = viewModel::updatePreferences,
                            )
                            MimoreSubpage.VOICE_ONBOARDING -> VoiceOnboardingScreen(
                                preferences = preferences,
                                permissions = permissions,
                                enrollment = voiceEnrollment,
                                packsStatus = voicePacksStatus,
                                previewingProfile = previewingVoiceProfile,
                                onRequestDefaultAssistant = {
                                    runCatching { assistantRoleLauncher.launch(viewModel.buildDefaultAssistantIntent()) }
                                },
                                onRefreshPermissions = viewModel::refreshPermissions,
                                onRecordSample = viewModel::recordNextVoiceSample,
                                onResetSamples = viewModel::resetVoiceSamples,
                                onTestWakeWord = viewModel::testWakeWord,
                                onPreviewVoice = { profile -> viewModel.previewVoice(profile) },
                                onDownloadVoicePack = viewModel::downloadCoreVoicePack,
                                onOpenExtendUnlock = viewModel::openExtendUnlockSettings,
                                onUpdatePreferences = viewModel::updatePreferences,
                                onFinish = {
                                    viewModel.updatePreferences { it.copy(voiceOnboardingCompleted = true) }
                                    popSubpage()
                                },
                                onSkip = {
                                    viewModel.updatePreferences { it.copy(voiceOnboardingCompleted = true) }
                                    popSubpage()
                                },
                            )
                            MimoreSubpage.DESK -> DeskScreen(
                                messages = deskMessages,
                                visitedTabs = deskVisitedTabs,
                                liveFrames = deskLiveFrames,
                                messageFrames = deskMessageFrames,
                                tabThumbnails = deskTabThumbnails,
                                isTurnRunning = deskTurnRunning,
                                activeTurnStartedAtMs = deskActiveTurnStartedAtMs,
                                selectedTaskMode = deskTaskMode,
                                onSelectTaskMode = viewModel::setDeskTaskMode,
                                decodeSteps = viewModel::decodeDeskSteps,
                                decodeSources = viewModel::decodeDeskSources,
                                decodeFollowUps = viewModel::decodeDeskFollowUps,
                                decodeAttachedImages = viewModel::decodeDeskAttachedImages,
                                onBack = ::popSubpage,
                                onNewChat = viewModel::startNewDeskChat,
                                onSendPrompt = { prompt, seedUrl, images -> viewModel.sendDeskPrompt(prompt, seedUrl, images) },
                                onRegenerateMessage = viewModel::regenerateDeskMessage,
                                onEditAndResend = { id, text, images -> viewModel.editAndResendDeskMessage(id, text, images) },
                                onStopTurn = viewModel::stopDeskTurn,
                                onOpenExternalUrl = { url -> DeskExternalBrowser.openUrl(this@MainActivity, url) },
                                onOpenVoiceAssist = viewModel::openAssistSheet,
                            )
                            MimoreSubpage.DESK_BROWSER -> DeskBrowserScreen(
                                controller = viewModel.deskBrowserController,
                                tabs = deskTabs,
                                activeTabId = deskActiveTabId,
                                bookmarks = deskBookmarks,
                                onSelectTab = viewModel::selectDeskTab,
                                onCreateTab = { url ->
                                    viewModel.openDeskUrlInPersistentTab(url)
                                },
                                onCloseTab = viewModel::closeDeskTab,
                                onUpdateTabMeta = viewModel::updateDeskTabMeta,
                                onToggleBookmark = viewModel::toggleDeskBookmark,
                                onWatchCurrentUrl = { url, condition, interval ->
                                    viewModel.startDeskTask(
                                        type = com.mimore.app.desk.DeskTaskType.WATCH,
                                        goal = condition,
                                        targetUrl = url,
                                        condition = condition,
                                        intervalMinutes = interval,
                                    )
                                    popSubpage()
                                },
                                onBackToHub = ::popSubpage,
                            )
                            null -> Unit
                        }
                    }

                    // 6-Screen Account Onboarding Flow
                    AnimatedVisibility(
                        visible = sessionState !is AuthState.Initializing && !preferences.appOnboardingCompleted,
                        enter = fadeIn(tween(200)),
                        exit = fadeOut(tween(300)) + slideOutVertically(tween(280)) { -it / 18 },
                    ) {
                        AppOnboardingScreen(
                            preferences = preferences,
                            currentUser = currentUser,
                            authState = authState,
                            permissions = permissions,
                            oemHint = viewModel.oemRestrictedHint,
                            onSignIn = viewModel::signInWithEmail,
                            onSignUp = viewModel::signUpWithEmail,
                            onRecoverPassword = viewModel::sendPasswordRecovery,
                            onClearAuthMessages = viewModel::clearAuthMessages,
                            onSaveProfile = { name, username -> viewModel.updateProfileDetails(name, username) },
                            onUpdatePhoto = viewModel::updateProfilePhoto,
                            onSelectTheme = viewModel::setThemeMode,
                            onUpdatePreferences = viewModel::updatePreferences,
                            onRequestAccessibility = viewModel::requestAccessibilitySetup,
                            onOpenAppInfo = viewModel::openAppInfoSettings,
                            onOpenOverlay = viewModel::openOverlaySettings,
                            onOpenNotificationListener = viewModel::openNotificationListenerSettings,
                            onPickSafFolder = { safLauncher.launch(null) },
                            onRequestDefaultAssistant = {
                                runCatching { assistantRoleLauncher.launch(viewModel.buildDefaultAssistantIntent()) }
                            },
                            onRefreshPermissions = viewModel::refreshPermissions,
                            onComplete = viewModel::completeAppOnboardingFull,
                        )
                    }

                    // Collapsible Internal Browser Sheet (WebView + JS DOM driver)
                    MimoreBrowserSheet(
                        state = browserState,
                        controller = viewModel.internalBrowserAgent.controller,
                        onTakeOver = viewModel::stopBrowserAgent,
                        onClose = viewModel::closeBrowserSheet,
                    )

                    // Cold-start session restoration gate prevents flashing the Login screen to signed-in users.
                    if (sessionState is AuthState.Initializing) {
                        MimorePaperBackdrop(animated = false)
                    } else if (preferences.appOnboardingCompleted && sessionState is AuthState.SignedOut) {
                        AuthScreen(
                            preferences = preferences,
                            authState = authState,
                            onSignIn = { email, password -> viewModel.signInWithEmail(email, password) },
                            onSignUp = { email, password, displayName ->
                                viewModel.signUpWithEmail(email, password, displayName)
                            },
                            onRecoverPassword = viewModel::sendPasswordRecovery,
                            onClearMessages = viewModel::clearAuthMessages,
                            onBack = {},
                            showBack = false,
                        )
                    }
                }
            }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureOAuthCallback(intent)
        captureDeskNotification(intent)
    }

    private fun captureOAuthCallback(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "mimore" && data.host == "auth" && data.path?.startsWith("/callback") == true) {
            pendingOAuthCallback.value = data
        }
    }

    private fun captureDeskNotification(intent: Intent?) {
        if (intent?.getBooleanExtra(DeskForegroundService.EXTRA_OPEN_DESK, false) == true) {
            val taskId = intent.getLongExtra(DeskForegroundService.EXTRA_DESK_TASK_ID, -1L)
            val openLive = intent.getBooleanExtra(DeskForegroundService.EXTRA_OPEN_LIVE_TAB, false)
            intent.removeExtra(DeskForegroundService.EXTRA_OPEN_DESK)
            pendingDeskNotification.value = taskId to openLive
        }
    }
}
