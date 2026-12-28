package com.mimore.app.desk

import android.content.Context
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.DeskMessageEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Multi-turn chat-first Desk orchestrator with inline live WebView preview support.
 * Drives POST /desk/chat across continuous conversation turns without hijacking full screen.
 */
@Singleton
class DeskChatEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SessionManager,
    private val deskRepository: DeskRepository,
    private val deskApiClient: DeskApiClient,
    val webViewManager: DeskWebViewManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _activeThreadId = MutableStateFlow<Long?>(null)
    val activeThreadId: StateFlow<Long?> = _activeThreadId.asStateFlow()

    private val _isTurnRunning = MutableStateFlow(false)
    val isTurnRunning: StateFlow<Boolean> = _isTurnRunning.asStateFlow()

    private var activeJob: Job? = null

    init {
        sessionManager.registerStopWorkHook {
            stopActiveTurn()
        }
        sessionManager.registerClearStateHook {
            stopActiveTurn()
            _activeThreadId.value = null
        }
    }

    fun selectThread(threadId: Long?) {
        _activeThreadId.value = threadId
    }

    fun startFreshThread() {
        stopActiveTurn()
        _activeThreadId.value = null
    }

    fun stopActiveTurn() {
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
            try {
                if (threadId == null || threadId <= 0L) {
                    val created = deskRepository.createThread(
                        title = text.ifBlank { DeskUrlHelper.extractDomain(seedUrl.orEmpty()) }.take(72),
                    ) ?: return@launch
                    threadId = created.id
                    _activeThreadId.value = threadId
                }

                // Persist user turn message.
                deskRepository.insertMessage(
                    DeskMessageEntity(
                        ownerUid = uid,
                        threadId = threadId,
                        role = "user",
                        content = text.ifBlank { "Open ${seedUrl.orEmpty()}" },
                    ),
                )

                // Create placeholder streaming assistant message.
                val steps = mutableListOf<DeskStepRecord>()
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

                var activeTabId: Long? = null
                if (!seedUrl.isNullOrBlank() && seedUrl.startsWith("http")) {
                    activeTabId = deskRepository.openOrCreateTab(seedUrl)
                    val wv = webViewManager.getOrCreate(activeTabId)
                    steps.add(DeskStepRecord("Opened ${DeskUrlHelper.extractDomain(seedUrl)}", seedUrl))
                    assistantMsg = assistantMsg.copy(
                        activeTabId = activeTabId,
                        statusLine = "Opening ${DeskUrlHelper.extractDomain(seedUrl)}…",
                        stepsJson = deskRepository.encodeSteps(steps),
                    )
                    deskRepository.updateMessage(assistantMsg)
                    wv.loadUrlAndSettle(seedUrl)
                }

                val turnId = UUID.randomUUID().toString()
                val stepHistory = mutableListOf<String>()
                val maxSteps = 8

                for (step in 1..maxSteps) {
                    if (!sessionManager.isCurrentRequestUid(uid)) throw CancellationException("Signed out")

                    val dbMsgs = deskRepository.getMessages(uid, threadId)
                        .filter { it.id != assistantMsg?.id && (it.role == "user" || it.role == "assistant") }
                        .map { DeskChatMessageWire(role = it.role, content = it.content) }
                    val openTabs = deskRepository.getAllTabsForOwner(uid)
                        .map { it.id to (it.title to it.url) }

                    val currentWv = activeTabId?.let { webViewManager.getExisting(it) }
                    val activeUrl = currentWv?.state?.value?.url.orEmpty()
                    val activeTitle = currentWv?.state?.value?.title.orEmpty()
                    val domNodes = if (currentWv != null && activeUrl.startsWith("http")) currentWv.extractDomState() else ""
                    val visibleText = if (currentWv != null && activeUrl.startsWith("http")) currentWv.extractVisibleText(3500) else ""

                    val res = deskApiClient.chat(
                        threadId = threadId,
                        turnId = turnId,
                        messages = dbMsgs,
                        activeUrl = activeUrl,
                        activeTitle = activeTitle,
                        domNodes = domNodes,
                        visibleText = visibleText,
                        openTabs = openTabs,
                        stepHistory = stepHistory,
                    )

                    val resp = res.getOrElse { err ->
                        val msg = err.message ?: "Unable to reach Desk right now."
                        assistantMsg = assistantMsg!!.copy(
                            content = msg,
                            isRunning = false,
                            statusLine = "Stopped",
                            stepsJson = deskRepository.encodeSteps(steps),
                        )
                        deskRepository.updateMessage(assistantMsg)
                        deskRepository.getThread(uid, threadId)?.let { th ->
                            deskRepository.updateThread(th.copy(status = "FAILED", summary = msg.take(120), stepCount = th.stepCount + steps.size))
                        }
                        return@launch
                    }

                    if (resp.thinkingStep.isNotBlank()) {
                        steps.add(DeskStepRecord(resp.thinkingStep, resp.url ?: activeUrl))
                        stepHistory.add("${resp.action}: ${resp.thinkingStep}")
                        assistantMsg = assistantMsg!!.copy(
                            statusLine = resp.thinkingStep,
                            stepsJson = deskRepository.encodeSteps(steps),
                        )
                        deskRepository.updateMessage(assistantMsg)
                    }

                    if (resp.mode == "chat" || resp.action == "done") {
                        val finalReply = resp.reply.ifBlank { "Done." }
                        assistantMsg = assistantMsg!!.copy(
                            content = finalReply,
                            isRunning = false,
                            statusLine = if (steps.isNotEmpty()) {
                                "Checked ${steps.size} ${if (steps.size == 1) "step" else "steps"}"
                            } else {
                                ""
                            },
                            stepsJson = deskRepository.encodeSteps(steps),
                            sourcesJson = deskRepository.encodeSources(resp.sources),
                        )
                        deskRepository.updateMessage(assistantMsg)
                        deskRepository.getThread(uid, threadId)?.let { th ->
                            deskRepository.updateThread(
                                th.copy(
                                    status = "DONE",
                                    summary = finalReply.take(140),
                                    stepCount = (th.stepCount + steps.size).coerceAtLeast(1),
                                ),
                            )
                        }
                        return@launch
                    }

                    when (resp.action) {
                        "pause_for_user" -> {
                            val reason = resp.pauseReason ?: "Needs your tap — login, OTP, or CAPTCHA."
                            assistantMsg = assistantMsg!!.copy(
                                content = resp.reply.ifBlank { reason },
                                isRunning = false,
                                statusLine = "Needs your tap",
                                pauseReason = reason,
                                stepsJson = deskRepository.encodeSteps(steps),
                            )
                            deskRepository.updateMessage(assistantMsg)
                            deskRepository.getThread(uid, threadId)?.let { th ->
                                deskRepository.updateThread(th.copy(status = "NEEDS_USER", summary = reason.take(120), stepCount = th.stepCount + steps.size))
                            }
                            return@launch
                        }
                        "create_watch" -> {
                            val watchUrl = resp.url?.takeIf { it.startsWith("http") } ?: activeUrl
                            val cond = resp.watchCondition?.ifBlank { text } ?: text
                            val ivMin = resp.watchIntervalMinutes ?: 60
                            if (watchUrl.startsWith("http")) {
                                val task = deskRepository.createTask(
                                    type = DeskTaskType.WATCH,
                                    goal = cond,
                                    targetUrl = watchUrl,
                                    condition = cond,
                                    intervalMinutes = ivMin,
                                    status = DeskTaskStatus.WATCHING,
                                )
                                if (task != null) {
                                    DeskWatchWorker.schedulePeriodic(context, task)
                                    DeskWatchWorker.checkNow(context, task)
                                }
                            }
                            val replyText = resp.reply.ifBlank {
                                "Watching ${DeskUrlHelper.extractDomain(watchUrl)} every ${DeskWatchInterval.fromMinutes(ivMin).label} — I'll alert you only when something changes."
                            }
                            assistantMsg = assistantMsg!!.copy(
                                content = replyText,
                                isRunning = false,
                                statusLine = "Watch active",
                                stepsJson = deskRepository.encodeSteps(steps),
                                sourcesJson = deskRepository.encodeSources(
                                    if (watchUrl.startsWith("http")) listOf(DeskSourceLink(DeskUrlHelper.extractDomain(watchUrl), watchUrl)) else emptyList(),
                                ),
                            )
                            deskRepository.updateMessage(assistantMsg)
                            deskRepository.getThread(uid, threadId)?.let { th ->
                                deskRepository.updateThread(th.copy(status = "DONE", summary = replyText.take(120), stepCount = th.stepCount + steps.size.coerceAtLeast(1)))
                            }
                            return@launch
                        }
                        "open_url" -> {
                            val nextUrl = resp.url?.takeIf { it.startsWith("http") }
                                ?: DeskUrlHelper.normalizeUrl(resp.text.orEmpty().ifBlank { text })
                            if (activeTabId == null) {
                                activeTabId = deskRepository.openOrCreateTab(nextUrl)
                                assistantMsg = assistantMsg!!.copy(activeTabId = activeTabId)
                                deskRepository.updateMessage(assistantMsg)
                            } else {
                                deskRepository.updateTabMetadata(activeTabId, nextUrl, DeskUrlHelper.extractDomain(nextUrl))
                            }
                            val wv = webViewManager.getOrCreate(activeTabId)
                            wv.loadUrlAndSettle(nextUrl)
                        }
                        "scroll" -> {
                            currentWv?.executeDomAction(JSONObject().put("action", "scroll").put("direction", "down"))
                            delay(550L)
                        }
                        "click" -> {
                            val id = resp.targetId?.trimStart('#')
                            if (!id.isNullOrBlank() && currentWv != null) {
                                currentWv.executeDomAction(JSONObject().put("action", "tap").put("node_id", id))
                                delay(900L)
                            }
                        }
                        "type" -> {
                            val id = resp.targetId?.trimStart('#')
                            if (!id.isNullOrBlank() && !resp.text.isNullOrBlank() && currentWv != null) {
                                currentWv.executeDomAction(
                                    JSONObject()
                                        .put("action", "type")
                                        .put("node_id", id)
                                        .put("text", resp.text)
                                        .put("submit", true),
                                )
                                delay(1000L)
                            }
                        }
                        "read_page" -> {
                            delay(300L)
                        }
                    }
                }

                // Step limit gracefully wraps up.
                assistantMsg = assistantMsg!!.copy(
                    content = "I checked what I could for this turn. Ask a follow-up or tap Expand to look directly in the tab.",
                    isRunning = false,
                    statusLine = "Checked ${steps.size} steps",
                    stepsJson = deskRepository.encodeSteps(steps),
                )
                deskRepository.updateMessage(assistantMsg)
                deskRepository.getThread(uid, threadId)?.let { th ->
                    deskRepository.updateThread(th.copy(status = "DONE", summary = assistantMsg!!.content.take(120), stepCount = th.stepCount + steps.size))
                }
            } catch (_: CancellationException) {
                assistantMsg?.let { m ->
                    deskRepository.updateMessage(m.copy(isRunning = false, statusLine = "Stopped"))
                }
            } finally {
                _isTurnRunning.value = false
            }
        }
    }
}
