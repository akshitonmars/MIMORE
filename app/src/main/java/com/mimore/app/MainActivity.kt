package com.mimore.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mimore.app.ui.components.AccessibilityDisclosureDialog
import com.mimore.app.ui.components.MimoreFloatingPillDock
import com.mimore.app.ui.components.MimoreTab
import com.mimore.app.ui.screens.ActionsScreen
import com.mimore.app.ui.screens.CommandScreen
import com.mimore.app.ui.screens.LibraryScreen
import com.mimore.app.ui.screens.SettingsScreen
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.tier0.NotificationHelper
import com.mimore.app.ui.viewmodel.MimoreMainViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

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
                val taskSessions by viewModel.taskSessions.collectAsStateWithLifecycle()
                val dynamicSuggestions by viewModel.dynamicSuggestions.collectAsStateWithLifecycle()
                val vipRules by viewModel.vipRules.collectAsStateWithLifecycle()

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
                    containerColor = MimoreColors.CanvasPaper,
                ) { _ ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding(),
                    ) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize(),
                        ) { page ->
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
                                )
                                MimoreTab.LIBRARY -> LibraryScreen(
                                    items = libraryItems,
                                    preferences = preferences,
                                    onToggleLibraryCapture = viewModel::toggleLibraryCapture,
                                    onAddManualNote = viewModel::addManualLibraryNote,
                                    onDeleteItem = viewModel::deleteLibraryItem,
                                    onClearAll = viewModel::clearLibrary,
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
                                )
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
                }
            }
        }
    }
}
