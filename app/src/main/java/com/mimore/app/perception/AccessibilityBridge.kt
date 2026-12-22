package com.mimore.app.perception

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.mimore.app.brain.ScreenPerceptionGateway
import com.mimore.app.data.prefs.BackendConfigSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

enum class PerceptionUnavailableReason {
    NONE,
    SERVICE_DISCONNECTED,
    NO_ACTIVE_WINDOW,
}

sealed interface PerceptionState {
    data object Unavailable : PerceptionState
    data class Blocked(val packageName: String, val message: String) : PerceptionState
    data class Ready(val screen: PrunedScreen) : PerceptionState
}

@Singleton
class AccessibilityBridge @Inject constructor(
    private val uiTreePruner: UiTreePruner,
    private val hardBlockGuard: HardBlockGuard,
    private val configSource: BackendConfigSource,
) : ScreenPerceptionGateway {
    @Volatile
    private var service: MimoreAccessibilityService? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _activePackage = MutableStateFlow("")
    val activePackage: StateFlow<String> = _activePackage.asStateFlow()

    private val _blockedBanner = MutableStateFlow<String?>(null)
    val blockedBanner: StateFlow<String?> = _blockedBanner.asStateFlow()

    private val _uiEventVersion = MutableStateFlow(0L)
    private val liveNodeCache = ConcurrentHashMap<Int, AccessibilityNodeInfo>()

    @Volatile
    var lastPrunedScreen: PrunedScreen? = null
        private set

    @Volatile
    var lastUnavailableReason: PerceptionUnavailableReason = PerceptionUnavailableReason.NONE
        private set

    fun attach(accessibilityService: MimoreAccessibilityService) {
        service = accessibilityService
        _isConnected.value = true
        lastUnavailableReason = PerceptionUnavailableReason.NONE
    }

    fun detach() {
        service = null
        _isConnected.value = false
        clearNodeCache()
    }

    fun onForegroundPackageChanged(packageName: String, signals: List<String> = emptyList()) {
        _activePackage.value = packageName
        val check = hardBlockGuard.evaluate(
            packageName = packageName,
            screenSignals = signals,
            userBlockedPackages = configSource.currentConfig().protectedAppPackages,
        )
        _blockedBanner.value = if (check.isBlocked) check.reason else null
    }

    fun notifyUiEvent() {
        _uiEventVersion.value = _uiEventVersion.value + 1L
    }

    override suspend fun awaitUiTransition(maxWaitMs: Long, minWaitMs: Long) {
        if (maxWaitMs <= 0L) return
        val startVersion = _uiEventVersion.value
        val floor = minWaitMs.coerceAtMost(maxWaitMs)
        kotlinx.coroutines.delay(floor)
        val remaining = (maxWaitMs - floor).coerceAtLeast(0L)
        if (remaining <= 0L) return
        var elapsed = 0L
        val pollMs = 35L
        while (elapsed < remaining) {
            if (_uiEventVersion.value > startVersion) {
                kotlinx.coroutines.delay(70L)
                return
            }
            kotlinx.coroutines.delay(pollMs)
            elapsed += pollMs
        }
    }

    override fun unavailableReason(): PerceptionUnavailableReason = lastUnavailableReason

    override fun captureScreen(): PerceptionState {
        val svc = service
        if (svc == null) {
            lastUnavailableReason = PerceptionUnavailableReason.SERVICE_DISCONNECTED
            return PerceptionState.Unavailable
        }
        val root = svc.rootInActiveWindow ?: findFallbackApplicationRoot(svc)
        if (root == null) {
            lastUnavailableReason = PerceptionUnavailableReason.NO_ACTIVE_WINDOW
            return PerceptionState.Unavailable
        }
        lastUnavailableReason = PerceptionUnavailableReason.NONE
        val pkg = root.packageName?.toString().orEmpty()

        val signals = collectQuickSignals(root)
        val blockCheck = hardBlockGuard.evaluate(
            packageName = pkg,
            screenSignals = signals,
            userBlockedPackages = configSource.currentConfig().protectedAppPackages,
        )
        if (blockCheck.isBlocked) {
            _blockedBanner.value = blockCheck.reason
            clearNodeCache()
            return PerceptionState.Blocked(pkg, blockCheck.reason ?: HardBlockGuard.PAUSED_MESSAGE)
        }
        _blockedBanner.value = null

        val rawTree = svc.snapshotNode(root, depth = 0)
        val pruned = uiTreePruner.prune(rawTree, screenHeightPx = getScreenDimensions().second)
        lastPrunedScreen = pruned
        rebuildLiveNodeCache(root, pruned.nodeTargets)
        return PerceptionState.Ready(pruned)
    }

    override suspend fun captureCompressedScreenshot(): ByteArray? {
        val svc = service ?: return null
        val pkg = svc.rootInActiveWindow?.packageName?.toString().orEmpty()
        val signals = svc.rootInActiveWindow?.let(::collectQuickSignals).orEmpty()
        if (hardBlockGuard.evaluate(
                packageName = pkg,
                screenSignals = signals,
                userBlockedPackages = configSource.currentConfig().protectedAppPackages,
            ).isBlocked
        ) {
            _blockedBanner.value = HardBlockGuard.PAUSED_MESSAGE
            return null
        }
        return svc.takeCompressedScreenshotBytes()
    }

    fun getLiveNode(nodeId: Int): AccessibilityNodeInfo? {
        val cached = liveNodeCache[nodeId]
        if (cached != null && cached.refresh()) {
            return cached
        }
        val target = lastPrunedScreen?.nodeTargets?.get(nodeId) ?: return null
        val root = service?.rootInActiveWindow ?: service?.let(::findFallbackApplicationRoot) ?: return null
        return findNodeByBounds(root, target.bounds, target.className)
    }

    fun findScrollableNode(preferredNodeId: Int?): AccessibilityNodeInfo? {
        if (preferredNodeId != null) {
            val preferred = getLiveNode(preferredNodeId)
            if (preferred?.isScrollable == true) return preferred
        }
        val root = service?.rootInActiveWindow ?: service?.let(::findFallbackApplicationRoot) ?: return null
        return findFirstScrollable(root)
    }

    suspend fun dispatchTapGesture(x: Float, y: Float): Boolean {
        val svc = service ?: return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
        return dispatchGesture(svc, GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 320L,
    ): Boolean {
        val svc = service ?: return false
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatchGesture(svc, GestureDescription.Builder().addStroke(stroke).build())
    }

    fun performGlobalBack(): Boolean {
        return service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true
    }

    fun performGlobalHome(): Boolean {
        return service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true
    }

    fun getScreenDimensions(): Pair<Int, Int> {
        val metrics = service?.resources?.displayMetrics
        return (metrics?.widthPixels ?: 1080) to (metrics?.heightPixels ?: 2400)
    }

    fun isImeVisible(): Boolean {
        val svc = service ?: return false
        return runCatching {
            svc.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }.getOrDefault(false)
    }

    fun findFocusedEditableNode(): AccessibilityNodeInfo? {
        val root = service?.rootInActiveWindow ?: service?.let(::findFallbackApplicationRoot) ?: return null
        fun walk(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 30) return null
            if (node.isEditable && node.isVisibleToUser && node.isFocused) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, 0)
    }

    fun findFirstFocusedEditableNode(): AccessibilityNodeInfo? {
        val root = service?.rootInActiveWindow ?: service?.let(::findFallbackApplicationRoot) ?: return null
        fun walk(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 30) return null
            if (node.isEditable && node.isVisibleToUser && node.isFocused) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)?.let { return it }
            }
            return null
        }
        walk(root, 0)?.let { return it }

        fun findAnyEditable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 30) return null
            if (node.isEditable && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                findAnyEditable(child, depth + 1)?.let { return it }
            }
            return null
        }
        return findAnyEditable(root, 0)
    }

    private suspend fun dispatchGesture(
        svc: MimoreAccessibilityService,
        gesture: GestureDescription,
    ): Boolean = suspendCancellableCoroutine { cont ->
        val dispatched = svc.dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null,
        )
        if (!dispatched && cont.isActive) {
            cont.resume(false)
        }
    }

    private fun collectQuickSignals(root: AccessibilityNodeInfo): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (out.size >= 25 || depth > 8) return
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)
            }
        }
        walk(root, 0)
        return out
    }

    private fun rebuildLiveNodeCache(
        root: AccessibilityNodeInfo,
        targets: Map<Int, NodeTarget>,
    ) {
        clearNodeCache()
        for ((id, target) in targets) {
            findNodeByBounds(root, target.bounds, target.className)?.let { matched ->
                liveNodeCache[id] = matched
            }
        }
    }

    private fun findNodeByBounds(
        node: AccessibilityNodeInfo,
        targetBounds: NodeBounds,
        className: String,
        depth: Int = 0,
    ): AccessibilityNodeInfo? {
        if (depth > 40) return null
        val rect = android.graphics.Rect()
        node.getBoundsInScreen(rect)
        if (rect.left == targetBounds.left &&
            rect.top == targetBounds.top &&
            rect.right == targetBounds.right &&
            rect.bottom == targetBounds.bottom &&
            node.className?.toString() == className
        ) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findNodeByBounds(child, targetBounds, className, depth + 1)
            if (match != null) return match
        }
        return null
    }

    private fun findFirstScrollable(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 35) return null
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findFirstScrollable(child, depth + 1)
            if (match != null) return match
        }
        return null
    }

    private fun findFallbackApplicationRoot(svc: MimoreAccessibilityService): AccessibilityNodeInfo? {
        return runCatching {
            val windows = svc.windows.orEmpty()
            val candidates = windows
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedWith(
                    compareByDescending<AccessibilityWindowInfo> { it.isActive }
                        .thenByDescending { it.isFocused },
                )
            for (win in candidates) {
                val root = win.root ?: continue
                if (root.packageName?.toString() != svc.packageName) {
                    return@runCatching root
                }
            }
            candidates.firstNotNullOfOrNull { it.root }
        }.getOrNull()
    }

    private fun clearNodeCache() {
        liveNodeCache.clear()
    }
}
