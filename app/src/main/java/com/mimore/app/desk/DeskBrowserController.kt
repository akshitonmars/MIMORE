package com.mimore.app.desk

import android.content.Context
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.web.MimoreWebViewController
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class DeskBrowserPillState(
    val isRunning: Boolean = false,
    val statusLine: String = "",
    val pauseReason: String? = null,
    val resultCard: DeskResultCard? = null,
    val currentGoal: String = "",
)

/**
 * Interactive in-browser AI controller for DeskBrowserScreen.
 * Supports single-page DOM actions via mimore_dom_bridge.js, multi-tab comparison context,
 * and automatic human handoff pause on login / CAPTCHA / checkout.
 */
@Singleton
class DeskBrowserController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SessionManager,
    private val deskRepository: DeskRepository,
    private val deskApiClient: DeskApiClient,
) {
    @Volatile
    private var fallbackInitialized = false
    private val fallbackWebViewController by lazy {
        fallbackInitialized = true
        MimoreWebViewController(context)
    }
    @Volatile
    private var attachedWebViewController: MimoreWebViewController? = null
    val webViewController: MimoreWebViewController
        get() = attachedWebViewController ?: fallbackWebViewController

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _pillState = MutableStateFlow(DeskBrowserPillState())
    val pillState: StateFlow<DeskBrowserPillState> = _pillState.asStateFlow()

    private var activeJob: Job? = null

    init {
        sessionManager.registerClearStateHook {
            stop()
            attachedWebViewController = null
            if (fallbackInitialized) {
                runCatching { fallbackWebViewController.clearSessionCookies() }
            }
        }
    }

    fun attachTab(@Suppress("UNUSED_PARAMETER") tabId: Long?): MimoreWebViewController {
        val target = fallbackWebViewController
        attachedWebViewController = target
        return target
    }

    fun askOrActOnActiveTab(
        goal: String,
        includeAllOpenTabs: Boolean = false,
    ) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return
        stop()
        val ownerUid = sessionManager.currentUid ?: return
        val runId = UUID.randomUUID().toString()
        webViewController.blockExternalSchemes = true
        webViewController.adBlockEnabled = true
        _pillState.value = DeskBrowserPillState(
            isRunning = true,
            statusLine = if (includeAllOpenTabs) "Reading open tabs…" else "Reading page…",
            currentGoal = cleanGoal,
        )

        activeJob = scope.launch {
            val historySteps = mutableListOf<String>()
            try {
                val tabsSummary = if (includeAllOpenTabs) {
                    buildOpenTabsSummary(ownerUid)
                } else {
                    ""
                }

                for (step in 1..6) {
                    if (!sessionManager.isCurrentRequestUid(ownerUid)) break
                    val domNodes = webViewController.extractDomState()
                    val visibleText = webViewController.extractVisibleText(3500)
                    val curUrl = webViewController.state.value.url
                    val curTitle = webViewController.state.value.title

                    val res = deskApiClient.act(
                        runId = runId,
                        goal = cleanGoal,
                        url = curUrl,
                        title = curTitle,
                        domNodes = domNodes,
                        visibleText = visibleText,
                        historySteps = historySteps,
                        openTabsSummary = tabsSummary,
                    )
                    val act = res.getOrElse { err ->
                        _pillState.update {
                            it.copy(
                                isRunning = false,
                                statusLine = "Stopped",
                                resultCard = DeskResultCard(title = "Desk", summary = err.message ?: "Unable to respond."),
                            )
                        }
                        return@launch
                    }

                    val label = act.statusLine.ifBlank { "Working…" }
                    _pillState.update { it.copy(statusLine = label) }
                    historySteps.add("${act.action}: $label")

                    when (act.action.lowercase()) {
                        "pause_for_user" -> {
                            _pillState.update {
                                it.copy(
                                    isRunning = false,
                                    statusLine = "Needs your tap",
                                    pauseReason = act.pauseReason ?: "Needs your tap — login or CAPTCHA.",
                                )
                            }
                            return@launch
                        }
                        "done", "compare" -> {
                            val card = act.resultCard ?: DeskResultCard(
                                title = "Desk Summary",
                                summary = label,
                                sources = if (curUrl.startsWith("http")) {
                                    listOf(DeskSourceLink(DeskUrlHelper.extractDomain(curUrl), curUrl))
                                } else {
                                    emptyList()
                                },
                            )
                            val saved = deskRepository.createTask(
                                type = DeskTaskType.ONE_SHOT,
                                goal = cleanGoal,
                                targetUrl = curUrl,
                                status = DeskTaskStatus.DONE,
                            )
                            if (saved != null) {
                                deskRepository.updateTaskResult(saved.id, ownerUid, DeskTaskStatus.DONE, "Done", resultCard = card)
                            }
                            _pillState.update {
                                it.copy(
                                    isRunning = false,
                                    statusLine = "Done",
                                    pauseReason = null,
                                    resultCard = card,
                                )
                            }
                            return@launch
                        }
                        "open_url" -> {
                            val next = act.url?.takeIf { it.startsWith("http") } ?: curUrl
                            webViewController.loadUrlAndSettle(next)
                        }
                        "scroll" -> {
                            webViewController.executeDomAction(JSONObject().put("action", "scroll").put("direction", "down"))
                            delay(550L)
                        }
                        "click" -> {
                            val id = act.targetId?.trimStart('#')
                            if (!id.isNullOrBlank()) {
                                webViewController.executeDomAction(JSONObject().put("action", "tap").put("node_id", id))
                                delay(850L)
                            }
                        }
                        "type" -> {
                            val id = act.targetId?.trimStart('#')
                            if (!id.isNullOrBlank() && !act.text.isNullOrBlank()) {
                                webViewController.executeDomAction(
                                    JSONObject()
                                        .put("action", "type")
                                        .put("node_id", id)
                                        .put("text", act.text)
                                        .put("submit", true),
                                )
                                delay(950L)
                            }
                        }
                    }
                }
                _pillState.update { it.copy(isRunning = false, statusLine = "Paused") }
            } catch (_: CancellationException) {
                _pillState.update { it.copy(isRunning = false, statusLine = "Manual mode") }
            } catch (e: Exception) {
                _pillState.update {
                    it.copy(
                        isRunning = false,
                        statusLine = "Stopped",
                        resultCard = DeskResultCard(title = "Desk", summary = e.message ?: "Error reading page."),
                    )
                }
            }
        }
    }

    fun resumeAfterUserTap() {
        val goal = _pillState.value.currentGoal
        if (goal.isNotBlank()) {
            askOrActOnActiveTab(goal)
        } else {
            dismissPill()
        }
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
        webViewController.blockExternalSchemes = false
        _pillState.update { it.copy(isRunning = false) }
    }

    fun dismissPill() {
        stop()
        _pillState.value = DeskBrowserPillState()
    }

    private suspend fun buildOpenTabsSummary(ownerUid: String): String {
        val tabs = deskRepository.getAllTabsForOwner(ownerUid).take(4)
        if (tabs.isEmpty()) return ""
        val perTabBudget = (4600 / tabs.size).coerceAtLeast(600)
        val curUrl = webViewController.state.value.url
        val sb = StringBuilder()
        tabs.forEachIndexed { idx, tab ->
            sb.append("TAB ${idx + 1}: ${tab.title} (${tab.url})\n")
            if (tab.url.equals(curUrl, ignoreCase = true)) {
                val live = webViewController.extractVisibleText(perTabBudget)
                sb.append(live).append("\n\n")
            } else {
                val excerpt = fetchQuickTabExcerpt(tab.url, perTabBudget)
                sb.append(excerpt).append("\n\n")
            }
        }
        return sb.toString().take(5000)
    }

    private suspend fun fetchQuickTabExcerpt(url: String, maxChars: Int): String =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                val req = okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                    .get()
                    .build()
                com.mimore.app.brain.OkHttpTransport.sharedClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) "" else DeskWatchWorker.stripHtmlToVisibleText(resp.body?.string().orEmpty()).take(maxChars)
                }
            }.getOrDefault("")
        }
}
