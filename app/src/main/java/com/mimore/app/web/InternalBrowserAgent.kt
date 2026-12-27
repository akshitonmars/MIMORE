package com.mimore.app.web

import android.content.Context
import com.mimore.app.data.db.RoomTaskLogSink
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InternalBrowserAgent @Inject constructor(
    @ApplicationContext context: Context,
    private val webClient: MimoreWebClient,
    private val taskLogSink: RoomTaskLogSink,
) {
    val controller = MimoreWebViewController(context)
    val state: StateFlow<BrowserSheetState> = controller.state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null

    fun openUrlManually(url: String) {
        stopAgentOnly()
        controller.blockExternalSchemes = false
        controller.updateSheetMeta {
            it.copy(
                isOpen = true,
                isAgentDriving = false,
                agentGoal = "",
                statusLabel = "",
                finalAnswer = null,
            )
        }
        controller.loadUrl(url)
    }

    fun runBrowserGoal(
        goal: String,
        startUrl: String,
        maxSteps: Int = 10,
        onComplete: (String) -> Unit = {},
    ) {
        stopAgentOnly()
        controller.blockExternalSchemes = true
        controller.updateSheetMeta {
            it.copy(
                isOpen = true,
                isAgentDriving = true,
                agentGoal = goal,
                statusLabel = "Opening page…",
                finalAnswer = null,
                step = 0,
                maxSteps = maxSteps,
            )
        }

        activeJob = scope.launch {
            val taskId = taskLogSink.startTask(goal)
            val recentActions = mutableListOf<String>()
            var lastSignature = ""
            var noChangeCount = 0

            try {
                controller.loadUrlAndSettle(startUrl)
                var step = 1
                while (step <= maxSteps) {
                    controller.updateSheetMeta {
                        it.copy(
                            step = step,
                            statusLabel = if (step == 1) "Reading page…" else "Working · step $step/$maxSteps",
                        )
                    }
                    var domState = controller.extractDomState()
                    if (domState.isBlank()) {
                        delay(450L)
                        domState = controller.extractDomState()
                    }
                    val sig = "${controller.state.value.url}#${domState.hashCode()}"
                    if (sig == lastSignature) noChangeCount++ else noChangeCount = 0
                    lastSignature = sig
                    if (noChangeCount >= 3) {
                        val msg = "Stopped after repeated unchanged pages. You can continue browsing manually."
                        controller.updateSheetMeta {
                            it.copy(isAgentDriving = false, statusLabel = "Stopped", finalAnswer = msg)
                        }
                        taskLogSink.finishTask(taskId, "FAILED", msg)
                        return@launch
                    }

                    val stepRes = webClient.requestBrowserStep(
                        goal = goal,
                        domState = domState,
                        recentActions = recentActions,
                        step = step,
                        maxSteps = maxSteps,
                    )
                    if (!stepRes.ok) {
                        val msg = stepRes.error.ifBlank { "Unable to plan next browser step." }
                        controller.updateSheetMeta {
                            it.copy(isAgentDriving = false, statusLabel = "Stopped", finalAnswer = msg)
                        }
                        taskLogSink.finishTask(taskId, "FAILED", msg)
                        return@launch
                    }

                    val act = stepRes.action
                    val label = act.thought.ifBlank { act.action }
                    controller.updateSheetMeta { it.copy(statusLabel = label) }

                    when (act.action.lowercase()) {
                        "done" -> {
                            val answer = act.finalAnswer.ifBlank { "Finished browsing for \"$goal\"." }
                            controller.updateSheetMeta {
                                it.copy(isAgentDriving = false, statusLabel = "Done", finalAnswer = answer)
                            }
                            taskLogSink.finishTask(taskId, "COMPLETED", answer)
                            onComplete(answer)
                            return@launch
                        }
                        "navigate" -> {
                            val url = act.url.ifBlank { startUrl }
                            recentActions.add("navigate:$url")
                            controller.loadUrlAndSettle(url)
                        }
                        "back" -> {
                            recentActions.add("back")
                            controller.goBack()
                            delay(650L)
                        }
                        "extract_page" -> {
                            val res = controller.executeDomAction(JSONObject().put("action", "extract_page"))
                            val excerpt = res.optString("text", "").take(2500)
                            recentActions.add("extract_page(${excerpt.length} chars)")
                            taskLogSink.recordStep(
                                taskId = taskId,
                                step = step,
                                packageName = "mimore.internal.browser",
                                shortLabel = "Read page",
                                thought = act.thought,
                                action = "extract_page",
                                result = excerpt.take(120),
                                provider = stepRes.providerUsed,
                            )
                            step++
                            continue
                        }
                        "scroll" -> {
                            val dir = act.direction.ifBlank { "down" }
                            recentActions.add("scroll:$dir")
                            controller.executeDomAction(JSONObject().put("action", "scroll").put("direction", dir))
                            delay(500L)
                        }
                        "tap" -> {
                            recentActions.add("tap#${act.nodeId}")
                            controller.executeDomAction(
                                JSONObject()
                                    .put("action", "tap")
                                    .put("node_id", act.nodeId),
                            )
                            delay(700L)
                        }
                        "type" -> {
                            recentActions.add("type#${act.nodeId}")
                            controller.executeDomAction(
                                JSONObject()
                                    .put("action", "type")
                                    .put("node_id", act.nodeId)
                                    .put("text", act.text)
                                    .put("submit", act.submit),
                            )
                            delay(900L)
                        }
                    }

                    taskLogSink.recordStep(
                        taskId = taskId,
                        step = step,
                        packageName = "mimore.internal.browser",
                        shortLabel = label.take(40),
                        thought = act.thought,
                        action = act.action,
                        result = controller.state.value.url,
                        provider = stepRes.providerUsed,
                    )
                    step++
                }

                val limitMsg = "Reached browser step limit. You can continue exploring manually."
                controller.updateSheetMeta {
                    it.copy(isAgentDriving = false, statusLabel = "Paused", finalAnswer = limitMsg)
                }
                taskLogSink.finishTask(taskId, "COMPLETED", limitMsg)
                onComplete(limitMsg)
            } catch (_: CancellationException) {
                taskLogSink.finishTask(taskId, "CANCELLED", "User took over browsing.")
            } catch (e: Exception) {
                val msg = e.message ?: "Internal browser error."
                controller.updateSheetMeta {
                    it.copy(isAgentDriving = false, statusLabel = "Stopped", finalAnswer = msg)
                }
                taskLogSink.finishTask(taskId, "FAILED", msg)
            }
        }
    }

    fun stopAgentOnly() {
        activeJob?.cancel()
        activeJob = null
        controller.blockExternalSchemes = false
        controller.updateSheetMeta {
            it.copy(isAgentDriving = false, statusLabel = if (it.isAgentDriving) "Manual mode" else it.statusLabel)
        }
    }

    fun closeSheet() {
        stopAgentOnly()
        controller.updateSheetMeta { it.copy(isOpen = false) }
    }

    fun clearSessionCookies() {
        controller.clearSessionCookies()
    }

    fun destroy() {
        stopAgentOnly()
        controller.destroy()
    }
}
