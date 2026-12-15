package com.mimore.app.ui.viewmodel

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mimore.app.brain.AgentOrchestrator
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.MimoreAgentForegroundService
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.db.TaskLogDao
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.data.db.VipRuleDao
import com.mimore.app.data.db.VipRuleEntity
import com.mimore.app.data.prefs.ModelRouterConfig
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.overlay.FloatingHudManager
import com.mimore.app.perception.AccessibilityBridge
import com.mimore.app.tier0.IntentExecutor
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.PermissionChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MimoreMainViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val orchestrator: AgentOrchestrator,
    private val floatingHudManager: FloatingHudManager,
    private val permissionChecker: PermissionChecker,
    private val accessibilityBridge: AccessibilityBridge,
    private val securePreferences: SecurePreferences,
    private val vipRuleDao: VipRuleDao,
    private val taskLogDao: TaskLogDao,
    private val intentExecutor: IntentExecutor,
) : ViewModel() {

    val agentState: StateFlow<AgentRuntimeState> = orchestrator.state
    val routerConfig: StateFlow<ModelRouterConfig> = securePreferences.configFlow
    val activePackage: StateFlow<String> = accessibilityBridge.activePackage

    val vipRules: StateFlow<List<VipRuleEntity>> = vipRuleDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentLogs: StateFlow<List<TaskLogEntity>> = taskLogDao.observeRecentLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _permissions = MutableStateFlow(permissionChecker.snapshot())
    val permissions: StateFlow<MimorePermissionsSnapshot> = _permissions.asStateFlow()

    private val _goalInput = MutableStateFlow("")
    val goalInput: StateFlow<String> = _goalInput.asStateFlow()

    init {
        viewModelScope.launch {
            if (vipRuleDao.count() == 0) {
                vipRuleDao.insert(
                    VipRuleEntity(
                        senderPattern = "Mom",
                        packageFilter = "com.whatsapp",
                        triggerKeyword = "ticket",
                        quickReplyTemplate = "Okay, finding it",
                        fileKeyword = "ticket",
                        autoSendWhenUnlocked = false,
                        enabled = true,
                    ),
                )
            }
        }
    }

    fun refreshPermissions() {
        _permissions.value = permissionChecker.snapshot()
    }

    fun updateGoalInput(value: String) {
        _goalInput.value = value
    }

    fun runGoal(customGoal: String? = null) {
        val goal = (customGoal ?: _goalInput.value).trim()
        if (goal.isEmpty()) return
        if (customGoal != null) {
            _goalInput.value = customGoal
        }
        MimoreAgentForegroundService.startGoal(context, goal)
    }

    fun triggerKillSwitch() {
        floatingHudManager.resolveConfirmation(false)
        orchestrator.killSwitch()
        MimoreAgentForegroundService.stopAgent(context)
    }

    fun confirmLevel3(approved: Boolean) {
        floatingHudManager.resolveConfirmation(approved)
    }

    fun dismissAgentResult() {
        orchestrator.dismissResult()
    }

    fun openSummaryTarget(card: SummaryCard) {
        val target = card.targetPackage?.takeIf { it.isNotBlank() } ?: card.title
        intentExecutor.launchApp(target)
    }

    fun addVipRule(
        senderPattern: String,
        triggerKeyword: String,
        quickReply: String,
        fileKeyword: String,
        autoSendWhenUnlocked: Boolean,
    ) {
        if (senderPattern.isBlank() || triggerKeyword.isBlank()) return
        viewModelScope.launch {
            vipRuleDao.insert(
                VipRuleEntity(
                    senderPattern = senderPattern.trim(),
                    packageFilter = "com.whatsapp",
                    triggerKeyword = triggerKeyword.trim(),
                    quickReplyTemplate = quickReply.trim().ifEmpty { "Okay, finding it" },
                    fileKeyword = fileKeyword.trim(),
                    autoSendWhenUnlocked = autoSendWhenUnlocked,
                    enabled = true,
                ),
            )
        }
    }

    fun toggleVipRuleEnabled(rule: VipRuleEntity) {
        viewModelScope.launch {
            vipRuleDao.update(rule.copy(enabled = !rule.enabled))
        }
    }

    fun toggleVipAutoSend(rule: VipRuleEntity) {
        viewModelScope.launch {
            vipRuleDao.update(rule.copy(autoSendWhenUnlocked = !rule.autoSendWhenUnlocked))
        }
    }

    fun deleteVipRule(id: Long) {
        viewModelScope.launch {
            vipRuleDao.deleteById(id)
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            taskLogDao.clearAll()
        }
    }

    fun saveRouterConfig(updated: ModelRouterConfig) {
        securePreferences.updateConfig { updated }
    }

    fun persistSafFolderUri(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        securePreferences.setSafTreeUri(uri.toString())
        refreshPermissions()
    }

    fun openAccessibilitySettings() = context.startActivity(permissionChecker.accessibilitySettingsIntent())
    fun openOverlaySettings() = context.startActivity(permissionChecker.overlaySettingsIntent())
    fun openNotificationListenerSettings() = context.startActivity(permissionChecker.notificationListenerSettingsIntent())
    fun openAllFilesSettings() = context.startActivity(permissionChecker.allFilesSettingsIntent())
}
