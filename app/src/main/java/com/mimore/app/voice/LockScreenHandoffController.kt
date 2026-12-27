package com.mimore.app.voice

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import com.mimore.app.brain.AgentOrchestrator
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.BackendProvider
import com.mimore.app.brain.ConversationTurnPayload
import com.mimore.app.brain.IntentExecutionTier
import com.mimore.app.brain.LibraryHintPayload
import com.mimore.app.brain.MimoreAgentForegroundService
import com.mimore.app.brain.TaskLogSink
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.LibraryDao
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.data.prefs.VoicePersona
import com.mimore.app.data.prefs.VoiceProviderPreference
import com.mimore.app.intelligence.learning.LearningEngine
import com.mimore.app.intelligence.retrieval.IntelligenceRetriever
import com.mimore.app.perception.DeviceContextCollector
import com.mimore.app.tier0.NotificationHelper
import com.mimore.app.voice.live.DuplexAudioEngine
import com.mimore.app.voice.live.InterruptionManager
import com.mimore.app.voice.live.LiveVoiceEvent
import com.mimore.app.voice.live.LiveVoiceSessionClient
import com.mimore.app.voice.live.LiveVoiceTransport
import com.mimore.app.voice.output.StreamingAudioPlayer
import com.mimore.app.voice.wake.MicPipelineState
import com.mimore.app.data.usage.ReservationOutcome
import com.mimore.app.data.usage.UsageManager
import com.mimore.app.voice.wake.MicSessionCoordinator
import com.mimore.app.web.ExecutionLane
import com.mimore.app.web.LocalIntentRouter
import com.mimore.app.web.MimoreWebClient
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Coordinates OS Assist launches, real-time duplex Live Voice conversations (with barge-in
 * and continuous turn-taking), streaming neural TTS fallback, Tier A lock-screen safe execution,
 * Tier B unlock handoff via KeyguardManager.requestDismissKeyguard, and spoken task completion.
 */
