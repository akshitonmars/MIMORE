package com.mimore.app.brain

import com.mimore.app.perception.ActionResult
import com.mimore.app.perception.PerceptionState
import com.mimore.app.perception.PerceptionUnavailableReason
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.ScrollDirection
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class HybridVisualCapture(
    val screen: PrunedScreen,
    val somJpegBytes: ByteArray? = null,
    val ocrEnriched: Boolean = false,
    val captureMs: Long = 0L,
    val ocrMs: Long = 0L,
    val dHash: Long? = null,
)

interface ScreenPerceptionGateway {
    fun captureScreen(): PerceptionState
    suspend fun captureCompressedScreenshot(): ByteArray?
    suspend fun captureDHash(): Long? = null
    suspend fun awaitVisualStability(maxWaitMs: Long = 1800L, debounceMs: Long = 250L): Long? = null
    suspend fun captureHybridVisual(
        screen: PrunedScreen,
        renderSom: Boolean,
        runOcr: Boolean = true,
    ): HybridVisualCapture = HybridVisualCapture(screen = screen, somJpegBytes = null, ocrEnriched = false)
    fun unavailableReason(): PerceptionUnavailableReason = PerceptionUnavailableReason.NONE

    suspend fun awaitUiTransition(
        maxWaitMs: Long,
        minWaitMs: Long = 90L,
    ) {
        if (maxWaitMs > 0L) {
            kotlinx.coroutines.delay(maxWaitMs)
        }
    }

    suspend fun captureScreenSettled(
        maxAttempts: Int = 3,
        retryDelayMs: Long = 160L,
    ): PerceptionState {
        var latest = captureScreen()
        var attempt = 1
        while (latest is PerceptionState.Unavailable && attempt < maxAttempts) {
            kotlinx.coroutines.delay(retryDelayMs)
            latest = captureScreen()
            attempt++
        }
        return latest
    }
}

interface UiActionGateway {
    suspend fun tap(nodeId: Int, expectedScreenHash: String? = null): ActionResult
    suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String? = null): ActionResult
    suspend fun typeText(nodeId: Int, text: String, submit: Boolean = false, expectedScreenHash: String? = null): ActionResult
    suspend fun typeTextFocused(text: String, submit: Boolean = false, expectedScreenHash: String? = null): ActionResult =
        ActionResult.Failed("No focused editable field available")
    suspend fun scroll(direction: ScrollDirection, nodeId: Int? = null, expectedScreenHash: String? = null): ActionResult
    fun back(): ActionResult
    fun home(): ActionResult
    fun lastTapNormalizedXY(): Pair<Float, Float>? = null
    fun lastDiffHamming(): Int? = null
}

interface DeviceContextGateway {
    fun collect(foregroundPackage: String): DeviceContextSnapshot
}

interface InferenceGateway {
    suspend fun routeAndInfer(request: ModelRequest): Result<RoutedModelResult>
}

data class Tier0ActionOutcome(
    val success: Boolean,
    val detail: String,
    val launchedPackage: String? = null,
)

/**
 * Decouples AgentOrchestrator from Tier 0 OS shortcuts.
 */
interface Tier0Gateway {
    fun resolvePackageHint(goalOrAppName: String): String?
    fun isAccessibilitySettingEnabled(): Boolean = false
    suspend fun launchApp(appNameOrPackage: String): Tier0ActionOutcome
    fun openPlayStore(appNameOrPackage: String): Tier0ActionOutcome =
        Tier0ActionOutcome(false, "Play Store redirect is unavailable")
    fun openDeepLink(uri: String, targetPackage: String? = null): Tier0ActionOutcome =
        Tier0ActionOutcome(false, "Deep link launch is unavailable")
    fun getDiscoveredDeepLinks(packageName: String, goal: String): List<String> = emptyList()
    suspend fun openWebsite(url: String): Tier0ActionOutcome = Tier0ActionOutcome(false, "Website navigation is unavailable")
    suspend fun openSettings(target: String): Tier0ActionOutcome
    suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?): Tier0ActionOutcome
    suspend fun tryNativeShortcut(goal: String): Tier0ActionOutcome? = null
    fun tryHeadStart(goal: String): Tier0ActionOutcome? = null
}

/**
 * Decouples AgentOrchestrator from the Floating Monochrome HUD.
 */
interface HudGateway {
    fun showHud()
    fun hideHud()
    fun publishState(state: AgentRuntimeState)
    suspend fun requestUserConfirmation(prompt: String, detail: String, decision: AgentDecision): Boolean
}

/**
 * Decouples AgentOrchestrator from Room action history persistence.
 */
interface TaskLogSink {
    suspend fun startTask(goal: String): Long
    suspend fun recordStep(
        taskId: Long,
        step: Int,
        packageName: String,
        shortLabel: String,
        thought: String,
        action: String,
        result: String,
        provider: String,
    )
    suspend fun finishTask(taskId: Long, status: String, summary: String)
}

/**
 * Stores AI-captured knowledge/comparisons into Library ONLY when user permission allows.
 */
interface LibrarySink {
    suspend fun saveCapturedItems(
        goal: String,
        items: List<CapturedMemoryCandidate>,
        summaryCards: List<SummaryCard>,
    ): Int
}

@Singleton
class StubLibrarySink @Inject constructor() : LibrarySink {
    override suspend fun saveCapturedItems(
        goal: String,
        items: List<CapturedMemoryCandidate>,
        summaryCards: List<SummaryCard>,
    ): Int = 0
}
