package com.mimore.app.desk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.DeskMessageEntity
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
 * Server-side Desk orchestrator powered by Cloudflare Browser Run SSE streaming (POST /desk/chat/stream).
 * Completely free of on-device WebView state: streams steps, tab updates, handoffs, and compressed
 * JPEG frames directly into the chat thread while persisting compact thumbnails scoped to owner_uid.
 */
@Singleton
class DeskChatEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SessionManager,
    private val deskRepository: DeskRepository,
    private val deskApiClient: DeskApiClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val frameSeq = AtomicLong(0L)

    private val _activeThreadId = MutableStateFlow<Long?>(null)
    val activeThreadId: StateFlow<Long?> = _activeThreadId.asStateFlow()

    private val _isTurnRunning = MutableStateFlow(false)
    val isTurnRunning: StateFlow<Boolean> = _isTurnRunning.asStateFlow()

    // In-memory full-res live frames keyed by assistant DeskMessageEntity.id while streaming/open.
    private val _liveFrames = MutableStateFlow<Map<Long, DeskLiveFrame>>(emptyMap())
    val liveFrames: StateFlow<Map<Long, DeskLiveFrame>> = _liveFrames.asStateFlow()

    private val _activeThreadTabs = MutableStateFlow<List<DeskVisitedTab>>(emptyList())
    val activeThreadTabs: StateFlow<List<DeskVisitedTab>> = _activeThreadTabs.asStateFlow()

    private var activeJob: Job? = null
    @Volatile
    private var activeCall: Call? = null

    init {
        sessionManager.registerStopWorkHook {
            stopActiveTurn()
        }
        sessionManager.registerClearStateHook {
            stopActiveTurn()
            _activeThreadId.value = null
            _liveFrames.value = emptyMap()
            _activeThreadTabs.value = emptyList()
        }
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
        runCatching { activeCall?.cancel() }
        activeCall = null
        activeJob?.cancel()
        activeJob = null
        _isTurnRunning.value = false
    }

    fun sendUserPrompt(rawPrompt: String, seedUrl: String? = null) {
        val text = rawPrompt.trim()
        if (text.isEmpty() && seedUrl.isNullOrBlank()) return
        val uid = sessionManager.currentUid ?: return
        stopActiveTurn()
        _isTurnRunning.value = true

        activeJob = scope.launch {
            var assistantMsg: DeskMessageEntity? = null
            var threadId = _activeThreadId.value
            val steps = mutableListOf<DeskStepRecord>()
            var latestFrame: DeskLiveFrame? = null
            var latestTabs: List<DeskVisitedTab> = _activeThreadTabs.value
            var receivedDone = false
            var handoffOccurred = false
            var handoffReason: String? = null
            var handoffUrl: String? = null

            try {
                if (threadId == null || threadId <= 0L) {
                    val created = deskRepository.createThread(
                        title = text.ifBlank { DeskUrlHelper.extractDomain(seedUrl.orEmpty()) }.take(72),
                    ) ?: return@launch
                    threadId = created.id
                    _activeThreadId.value = threadId
                    _activeThreadTabs.value = emptyList()
                    latestTabs = emptyList()
                } else {
                    val existingThread = deskRepository.getThread(uid, threadId)
                    if (existingThread != null) {
                        latestTabs = deskRepository.decodeTabs(existingThread.tabsJson)
                        _activeThreadTabs.value = latestTabs
                    }
                }

                // Persist user message.
                deskRepository.insertMessage(
                    DeskMessageEntity(
                        ownerUid = uid,
                        threadId = threadId,
                        role = "user",
                        content = text.ifBlank { "Open ${seedUrl.orEmpty()}" },
                    ),
                )

                // Create placeholder streaming assistant message.
                assistantMsg = deskRepository.insertMessage(
                    DeskMessageEntity(
                        ownerUid = uid,
                        threadId = threadId,
                        role = "assistant",
                        content = "",
                        isRunning = true,
                        statusLine = "Thinking…",
                    ),
                )
                val assistantId = assistantMsg.id
                val resolvedThreadId: Long = threadId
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
                    onCallCreated = { call -> activeCall = call },
                    onEvent = { event ->
                        if (!sessionManager.isCurrentRequestUid(uid)) throw CancellationException("Signed out")
                        when (event) {
                            is DeskStreamEvent.Step -> {
                                val label = event.statusText.trim()
                                if (label.isNotEmpty()) {
                                    // Avoid repeating identical consecutive status lines.
                                    if (steps.lastOrNull()?.label != label) {
                                        steps.add(DeskStepRecord(label = label, url = event.url))
                                    }
                                    val updated = assistantMsg!!.copy(
                                        statusLine = formatActiveHeader(label, latestTabs.size, steps.size),
                                        stepsJson = deskRepository.encodeSteps(steps),
                                    )
                                    assistantMsg = updated
                                    deskRepository.updateMessage(updated)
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
                                    _liveFrames.update { it + (assistantId to live) }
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
                                val updated = assistantMsg!!.copy(
                                    pauseReason = event.reason,
                                    handoffUrl = event.url,
                                    statusLine = "Needs your browser",
                                    stepsJson = deskRepository.encodeSteps(steps),
                                )
                                assistantMsg = updated
                                deskRepository.updateMessage(updated)
                            }
                            is DeskStreamEvent.Done -> {
                                receivedDone = true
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
                                val pageCount = finalSteps.map { it.url }.filter { it.startsWith("http", ignoreCase = true) }.distinct().size
                                val headerLine = buildCompletedHeader(
                                    pageCount = pageCount,
                                    stepCount = finalSteps.size,
                                    isHandoff = isHandoff,
                                    isError = event.error,
                                )

                                val updated = assistantMsg!!.copy(
                                    content = finalReply,
                                    isRunning = false,
                                    statusLine = headerLine,
                                    stepsJson = deskRepository.encodeSteps(finalSteps),
                                    sourcesJson = deskRepository.encodeSources(event.sources),
                                    pauseReason = finalHandoffReason,
                                    handoffUrl = finalHandoffUrl,
                                    lastFrameBase64 = thumb ?: assistantMsg!!.lastFrameBase64,
                                    lastFrameUrl = latestFrame?.url.orEmpty().ifBlank { assistantMsg!!.lastFrameUrl },
                                    lastFrameTitle = latestFrame?.title.orEmpty().ifBlank { assistantMsg!!.lastFrameTitle },
                                )
                                assistantMsg = updated
                                deskRepository.updateMessage(updated)

                                deskRepository.getThread(uid, resolvedThreadId)?.let { th ->
                                    deskRepository.updateThread(
                                        th.copy(
                                            status = when {
                                                isHandoff -> "NEEDS_USER"
                                                event.error -> "FAILED"
                                                else -> "DONE"
                                            },
                                            summary = finalReply.take(140),
                                            stepCount = (th.stepCount + finalSteps.size).coerceAtLeast(1),
                                            tabsJson = deskRepository.encodeTabs(latestTabs),
                                        ),
                                    )
                                }

                                // Optional watch task created transparently from chat reply.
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

                if (!receivedDone && sessionManager.isCurrentRequestUid(uid)) {
                    val errMsg = streamRes.exceptionOrNull()?.message ?: "Connection interrupted while browsing."
                    val thumb = latestFrame?.screenshotBase64?.let { encodeCompactThumbnail(it) }
                    val updated = assistantMsg!!.copy(
                        content = errMsg,
                        isRunning = false,
                        statusLine = "Stopped",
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
                if (msg != null && !receivedDone) {
                    val thumb = latestFrame?.screenshotBase64?.let { encodeCompactThumbnail(it) }
                    runCatching {
                        deskRepository.updateMessage(
                            msg.copy(
                                isRunning = false,
                                statusLine = "Stopped",
                                stepsJson = deskRepository.encodeSteps(steps),
                                lastFrameBase64 = thumb ?: msg.lastFrameBase64,
                                lastFrameUrl = latestFrame?.url.orEmpty().ifBlank { msg.lastFrameUrl },
                                lastFrameTitle = latestFrame?.title.orEmpty().ifBlank { msg.lastFrameTitle },
                            ),
                        )
                    }
                }
            } finally {
                activeCall = null
                _isTurnRunning.value = false
            }
        }
    }

    private fun formatActiveHeader(label: String, tabCount: Int, stepCount: Int): String =
        if (label.isNotBlank()) label
        else if (tabCount > 0) "Browsing $tabCount ${if (tabCount == 1) "page" else "pages"} · $stepCount ${if (stepCount == 1) "step" else "steps"}"
        else "Working…"

    private fun buildCompletedHeader(
        pageCount: Int,
        stepCount: Int,
        isHandoff: Boolean,
        isError: Boolean,
    ): String = when {
        isHandoff -> "Needs your browser"
        isError -> "Stopped"
        pageCount > 0 -> {
            val pagesLabel = "$pageCount ${if (pageCount == 1) "page" else "pages"}"
            val stepsLabel = "$stepCount ${if (stepCount == 1) "step" else "steps"}"
            "Browsed $pagesLabel · $stepsLabel"
        }
        stepCount > 1 -> "Checked $stepCount steps"
        else -> ""
    }

    /**
     * Downscales the final JPEG frame to a tiny thumbnail (~480px wide, q55) before writing to Room
     * so SQLite CursorWindow limits are never threatened across long threads.
     */
    private suspend fun encodeCompactThumbnail(rawBase64: String): String? = withContext(Dispatchers.Default) {
        runCatching {
            val clean = rawBase64.substringAfter(',', rawBase64)
            val bytes = Base64.decode(clean, Base64.DEFAULT)
            if (bytes.isEmpty()) return@runCatching null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val targetWidth = 540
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
            if (thumbBytes.size > 72_000) null
            else Base64.encodeToString(thumbBytes, Base64.NO_WRAP)
        }.getOrNull()
    }
}
