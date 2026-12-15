package com.mimore.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mimore.app.ui.screens.HomeScreen
import com.mimore.app.ui.screens.OnboardingScreen
import com.mimore.app.ui.screens.SettingsScreen
import com.mimore.app.ui.screens.VipRulesScreen
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.viewmodel.MimoreMainViewModel
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MimoreTheme {
                val viewModel: MimoreMainViewModel = hiltViewModel()
                val navController = rememberNavController()
                val permissions by viewModel.permissions.collectAsStateWithLifecycle()
                val goalInput by viewModel.goalInput.collectAsStateWithLifecycle()
                val agentState by viewModel.agentState.collectAsStateWithLifecycle()
                val routerConfig by viewModel.routerConfig.collectAsStateWithLifecycle()
                val vipRules by viewModel.vipRules.collectAsStateWithLifecycle()
                val recentLogs by viewModel.recentLogs.collectAsStateWithLifecycle()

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

                val startDestination = if (permissions.coreReady) ROUTE_HOME else ROUTE_ONBOARDING

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = MimoreColors.PaperWhite,
                ) { innerPadding ->
                    NavHost(
                        navController = navController,
                        startDestination = startDestination,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        composable(ROUTE_ONBOARDING) {
                            OnboardingScreen(
                                permissions = permissions,
                                onOpenAccessibility = viewModel::openAccessibilitySettings,
                                onOpenOverlay = viewModel::openOverlaySettings,
                                onOpenNotificationListener = viewModel::openNotificationListenerSettings,
                                onOpenAllFiles = viewModel::openAllFilesSettings,
                                onPickSafFolder = { safLauncher.launch(null) },
                                onRefresh = viewModel::refreshPermissions,
                                onContinue = {
                                    navController.navigate(ROUTE_HOME) {
                                        popUpTo(ROUTE_ONBOARDING) { inclusive = true }
                                    }
                                },
                            )
                        }

                        composable(ROUTE_HOME) {
                            HomeScreen(
                                goalInput = goalInput,
                                agentState = agentState,
                                permissions = permissions,
                                routerConfig = routerConfig,
                                recentLogs = recentLogs,
                                onGoalChange = viewModel::updateGoalInput,
                                onRunGoal = viewModel::runGoal,
                                onKillSwitch = viewModel::triggerKillSwitch,
                                onConfirmLevel3 = viewModel::confirmLevel3,
                                onDismissResult = viewModel::dismissAgentResult,
                                onOpenSummaryTarget = viewModel::openSummaryTarget,
                                onClearLogs = viewModel::clearLogs,
                                onOpenOnboarding = { navController.navigate(ROUTE_ONBOARDING) },
                                onOpenVipRules = { navController.navigate(ROUTE_VIP_RULES) },
                                onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                            )
                        }

                        composable(ROUTE_VIP_RULES) {
                            VipRulesScreen(
                                rules = vipRules,
                                onBack = { navController.popBackStack() },
                                onAddRule = viewModel::addVipRule,
                                onToggleEnabled = viewModel::toggleVipRuleEnabled,
                                onToggleAutoSend = viewModel::toggleVipAutoSend,
                                onDeleteRule = viewModel::deleteVipRule,
                            )
                        }

                        composable(ROUTE_SETTINGS) {
                            SettingsScreen(
                                config = routerConfig,
                                onSaveConfig = viewModel::saveRouterConfig,
                                onPickSafFolder = { safLauncher.launch(null) },
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val ROUTE_ONBOARDING = "onboarding"
        private const val ROUTE_HOME = "home"
        private const val ROUTE_VIP_RULES = "vip_rules"
        private const val ROUTE_SETTINGS = "settings"
    }
}
