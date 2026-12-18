package com.mimore.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mimore.app.tier0.NotificationHelper
import com.mimore.app.ui.components.AccessibilityDisclosureDialog
import com.mimore.app.ui.components.MimoreFloatingPillDock
import com.mimore.app.ui.components.MimorePaperBackdrop
import com.mimore.app.ui.components.MimoreTab
import com.mimore.app.ui.screens.ActionsScreen
import com.mimore.app.ui.screens.AppOnboardingScreen
import com.mimore.app.ui.screens.CommandScreen
import com.mimore.app.ui.screens.LibraryScreen
import com.mimore.app.ui.screens.SettingsScreen
import com.mimore.app.ui.screens.VoiceOnboardingScreen
import com.mimore.app.ui.screens.VoiceSettingsScreen
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.viewmodel.MimoreMainViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlin.math.abs

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        setContent {
            MimoreTheme {
                val viewModel: MimoreMainViewModel = hiltViewModel()
                val permissions by viewModel.permissions.collectAsStateWithLifecycle()
                val showDisclosure by viewModel.showAccessibilityDisclosure.collectAsStateWithLifecycle()
                val goalInput by viewModel.goalInput.collectAsStateWithLifecycle()
                val agentState by viewModel.agentState.collectAsStateWithLifecycle()
                val preferences by viewModel.preferences.collectAsStateWithLifecycle()
                val backendHealth by viewModel.backendHealth.collectAsStateWithLifecycle()
                val libraryItems by viewModel.libraryItems.collectAsStateWithLifecycle()
                val memories by viewModel.memories.collectAsStateWithLifecycle()
                val taskSessions by viewModel.taskSessions.collectAsStateWithLifecycle()
                val dynamicSuggestions by viewModel.dynamicSuggestions.collectAsStateWithLifecycle()
                val vipRules by viewModel.vipRules.collectAsStateWithLifecycle()
                val voiceEnrollment by viewModel.voiceEnrollment.collectAsStateWithLifecycle()
                val voicePacksStatus by viewModel.voicePacksStatus.collectAsStateWithLifecycle()
                val wakeGuardStatus by viewModel.wakeGuardStatus.collectAsStateWithLifecycle()
                val previewingVoiceProfile by viewModel.previewingVoiceProfile.collectAsStateWithLifecycle()

                var showVoiceOnboarding by remember { mutableStateOf(false) }
                var showVoiceSettings by remember { mutableStateOf(false) }

                BackHandler(enabled = showVoiceOnboarding || showVoiceSettings) {
                    if (showVoiceOnboarding) {
                        showVoiceOnboarding = false
                    } else if (showVoiceSettings) {
                        showVoiceSettings = false
                    }
                }

                val assistantRoleLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult(),
                ) {
                    viewModel.refreshPermissions()
                }

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    viewModel.refreshPermissions()
                }

                LaunchedEffect(Unit) {
                    val pendingGoal = intent?.getStringExtra(NotificationHelper.EXTRA_RUN_VOICE_GOAL)
                    if (!pendingGoal.isNullOrBlank()) {
                        intent?.removeExtra(NotificationHelper.EXTRA_RUN_VOICE_GOAL)
                        viewModel.runGoal(pendingGoal)
                    }
                }

                val safLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocumentTree(),
                ) { uri ->
                    if (uri != null) {
                        viewModel.persistSafFolderUri(uri)
                    }
                }

                val pagerState = rememberPagerState(pageCount = { MimoreTab.entries.size })
                val coroutineScope = rememberCoroutineScope()

                if (showDisclosure) {
                    AccessibilityDisclosureDialog(
                        oemHint = viewModel.oemRestrictedHint,
                        onAllow = viewModel::openAccessibilitySettings,
                        onOpenAppInfo = viewModel::openAppInfoSettings,
                        onDismiss = viewModel::dismissAccessibilityDisclosure,
                    )
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color.Transparent,
                ) { _ ->
                    Box(modifier = Modifier.fillMaxSize()) {
                        MimorePaperBackdrop(animated = true)

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding(),
                        ) {
                            HorizontalPager(
                                state = pagerState,
                                modifier = Modifier.fillMaxSize(),
                            ) { page ->
                                val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                                val offsetAbs = abs(pageOffset).coerceIn(0f, 1f)
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            val scale = 1f - offsetAbs * 0.035f
                                            scaleX = scale
                                            scaleY = scale
                                            alpha = 1f - offsetAbs * 0.28f
                                        },
                                ) {
                                    when (MimoreTab.entries[page]) {
                                        MimoreTab.COMMAND -> CommandScreen(
                                            goalInput = goalInput,
                                            agentState = agentState,
                                            preferences = preferences,
                                            suggestions = dynamicSuggestions,
                                            hasHistorySuggestions = taskSessions.any { !it.goal.startsWith("VIP Notification", ignoreCase = true) },
                                            onGoalChange = viewModel::updateGoalInput,
                                            onToggleMemory = viewModel::toggleLibraryCapture,
                                            onRunGoal = viewModel::runGoal,
                                            onKillSwitch = viewModel::triggerKillSwitch,
                                            onConfirmLevel3 = viewModel::confirmLevel3,
                                            onDismissResult = viewModel::dismissAgentResult,
                                            onOpenSummaryTarget = viewModel::openSummaryTarget,
                                            onSaveToLibrary = viewModel::saveSummaryToLibrary,
                                            onOpenActionsTab = {
                                                coroutineScope.launch { pagerState.animateScrollToPage(MimoreTab.ACTIONS.ordinal) }
                                            },
                                            showVoiceSetupCard = !preferences.voiceOnboardingCompleted &&
                                                (!permissions.defaultAssistantHeld || !preferences.hasVoiceprint),
                                            onOpenVoiceSetup = { showVoiceOnboarding = true },
                                            onDismissVoiceSetup = {
                                                viewModel.updatePreferences { it.copy(voiceOnboardingCompleted = true) }
                                            },
                                        )
                                        MimoreTab.LIBRARY -> LibraryScreen(
                                            items = libraryItems,
                                            preferences = preferences,
                                            onToggleLibraryCapture = viewModel::toggleLibraryCapture,
                                            onAddManualNote = viewModel::addManualLibraryNote,
                                            onDeleteItem = viewModel::deleteLibraryItem,
                                            onClearAll = viewModel::clearLibrary,
                                            memories = memories,
                                            onApproveMemory = viewModel::approveMemory,
                                            onRejectMemory = viewModel::rejectMemory,
                                            onUpdateMemory = viewModel::updateMemory,
                                            onDeleteMemory = viewModel::deleteMemory,
                                        )
                                        MimoreTab.ACTIONS -> ActionsScreen(
                                            sessions = taskSessions,
                                            onClearLogs = viewModel::clearLogs,
                                        )
                                        MimoreTab.SETTINGS -> SettingsScreen(
                                            preferences = preferences,
                                            backendHealth = backendHealth,
                                            permissions = permissions,
                                            oemHint = viewModel.oemRestrictedHint,
                                            vipRules = vipRules,
                                            onUpdatePreferences = viewModel::updatePreferences,
                                            onCheckBackendHealth = viewModel::checkBackendHealth,
                                            onRequestAccessibility = viewModel::requestAccessibilitySetup,
                                            onOpenAppInfo = viewModel::openAppInfoSettings,
                                            onOpenOverlay = viewModel::openOverlaySettings,
                                            onOpenNotificationListener = viewModel::openNotificationListenerSettings,
                                            onPickSafFolder = { safLauncher.launch(null) },
                                            onRefreshPermissions = viewModel::refreshPermissions,
                                            onAddVipRule = viewModel::addVipRule,
                                            onToggleVipEnabled = viewModel::toggleVipRuleEnabled,
                                            onToggleVipAutoSend = viewModel::toggleVipAutoSend,
                                            onDeleteVipRule = viewModel::deleteVipRule,
                                            onOpenVoiceSettings = { showVoiceSettings = true },
                                        )
                                    }
                                }
                            }

                            MimoreFloatingPillDock(
                                pagerState = pagerState,
                                onSelectTab = { index ->
                                    coroutineScope.launch { pagerState.animateScrollToPage(index) }
                                },
                                onGlideToTab = { index ->
                                    coroutineScope.launch { pagerState.animateScrollToPage(index) }
                                },
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }

                        AnimatedVisibility(
                            visible = showVoiceSettings && !showVoiceOnboarding,
                            enter = slideInVertically(tween(280)) { it / 6 } + fadeIn(tween(220)),
                            exit = slideOutVertically(tween(220)) { it / 6 } + fadeOut(tween(180)),
                        ) {
                            VoiceSettingsScreen(
                                preferences = preferences,
                                permissions = permissions,
                                enrollment = voiceEnrollment,
                                packsStatus = voicePacksStatus,
                                wakeStatusText = wakeGuardStatus.statusText,
                                previewingProfile = previewingVoiceProfile,
                                onClose = { showVoiceSettings = false },
                                onOpenOnboarding = { showVoiceOnboarding = true },
                                onRequestDefaultAssistant = {
                                    runCatching {
                                        assistantRoleLauncher.launch(viewModel.buildDefaultAssistantIntent())
                                    }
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
                        }

                        AnimatedVisibility(
                            visible = showVoiceOnboarding,
                            enter = slideInVertically(tween(280)) { it / 5 } + fadeIn(tween(220)),
                            exit = slideOutVertically(tween(220)) { it / 5 } + fadeOut(tween(180)),
                        ) {
                            VoiceOnboardingScreen(
                                preferences = preferences,
                                permissions = permissions,
                                enrollment = voiceEnrollment,
                                packsStatus = voicePacksStatus,
                                previewingProfile = previewingVoiceProfile,
                                onRequestDefaultAssistant = {
                                    runCatching {
                                        assistantRoleLauncher.launch(viewModel.buildDefaultAssistantIntent())
                                    }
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
                                    showVoiceOnboarding = false
                                },
                                onSkip = {
                                    viewModel.updatePreferences { it.copy(voiceOnboardingCompleted = true) }
                                    showVoiceOnboarding = false
                                },
                            )
                        }

                        AnimatedVisibility(
                            visible = !preferences.appOnboardingCompleted,
                            enter = fadeIn(tween(200)),
                            exit = fadeOut(tween(340)) + slideOutVertically(tween(320)) { -it / 16 },
                        ) {
                            AppOnboardingScreen(
                                permissions = permissions,
                                oemHint = viewModel.oemRestrictedHint,
                                onRequestAccessibility = viewModel::requestAccessibilitySetup,
                                onOpenAppInfo = viewModel::openAppInfoSettings,
                                onOpenOverlay = viewModel::openOverlaySettings,
                                onOpenNotificationListener = viewModel::openNotificationListenerSettings,
                                onPickSafFolder = { safLauncher.launch(null) },
                                onRequestDefaultAssistant = {
                                    runCatching {
                                        assistantRoleLauncher.launch(viewModel.buildDefaultAssistantIntent())
                                    }
                                },
                                onRefreshPermissions = viewModel::refreshPermissions,
                                onComplete = viewModel::completeAppOnboarding,
                            )
                        }
                    }
                }
            }
        }
    }
}
