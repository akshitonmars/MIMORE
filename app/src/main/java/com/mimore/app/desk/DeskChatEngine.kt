package com.mimore.app.desk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.DeskMessageEntity
import com.mimore.app.data.prefs.SecurePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Server-side Desk orchestrator powered by Steel.dev + multi-wave Deep Research SSE streaming.
 * Supports Quick (~20-30s) and Deep (2-3+ min) task modes, single-window continuation grouping,
 * clean auto-generated thread titles, follow-ups, regenerate, and edit-and-resend branching.
 */
@Singleton
class DeskChatEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SessionManager,
    private val securePreferences: SecurePreferences,
    private val deskRepository: DeskRepository,
    private val deskApiClient: DeskApiClient,
    private val museApiClient: com.mimore.app.muse.MuseApiClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val frameSeq = AtomicLong(0L)
    private val activeRunId = AtomicLong(0L)

    private val _activeThreadId = MutableStateFlow<Long?>(null)
    val activeThreadId: StateFlow<Long?> = _activeThreadId.asStateFlow()

    private val _isTurnRunning = MutableStateFlow(false)
    val isTurnRunning: StateFlow<Boolean> = _isTurnRunning.asStateFlow()

    private val _activeTurnStartedAtMs = MutableStateFlow(0L)
    val activeTurnStartedAtMs: StateFlow<Long> = _activeTurnStartedAtMs.asStateFlow()

    private val _taskMode = MutableStateFlow(
        DeskTaskMode.fromWire(securePreferences.currentConfig().deskTaskMode),
    )
    val taskMode: StateFlow<DeskTaskMode> = _taskMode.asStateFlow()

    // In-memory latest live frame keyed by assistant message ID.
    private val _liveFrames = MutableStateFlow<Map<Long, DeskLiveFrame>>(emptyMap())
    val liveFrames: StateFlow<Map<Long, DeskLiveFrame>> = _liveFrames.asStateFlow()

    // In-memory live Steel.dev WebRTC sessions keyed by assistant message ID.
    private val _liveSessions = MutableStateFlow<Map<Long, DeskLiveSession>>(emptyMap())
    val liveSessions: StateFlow<Map<Long, DeskLiveSession>> = _liveSessions.asStateFlow()

    // Currently expanded interactive "Take control" session (messageId to session).
    private val _activeControlSession = MutableStateFlow<Pair<Long, DeskLiveSession>?>(null)
    val activeControlSession: StateFlow<Pair<Long, DeskLiveSession>?> = _activeControlSession.asStateFlow()

    // Active Cloudflare / bot-check handoff notices keyed by assistant message ID.
    private val _activeChallenges = MutableStateFlow<Map<Long, DeskChallengeNotice>>(emptyMap())
    val activeChallenges: StateFlow<Map<Long, DeskChallengeNotice>> = _activeChallenges.asStateFlow()

    // Active tool write-action approval cards keyed by assistant message ID.
    private val _activeApprovals = MutableStateFlow<Map<Long, com.mimore.app.muse.DeskApprovalCard>>(emptyMap())
    val activeApprovals: StateFlow<Map<Long, com.mimore.app.muse.DeskApprovalCard>> = _activeApprovals.asStateFlow()

    // In-memory gallery of captured live frames per assistant message (for screenshot carousel).
    private val _messageFrames = MutableStateFlow<Map<Long, List<DeskLiveFrame>>>(emptyMap())
    val messageFrames: StateFlow<Map<Long, List<DeskLiveFrame>>> = _messageFrames.asStateFlow()

    // In-memory compact thumbnail map keyed by normalized URL (for the (n) Visited Pages sheet).
    private val _tabThumbnails = MutableStateFlow<Map<String, String>>(emptyMap())
    val tabThumbnails: StateFlow<Map<String, String>> = _tabThumbnails.asStateFlow()

    private val _activeThreadTabs = MutableStateFlow<List<DeskVisitedTab>>(emptyList())
    val activeThreadTabs: StateFlow<List<DeskVisitedTab>> = _activeThreadTabs.asStateFlow()

    private var activeJob: Job? = null
    @Volatile
    private var activeCall: Call? = null
    @Volatile
    private var activeAssistantSnapshot: DeskMessageEntity? = null
    @Volatile
    private var activeThreadIdForStop: Long = -1L
    @Volatile
    private var activeRunUid: String = ""
    @Volatile
    private var activeRunStartMs: Long = 0L
    @Volatile
    private var activeStepsSnapshot: List<DeskStepRecord> = emptyList()
    @Volatile
    private var activeLatestFrameSnapshot: DeskLiveFrame? = null
    @Volatile
    private var activeLiveSessionId: String = ""
    @Volatile
    private var activeJobId: String = ""

    init {
        sessionManager.registerStopWorkHook {
            stopActiveTurn()
        }
        sessionManager.registerClearStateHook {
            stopActiveTurn()
            _activeThreadId.value = null
            _liveFrames.value = emptyMap()
            _liveSessions.value = emptyMap()
            _activeControlSession.value = null
            _activeChallenges.value = emptyMap()
            _activeApprovals.value = emptyMap()
            _messageFrames.value = emptyMap()
            _tabThumbnails.value = emptyMap()
            _activeThreadTabs.value = emptyList()
        }
    }

    fun decideApproval(messageId: Long, approvalId: String, decision: String) {
        val norm = if (decision.equals("approve", ignoreCase = true)) "approve" else "cancel"
        _activeApprovals.update { map ->
            val existing = map[messageId] ?: return@update map
            map + (messageId to existing.copy(status = if (norm == "approve") "approved" else "cancelled"))
        }
        scope.launch(Dispatchers.IO) {
            runCatching { museApiClient.decideApproval(approvalId, norm) }
        }
    }

    fun recordLocalIntentTurn(userPrompt: String, replyMarkdown: String) {
        val uid = sessionManager.currentUid ?: return
        scope.launch {
            val threadId = _activeThreadId.value?.takeIf { it > 0L }
                ?: deskRepository.createThread(title = cleanInitialTitle(userPrompt, null))?.id?.also {
                    _activeThreadId.value = it
                }
                ?: return@launch
            deskRepository.insertMessage(
                DeskMessageEntity(
                    ownerUid = uid,
                    threadId = threadId,
                    role = "user",
                    content = userPrompt.trim(),
                    taskMode = "quick",
                ),
            )
            deskRepository.insertMessage(
                DeskMessageEntity(
                    ownerUid = uid,
                    threadId = threadId,
                    role = "assistant",
                    content = replyMarkdown,
                    isRunning = false,
                    statusLine = "Done",
                    taskMode = "quick",
                ),
            )
        }
    }

    fun pauseSessionForControl(assistantMessageId: Long) {
        val session = _liveSessions.value[assistantMessageId] ?: return
        val pausedSession = session.copy(isPausedByUser = true)
        _activeChallenges.update { it - assistantMessageId }
        _liveSessions.update { it + (assistantMessageId to pausedSession) }
        _activeControlSession.value = assistantMessageId to pausedSession
        scope.launch(Dispatchers.IO) {
            deskApiClient.controlSession(session.sessionId, "pause")
        }
    }

    /**
     * Resumes the EXISTING open SSE stream directly from the page the user left it on.
     * NEVER fires a new POST /desk/chat/stream request.
     */
    fun resumeSessionFromControl(assistantMessageId: Long) {
        val session = _liveSessions.value[assistantMessageId]
            ?: _activeControlSession.value?.takeIf { it.first == assistantMessageId }?.second
            ?: run {
                _activeControlSession.value = null
                return
            }
        val resumedSession = session.copy(isPausedByUser = false)
        _activeChallenges.update { it - assistantMessageId }
        _activeControlSession.value = null
        _liveSessions.update { it + (assistantMessageId to resumedSession) }
        scope.launch(Dispatchers.IO) {
            deskApiClient.controlSession(session.sessionId, "resume")
        }
    }

    fun releaseActiveLiveSessionAsync(sessionId: String) {
        val clean = sessionId.trim()
        if (clean.isEmpty()) return
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { deskApiClient.controlSession(clean, "release") }
        }
    }

    fun onDeskScreenDisposed() {
        if (activeLiveSessionId.isNotBlank() || _liveSessions.value.isNotEmpty()) {
            stopActiveTurn()
        }
    }

    fun setTaskMode(mode: DeskTaskMode) {
        _taskMode.value = mode
        securePreferences.updateConfig { it.copy(deskTaskMode = mode.wire) }
    }

    fun selectThread(threadId: Long?) {
        stopActiveTurn()
        _activeThreadId.value = threadId
        _activeThreadTabs.value = emptyList()
        val uid = sessionManager.currentUid
        if (uid != null && threadId != null && threadId > 0L) {
            scope.launch {
                val thread = deskRepository.getThread(uid, threadId)
                if (_activeThreadId.value == threadId && sessionManager.isCurrentRequestUid(uid)) {
                    _activeThreadTabs.value = thread?.let { deskRepository.decodeTabs(it.tabsJson) }.orEmpty()
                }
            }
        }
    }

    fun startFreshThread() {
        stopActiveTurn()
        _activeThreadId.value = null
        _activeThreadTabs.value = emptyList()
    }

    fun stopActiveTurn() {
        // Bump run ID immediately so any buffered/late SSE chunks from the cancelled run are dropped.
        activeRunId.incrementAndGet()
        val callToCancel = activeCall
        val jobToCancel = activeJob
        val msgSnapshot = activeAssistantSnapshot
        val threadIdSnap = activeThreadIdForStop.takeIf { it > 0L } ?: (_activeThreadId.value ?: -1L)
        val uidSnap = activeRunUid.ifBlank { sessionManager.currentUid.orEmpty() }
        val startedMsSnap = activeRunStartMs
        val stepsSnap = activeStepsSnapshot
        val frameSnap = activeLatestFrameSnapshot
        val liveSessionToRelease = activeLiveSessionId
        val jobIdToStop = activeJobId

        activeCall = null
        activeJob = null
        activeAssistantSnapshot = null
        activeThreadIdForStop = -1L
        activeRunUid = ""
        activeRunStartMs = 0L
        activeStepsSnapshot = emptyList()
        activeLatestFrameSnapshot = null
        activeLiveSessionId = ""
        activeJobId = ""

        // Optimistically unlock composer, destroy live WebViews, and reset running state on this exact frame.
        _isTurnRunning.value = false
        _activeTurnStartedAtMs.value = 0L
        _liveSessions.value = emptyMap()
        _activeControlSession.value = null
        _activeChallenges.value = emptyMap()
        _activeApprovals.value = emptyMap()

        jobToCancel?.cancel()
        if (jobIdToStop.isNotBlank() || threadIdSnap > 0L) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    museApiClient.stopDeskJob(
                        jobId = jobIdToStop,
                        threadId = if (threadIdSnap > 0L) threadIdSnap.toString() else "",
                    )
                }
            }
        }
        if (liveSessionToRelease.isNotBlank()) {
            releaseActiveLiveSessionAsync(liveSessionToRelease)
        }
        if (callToCancel != null) {
            // Dedicated IO scope ensures cancellation dispatches immediately without waiting on Main.
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { callToCancel.cancel() }
            }
        }

        // Sweep ALL running messages in the active thread to "Stopped" (recovers from races or restarts too).
        if (uidSnap.isNotBlank() && threadIdSnap > 0L) {
            scope.launch {
                val thumb = frameSnap?.screenshotBase64?.let { encodeCompactThumbnail(it) }
                runCatching {
                    val runningMsgs = deskRepository.getMessages(uidSnap, threadIdSnap).filter { it.isRunning }
                    val targets = if (runningMsgs.isNotEmpty()) {
                        runningMsgs
                    } else if (msgSnapshot != null && msgSnapshot.isRunning) {
                        listOf(msgSnapshot)
                    } else {
                        emptyList()
                    }
                    targets.forEach { msg ->
                        val baseStart = if (startedMsSnap > 0L) startedMsSnap else msg.createdAt
                        val elapsed = (System.currentTimeMillis() - baseStart).coerceAtLeast(msg.elapsedMs)
                        deskRepository.updateMessage(
                            msg.copy(
                                isRunning = false,
                                statusLine = "Stopped",
                                elapsedMs = elapsed,
                                stepsJson = if (stepsSnap.isNotEmpty()) deskRepository.encodeSteps(stepsSnap) else msg.stepsJson,
                                lastFrameBase64 = thumb ?: msg.lastFrameBase64,
                                lastFrameUrl = frameSnap?.url.orEmpty().ifBlank { msg.lastFrameUrl },
                                lastFrameTitle = frameSnap?.title.orEmpty().ifBlank { msg.lastFrameTitle },
                            ),
                        )
                    }
                    deskRepository.getThread(uidSnap, threadIdSnap)?.let { th ->
                        if (th.status == "RUNNING") {
                            deskRepository.updateThread(th.copy(status = "STOPPED"))
                        }
                    }
                }
            }
        } else if (msgSnapshot != null && msgSnapshot.isRunning) {
            scope.launch {
                runCatching {
                    deskRepository.updateMessage(msgSnapshot.copy(isRunning = false, statusLine = "Stopped"))
                }
            }
        }
    }

    fun sendUserPrompt(
        rawPrompt: String,
        seedUrl: String? = null,
        overrideMode: DeskTaskMode? = null,
        images: List<DeskAttachedImageWire> = emptyList(),
    ) {
        val text = rawPrompt.trim()
        if (text.isEmpty() && seedUrl.isNullOrBlank() && images.isEmpty()) return
        val uid = sessionManager.currentUid ?: return
        val chosenMode = overrideMode ?: _taskMode.value
        val existingId = _activeThreadId.value
        val isContinuation = existingId != null && existingId > 0L
        launchTurn(
            uid = uid,
            text = text,
            seedUrl = seedUrl,
            images = images,
            mode = chosenMode,
            existingThreadId = existingId,
            isContinuation = isContinuation,
            skipUserInsert = false,
        )
    }

    fun regenerateAssistantMessage(messageId: Long, forceMode: DeskTaskMode? = null) {
        val uid = sessionManager.currentUid ?: return
        val threadId = _activeThreadId.value ?: return
        scope.launch {
            val msgs = deskRepository.getMessages(uid, threadId)
            val idx = msgs.indexOfFirst { it.id == messageId }
            if (idx < 0) return@launch
            val userMsg = msgs.subList(0, idx).lastOrNull { it.role == "user" } ?: return@launch
            val savedImages = deskRepository.decodeAttachedImages(userMsg.attachedImagesJson)
            val mode = forceMode ?: _taskMode.value
            stopActiveTurn()
            deskRepository.deleteMessagesFrom(uid, threadId, messageId)
            launchTurn(
                uid = uid,
                text = userMsg.content,
                seedUrl = null,
                images = savedImages,
                mode = mode,
                existingThreadId = threadId,
                isContinuation = true,
                skipUserInsert = true,
            )
        }
    }

    fun editAndResendUserMessage(
        messageId: Long,
        newPrompt: String,
        images: List<DeskAttachedImageWire> = emptyList(),
    ) {
        val cleaned = newPrompt.trim()
        if (cleaned.isEmpty() && images.isEmpty()) return
        val uid = sessionManager.currentUid ?: return
        val threadId = _activeThreadId.value ?: return
        scope.launch {
            stopActiveTurn()
            deskRepository.deleteMessagesFrom(uid, threadId, messageId)
            launchTurn(
                uid = uid,
                text = cleaned,
                seedUrl = null,
                images = images,
                mode = _taskMode.value,
                existingThreadId = threadId,
                isContinuation = true,
                skipUserInsert = false,
            )
        }
    }

    private fun launchTurn(
        uid: String,
        text: String,
        seedUrl: String?,
        images: List<DeskAttachedImageWire>,
        mode: DeskTaskMode,
        existingThreadId: Long?,
        isContinuation: Boolean,
        skipUserInsert: Boolean,
    ) {
        stopActiveTurn()
        val myRunId = activeRunId.incrementAndGet()
        val startedAtMs = System.currentTimeMillis()
        activeRunUid = uid
        activeRunStartMs = startedAtMs
        _isTurnRunning.value = true
        _activeTurnStartedAtMs.value = startedAtMs

        activeJob = scope.launch {
            var assistantMsg: DeskMessageEntity? = null
            var threadId = existingThreadId
            val steps = mutableListOf<DeskStepRecord>()
            var latestFrame: DeskLiveFrame? = null
            var latestTabs: List<DeskVisitedTab> = _activeThreadTabs.value
            var receivedDone = false
            var handoffOccurred = false
            var handoffReason: String? = null
            var handoffUrl: String? = null
            var wasFreshThread = false
            fun isStaleRun(): Boolean = activeRunId.get() != myRunId || !sessionManager.isCurrentRequestUid(uid)

            try {
                if (threadId == null || threadId <= 0L) {
                    wasFreshThread = true
                    val initialTitle = cleanInitialTitle(text, seedUrl)
                    val created = deskRepository.createThread(title = initialTitle) ?: return@launch
                    if (isStaleRun()) return@launch
                    threadId = created.id
                    _activeThreadId.value = threadId
                    _activeThreadTabs.value = emptyList()
                    latestTabs = emptyList()
                    deskRepository.updateThread(created.copy(lastMode = mode.wire))
                } else {
                    val existingThread = deskRepository.getThread(uid, threadId)
                    if (isStaleRun()) return@launch
                    if (existingThread != null) {
                        latestTabs = deskRepository.decodeTabs(existingThread.tabsJson)
                        _activeThreadTabs.value = latestTabs
                        deskRepository.updateThread(
                            existingThread.copy(status = "RUNNING", lastMode = mode.wire),
                        )
                    }
                }

                val resolvedThreadId: Long = threadId
                activeThreadIdForStop = resolvedThreadId

                if (!skipUserInsert) {
                    // Store compact JPEG thumbnails (<= ~50KB each) so sent bubbles always display real image previews safely
                    val persistedImages = images.take(3).mapNotNull { img ->
                        val compact = encodeCompactThumbnail(img.dataBase64, targetWidth = 420, maxBytes = 52_000)
                        if (compact != null) img.copy(dataBase64 = compact, mimeType = "image/jpeg") else null
                    }
                    if (isStaleRun()) return@launch
                    deskRepository.insertMessage(
                        DeskMessageEntity(
                            ownerUid = uid,
                            threadId = resolvedThreadId,
                            role = "user",
                            content = text.ifBlank {
                                if (images.isNotEmpty()) "What is in this image?"
                                else "Open ${seedUrl.orEmpty()}"
                            },
                            taskMode = mode.wire,
                            attachedImagesJson = deskRepository.encodeAttachedImages(persistedImages),
                        ),
                    )
                }

                if (isStaleRun()) return@launch
                assistantMsg = deskRepository.insertMessage(
                    DeskMessageEntity(
                        ownerUid = uid,
                        threadId = resolvedThreadId,
                        role = "assistant",
                        content = "",
                        isRunning = true,
                        statusLine = if (images.isNotEmpty()) {
                            if (images.size == 1) "Looking at your image" else "Looking at your images"
                        } else {
                            "Thinking"
                        },
                        taskMode = mode.wire,
                    ),
                )
                activeAssistantSnapshot = assistantMsg
                val assistantId = assistantMsg.id
                val turnId = UUID.randomUUID().toString()

                val dbMsgs = deskRepository.getMessages(uid, resolvedThreadId)
                    .filter { it.id != assistantId && (it.role == "user" || it.role == "assistant") }
                    .map { DeskChatMessageWire(role = it.role, content = it.content) }

                val streamRes = deskApiClient.streamChat(
                    threadId = resolvedThreadId,
                    turnId = turnId,
                    messages = dbMsgs,
                    existingTabs = latestTabs,
                    seedUrl = seedUrl?.takeIf { it.startsWith("http", ignoreCase = true) },
                    images = images,
                    taskMode = mode,
                    isContinuation = isContinuation,
                    onCallCreated = { call ->
                        if (activeRunId.get() != myRunId) {
                            runCatching { call.cancel() }
                        } else {
                            activeCall = call
                        }
                    },
                    onEvent = { event ->
                        if (isStaleRun()) throw CancellationException("Superseded")
                        when (event) {
                            is DeskStreamEvent.Job -> {
                                if (event.jobId.isNotBlank()) {
                                    activeJobId = event.jobId
                                }
                            }
                            is DeskStreamEvent.ApprovalRequired -> {
                                _activeApprovals.update { it + (assistantId to event.card) }
                            }
                            is DeskStreamEvent.Step -> {
                                val label = event.statusText.trim().trimEnd('…')
                                // Clear any stale challenge banner when Desk moves on to a new page/step.
                                if (!label.contains("verification", ignoreCase = true)) {
                                    _activeChallenges.update { it - assistantId }
                                }
                                if (label.isNotEmpty()) {
                                    if (steps.lastOrNull()?.label != label) {
                                        steps.add(DeskStepRecord(label = label, url = event.url))
                                    }
                                    activeStepsSnapshot = steps.toList()
                                    val updated = assistantMsg!!.copy(
                                        statusLine = formatActiveHeader(label),
                                        stepsJson = deskRepository.encodeSteps(steps),
                                    )
                                    assistantMsg = updated
                                    activeAssistantSnapshot = updated
                                    deskRepository.updateMessage(updated)
                                }
                            }
                            is DeskStreamEvent.LiveSession -> {
                                val session = DeskLiveSession(
                                    sessionId = event.sessionId,
                                    viewOnlyUrl = event.viewOnlyUrl,
                                    interactiveUrl = event.interactiveUrl,
                                )
                                activeLiveSessionId = event.sessionId
                                _liveSessions.update { it + (assistantId to session) }
                            }
                            is DeskStreamEvent.ChallengeDetected -> {
                                _activeChallenges.update {
                                    it + (
                                        assistantId to DeskChallengeNotice(
                                            sessionId = event.sessionId,
                                            domain = event.domain,
                                            url = event.url,
                                            message = event.message,
                                            windowMs = event.windowMs,
                                        )
                                    )
                                }
                            }
                            is DeskStreamEvent.Frame -> {
                                if (event.screenshotBase64.isNotBlank()) {
                                    val live = DeskLiveFrame(
                                        url = event.url,
                                        title = event.title,
                                        screenshotBase64 = event.screenshotBase64,
                                        seq = frameSeq.incrementAndGet(),
                                    )
                                    latestFrame = live
                                    activeLatestFrameSnapshot = live
                                    _liveFrames.update { it + (assistantId to live) }
                                    _messageFrames.update { map ->
                                        val existing = map[assistantId].orEmpty()
                                        val deduped = existing.filterNot {
                                            it.url.equals(live.url, ignoreCase = true) && live.url.isNotBlank()
                                        }
                                        map + (assistantId to (deduped + live).takeLast(12))
                                    }
                                    val normKey = event.url.substringBefore('#').lowercase()
                                    if (normKey.startsWith("http")) {
                                        val compact = encodeCompactThumbnail(event.screenshotBase64, targetWidth = 320, maxBytes = 40_000)
                                        if (compact != null && !isStaleRun()) {
                                            _tabThumbnails.update { it + (normKey to compact) }
                                        }
                                    }
                                }
                            }
                            is DeskStreamEvent.TabUpdate -> {
                                latestTabs = event.tabs
                                _activeThreadTabs.value = event.tabs
                                deskRepository.updateThreadTabs(uid, resolvedThreadId, event.tabs)
                            }
                            is DeskStreamEvent.Handoff -> {
                                handoffOccurred = true
                                handoffReason = event.reason
                                handoffUrl = event.url
                                val matchingSession = _liveSessions.value[assistantId]
                                if (matchingSession != null && (event.sessionId.isBlank() || event.sessionId == matchingSession.sessionId)) {
                                    val paused = matchingSession.copy(isPausedByUser = true)
                                    _liveSessions.update { it + (assistantId to paused) }
                                    _activeControlSession.value = assistantId to paused
                                }
                                val updated = assistantMsg!!.copy(
                                    pauseReason = event.reason,
                                    handoffUrl = event.url,
                                    statusLine = if (matchingSession != null) "Waiting for you in live view" else "Needs your browser",
                                    stepsJson = deskRepository.encodeSteps(steps),
                                )
                                assistantMsg = updated
                                activeAssistantSnapshot = updated
                                deskRepository.updateMessage(updated)
                            }
                            is DeskStreamEvent.Done -> {
                                receivedDone = true
                                // Tear down live WebView immediately once the turn finishes so no background WebRTC stays open.
                                _liveSessions.update { it - assistantId }
                                _activeChallenges.update { it - assistantId }
                                if (_activeControlSession.value?.first == assistantId) {
                                    _activeControlSession.value = null
                                }
                                activeLiveSessionId = ""
                                val finalSteps = if (event.stepsSummary.isNotEmpty()) event.stepsSummary else steps
                                val finalHandoffUrl = event.handoff?.url?.takeIf { it.isNotBlank() } ?: handoffUrl
                                val finalHandoffReason = event.handoff?.reason?.takeIf { it.isNotBlank() } ?: handoffReason
                                val isHandoff = handoffOccurred || finalHandoffUrl != null
                                val finalReply = event.replyMarkdown.ifBlank {
                                    if (isHandoff) {
                                        "${finalHandoffReason ?: "Needs your browser."} Tap \"Open in browser\" to continue directly."
                                    } else {
                                        "Done."
                                    }
                                }
                                val thumb = latestFrame?.screenshotBase64?.let { encodeCompactThumbnail(it) }
                                val elapsed = if (event.elapsedMs > 0L) event.elapsedMs else (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1000L)
                                val sourcesTotal = maxOf(event.sourcesCount, event.sources.size, latestTabs.size)
                                val liveCount = maxOf(
                                    event.livePagesCount,
                                    _messageFrames.value[assistantId]?.size ?: 0,
                                )
                                val headerLine = buildCompletedHeader(
                                    sourcesCount = sourcesTotal,
                                    elapsedMs = elapsed,
                                    stepCount = finalSteps.size,
                                    isHandoff = isHandoff,
                                    isError = event.error,
                                )

                                if (isStaleRun()) throw CancellationException("Superseded")
                                val updated = assistantMsg!!.copy(
                                    content = finalReply,
                                    isRunning = false,
                                    statusLine = headerLine,
                                    stepsJson = deskRepository.encodeSteps(finalSteps),
                                    sourcesJson = deskRepository.encodeSources(event.sources),
                                    followUpsJson = deskRepository.encodeFollowUps(event.followUps),
                                    taskMode = event.taskMode.ifBlank { mode.wire },
                                    elapsedMs = elapsed,
                                    sourcesCount = sourcesTotal,
                                    livePagesCount = liveCount,
                                    pauseReason = finalHandoffReason,
                                    handoffUrl = finalHandoffUrl,
                                    lastFrameBase64 = thumb ?: assistantMsg!!.lastFrameBase64,
                                    lastFrameUrl = latestFrame?.url.orEmpty().ifBlank { assistantMsg!!.lastFrameUrl },
                                    lastFrameTitle = latestFrame?.title.orEmpty().ifBlank { assistantMsg!!.lastFrameTitle },
                                )
                                assistantMsg = updated
                                activeAssistantSnapshot = null
                                deskRepository.updateMessage(updated)

                                deskRepository.getThread(uid, resolvedThreadId)?.let { th ->
                                    val newTitle = if (wasFreshThread && !event.threadTitle.isNullOrBlank()) {
                                        event.threadTitle.trim().take(60)
                                    } else {
                                        th.title
                                    }
                                    deskRepository.updateThread(
                                        th.copy(
                                            title = newTitle,
                                            status = when {
                                                isHandoff -> "NEEDS_USER"
                                                event.error -> "FAILED"
                                                else -> "DONE"
                                            },
                                            summary = finalReply.take(140),
                                            stepCount = (th.stepCount + finalSteps.size).coerceAtLeast(1),
                                            turnsCount = th.turnsCount + 1,
                                            lastMode = event.taskMode.ifBlank { mode.wire },
                                            totalSourcesCount = maxOf(th.totalSourcesCount, sourcesTotal),
                                            tabsJson = deskRepository.encodeTabs(latestTabs),
                                        ),
                                    )
                                }

                                event.watch?.let { w ->
                                    if (w.url.startsWith("http", ignoreCase = true) && w.condition.isNotBlank()) {
                                        val task = deskRepository.createTask(
                                            type = DeskTaskType.WATCH,
                                            goal = w.condition,
                                            targetUrl = w.url,
                                            condition = w.condition,
                                            intervalMinutes = w.intervalMinutes.coerceAtLeast(15),
                                            status = DeskTaskStatus.WATCHING,
                                        )
                                        if (task != null) {
                                            DeskWatchWorker.schedulePeriodic(context, task)
                                            DeskWatchWorker.checkNow(context, task)
                                        }
                                    }
                                }
                            }
                        }
                    },
                )

                if (!receivedDone && !isStaleRun()) {
                    val errMsg = streamRes.exceptionOrNull()?.message ?: "Connection interrupted while browsing."
                    val thumb = latestFrame?.screenshotBase64?.let { encodeCompactThumbnail(it) }
                    val elapsed = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
                    val updated = assistantMsg!!.copy(
                        content = errMsg,
                        isRunning = false,
                        statusLine = "Stopped",
                        elapsedMs = elapsed,
                        stepsJson = deskRepository.encodeSteps(steps),
                        lastFrameBase64 = thumb ?: assistantMsg!!.lastFrameBase64,
                        lastFrameUrl = latestFrame?.url.orEmpty(),
                        lastFrameTitle = latestFrame?.title.orEmpty(),
                    )
                    assistantMsg = updated
                    deskRepository.updateMessage(updated)
                    deskRepository.getThread(uid, resolvedThreadId)?.let { th ->
                        deskRepository.updateThread(
                            th.copy(
                                status = "FAILED",
                                summary = errMsg.take(120),
                                stepCount = th.stepCount + steps.size,
                                tabsJson = deskRepository.encodeTabs(latestTabs),
                            ),
                        )
                    }
                }
            } catch (_: CancellationException) {
                val msg = assistantMsg
                if (msg != null && !receivedDone && activeRunId.get() == myRunId) {
                    val thumb = latestFrame?.screenshotBase64?.let { encodeCompactThumbnail(it) }
                    val elapsed = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
                    runCatching {
                        deskRepository.updateMessage(
                            msg.copy(
                                isRunning = false,
                                statusLine = "Stopped",
                                elapsedMs = elapsed,
                                stepsJson = deskRepository.encodeSteps(steps),
                                lastFrameBase64 = thumb ?: msg.lastFrameBase64,
                                lastFrameUrl = latestFrame?.url.orEmpty().ifBlank { msg.lastFrameUrl },
                                lastFrameTitle = latestFrame?.title.orEmpty().ifBlank { msg.lastFrameTitle },
                            ),
                        )
                    }
                }
            } finally {
                if (activeRunId.get() == myRunId) {
                    val straySession = activeLiveSessionId
                    activeCall = null
                    activeAssistantSnapshot = null
                    activeThreadIdForStop = -1L
                    activeRunUid = ""
                    activeRunStartMs = 0L
                    activeStepsSnapshot = emptyList()
                    activeLatestFrameSnapshot = null
                    activeLiveSessionId = ""
                    _liveSessions.value = emptyMap()
                    _activeControlSession.value = null
                    _activeChallenges.value = emptyMap()
                    _isTurnRunning.value = false
                    _activeTurnStartedAtMs.value = 0L
                    if (straySession.isNotBlank()) {
                        releaseActiveLiveSessionAsync(straySession)
                    }
                }
            }
        }
    }

    private fun cleanInitialTitle(text: String, seedUrl: String?): String {
        val raw = text.trim()
            .trim('"', '\'', '“', '”', '‘', '’')
            .ifBlank { DeskUrlHelper.extractDomain(seedUrl.orEmpty()) }
        val words = raw.split(Regex("""\s+""")).filter { it.isNotBlank() }
        return if (words.size <= 6) {
            raw.take(54)
        } else {
            words.take(6).joinToString(" ").take(54)
        }.ifBlank { "New Desk chat" }
    }

    private fun formatActiveHeader(label: String): String =
        label.trim().trimEnd('…').ifBlank { "Thinking" }

    private fun buildCompletedHeader(
        sourcesCount: Int,
        elapsedMs: Long,
        stepCount: Int,
        isHandoff: Boolean,
        isError: Boolean,
    ): String {
        if (isHandoff) return "Needs your browser"
        if (isError) return "Stopped"
        val parts = mutableListOf<String>()
        if (sourcesCount > 0) {
            parts.add("Read $sourcesCount ${if (sourcesCount == 1) "page" else "pages"}")
        } else if (stepCount > 1) {
            parts.add("Checked $stepCount steps")
        }
        val secs = (elapsedMs / 1000L).toInt()
        if (secs > 0) {
            parts.add(if (secs >= 60) "${secs / 60}m ${secs % 60}s" else "${secs}s")
        }
        return parts.joinToString(" · ").ifBlank { "Done" }
    }

    private suspend fun encodeCompactThumbnail(
        rawBase64: String,
        targetWidth: Int = 540,
        maxBytes: Int = 72_000,
    ): String? = withContext(Dispatchers.Default) {
        runCatching {
            val clean = rawBase64.substringAfter(',', rawBase64)
            val bytes = Base64.decode(clean, Base64.DEFAULT)
            if (bytes.isEmpty()) return@runCatching null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            var sampleSize = 1
            while (opts.outWidth / (sampleSize * 2) >= targetWidth) {
                sampleSize *= 2
            }
            val decoded = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sampleSize },
            ) ?: return@runCatching null
            val scaled = if (decoded.width > targetWidth) {
                val ratio = targetWidth.toFloat() / decoded.width.toFloat()
                val h = (decoded.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetWidth, h, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 58, out)
            scaled.recycle()
            val thumbBytes = out.toByteArray()
            if (thumbBytes.size > maxBytes) null
            else Base64.encodeToString(thumbBytes, Base64.NO_WRAP)
        }.getOrNull()
    }
}
