package com.mimore.app.context

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.accessibility.AccessibilityNodeInfo
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.RoomTaskLogSink
import com.mimore.app.perception.MimoreAccessibilityService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dedicated real-time Mimore Context engine for WhatsApp & WhatsApp Business.
 * Completely separate from AgentOrchestrator; uses pure Accessibility XML (zero vision/OCR/screenshots).
 */
@Singleton
class MimoreContextEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SessionManager,
    private val repository: ContextRepository,
    private val apiClient: ContextApiClient,
    private val overlayManager: MimoreContextOverlayManager,
    private val taskLogSink: RoomTaskLogSink,
) {
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var accessibilityService: MimoreAccessibilityService? = null

    private val _state = MutableStateFlow(ContextOverlaySnapshot())
    val state: StateFlow<ContextOverlaySnapshot> = _state.asStateFlow()

    val isActive: Boolean get() = _state.value.isActive

    private var loopJob: Job? = null
    private var sessionId: String = ""
    private var activeGoal: String = ""
    private var activeTone: ContextTone = ContextTone.FRIEND
    private var activeRelationshipProfile: ContextProfileRecord? = null
    private var activeStyleProfile: TextingStyleProfile = TextingStyleProfile()
    private var activeMode: ContextMode = ContextMode.WHISPER
    private var lockedContactName: String = ""
    private var requestedContactHint: String? = null
    private var lastHandledThemFingerprint: String = ""
    private var pendingThemFingerprint: String = ""
    private var debounceQuietStartedAtMs: Long = 0L
    private var turnsUsed: Int = 0
    private var repliesSent: Int = 0
    private var taskLogId: Long = -1L
    private var isInjectingComposerText: Boolean = false
    private var userRequestedPause: Boolean = false
    private var pendingDraftMessages: List<String> = emptyList()
    private var pendingDraftFingerprint: String = ""
    private var lastVolumeDownAtMs: Long = 0L
    private var uiDirty: Boolean = false

    init {
        overlayManager.onToggleMode = { toggleMode() }
        overlayManager.onTogglePause = { pauseManually() }
        overlayManager.onResume = { resume() }
        overlayManager.onTakeOver = { pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false) }
        overlayManager.onStop = { stop() }
        overlayManager.onSendDraft = { msgs -> approveAndSendDraft(msgs) }
        overlayManager.onSkipDraft = { skipDraft() }
        overlayManager.onSetEditing = { editing -> updateOverlay { it.copy(isEditingDraft = editing) } }

        // Atomic sign-out teardown: kill session and hide pill immediately.
        sessionManager.registerStopWorkHook {
            stop(logReceipt = false)
        }
    }

    fun attachAccessibilityService(service: MimoreAccessibilityService) {
        accessibilityService = service
    }

    fun detachAccessibilityService() {
        accessibilityService = null
        if (isActive) {
            pauseForUser("Accessibility disconnected.", triggerHaptic = false)
        }
    }

    fun onAccessibilityEvent(packageName: String) {
        if (!isActive) return
        if (!WhatsAppChatParser.isSupportedPackage(packageName) && packageName != context.packageName) {
            if (!_state.value.isPaused && _state.value.stage != ContextEngineStage.PAUSED_FOR_USER) {
                pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false)
            }
            return
        }
        uiDirty = true
    }

    /**
     * Hardware Kill Switch: double-press KEYCODE_VOLUME_DOWN within 450ms stops Mimore Context immediately.
     */
    fun onVolumeDownPressed(): Boolean {
        if (!isActive) return false
        val now = System.currentTimeMillis()
        val elapsed = now - lastVolumeDownAtMs
        lastVolumeDownAtMs = now
        if (elapsed in 1L..DOUBLE_TAP_KILL_MS) {
            lastVolumeDownAtMs = 0L
            stop(statusOverride = "Stopped")
            return true
        }
        return false
    }

    fun start(request: ContextLaunchRequest) {
        engineScope.launch {
            stop(logReceipt = false)
            if (!sessionManager.isSignedIn) {
                return@launch
            }
            val (style, relProfile) = repository.getActiveStyleProfile(request.relationshipProfileId)
            sessionId = UUID.randomUUID().toString()
            activeGoal = request.goal.trim().ifBlank { "Reply briefly in my own texting voice" }
            activeTone = request.relationshipTone
            activeRelationshipProfile = relProfile
            activeStyleProfile = style
            activeMode = request.mode
            requestedContactHint = request.contactName?.trim()?.takeIf { it.isNotBlank() && !request.useOpenChat }
            lockedContactName = requestedContactHint.orEmpty()
            lastHandledThemFingerprint = ""
            pendingThemFingerprint = ""
            debounceQuietStartedAtMs = 0L
            turnsUsed = 0
            repliesSent = 0
            userRequestedPause = false
            pendingDraftMessages = emptyList()
            pendingDraftFingerprint = ""
            taskLogId = taskLogSink.startTask("Context: ${lockedContactName.ifBlank { "WhatsApp" }}")

            updateOverlay {
                ContextOverlaySnapshot(
                    visible = true,
                    stage = ContextEngineStage.ATTACHED_OBSERVING,
                    pulseState = ContextPulseState.IDLE,
                    statusText = ContextMicroCopy.OBSERVING,
                    contactName = lockedContactName,
                    goal = activeGoal,
                    mode = activeMode,
                )
            }
            launchLoop()
        }
    }

    fun stop(logReceipt: Boolean = true, statusOverride: String? = null) {
        loopJob?.cancel()
        loopJob = null
        val prevReplies = repliesSent
        val prevName = lockedContactName.ifBlank { "WhatsApp" }
        val prevLogId = taskLogId
        taskLogId = -1L

        if (logReceipt && prevLogId > 0L) {
            val summary = if (statusOverride != null) {
                "$statusOverride · $prevName · $prevReplies ${if (prevReplies == 1) "reply" else "replies"}"
            } else {
                "Wrapped up with $prevName · $prevReplies ${if (prevReplies == 1) "reply" else "replies"}"
            }
            engineScope.launch {
                taskLogSink.finishTask(prevLogId, "COMPLETED", summary)
            }
        }
        pendingDraftMessages = emptyList()
        overlayManager.hide()
        _state.value = ContextOverlaySnapshot()
    }

    fun toggleMode() {
        activeMode = if (activeMode == ContextMode.WHISPER) ContextMode.STAND_IN else ContextMode.WHISPER
        updateOverlay { it.copy(mode = activeMode) }
    }

    private fun pauseManually() {
        userRequestedPause = true
        pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false)
    }

    private fun resume() {
        userRequestedPause = false
        pendingDraftMessages = emptyList()
        debounceQuietStartedAtMs = 0L
        updateOverlay {
            it.copy(
                stage = ContextEngineStage.WAITING_FOR_THEM,
                pulseState = ContextPulseState.WAITING,
                statusText = ContextMicroCopy.OBSERVING,
                pauseReason = "",
                safetyFlag = null,
                isPaused = false,
                draftMessages = emptyList(),
                isEditingDraft = false,
            )
        }
    }

    private fun skipDraft() {
        lastHandledThemFingerprint = pendingDraftFingerprint
        pendingDraftMessages = emptyList()
        pendingDraftFingerprint = ""
        updateOverlay {
            it.copy(
                stage = ContextEngineStage.WAITING_FOR_THEM,
                pulseState = ContextPulseState.WAITING,
                statusText = ContextMicroCopy.OBSERVING,
                draftMessages = emptyList(),
                isEditingDraft = false,
            )
        }
    }

    private fun approveAndSendDraft(messages: List<String>) {
        if (messages.isEmpty()) return
        val expectedFingerprint = pendingDraftFingerprint
        pendingDraftMessages = emptyList()
        engineScope.launch {
            updateOverlay {
                it.copy(
                    stage = ContextEngineStage.SENDING,
                    pulseState = ContextPulseState.THINKING,
                    statusText = ContextMicroCopy.SENDING,
                    draftMessages = emptyList(),
                    isEditingDraft = false,
                )
            }
            val ok = sendBurstMessagesSafely(messages, expectedThemFingerprint = expectedFingerprint)
            if (ok) {
                lastHandledThemFingerprint = expectedFingerprint
                updateOverlay {
                    it.copy(
                        stage = ContextEngineStage.WAITING_FOR_THEM,
                        pulseState = ContextPulseState.WAITING,
                        statusText = ContextMicroCopy.OBSERVING,
                        repliesSent = repliesSent,
                    )
                }
            }
        }
    }

    private fun launchLoop() {
        loopJob?.cancel()
        loopJob = engineScope.launch {
            var initialReadDone = false
            while (true) {
                if (!_state.value.visible) break
                val stage = _state.value.stage
                if (stage == ContextEngineStage.PAUSED_FOR_USER ||
                    stage == ContextEngineStage.DRAFT_READY ||
                    stage == ContextEngineStage.SENDING ||
                    stage == ContextEngineStage.COMPLETED ||
                    userRequestedPause
                ) {
                    delay(POLL_INTERVAL_MS)
                    continue
                }

                val svc = accessibilityService
                val root = svc?.rootInActiveWindow
                if (svc == null || root == null) {
                    delay(POLL_INTERVAL_MS)
                    continue
                }
                val pkg = root.packageName?.toString().orEmpty()
                if (!WhatsAppChatParser.isSupportedPackage(pkg)) {
                    // User hasn't opened WhatsApp yet during ATTACHED_OBSERVING; wait quietly until they do.
                    if (initialReadDone && pkg != context.packageName) {
                        pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false)
                    }
                    delay(POLL_INTERVAL_MS)
                    continue
                }

                val dm = svc.resources.displayMetrics
                val snap = WhatsAppChatParser.parseLive(svc, root, dm.widthPixels, dm.heightPixels)
                if (!snap.isActiveChatThread) {
                    if (initialReadDone) {
                        pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false)
                    } else {
                        updateOverlay {
                            it.copy(
                                statusText = "Open a WhatsApp chat…",
                                pulseState = ContextPulseState.IDLE,
                            )
                        }
                    }
                    delay(POLL_INTERVAL_MS)
                    continue
                }

                // Lock contact name on first active thread read.
                if (!initialReadDone) {
                    if (requestedContactHint != null &&
                        !snap.contactName.contains(requestedContactHint!!, ignoreCase = true)
                    ) {
                        updateOverlay {
                            it.copy(
                                statusText = "Open $requestedContactHint's chat…",
                                pulseState = ContextPulseState.IDLE,
                            )
                        }
                        delay(POLL_INTERVAL_MS)
                        continue
                    }
                    lockedContactName = snap.contactName
                    initialReadDone = true
                    updateOverlay {
                        it.copy(
                            contactName = lockedContactName,
                            statusText = ContextMicroCopy.OBSERVING,
                        )
                    }
                    if (snap.latestSpeaker == "THEM" && snap.latestThemFingerprint.isNotBlank()) {
                        runTurnInference(snap)
                        delay(POLL_INTERVAL_MS)
                        continue
                    } else {
                        updateOverlay {
                            it.copy(
                                stage = ContextEngineStage.WAITING_FOR_THEM,
                                pulseState = ContextPulseState.WAITING,
                                statusText = ContextMicroCopy.OBSERVING,
                            )
                        }
                    }
                }

                // Manual takeover checks: switched chat, tapped/focused composer, or scrolled up intentionally.
                if (lockedContactName.isNotBlank() && !snap.contactName.equals(lockedContactName, ignoreCase = true)) {
                    pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false)
                    delay(POLL_INTERVAL_MS)
                    continue
                }
                if (!isInjectingComposerText && snap.isComposerFocused) {
                    pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false)
                    delay(POLL_INTERVAL_MS)
                    continue
                }
                if (snap.canScrollForward) {
                    pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false)
                    delay(POLL_INTERVAL_MS)
                    continue
                }

                // Typing / recording indicator: hold fire and reset burst debounce timer.
                if (snap.presence == WhatsAppPresence.TYPING || snap.presence == WhatsAppPresence.RECORDING) {
                    debounceQuietStartedAtMs = 0L
                    val typingText = if (snap.presence == WhatsAppPresence.RECORDING) {
                        ContextMicroCopy.themRecording(lockedContactName)
                    } else {
                        ContextMicroCopy.themTyping(lockedContactName)
                    }
                    updateOverlay {
                        it.copy(
                            stage = ContextEngineStage.DEBOUNCING_BURST,
                            pulseState = if (snap.presence == WhatsAppPresence.RECORDING) {
                                ContextPulseState.RECORDING
                            } else {
                                ContextPulseState.THEM_TYPING
                            },
                            statusText = typingText,
                        )
                    }
                    delay(POLL_INTERVAL_MS)
                    continue
                }

                // New incoming THEM message sequence -> 6-second quiet burst debounce window.
                val hasNewThem = snap.latestSpeaker == "THEM" &&
                    snap.latestThemFingerprint.isNotBlank() &&
                    snap.latestThemFingerprint != lastHandledThemFingerprint
                if (hasNewThem) {
                    val now = System.currentTimeMillis()
                    if (pendingThemFingerprint != snap.latestThemFingerprint || debounceQuietStartedAtMs == 0L) {
                        pendingThemFingerprint = snap.latestThemFingerprint
                        debounceQuietStartedAtMs = now
                    }
                    val quietElapsed = now - debounceQuietStartedAtMs
                    if (quietElapsed < BURST_QUIET_WINDOW_MS) {
                        updateOverlay {
                            it.copy(
                                stage = ContextEngineStage.DEBOUNCING_BURST,
                                pulseState = ContextPulseState.DEBOUNCING_BURST,
                                statusText = ContextMicroCopy.BURST_WAIT,
                            )
                        }
                        delay(POLL_INTERVAL_MS)
                        continue
                    }
                    debounceQuietStartedAtMs = 0L
                    runTurnInference(snap)
                } else {
                    debounceQuietStartedAtMs = 0L
                    updateOverlay {
                        it.copy(
                            stage = ContextEngineStage.WAITING_FOR_THEM,
                            pulseState = ContextPulseState.WAITING,
                            statusText = ContextMicroCopy.OBSERVING,
                        )
                    }
                }

                uiDirty = false
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private suspend fun runTurnInference(snap: WhatsAppThreadSnapshot) {
        updateOverlay {
            it.copy(
                stage = ContextEngineStage.THINKING,
                pulseState = ContextPulseState.THINKING,
                statusText = ContextMicroCopy.OBSERVING,
            )
        }
        val result = apiClient.whatsAppTurn(
            sessionId = sessionId,
            styleProfile = activeStyleProfile,
            relationshipProfile = activeRelationshipProfile,
            relationshipTone = activeTone.wireValue,
            goal = activeGoal,
            contactName = lockedContactName,
            mode = activeMode,
            transcript = snap.messages,
            turnsUsed = turnsUsed,
        )

        when (result) {
            is ContextTurnResult.QuotaExceeded -> {
                repository.applyQuotaUpdate(
                    sessionsUsed = result.sessionsUsed,
                    sessionsLimit = result.sessionsLimit,
                    resetsAt = result.resetsAt,
                )
                pauseForUser(result.message, triggerHaptic = true)
            }
            is ContextTurnResult.Failure -> {
                pauseForUser(result.message, triggerHaptic = false)
            }
            is ContextTurnResult.Success -> {
                val d = result.decision
                repository.applyQuotaUpdate(d.sessionsUsed, d.sessionsLimit, d.maxTurnsPerSession)
                when (d.decision) {
                    "wait" -> {
                        lastHandledThemFingerprint = snap.latestThemFingerprint
                        updateOverlay {
                            it.copy(
                                stage = ContextEngineStage.WAITING_FOR_THEM,
                                pulseState = ContextPulseState.WAITING,
                                statusText = d.reason.ifBlank { ContextMicroCopy.OBSERVING },
                            )
                        }
                    }
                    "pause_for_user" -> {
                        lastHandledThemFingerprint = snap.latestThemFingerprint
                        pauseForUser(
                            reason = ContextMicroCopy.safetyPause(d.safetyFlag, d.reason),
                            safetyFlag = d.safetyFlag,
                            triggerHaptic = true,
                        )
                    }
                    "done" -> {
                        if (d.messages.isNotEmpty()) {
                            sendBurstMessagesSafely(d.messages, expectedThemFingerprint = snap.latestThemFingerprint)
                        }
                        lastHandledThemFingerprint = snap.latestThemFingerprint
                        updateOverlay {
                            it.copy(
                                stage = ContextEngineStage.COMPLETED,
                                pulseState = ContextPulseState.COMPLETED,
                                statusText = ContextMicroCopy.FINISHED,
                            )
                        }
                        delay(1600L)
                        stop(logReceipt = true)
                    }
                    "reply" -> {
                        if (activeMode == ContextMode.WHISPER) {
                            pendingDraftMessages = d.messages
                            pendingDraftFingerprint = snap.latestThemFingerprint
                            updateOverlay {
                                it.copy(
                                    stage = ContextEngineStage.DRAFT_READY,
                                    pulseState = ContextPulseState.DRAFTING,
                                    statusText = ContextMicroCopy.DRAFT_READY,
                                    draftMessages = d.messages,
                                    isEditingDraft = false,
                                )
                            }
                        } else {
                            // Stand-In mode: deliberate human pacing delay (2000–3500ms) + re-check before sending.
                            updateOverlay {
                                it.copy(
                                    stage = ContextEngineStage.SENDING,
                                    pulseState = ContextPulseState.THINKING,
                                    statusText = ContextMicroCopy.SENDING,
                                )
                            }
                            delay((2000L..3500L).random())
                            if (didNewIncomingArrive(snap.latestThemFingerprint)) {
                                // Cancel send and let the burst finish naturally.
                                debounceQuietStartedAtMs = System.currentTimeMillis()
                                updateOverlay {
                                    it.copy(
                                        stage = ContextEngineStage.DEBOUNCING_BURST,
                                        pulseState = ContextPulseState.DEBOUNCING_BURST,
                                        statusText = ContextMicroCopy.BURST_WAIT,
                                    )
                                }
                                return
                            }
                            val ok = sendBurstMessagesSafely(d.messages, expectedThemFingerprint = snap.latestThemFingerprint)
                            if (ok) {
                                lastHandledThemFingerprint = snap.latestThemFingerprint
                                updateOverlay {
                                    it.copy(
                                        stage = ContextEngineStage.WAITING_FOR_THEM,
                                        pulseState = ContextPulseState.WAITING,
                                        statusText = ContextMicroCopy.OBSERVING,
                                        repliesSent = repliesSent,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Hardened WhatsApp send primitive:
     * 1. Verifies currentHeaderContactName == lockedContactName before ACTION_SET_TEXT.
     * 2. Waits 180ms for bottom-right button to morph from "Voice message" to "Send".
     * 3. Re-verifies lockedContactName AND asserts button explicitly indicates "Send" (NEVER mic/voice!).
     * 4. For 2-part burst replies, pauses 1200ms between parts and re-verifies contact lock + no new THEM message.
     * 5. Calls POST /context/whatsapp/confirm-sent after confirmed send so session charges ONCE idempotently.
     */
    private suspend fun sendBurstMessagesSafely(
        messages: List<String>,
        expectedThemFingerprint: String,
    ): Boolean {
        val parts = messages.map { it.trim() }.filter { it.isNotBlank() }.take(2)
        if (parts.isEmpty()) return false
        var sentAtLeastOne = false

        isInjectingComposerText = true
        try {
            for ((index, part) in parts.withIndex()) {
                if (index > 0) {
                    delay(INTER_BURST_DELAY_MS)
                    if (didNewIncomingArrive(expectedThemFingerprint)) {
                        debounceQuietStartedAtMs = System.currentTimeMillis()
                        updateOverlay {
                            it.copy(
                                stage = ContextEngineStage.DEBOUNCING_BURST,
                                pulseState = ContextPulseState.DEBOUNCING_BURST,
                                statusText = ContextMicroCopy.BURST_WAIT,
                            )
                        }
                        return sentAtLeastOne
                    }
                }

                val svc = accessibilityService ?: run {
                    pauseForUser("Accessibility unavailable.", triggerHaptic = false)
                    return false
                }
                val rootPre = svc.rootInActiveWindow ?: return false
                val dm = svc.resources.displayMetrics
                val headerPre = WhatsAppChatParser.readLiveContactHeader(rootPre, dm.heightPixels)
                if (lockedContactName.isNotBlank() && !headerPre.equals(lockedContactName, ignoreCase = true)) {
                    pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false)
                    return false
                }

                val composer = WhatsAppChatParser.findComposerEditable(rootPre, dm.heightPixels) ?: run {
                    pauseForUser("Couldn't find message box.", triggerHaptic = false)
                    return false
                }
                val composerRect = Rect().also { composer.getBoundsInScreen(it) }
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, part)
                }
                val setOk = composer.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (!setOk) {
                    pauseForUser("Couldn't type reply.", triggerHaptic = false)
                    return false
                }

                // Wait 180ms for WhatsApp's bottom-right button to morph from "Voice message" to "Send".
                delay(SEND_MORPH_DELAY_MS)

                val rootPost = svc.rootInActiveWindow ?: return false
                val headerPost = WhatsAppChatParser.readLiveContactHeader(rootPost, dm.heightPixels)
                if (lockedContactName.isNotBlank() && !headerPost.equals(lockedContactName, ignoreCase = true)) {
                    pauseForUser(ContextMicroCopy.USER_TOOK_OVER, triggerHaptic = false)
                    return false
                }

                val sendBtn = WhatsAppChatParser.findVerifiedSendButton(
                    root = rootPost,
                    screenWidthPx = dm.widthPixels,
                    screenHeightPx = dm.heightPixels,
                    composerTopPx = composerRect.top,
                )
                if (sendBtn == null) {
                    // CRITICAL: never tap an unverified button (could be Voice message mic!).
                    pauseForUser("Send button not ready — tap Send manually.", triggerHaptic = true)
                    return false
                }
                val clicked = sendBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (!clicked) {
                    pauseForUser("Couldn't tap Send.", triggerHaptic = false)
                    return false
                }
                sentAtLeastOne = true
                repliesSent++
            }
        } finally {
            delay(120L)
            isInjectingComposerText = false
        }

        if (sentAtLeastOne) {
            turnsUsed++
            val confirmRes = apiClient.confirmSent(
                sessionId = sessionId,
                contactName = lockedContactName,
                goal = activeGoal,
                mode = activeMode,
            )
            confirmRes.onSuccess { resp ->
                repository.applyQuotaUpdate(
                    sessionsUsed = resp.sessionsUsed,
                    sessionsLimit = resp.sessionsLimit,
                    maxTurnsPerSession = resp.maxTurnsPerSession,
                    resetsAt = resp.resetsAt,
                    tier = resp.tier,
                )
            }
            if (taskLogId > 0L) {
                taskLogSink.recordStep(
                    taskId = taskLogId,
                    step = turnsUsed,
                    packageName = "com.whatsapp",
                    shortLabel = "Replied to $lockedContactName",
                    thought = parts.joinToString(" / "),
                    action = "context_send",
                    result = "Sent",
                    provider = "Mimore Context",
                )
            }
        }
        return sentAtLeastOne
    }

    private fun didNewIncomingArrive(previousFingerprint: String): Boolean {
        val svc = accessibilityService ?: return false
        val root = svc.rootInActiveWindow ?: return false
        val dm = svc.resources.displayMetrics
        val snap = WhatsAppChatParser.parseLive(svc, root, dm.widthPixels, dm.heightPixels)
        return snap.latestSpeaker == "THEM" &&
            snap.latestThemFingerprint.isNotBlank() &&
            snap.latestThemFingerprint != previousFingerprint
    }

    private fun pauseForUser(reason: String, safetyFlag: String? = null, triggerHaptic: Boolean) {
        if (triggerHaptic) emitSubtleHaptic()
        updateOverlay {
            it.copy(
                stage = ContextEngineStage.PAUSED_FOR_USER,
                pulseState = ContextPulseState.PAUSED_FOR_USER,
                statusText = reason.ifBlank { "Your turn — needs your take." },
                pauseReason = reason,
                safetyFlag = safetyFlag,
                isPaused = true,
                draftMessages = emptyList(),
                isEditingDraft = false,
            )
        }
    }

    private fun emitSubtleHaptic() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun updateOverlay(transform: (ContextOverlaySnapshot) -> ContextOverlaySnapshot) {
        val next = transform(_state.value)
        _state.value = next
        overlayManager.render(next)
    }

    companion object {
        private const val POLL_INTERVAL_MS = 1200L
        private const val BURST_QUIET_WINDOW_MS = 6000L
        private const val SEND_MORPH_DELAY_MS = 180L
        private const val INTER_BURST_DELAY_MS = 1200L
        private const val DOUBLE_TAP_KILL_MS = 450L
    }
}
