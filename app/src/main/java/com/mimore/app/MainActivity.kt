package com.mimore.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mimore.app.ui.components.MimoreBottomDock
import com.mimore.app.ui.components.MimoreTab
import com.mimore.app.ui.screens.ActionsScreen
import com.mimore.app.ui.screens.CommandScreen
import com.mimore.app.ui.screens.LibraryScreen
import com.mimore.app.ui.screens.SettingsScreen
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.viewmodel.MimoreMainViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MimoreTheme {
                val viewModel: MimoreMainViewModel = hiltViewModel()
                val permissions by viewModel.permissions.collectAsStateWithLifecycle()
                val goalInput by viewModel.goalInput.collectAsStateWithLifecycle()
                val agentState by viewModel.agentState.collectAsStateWithLifecycle()
                val preferences by viewModel.preferences.collectAsStateWithLifecycle()
                val backendHealth by viewModel.backendHealth.collectAsStateWithLifecycle()
                val libraryItems by viewModel.libraryItems.collectAsStateWithLifecycle()
                val taskSessions by viewModel.taskSessions.collectAsStateWithLifecycle()
                val vipRules by viewModel.vipRules.collectAsStateWithLifecycle()

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    viewModel.refreshPermissions()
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

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = MimoreColors.PaperWhite,
                    bottomBar = {
                        MimoreBottomDock(
                            selectedIndex = pagerState.currentPage,
                            onSelectTab = { index ->
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(index)
                                }
                            },
                        )
                    },
                ) { innerPadding ->
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) { page ->
                        when (MimoreTab.entries[page]) {
                            MimoreTab.COMMAND -> CommandScreen(
                                goalInput = goalInput,
                                agentState = agentState,
                                permissions = permissions,
                                preferences = preferences,
                                backendHealth = backendHealth,
                                onGoalChange = viewModel::updateGoalInput,
                                onRunGoal = viewModel::runGoal,
                                onKillSwitch = viewModel::triggerKillSwitch,
                                onConfirmLevel3 = viewModel::confirmLevel3,
                                onDismissResult = viewModel::dismissAgentResult,
                                onOpenSummaryTarget = viewModel::openSummaryTarget,
                                onSaveToLibrary = viewModel::saveSummaryToLibrary,
                                onOpenSettingsTab = {
                                    coroutineScope.launch { pagerState.animateScrollToPage(MimoreTab.SETTINGS.ordinal) }
                                },
                                onOpenActionsTab = {
                                    coroutineScope.launch { pagerState.animateScrollToPage(MimoreTab.ACTIONS.ordinal) }
                                },
                            )
                            MimoreTab.LIBRARY -> LibraryScreen(
                                items = libraryItems,
                                preferences = preferences,
                                onToggleLibraryCapture = viewModel::toggleLibraryCapture,
                                onToggleCaptureComparisons = viewModel::toggleCaptureComparisons,
                                onToggleCaptureFacts = viewModel::toggleCaptureFacts,
                                onTogglePin = viewModel::toggleLibraryPin,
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
                                vipRules = vipRules,
                                onUpdatePreferences = viewModel::updatePreferences,
                                onCheckBackendHealth = viewModel::checkBackendHealth,
                                onOpenAccessibility = viewModel::openAccessibilitySettings,
                                onOpenOverlay = viewModel::openOverlaySettings,
                                onOpenNotificationListener = viewModel::openNotificationListenerSettings,
                                onOpenAllFiles = viewModel::openAllFilesSettings,
                                onPickSafFolder = { safLauncher.launch(null) },
                                onRefreshPermissions = viewModel::refreshPermissions,
                                onAddVipRule = viewModel::addVipRule,
                                onToggleVipEnabled = viewModel::toggleVipRuleEnabled,
                                onToggleVipAutoSend = viewModel::toggleVipAutoSend,
                                onDeleteVipRule = viewModel::deleteVipRule,
                            )
                        }
                    }
                }
            }
        }
    }
}