@Singleton
class LockScreenHandoffController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configSource: BackendConfigSource,
    private val backendProvider: BackendProvider,
    private val deviceContextCollector: DeviceContextCollector,
    private val libraryDao: LibraryDao,
    private val sessionManager: SessionManager,
    private val taskLogSink: TaskLogSink,
    private val orchestrator: AgentOrchestrator,
    private val notificationHelper: NotificationHelper,
    private val speechInputGateway: SpeechInputGateway,
    private val speechGateway: VoiceSpeechGateway,
    private val earconGateway: VoiceEarconGateway,
    private val duplexAudioEngine: DuplexAudioEngine,
    private val liveSessionClient: LiveVoiceSessionClient,
    private val streamingAudioPlayer: StreamingAudioPlayer,
    private val telemetry: VoiceTelemetryTracker,
    private val intelligenceRetriever: IntelligenceRetriever,
    private val learningEngine: LearningEngine,
    private val micCoordinator: MicSessionCoordinator,
    private val webClient: MimoreWebClient,
    private val usageManager: UsageManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val keyguardManager: KeyguardManager?
        get() = context.getSystemService(KeyguardManager::class.java)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val _overlayState = MutableStateFlow<VoiceOverlayState>(VoiceOverlayState.Hidden)
    val overlayState: StateFlow<VoiceOverlayState> = _overlayState.asStateFlow()

    @Volatile
    private var activeVoiceGoal: String? = null

    @Volatile
    private var sessionJob: Job? = null

    @Volatile
    private var autoDismissJob: Job? = null

    @Volatile
    private var liveEventsJob: Job? = null

    @Volatile
    private var liveIdleWatchdogJob: Job? = null

    @Volatile
    private var activeLiveTransport: LiveVoiceTransport? = null

    @Volatile
    private var isLiveAssistantSpeaking: Boolean = false

    @Volatile
    private var suppressStaleAudioUntilMs: Long = 0L

    @Volatile
    private var lastLiveActivityAtMs: Long = 0L

    @Volatile
    private var lastUserInteractionAtMs: Long = 0L

    private val conversationHistory = mutableListOf<ConversationTurnPayload>()
    private val interruptionManager = InterruptionManager()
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
        tearDownActiveVoicePipelines(stopAutomation = false)

        val now = System.currentTimeMillis()
        if (now - lastUserInteractionAtMs > CONVERSATION_RESET_IDLE_MS) {
            synchronized(conversationHistory) { conversationHistory.clear() }
        }
        lastUserInteractionAtMs = now

        val locked = isDeviceLocked()
        if (!initialTranscript.isNullOrBlank()) {
            sessionJob = scope.launch {
                processCommand(initialTranscript.trim(), inputMode = "voice")
            }
            return
        }

        val prefs = configSource.currentConfig()
        val canUseLiveDuplex = prefs.liveVoiceEnabled &&
            prefs.cloudTtsEnabled &&
            prefs.hasBackendUrl &&
            prefs.voicePersona != VoicePersona.QUIET_MODE &&
            prefs.voiceProvider in setOf(
                VoiceProviderPreference.AUTO,
                VoiceProviderPreference.GEMINI_LIVE,
                VoiceProviderPreference.OPENAI_REALTIME,
            ) &&
            duplexAudioEngine.hasMicPermission()

        if (canUseLiveDuplex) {
            startLiveDuplexSession(
                triggerSource = triggerSource,
                isLocked = locked,
                postWakePcm = postWakePcm,
            )
        } else {
            startCascadeCaptureSession(
                triggerSource = triggerSource,
                isLocked = locked,
                postWakePcm = postWakePcm,
                autoCloseOnSilence = false,
            )
        }
    }

    private fun startLiveDuplexSession(
        triggerSource: String,
        isLocked: Boolean,
        postWakePcm: ByteArray?,
    ) {
        speechGateway.stopSpeaking()
        earconGateway.play(VoiceEarcon.WAKE)
        interruptionManager.reset()
        isLiveAssistantSpeaking = false
        lastLiveActivityAtMs = System.currentTimeMillis()

        val lastAssistantLine = synchronized(conversationHistory) {
            conversationHistory.lastOrNull { it.role == "assistant" }?.text.orEmpty()
        }

        _overlayState.value = VoiceOverlayState.Listening(
            triggerSource = triggerSource,
            isDeviceLocked = isLocked,
            partialTranscript = "",
            amplitudeNorm = 0.10f,
            statusLabel = "CONNECTING LIVE",
            keyboardMode = false,
            isLiveMode = true,
            lastAssistantReply = lastAssistantLine,
        )

        sessionJob = scope.launch {
            val prefs = configSource.currentConfig()
            val hints = loadLibraryHints()
            val historySnapshot = snapshotHistory()
            val preConnectFrames = ConcurrentLinkedQueue<ByteArray>()
            val setupReady = AtomicBoolean(false)
            val receivedAnyLiveTurn = AtomicBoolean(false)
            val transportRef = AtomicReference<LiveVoiceTransport?>(null)

            val liveProviderWire = when (prefs.voiceProvider) {
                VoiceProviderPreference.OPENAI_REALTIME -> "openai_realtime"
                VoiceProviderPreference.GEMINI_LIVE -> "gemini_live"
                else -> "auto"
            }

            // Ensure wake-word AudioRecord releases completely (+100ms AudioFlinger gap) before duplex mic opens.
            micCoordinator.acquireCommandMic()

            // Start microphone immediately so the user's opening words aren't lost while the WebSocket connects.
            duplexAudioEngine.startStreaming(
                sampleRateHz = if (liveProviderWire == "openai_realtime") 24_000 else 16_000,
                postWakePcm = postWakePcm,
                onFrame = { pcmBytes, rms, norm, hasHardwareAec ->
                    micCoordinator.updateLiveRms(norm)
                    val eval = interruptionManager.evaluateFrame(
                        micRms = rms,
                        isAssistantSpeaking = isLiveAssistantSpeaking,
                        playbackRms = streamingAudioPlayer.currentPlaybackRms,
                        hasHardwareAec = hasHardwareAec,
                    )
                    if (eval.isUserSpeaking) {
                        lastLiveActivityAtMs = System.currentTimeMillis()
                    }
                    if (eval.shouldInterrupt && isLiveAssistantSpeaking) {
                        isLiveAssistantSpeaking = false
                        suppressStaleAudioUntilMs = System.currentTimeMillis() + 550L
                        telemetry.recordInterruption()
                        streamingAudioPlayer.flushForTurnReset()
                        transportRef.get()?.sendInterruptSignal()
                        _overlayState.value = VoiceOverlayState.Listening(
                            triggerSource = triggerSource,
                            isDeviceLocked = isDeviceLocked(),
                            partialTranscript = "",
                            amplitudeNorm = norm,
                            statusLabel = "LIVE · LISTENING",
                            keyboardMode = false,
                            isLiveMode = true,
                        )
                    }

                    val currentOverlay = _overlayState.value
                    if (currentOverlay is VoiceOverlayState.Listening && !currentOverlay.keyboardMode && !isLiveAssistantSpeaking) {
                        _overlayState.value = currentOverlay.copy(amplitudeNorm = norm)
                    }

                    val activeT = transportRef.get()
                    if (setupReady.get() && activeT != null) {
                        while (preConnectFrames.isNotEmpty()) {
                            preConnectFrames.poll()?.let { buffered ->
                                activeT.sendAudioChunk(buffered, if (liveProviderWire == "openai_realtime") 24_000 else 16_000)
                            }
                        }
                        activeT.sendAudioChunk(pcmBytes, if (liveProviderWire == "openai_realtime") 24_000 else 16_000)
                    } else {
                        if (preConnectFrames.size < 45) {
                            preConnectFrames.offer(pcmBytes)
                        }
                    }
                },
                onError = { errMsg ->
                    telemetry.recordError(errMsg)
                },
            )

            val connectStartMs = System.currentTimeMillis()
            val sessionRes = backendProvider.createLiveVoiceSession(
                voiceProfile = prefs.voiceProfile.wireValue,
                voicePersona = prefs.voicePersona.wireValue,
                languageStyle = prefs.voiceLanguageStyle.wireValue,
                voiceProvider = liveProviderWire,
                isDeviceLocked = isLocked,
                libraryHints = hints,
                conversationHistory = historySnapshot,
            )

            val liveCfg = sessionRes.getOrNull()
            if (liveCfg == null || !isActive) {
                val err = sessionRes.exceptionOrNull()?.message ?: "Live session unavailable"
                telemetry.recordFallback("cascade_pipeline", err)
                duplexAudioEngine.stopStreaming()
                micCoordinator.releaseCommandMic()
                startCascadeCaptureSession(
                    triggerSource = triggerSource,
                    isLocked = isLocked,
                    postWakePcm = postWakePcm,
                    autoCloseOnSilence = false,
                )
                return@launch
            }

            val transport = liveSessionClient.startSession(liveCfg)
            activeLiveTransport = transport
            transportRef.set(transport)

            var userTranscriptBuf = StringBuilder()
            var assistantTranscriptBuf = StringBuilder()
            var turnFirstAudioPending = true
            var turnStartMs = System.currentTimeMillis()
            var pendingAutomationGoal: String? = null

            liveIdleWatchdogJob?.cancel()
            liveIdleWatchdogJob = scope.launch {
                while (isActive) {
                    delay(1_000L)
                    if (!isLiveAssistantSpeaking && setupReady.get()) {
                        val idleElapsed = System.currentTimeMillis() - lastLiveActivityAtMs
                        if (idleElapsed >= LIVE_IDLE_TIMEOUT_MS) {
                            cancelSession(playEarcon = false)
                            break
                        }
                    }
                }
            }

            liveEventsJob?.cancel()
            liveEventsJob = scope.launch {
                transport.events.collect { ev ->
                    when (ev) {
                        LiveVoiceEvent.Connected -> Unit
                        LiveVoiceEvent.SetupComplete -> {
                            setupReady.set(true)
                            lastLiveActivityAtMs = System.currentTimeMillis()
                            telemetry.recordLiveConnect(
                                provider = liveCfg.provider,
                                connectMs = System.currentTimeMillis() - connectStartMs,
                            )
                            val cur = _overlayState.value
                            if (cur is VoiceOverlayState.Listening) {
                                _overlayState.value = cur.copy(
                                    statusLabel = "LIVE · LISTENING",
                                    isLiveMode = true,
                                )
                            }
                        }
                        is LiveVoiceEvent.InputTranscript -> {
                            lastLiveActivityAtMs = System.currentTimeMillis()
                            suppressStaleAudioUntilMs = 0L
                            if (ev.isFinal) {
                                userTranscriptBuf.clear().append(ev.text)
                            } else {
                                userTranscriptBuf.append(ev.text)
                            }
                            val textNow = userTranscriptBuf.toString().trim()
                            val cur = _overlayState.value
                            if (cur is VoiceOverlayState.Listening && textNow.isNotEmpty()) {
                                _overlayState.value = cur.copy(
                                    partialTranscript = textNow,
                                    statusLabel = "LIVE · LISTENING",
                                )
                            }
                        }
                        is LiveVoiceEvent.OutputTranscript -> {
                            lastLiveActivityAtMs = System.currentTimeMillis()
                            assistantTranscriptBuf.append(ev.text)
                            val spokenSoFar = assistantTranscriptBuf.toString().trim()
                            val cur = _overlayState.value
                            if (cur is VoiceOverlayState.SpeakingResult && spokenSoFar.isNotEmpty()) {
                                _overlayState.value = cur.copy(
                                    spokenText = spokenSoFar,
                                    displayTitle = spokenSoFar,
                                )
                            }
                        }
                        is LiveVoiceEvent.AudioChunk -> {
                            if (System.currentTimeMillis() < suppressStaleAudioUntilMs) {
                                return@collect
                            }
                            receivedAnyLiveTurn.set(true)
                            lastLiveActivityAtMs = System.currentTimeMillis()
                            if (turnFirstAudioPending) {
                                turnFirstAudioPending = false
                                telemetry.recordTtfa(
                                    provider = "${liveCfg.provider} (${liveCfg.model.substringAfterLast('/')})",
                                    ttfaMs = System.currentTimeMillis() - turnStartMs,
                                )
                                val spokenUser = userTranscriptBuf.toString().trim()
                                if (spokenUser.isNotEmpty()) {
                                    recordHistory("user", spokenUser)
                                }
                            }
                            isLiveAssistantSpeaking = true
                            streamingAudioPlayer.startSession(
                                sampleRateHz = ev.sampleRateHz,
                                onAmplitude = { amp ->
                                    val cur = _overlayState.value
                                    if (cur is VoiceOverlayState.SpeakingResult && cur.isSpeaking) {
                                        _overlayState.value = cur.copy(amplitudeNorm = amp)
                                    }
                                },
                                onAudioFocusLost = { stopSpeakingOnly() },
                            )
                            streamingAudioPlayer.writePcm(ev.pcmBytes)

                            val userPrompt = userTranscriptBuf.toString().trim().ifEmpty { "Voice conversation" }
                            val assistantText = assistantTranscriptBuf.toString().trim().ifEmpty { "Speaking…" }
                            _overlayState.value = VoiceOverlayState.SpeakingResult(
                                transcript = userPrompt,
                                spokenText = assistantText,
                                displayTitle = assistantText,
                                isDeviceLocked = isDeviceLocked(),
                                isSpeaking = true,
                                amplitudeNorm = 0.45f,
                                statusLabel = "LIVE · INTERRUPT ANYTIME",
                                isLiveMode = true,
                            )
                        }
                        LiveVoiceEvent.Interrupted -> {
                            isLiveAssistantSpeaking = false
                            suppressStaleAudioUntilMs = 0L
                            turnFirstAudioPending = true
                            turnStartMs = System.currentTimeMillis()
                            assistantTranscriptBuf.clear()
                            streamingAudioPlayer.flushForTurnReset()
                            telemetry.recordInterruption()
                            _overlayState.value = VoiceOverlayState.Listening(
                                triggerSource = triggerSource,
                                isDeviceLocked = isDeviceLocked(),
                                partialTranscript = "",
                                amplitudeNorm = 0.14f,
                                statusLabel = "LIVE · LISTENING",
                                keyboardMode = false,
                                isLiveMode = true,
                            )
                        }
                        LiveVoiceEvent.TurnComplete -> {
                            suppressStaleAudioUntilMs = 0L
                            streamingAudioPlayer.waitForDrain(8_000L)
                            isLiveAssistantSpeaking = false
                            lastLiveActivityAtMs = System.currentTimeMillis()
                            turnFirstAudioPending = true
                            turnStartMs = System.currentTimeMillis()

                            val userText = userTranscriptBuf.toString().trim()
                            val assistantText = assistantTranscriptBuf.toString().trim()
                            if (userText.isNotEmpty()) recordHistory("user", userText)
                            if (assistantText.isNotEmpty()) recordHistory("assistant", assistantText)

                            userTranscriptBuf.clear()
                            assistantTranscriptBuf.clear()

                            val goalToLaunch = pendingAutomationGoal
                            pendingAutomationGoal = null
                            if (goalToLaunch != null) {
                                handleLiveToolGoalHandoff(goalToLaunch, assistantText)
                                return@collect
                            }

                            if (configSource.currentConfig().continuousConversationEnabled) {
                                _overlayState.value = VoiceOverlayState.Listening(
                                    triggerSource = triggerSource,
                                    isDeviceLocked = isDeviceLocked(),
                                    partialTranscript = "",
                                    amplitudeNorm = 0.08f,
                                    statusLabel = "LISTENING · ASK FOLLOW-UP",
                                    keyboardMode = false,
                                    isLiveMode = true,
                                    lastAssistantReply = assistantText,
                                )
                            } else {
                                val cur = _overlayState.value
                                if (cur is VoiceOverlayState.SpeakingResult) {
                                    _overlayState.value = cur.copy(isSpeaking = false, amplitudeNorm = 0.05f, statusLabel = "DONE")
                                }
                                scheduleAutoDismiss()
                            }
                        }
                        is LiveVoiceEvent.ToolCall -> {
                            receivedAnyLiveTurn.set(true)
                            lastLiveActivityAtMs = System.currentTimeMillis()
                            when (ev.name) {
                                "run_phone_task" -> {
                                    val goal = extractGoalArg(ev.argsJson)
                                    if (goal.isNotBlank()) {
                                        val lockedNow = isDeviceLocked()
                                        if (lockedNow) {
                                            transport.sendToolResult(
                                                callId = ev.callId,
                                                name = ev.name,
                                                resultJson = buildJsonObject {
                                                    put("status", "requires_unlock")
                                                    put("goal", goal)
                                                },
                                            )
                                            pendingAutomationGoal = goal
                                        } else {
                                            transport.sendToolResult(
                                                callId = ev.callId,
                                                name = ev.name,
                                                resultJson = buildJsonObject {
                                                    put("status", "started")
                                                    put("goal", goal)
                                                },
                                            )
                                            pendingAutomationGoal = goal
                                            // If model doesn't emit a follow-up audio ack within 1.4s, launch directly.
                                            scope.launch {
                                                delay(1_400L)
                                                val stillPending = pendingAutomationGoal
                                                if (stillPending == goal && !isLiveAssistantSpeaking) {
                                                    pendingAutomationGoal = null
                                                    handleLiveToolGoalHandoff(goal, "")
                                                }
                                            }
                                        }
                                    }
                                }
                                "stop_current_task" -> {
                                    orchestrator.killSwitch()
                                    transport.sendToolResult(
                                        callId = ev.callId,
                                        name = ev.name,
                                        resultJson = buildJsonObject { put("status", "stopped") },
                                    )
                                }
                            }
                        }
                        is LiveVoiceEvent.SessionResumed -> Unit
                        is LiveVoiceEvent.Failure -> {
                            telemetry.recordError(ev.reason)
                            if (!receivedAnyLiveTurn.get()) {
                                telemetry.recordFallback("cascade_pipeline", ev.reason)
                                duplexAudioEngine.stopStreaming()
                                micCoordinator.forceReleaseCommandMic()
                                liveSessionClient.closeSession()
                                activeLiveTransport = null
                                startCascadeCaptureSession(
                                    triggerSource = triggerSource,
                                    isLocked = isDeviceLocked(),
                                    postWakePcm = null,
                                    autoCloseOnSilence = false,
                                )
                            } else {
                                _overlayState.value = VoiceOverlayState.Error(
                                    message = ev.reason,
                                    isDeviceLocked = isDeviceLocked(),
                                )
                            }
                        }
                        LiveVoiceEvent.Closed -> Unit
                    }
                }
            }
        }
    }

    private suspend fun handleLiveToolGoalHandoff(goal: String, spokenAck: String) {
        duplexAudioEngine.stopStreaming()
        micCoordinator.forceReleaseCommandMic()
        liveSessionClient.closeSession()
        activeLiveTransport = null
        liveEventsJob?.cancel()
        liveIdleWatchdogJob?.cancel()
        streamingAudioPlayer.releaseSession()

        if (isDeviceLocked()) {
            handleLockedTierB(
                goal = goal,
                targetApp = null,
                spokenAck = spokenAck,
                inputMode = "voice",
                alreadySpokeAck = spokenAck.isNotBlank(),
            )
        } else {
            launchTierBExecution(goal = goal, spokenAck = "", inputMode = "voice")
        }
    }

    private fun startCascadeCaptureSession(
        triggerSource: String,
        isLocked: Boolean,
        postWakePcm: ByteArray?,
        autoCloseOnSilence: Boolean,
    ) {
        speechGateway.stopSpeaking()
        if (!autoCloseOnSilence) {
            earconGateway.play(VoiceEarcon.WAKE)
        }
        val lastAssistant = synchronized(conversationHistory) {
            conversationHistory.lastOrNull { it.role == "assistant" }?.text.orEmpty()
        }
        _overlayState.value = VoiceOverlayState.Listening(
            triggerSource = triggerSource,
            isDeviceLocked = isLocked,
            partialTranscript = "",
            amplitudeNorm = 0.1f,
            statusLabel = if (autoCloseOnSilence) "LISTENING · FOLLOW UP" else "LISTENING",
            keyboardMode = false,
            isLiveMode = false,
            lastAssistantReply = lastAssistant,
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
                    if (autoCloseOnSilence) {
                        _overlayState.value = VoiceOverlayState.Hidden
                    } else {
                        val current = _overlayState.value
                        if (current is VoiceOverlayState.Listening) {
                            _overlayState.value = current.copy(
                                statusLabel = "TYPE OR SPEAK",
                                keyboardMode = true,
                                amplitudeNorm = 0.05f,
                            )
                        }
                    }
                }
                SpeechCaptureResult.Cancelled -> Unit
                is SpeechCaptureResult.Error -> {
                    _overlayState.value = VoiceOverlayState.Error(
                        message = capture.message,
                        isDeviceLocked = isLocked,
                    )
                }
            }
        }
    }

    fun submitTypedCommand(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        lastUserInteractionAtMs = System.currentTimeMillis()
        val liveTransport = activeLiveTransport
        if (liveTransport != null) {
            autoDismissJob?.cancel()
            lastLiveActivityAtMs = System.currentTimeMillis()
            liveTransport.sendTextTurn(clean)
            return
        }
        autoDismissJob?.cancel()
        sessionJob?.cancel()
        sessionJob = scope.launch {
            processCommand(clean, inputMode = "text")
        }
    }

    fun switchToKeyboard() {
        tearDownActiveVoicePipelines(stopAutomation = false)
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

    fun cancelSession(playEarcon: Boolean = true) {
        tearDownActiveVoicePipelines(stopAutomation = true)
        if (playEarcon) {
            earconGateway.play(VoiceEarcon.STOP_KILL)
        }
        _overlayState.value = VoiceOverlayState.Hidden
    }

    fun stopSpeakingOnly() {
        isLiveAssistantSpeaking = false
        suppressStaleAudioUntilMs = System.currentTimeMillis() + 550L
        activeLiveTransport?.sendInterruptSignal()
        streamingAudioPlayer.flushForTurnReset()
        speechGateway.stopSpeaking()
        val cur = _overlayState.value
        if (cur is VoiceOverlayState.SpeakingResult) {
            if (cur.isLiveMode && activeLiveTransport != null) {
                _overlayState.value = VoiceOverlayState.Listening(
                    triggerSource = "barge_in",
                    isDeviceLocked = isDeviceLocked(),
                    partialTranscript = "",
                    amplitudeNorm = 0.08f,
                    statusLabel = "LIVE · LISTENING",
                    keyboardMode = false,
                    isLiveMode = true,
                )
            } else {
                _overlayState.value = cur.copy(isSpeaking = false, amplitudeNorm = 0.05f, statusLabel = "MUTED")
            }
        }
    }

    private fun tearDownActiveVoicePipelines(stopAutomation: Boolean) {
        autoDismissJob?.cancel()
        liveIdleWatchdogJob?.cancel()
        liveEventsJob?.cancel()
        sessionJob?.cancel()
        isLiveAssistantSpeaking = false
        duplexAudioEngine.stopStreaming()
        micCoordinator.forceReleaseCommandMic()
        liveSessionClient.closeSession()
        activeLiveTransport = null
        streamingAudioPlayer.releaseSession()
        speechInputGateway.cancelCapture()
        speechGateway.stopSpeaking()
        if (stopAutomation && _overlayState.value is VoiceOverlayState.RunningTask) {
            orchestrator.killSwitch()
        }
    }

    private suspend fun processCommand(goal: String, inputMode: String) {
        val locked = isDeviceLocked()
        _overlayState.value = VoiceOverlayState.Understanding(
            transcript = goal,
            isDeviceLocked = locked,
        )

        val route = LocalIntentRouter.classify(goal)
        if (route.lane == ExecutionLane.LIVE_INFO) {
            val reservation = usageManager.reserveTaskSlot(goal = goal, maxSteps = 1)
            if (reservation is ReservationOutcome.Blocked) {
                earconGateway.play(VoiceEarcon.STOP_KILL)
                _overlayState.value = VoiceOverlayState.Error(reservation.message, isDeviceLocked = locked)
                if (configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
                    speechGateway.speak(reservation.message)
                }
                return
            }
            val webRes = webClient.fetchWebAnswer(
                query = goal,
                cityHint = route.weatherCity,
                forceWeather = route.isWeather,
            )
            val answer = webRes.getOrNull()
            if (answer != null && answer.summary.isNotBlank()) {
                val isBillable = answer.billable && answer.providerUsed != "fallback_link" && answer.providerUsed != "needs_city"
                val title = answer.weather?.locationName?.takeIf { it.isNotBlank() } ?: "Mimore"
                recordHistory("user", goal)
                recordHistory("assistant", answer.summary)
                val taskId = taskLogSink.startTask(goal)
                taskLogSink.finishTask(taskId, if (isBillable) "COMPLETED" else "FAILED", answer.summary)
                usageManager.recordActiveTaskOutcome(if (isBillable) "completed" else "failed", if (isBillable) 1 else 0)
                _overlayState.value = VoiceOverlayState.SpeakingResult(
                    transcript = goal,
                    spokenText = answer.summary,
                    displayTitle = title,
                    isDeviceLocked = locked,
                    isSpeaking = true,
                )
                speechGateway.speakWithAmplitude(answer.summary) { amp ->
                    val cur = _overlayState.value
                    if (cur is VoiceOverlayState.SpeakingResult) {
                        _overlayState.value = cur.copy(amplitudeNorm = amp)
                    }
                }
                val cur = _overlayState.value
                if (cur is VoiceOverlayState.SpeakingResult) {
                    _overlayState.value = cur.copy(isSpeaking = false, amplitudeNorm = 0.05f, statusLabel = "DONE")
                }
                scheduleAutoDismiss()
                return
            }
            usageManager.recordActiveTaskOutcome("failed", 0)
        }

        val prefs = configSource.currentConfig()
        val libraryHints = loadLibraryHints()
        val deviceContext = withContext(Dispatchers.IO) {
            deviceContextCollector.collect("")
        }
        val historySnapshot = snapshotHistory()
        if (learningEngine.looksLikeExplicitDirective(goal)) {
            scope.launch(Dispatchers.IO) {
                runCatching { learningEngine.ingestExplicitUserDirective(goal, null) }
            }
        }
        val retrieval = runCatching {
            intelligenceRetriever.retrieve(goal = goal, screen = null, deviceContext = deviceContext)
        }.getOrNull()

        val planResult = backendProvider.planIntent(
            goal = goal,
            isDeviceLocked = locked,
            voicePersona = prefs.voicePersona.wireValue,
            languageStyle = prefs.voiceLanguageStyle.wireValue,
            inputMode = inputMode,
            libraryHints = libraryHints,
            deviceContext = deviceContext.copy(installedApps = deviceContext.installedApps.take(12)),
            conversationHistory = historySnapshot,
            intelligenceContext = retrieval?.promptContext,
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
                        alreadySpokeAck = false,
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
        recordHistory("user", goal)
        recordHistory("assistant", answerText)

        val taskId = taskLogSink.startTask(goal)
        val tierARes = usageManager.reserveTaskSlot(goal = goal, maxSteps = 1)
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
        if (tierARes is ReservationOutcome.Allowed) {
            usageManager.recordActiveTaskOutcome("completed", 1)
        }
        taskLogSink.finishTask(taskId, "COMPLETED", answerText)

        earconGateway.play(VoiceEarcon.TASK_DONE)
        val prefs = configSource.currentConfig()
        val shouldSpeak = prefs.voicePersona != VoicePersona.QUIET_MODE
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
            speechGateway.speakWithAmplitude(answerText) { amp ->
                val cur = _overlayState.value
                if (cur is VoiceOverlayState.SpeakingResult && cur.isSpeaking) {
                    _overlayState.value = cur.copy(amplitudeNorm = amp)
                }
            }
        }
        val latest = _overlayState.value
        if (latest is VoiceOverlayState.SpeakingResult) {
            _overlayState.value = latest.copy(isSpeaking = false, amplitudeNorm = 0.05f)
            if (prefs.continuousConversationEnabled && duplexAudioEngine.hasMicPermission()) {
                delay(250L)
                if (_overlayState.value is VoiceOverlayState.SpeakingResult) {
                    startCascadeCaptureSession(
                        triggerSource = "follow_up",
                        isLocked = isDeviceLocked(),
                        postWakePcm = null,
                        autoCloseOnSilence = true,
                    )
                    return
                }
            }
        }
        scheduleAutoDismiss()
    }

    private fun scheduleAutoDismiss() {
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
        alreadySpokeAck: Boolean,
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
        if (!alreadySpokeAck && configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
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
        scope.launch {
            val maxSteps = configSource.currentConfig().maxStepsCap.coerceIn(5, 30)
            when (val reservation = usageManager.reserveTaskSlot(goal = goal, maxSteps = maxSteps)) {
                is ReservationOutcome.Blocked -> {
                    earconGateway.play(VoiceEarcon.STOP_KILL)
                    _overlayState.value = VoiceOverlayState.Error(
                        message = reservation.message,
                        isDeviceLocked = isDeviceLocked(),
                    )
                    if (configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
                        speechGateway.speak(reservation.message)
                    }
                    return@launch
                }
                is ReservationOutcome.Allowed -> {
                    activeVoiceGoal = goal
                    recordHistory("user", goal)
                    if (spokenAck.isNotBlank() && configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
                        launch { speechGateway.speak(spokenAck) }
                    }
                    MimoreAgentForegroundService.startGoal(
                        context = context,
                        goal = goal,
                        vipAutoApproved = false,
                        inputMode = inputMode,
                        maxSteps = reservation.maxSteps,
                    )
                    _overlayState.value = VoiceOverlayState.RunningTask(
                        goal = goal,
                        step = 1,
                        maxSteps = reservation.maxSteps,
                        statusLabel = "RUNNING",
                        collapseToHud = true,
                    )
                }
            }
        }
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
                            if (line.isNotBlank()) {
                                recordHistory("assistant", line)
                                if (configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
                                    speechGateway.speak(line)
                                }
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
                        if (runtime.message.isNotBlank() && configSource.currentConfig().voicePersona != VoicePersona.QUIET_MODE) {
                            speechGateway.speak("I couldn't finish that task. ${runtime.message.take(90)}")
                        }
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

    private suspend fun loadLibraryHints(): List<LibraryHintPayload> {
        val ownerUid = sessionManager.currentUid ?: return emptyList()
        return runCatching {
            libraryDao.observeAll(ownerUid).first().take(6).map {
                LibraryHintPayload(
                    title = it.title,
                    content = it.content.take(240),
                    category = it.category,
                    sourceApp = it.sourceApp,
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun recordHistory(role: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        synchronized(conversationHistory) {
            conversationHistory.add(ConversationTurnPayload(role = role, text = clean.take(360)))
            while (conversationHistory.size > 10) {
                conversationHistory.removeAt(0)
            }
        }
        lastUserInteractionAtMs = System.currentTimeMillis()
    }

    private fun snapshotHistory(): List<ConversationTurnPayload> =
        synchronized(conversationHistory) { conversationHistory.toList() }

    private fun extractGoalArg(argsJson: String): String {
        return runCatching {
            json.parseToJsonElement(argsJson).jsonObject["goal"]?.jsonPrimitive?.content.orEmpty().trim()
        }.getOrDefault("")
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
        private const val LIVE_IDLE_TIMEOUT_MS = 18_000L
        private const val CONVERSATION_RESET_IDLE_MS = 5 * 60 * 1000L
    }
}
