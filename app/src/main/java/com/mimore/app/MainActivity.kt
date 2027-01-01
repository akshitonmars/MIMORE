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
import com.mimore.app.updates.UpdateManager
import com.mimore.app.ui.components.AccessibilityDisclosureDialog
import com.mimore.app.ui.components.ForceUpdateOverlay
import com.mimore.app.ui.components.LocalAvatarImageCache
import com.mimore.app.ui.components.MimoreIconBottomNav
import com.mimore.app.ui.components.MimorePaperBackdrop
import com.mimore.app.ui.components.MimoreTab
import com.mimore.app.ui.components.PushRevealSidebarLayout
import com.mimore.app.ui.components.rememberReducedMotion
import com.mimore.app.ui.screens.ActionsHistoryDrawer
import com.mimore.app.ui.screens.AppOnboardingScreen
import com.mimore.app.ui.screens.AuthScreen
import com.mimore.app.ui.screens.BrowserProfileSignInSheet
import com.mimore.app.ui.screens.CommandScreen
import com.mimore.app.ui.screens.ConnectorsScreen
import com.mimore.app.ui.screens.DeskBrowserScreen
import com.mimore.app.ui.screens.DeskScreen
import com.mimore.app.ui.screens.LibraryScreen
import com.mimore.app.ui.screens.LibrarySection
import com.mimore.app.ui.screens.MonitorsScreen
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
    CONNECTORS,
    MONITORS,
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val pendingOAuthCallback = MutableStateFlow<Uri?>(null)
    private val pendingDeskNotification = MutableStateFlow<Pair<Long, Boolean>?>(null)
    private val pendingThreadDeepLink = MutableStateFlow<Long?>(null)
    private val pendingConnectorCallback = MutableStateFlow<String?>(null)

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
                val deskLiveSessions by viewModel.deskLiveSessions.collectAsStateWithLifecycle()
                val deskActiveControlSession by viewModel.deskActiveControlSession.collectAsStateWithLifecycle()
                val deskActiveChallenges by viewModel.deskActiveChallenges.collectAsStateWithLifecycle()
                val deskActiveApprovals by viewModel.deskActiveApprovals.collectAsStateWithLifecycle()
                val connectors by viewModel.connectors.collectAsStateWithLifecycle()
                val connectorsLoading by viewModel.connectorsLoading.collectAsStateWithLifecycle()
                val browserProfile by viewModel.browserProfile.collectAsStateWithLifecycle()
                val monitors by viewModel.monitors.collectAsStateWithLifecycle()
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
                val updateInfo by UpdateManager.updateInfo.collectAsStateWithLifecycle()
                val isUpdateRequired by UpdateManager.isUpdateRequired.collectAsStateWithLifecycle()
                val updateDownloadState by UpdateManager.downloadState.collectAsStateWithLifecycle()
                val isSessionSignedIn = sessionState is AuthState.SignedIn
                val voiceEnrollment by viewModel.voiceEnrollment.collectAsStateWithLifecycle()
                val voicePacksStatus by viewModel.voicePacksStatus.collectAsStateWithLifecycle()
                val wakeGuardStatus by viewModel.wakeGuardStatus.collectAsStateWithLifecycle()
                val previewingVoiceProfile by viewModel.previewingVoiceProfile.collectAsStateWithLifecycle()
                val oauthUri by pendingOAuthCallback.collectAsStateWithLifecycle()
                val threadDeepLink by pendingThreadDeepLink.collectAsStateWithLifecycle()
                val connectorCallback by pendingConnectorCallback.collectAsStateWithLifecycle()
                val activeDeskThreadId by viewModel.activeDeskThreadId.collectAsStateWithLifecycle()

                val notifPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { /* User choice honored quietly */ }

                fun requestNotificationsIfNeeded() {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            android.Manifest.permission.POST_NOTIFICATIONS,
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            runCatching {
                                notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    }
                }

                // Sync FCM token & initial Connectors/Monitors counts when signed in
                LaunchedEffect(isSessionSignedIn) {
                    if (isSessionSignedIn) {
                        viewModel.syncFcmToken()
                        viewModel.refreshConnectors()
                        viewModel.refreshMonitors()
                    }
                }

                val reducedMotion = rememberReducedMotion()
                val scope = rememberCoroutineScope()
                var sidebarOpen by remember { mutableStateOf(false) }
                var activeTab by remember { mutableStateOf(MimoreTab.COMMANDS) }
                var librarySection by remember { mutableStateOf(LibrarySection.SAVED) }
                val subpageStack = remember { mutableStateListOf<MimoreSubpage>() }
                val topSubpage = subpageStack.lastOrNull()
                var selectedTaskDetail by remember { mutableStateOf<TaskSessionUi?>(null) }
                var browserSignInMode by remember { mutableStateOf<Boolean?>(null) }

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

                LaunchedEffect(threadDeepLink, isSessionSignedIn) {
                    val tid = threadDeepLink ?: return@LaunchedEffect
                    if (!isSessionSignedIn) return@LaunchedEffect
                    pendingThreadDeepLink.value = null
                    sidebarOpen = false
                    subpageStack.clear()
                    viewModel.openDeskThread(tid)
                }

                LaunchedEffect(connectorCallback) {
                    val status = connectorCallback ?: return@LaunchedEffect
                    pendingConnectorCallback.value = null
                    viewModel.refreshConnectors()
                    if (status == "ok") {
                        pushSubpage(MimoreSubpage.CONNECTORS)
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

                // Cold-start OTA version check (throttled to 5 min unless already blocked).
                LaunchedEffect(preferences.backendBaseUrl) {
                    UpdateManager.checkForUpdate(this@MainActivity, preferences.backendBaseUrl, forceCheck = true)
                }

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    viewModel.setMainActivityResumed(true)
                    viewModel.refreshPermissions()
                    UpdateManager.onHostResume(this@MainActivity, preferences.backendBaseUrl)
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

                    // Unified Muse Push-Reveal Sidebar wrapping Desk (now the root Mimore home screen)
                    PushRevealSidebarLayout(
                        isOpen = sidebarOpen,
                        onOpenChange = { sidebarOpen = it },
                        gesturesEnabled = preferences.appOnboardingCompleted && topSubpage == null,
                        sidebarContent = {
                            ActionsHistoryDrawer(
                                sessions = emptyList(),
                                preferences = preferences,
                                sidebarOpen = sidebarOpen,
                                deskThreads = deskThreads,
                                deskRunning = deskTurnRunning,
                                connectedCount = connectors.count { it.status == "connected" },
                                activeMonitorsCount = monitors.count { it.isActive },
                                onOpenDesk = {
                                    sidebarOpen = false
                                    subpageStack.clear()
                                    viewModel.startNewDeskChat()
                                },
                                onOpenConnectors = {
                                    sidebarOpen = false
                                    viewModel.refreshConnectors()
                                    pushSubpage(MimoreSubpage.CONNECTORS)
                                },
                                onOpenMonitors = {
                                    sidebarOpen = false
                                    viewModel.refreshMonitors()
                                    pushSubpage(MimoreSubpage.MONITORS)
                                },
                                onOpenDeskThread = { threadId ->
                                    sidebarOpen = false
                                    subpageStack.clear()
                                    viewModel.openDeskThread(threadId)
                                },
                                onNewCommand = { prompt ->
                                    sidebarOpen = false
                                    subpageStack.clear()
                                    if (!prompt.isNullOrBlank()) {
                                        viewModel.sendDeskLocalOrCloudPrompt(prompt, null, emptyList())
                                    } else {
                                        viewModel.startNewDeskChat()
                                    }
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
                        // Desk IS now the root home screen of Mimore
                        DeskScreen(
                            messages = deskMessages,
                            visitedTabs = deskVisitedTabs,
                            liveFrames = deskLiveFrames,
                            liveSessions = deskLiveSessions,
                            activeControlSession = deskActiveControlSession,
                            activeChallenges = deskActiveChallenges,
                            activeApprovals = deskActiveApprovals,
                            messageFrames = deskMessageFrames,
                            tabThumbnails = deskTabThumbnails,
                            isTurnRunning = deskTurnRunning,
                            activeTurnStartedAtMs = deskActiveTurnStartedAtMs,
                            selectedTaskMode = deskTaskMode,
                            isHomeRoot = true,
                            onOpenSidebar = { sidebarOpen = true },
                            onSelectTaskMode = { mode ->
                                viewModel.setDeskTaskMode(mode)
                                if (mode == com.mimore.app.desk.DeskTaskMode.DEEP) {
                                    requestNotificationsIfNeeded()
                                }
                            },
                            decodeSteps = viewModel::decodeDeskSteps,
                            decodeSources = viewModel::decodeDeskSources,
                            decodeFollowUps = viewModel::decodeDeskFollowUps,
                            decodeAttachedImages = viewModel::decodeDeskAttachedImages,
                            onBack = { sidebarOpen = true },
                            onNewChat = viewModel::startNewDeskChat,
                            onSendPrompt = { prompt, seedUrl, images ->
                                if (deskTaskMode == com.mimore.app.desk.DeskTaskMode.DEEP) {
                                    requestNotificationsIfNeeded()
                                }
                                viewModel.sendDeskLocalOrCloudPrompt(prompt, seedUrl, images)
                            },
                            onRegenerateMessage = viewModel::regenerateDeskMessage,
                            onEditAndResend = { id, text, images -> viewModel.editAndResendDeskMessage(id, text, images) },
                            onStopTurn = viewModel::stopDeskTurn,
                            onTakeControl = viewModel::takeControlDeskSession,
                            onResumeFromControl = viewModel::resumeDeskSessionFromControl,
                            onDecideApproval = viewModel::decideDeskApproval,
                            onMonitorPrompt = { prompt ->
                                requestNotificationsIfNeeded()
                                viewModel.createMonitor(prompt.take(56), prompt, "daily")
                                pushSubpage(MimoreSubpage.MONITORS)
                            },
                            onReportMessage = { msgId, reason, note, excerpt ->
                                viewModel.submitDeskReport(
                                    threadId = (activeDeskThreadId ?: 0L).toString(),
                                    messageId = msgId.toString(),
                                    reason = reason,
                                    note = note,
                                    excerpt = excerpt,
                                )
                            },
                            onScreenDisposed = viewModel::onDeskScreenDisposed,
                            onOpenExternalUrl = { url -> DeskExternalBrowser.openUrl(this@MainActivity, url) },
                            onOpenVoiceAssist = viewModel::openAssistSheet,
                        )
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
                                liveSessions = deskLiveSessions,
                                activeControlSession = deskActiveControlSession,
                                activeChallenges = deskActiveChallenges,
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
                                onTakeControl = viewModel::takeControlDeskSession,
                                onResumeFromControl = viewModel::resumeDeskSessionFromControl,
                                onScreenDisposed = viewModel::onDeskScreenDisposed,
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
                            MimoreSubpage.CONNECTORS -> ConnectorsScreen(
                                connectors = connectors,
                                isLoading = connectorsLoading,
                                browserProfile = browserProfile,
                                onOpenBrowserSignIn = { adding -> browserSignInMode = adding },
                                onResetBrowserProfile = viewModel::resetBrowserProfile,
                                onBack = ::popSubpage,
                                onConnect = { provider ->
                                    scope.launch {
                                        val authUrl = viewModel.museApiClient.connectorAuthUrl(provider)
                                        DeskExternalBrowser.openUrl(this@MainActivity, authUrl)
                                    }
                                },
                                onDisconnect = viewModel::disconnectConnector,
                            )
                            MimoreSubpage.MONITORS -> MonitorsScreen(
                                monitors = monitors,
                                onBack = ::popSubpage,
                                onCreate = { title, prompt, freq ->
                                    requestNotificationsIfNeeded()
                                    viewModel.createMonitor(title, prompt, freq)
                                },
                                onToggle = viewModel::toggleMonitor,
                                onDelete = viewModel::deleteMonitor,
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

                    // Full-screen Interactive Browser Sign-In Sheet (persistent per-user Steel profile)
                    val activeBrowserSignInMode = browserSignInMode
                    if (activeBrowserSignInMode != null && isSessionSignedIn) {
                        BrowserProfileSignInSheet(
                            startUrl = "https://accounts.google.com",
                            isAddingSites = activeBrowserSignInMode,
                            onStartSession = { url -> viewModel.museApiClient.startBrowserProfileSession(url) },
                            onSaveSession = { sid, pid -> viewModel.museApiClient.saveBrowserProfile(sid, pid) },
                            onReleaseSession = viewModel::releaseBrowserProfileSession,
                            onSaved = { status ->
                                viewModel.updateBrowserProfile(status)
                                browserSignInMode = null
                                viewModel.refreshBrowserProfile()
                            },
                            onDismiss = { browserSignInMode = null },
                        )
                    }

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

                    // Non-dismissible OTA Force Update Overlay (blocks entire app until updated).
                    val mandatoryUpdate = updateInfo
                    if (isUpdateRequired && mandatoryUpdate != null) {
                        ForceUpdateOverlay(
                            updateInfo = mandatoryUpdate,
                            downloadState = updateDownloadState,
                            onPrimaryAction = { UpdateManager.startUpdateOrInstall(this@MainActivity) },
                            onDownloadInBrowser = { UpdateManager.openInBrowser(this@MainActivity) },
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
        } else if (data.scheme == "mimore" && data.host == "oauth" && data.path?.startsWith("/callback") == true) {
            pendingConnectorCallback.value = data.getQueryParameter("status") ?: "ok"
        } else if (data.scheme == "mimore" && data.host == "thread") {
            val seg = data.pathSegments.firstOrNull() ?: data.lastPathSegment
            seg?.toLongOrNull()?.takeIf { it > 0L }?.let { pendingThreadDeepLink.value = it }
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
