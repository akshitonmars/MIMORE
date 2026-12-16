package com.mimore.app.voice

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import com.mimore.app.brain.AgentOrchestrator
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.BackendProvider
import com.mimore.app.brain.IntentExecutionTier
import com.mimore.app.brain.LibraryHintPayload
import com.mimore.app.brain.MimoreAgentForegroundService
import com.mimore.app.brain.TaskLogSink
import com.mimore.app.data.db.LibraryDao
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.data.prefs.VoicePersona
import com.mimore.app.perception.DeviceContextCollector
import com.mimore.app.tier0.NotificationHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Coordinates OS Assist launches, Tier A lock-screen safe execution,
 * Tier B unlock handoff via KeyguardManager.requestDismissKeyguard,
 * and spoken completion feedback. Never touches PINs/patterns or bypasses security.
 */
@Singleton
class LockScreenHandoffController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configSource: BackendConfigSource,
    private val backendProvider: BackendProvider,
    private val deviceContextCollector: DeviceContextCollector,
    private val libraryDao: LibraryDao,
    private val taskLogSink: TaskLogSink,
    private val orchestrator: AgentOrchestrator,
    private val notificationHelper: NotificationHelper,
    private val speechInputGateway: SpeechInputGateway,
    private val speechGateway: VoiceSpeechGateway,
    private val earconGateway: VoiceEarconGateway,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val keyguardManager: KeyguardManager?
        get() = context.getSystemService(KeyguardManager::class.java)

    private val _overlayState = MutableStateFlow<VoiceOverlayState>(VoiceOverlayState.Hidden)
    val overlayState: StateFlow<VoiceOverlayState> = _overlayState.asStateFlow()

    @Volatile
    private var activeVoiceGoal: String? = null

    @Volatile
    private var sessionJob: Job? = null

    @Volatile
    private var autoDismissJob: Job? = null

    private var activeHostRef: WeakReference<Activity>? = null

    init {
        observeAgentCompletionForVoice()
    }

    fun attachHostActivity(activity: Activity) {
        activeHostRef = WeakReference(activity)
    }

    fun detachHostActivity(activity: Activity) {
        if (activeHostRef?.get() === activity) {
            activeHostRef = null
        }
    }

    fun isDeviceLocked(): Boolean {
        val km = keyguardManager ?: return false
        return km.isKeyguardLocked || km.isDeviceLocked
    }

    fun startSession(
        triggerSource: String,
        activity: Activity? = null,
        initialTranscript: String? = null,
        postWakePcm: ByteArray? = null,
    ) {
        if (activity != null) attachHostActivity(activity)
        autoDismissJob?.cancel()
        sessionJob?.cancel()

        val locked = isDeviceLocked()
        if (!initialTranscript.isNullOrBlank()) {
            sessionJob = scope.launch {
                processCommand(initialTranscript.trim(), inputMode = "voice")
            }
            return
        }

        speechGateway.stopSpeaking()
        earconGateway.play(VoiceEarcon.WAKE)
        _overlayState.value = VoiceOverlayState.Listening(
            triggerSource = triggerSource,
            isDeviceLocked = locked,
            partialTranscript = "",
            amplitudeNorm = 0.1f,
            statusLabel = "LISTENING",
            keyboardMode = false,
        )

        sessionJob = scope.launch {
            val capture = speechInputGateway.captureUtterance(
                postWakePcm = postWakePcm,
                onAmplitude = { amp ->
                    val current = _overlayState.value
                    if (current is VoiceOverlayState.Listening && !current.keyboardMode) {
                        _overlayState.value = current.copy(amplitudeNorm = amp)
                    }
                },
                onPartialTranscript = { partial ->
                    val current = _overlayState.value
                    if (current is VoiceOverlayState.Listening && !current.keyboardMode) {
                        _overlayState.value = current.copy(partialTranscript = partial)
                    }
                },
            )

            when (capture) {
                is SpeechCaptureResult.Transcript -> {
                    earconGateway.play(VoiceEarcon.LISTENING_END)
                    processCommand(capture.text, inputMode = "voice")
                }
                SpeechCaptureResult.Empty -> {
                    // Fallback smoothly to keyboard entry when mic capture has no audio / is not yet enabled.
                    val current = _overlayState.value
                    if (current is VoiceOverlayState.Listening) {
                        _overlayState.value = current.copy(
                            statusLabel = "TYPE OR SPEAK",
                            keyboardMode = true,
                            amplitudeNorm = 0.05f,
                        )
                    }
                }
                SpeechCaptureResult.Cancelled -> Unit
                is SpeechCaptureResult.Error -> {
                    _overlayState.value = VoiceOverlayState.Error(
                        message = capture.message,
                        isDeviceLocked = locked,
                    )
                }
            }
        }
    }

    fun submitTypedCommand(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        autoDismissJob?.cancel()
        sessionJob?.cancel()
        sessionJob = scope.launch {
            processCommand(clean, inputMode = "text")
        }
    }

    fun switchToKeyboard() {
        speechInputGateway.cancelCapture()
        sessionJob?.cancel()
        val locked = isDeviceLocked()
        val prevPartial = (_overlayState.value as? VoiceOverlayState.Listening)?.partialTranscript.orEmpty()
        _overlayState.value = VoiceOverlayState.Listening(
            triggerSource = "keyboard",
            isDeviceLocked = locked,
            partialTranscript = prevPartial,
            amplitudeNorm = 0.04f,
            statusLabel = "TYPE COMMAND",
            keyboardMode = true,
        )
    }

    fun cancelSession() {
        autoDismissJob?.cancel()
        sessionJob?.cancel()
        speechInputGateway.cancelCapture()
        speechGateway.stopSpeaking()
        earconGateway.play(VoiceEarcon.STOP_KILL)
        if (_overlayState.value is VoiceOverlayState.RunningTask) {
            orchestrator.killSwitch()
        }
        _overlayState.value = VoiceOverlayState.Hidden
    }

    fun stopSpeakingOnly() {
        speechGateway.stopSpeaking()
        val cur = _overlayState.value
        if (cur is VoiceOverlayState.SpeakingResult) {
            _overlayState.value = cur.copy(isSpeaking = false, amplitudeNorm = 0.05f)
        }
    }

    private suspend fun processCommand(goal: String, inputMode: String) {
        val locked = isDeviceLocked()
        _overlayState.value = VoiceOverlayState.Understanding(
            transcript = goal,
            isDeviceLocked = locked,
        )

        val prefs = configSource.currentConfig()
        val libraryHints = runCatching {
            libraryDao.observeAll().first().take(6).map {
                LibraryHintPayload(
                    title = it.title,
                    content = it.content.take(240),
                    category = it.category,
                    sourceApp = it.sourceApp,
                )
            }
        }.getOrDefault(emptyList())

        val deviceContext = withContext(Dispatchers.IO) {
            deviceContextCollector.collect("")
        }

        val planResult = backendProvider.planIntent(
            goal = goal,
            isDeviceLocked = locked,
            voicePersona = prefs.voicePersona.wireValue,
            languageStyle = prefs.voiceLanguageStyle.wireValue,
            inputMode = inputMode,
            libraryHints = libraryHints,
            deviceContext = deviceContext,
        )

        if (planResult.isFailure) {
            if (!locked) {
                launchTierBExecution(goal = goal, spokenAck = "", inputMode = inputMode)
                return
            }
            val offlineMemoryAnswer = tryOfflineLibraryAnswer(goal, libraryHints)
            if (offlineMemoryAnswer != null) {
                deliverTierAResult(goal, offlineMemoryAnswer, isLocked = true, provider = "Local-Library")
            } else {
                val msg = planResult.exceptionOrNull()?.message ?: "Offline — unlock phone to run commands"
                earconGateway.play(VoiceEarcon.STOP_KILL)
                _overlayState.value = VoiceOverlayState.Error(msg, isDeviceLocked = locked)
            }
            return
        }

        val plan = planResult.getOrThrow()
        when (plan.executionTier) {
            IntentExecutionTier.TIER_A_LOCKSCREEN_SAFE -> {
                val answerText = plan.spokenResult
                    .ifBlank { plan.spokenAck }
                    .ifBlank { "Handled your request." }
                deliverTierAResult(goal, answerText, isLocked = locked, provider = plan.providerUsed)
            }
            IntentExecutionTier.TIER_B_REQUIRES_UNLOCK -> {
                if (!locked) {
                    launchTierBExecution(goal = goal, spokenAck = plan.spokenAck, inputMode = inputMode)
                } else {
                    handleLockedTierB(
                        goal = goal,
                        targetApp = plan.targetApp,
                        spokenAck = plan.spokenAck,
                        inputMode = inputMode,
                    )
                }
            }
        }
    }

    private suspend fun deliverTierAResult(
        goal: String,
        answerText: String,
        isLocked: Boolean,
        provider: String,
    ) {
        val taskId = taskLogSink.startTask(goal)
        taskLogSink.recordStep(
            taskId = taskId,
            step = 1,
            packageName = "com.mimore.app",
            shortLabel = if (isLocked) "Answered over lock screen" else "Answered request",
            thought = answerText,
            action = "tier_a_answer",
            result = answerText,
            provider = provider,
        )
        taskLogSink.finishTask(taskId, "COMPLETED", answerText)

        earconGateway.play(VoiceEarcon.TASK_DONE)
        val shouldSpeak = configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE
        _overlayState.value = VoiceOverlayState.SpeakingResult(
            transcript = goal,
            spokenText = answerText,
            displayTitle = answerText,
            isDeviceLocked = isLocked,
            isSpeaking = shouldSpeak,
            amplitudeNorm = if (shouldSpeak) 0.45f else 0.05f,
            statusLabel = if (isLocked) "LOCK SCREEN · DONE" else "DONE",
        )
        if (shouldSpeak) {
            speechGateway.speak(answerText)
        }
        val latest = _overlayState.value
        if (latest is VoiceOverlayState.SpeakingResult) {
            _overlayState.value = latest.copy(isSpeaking = false, amplitudeNorm = 0.05f)
        }

        autoDismissJob?.cancel()
        autoDismissJob = scope.launch {
            delay(AUTO_DISMISS_AFTER_SPEAK_MS)
            if (_overlayState.value is VoiceOverlayState.SpeakingResult) {
                _overlayState.value = VoiceOverlayState.Hidden
            }
        }
    }

    private suspend fun handleLockedTierB(
        goal: String,
        targetApp: String?,
        spokenAck: String,
        inputMode: String,
    ) {
        val prompt = spokenAck.ifBlank {
            if (!targetApp.isNullOrBlank()) {
                "Glance at your screen to unlock so I can open $targetApp."
            } else {
                "Unlock your phone so I can finish that."
            }
        }
        earconGateway.play(VoiceEarcon.UNLOCK_NEEDED)
        _overlayState.value = VoiceOverlayState.WaitingUnlock(
            goal = goal,
            targetApp = targetApp,
            spokenPrompt = prompt,
        )
        if (configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
            speechGateway.speak(prompt)
        }

        val activity = activeHostRef?.get()
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            notificationHelper.postUnlockRetryNotification(goal)
            _overlayState.value = VoiceOverlayState.Error(
                message = "Unlock your phone and tap the notification to run \"$goal\".",
                isDeviceLocked = true,
            )
            return
        }

        val unlocked = suspendRequestKeyguardDismiss(activity)
        if (unlocked) {
            launchTierBExecution(goal = goal, spokenAck = "", inputMode = inputMode)
        } else {
            earconGateway.play(VoiceEarcon.STOP_KILL)
            notificationHelper.postUnlockRetryNotification(goal)
            _overlayState.value = VoiceOverlayState.Error(
                message = "Unlock cancelled — saved tap-to-run notification.",
                isDeviceLocked = isDeviceLocked(),
            )
        }
    }

    private suspend fun suspendRequestKeyguardDismiss(activity: Activity): Boolean {
        val km = keyguardManager ?: return false
        if (!km.isKeyguardLocked) return true

        val result = withTimeoutOrNull(UNLOCK_TIMEOUT_MS) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    km.requestDismissKeyguard(
                        activity,
                        object : KeyguardManager.KeyguardDismissCallback() {
                            override fun onDismissSucceeded() {
                                if (cont.isActive) cont.resume(true)
                            }

                            override fun onDismissCancelled() {
                                if (cont.isActive) cont.resume(false)
                            }

                            override fun onDismissError() {
                                if (cont.isActive) cont.resume(false)
                            }
                        },
                    )
                }
            }
        }
        return result == true
    }

    private fun launchTierBExecution(goal: String, spokenAck: String, inputMode: String) {
        activeVoiceGoal = goal
        if (spokenAck.isNotBlank() && configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
            scope.launch { speechGateway.speak(spokenAck) }
        }
        MimoreAgentForegroundService.startGoal(
            context = context,
            goal = goal,
            vipAutoApproved = false,
            inputMode = inputMode,
        )
        _overlayState.value = VoiceOverlayState.RunningTask(
            goal = goal,
            step = 1,
            maxSteps = configSource.currentConfig().maxStepsCap,
            statusLabel = "RUNNING",
            collapseToHud = true,
        )
    }

    private fun observeAgentCompletionForVoice() {
        scope.launch {
            orchestrator.state.collectLatest { runtime ->
                val trackedGoal = activeVoiceGoal ?: return@collectLatest
                when (runtime) {
                    is AgentRuntimeState.Completed -> {
                        if (runtime.goal == trackedGoal) {
                            activeVoiceGoal = null
                            earconGateway.play(VoiceEarcon.TASK_DONE)
                            val line = runtime.spokenSummary.ifBlank { runtime.summary }
                            if (line.isNotBlank() && configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
                                speechGateway.speak(line)
                            }
                        }
                    }
                    is AgentRuntimeState.PausedBlocked -> {
                        activeVoiceGoal = null
                        earconGateway.play(VoiceEarcon.STOP_KILL)
                        if (configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
                            speechGateway.speak("Paused on a protected app.")
                        }
                    }
                    is AgentRuntimeState.Failed -> {
                        activeVoiceGoal = null
                        earconGateway.play(VoiceEarcon.STOP_KILL)
                    }
                    is AgentRuntimeState.Cancelled -> {
                        activeVoiceGoal = null
                        speechGateway.stopSpeaking()
                        earconGateway.play(VoiceEarcon.STOP_KILL)
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun tryOfflineLibraryAnswer(goal: String, hints: List<LibraryHintPayload>): String? {
        val tokens = goal.lowercase().split(Regex("\\W+")).filter { it.length >= 3 }
        if (tokens.isEmpty() || hints.isEmpty()) return null
        val match = hints.firstOrNull { item ->
            val hay = "${item.title} ${item.content}".lowercase()
            tokens.any { hay.contains(it) }
        } ?: return null
        return "${match.title}: ${match.content}".take(200)
    }

    companion object {
        private const val UNLOCK_TIMEOUT_MS = 15_000L
        private const val AUTO_DISMISS_AFTER_SPEAK_MS = 6_000L
    }
}
