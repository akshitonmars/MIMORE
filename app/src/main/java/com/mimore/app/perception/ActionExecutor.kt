package com.mimore.app.perception

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.mimore.app.brain.UiActionGateway
import com.mimore.app.data.prefs.BackendConfigSource
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

enum class ScrollDirection {
    UP,
    DOWN,
}

sealed interface ActionResult {
    data class Success(val detail: String) : ActionResult
    data class Blocked(val reason: String) : ActionResult
    data class Failed(val reason: String, val isStaleTarget: Boolean = false) : ActionResult
}

@Singleton
class ActionExecutor @Inject constructor(
    private val accessibilityBridge: AccessibilityBridge,
    private val hardBlockGuard: HardBlockGuard,
    private val configSource: BackendConfigSource,
) : UiActionGateway {
    override suspend fun tap(nodeId: Int, expectedScreenHash: String?): ActionResult {
        checkBlocked()?.let { return it }
        val resolvedId = when (val check = validateAndResolveTarget(expectedScreenHash, nodeId)) {
            is TargetResolution.Ready -> check.nodeId ?: nodeId
            is TargetResolution.Abort -> return check.result
        }

        val target = accessibilityBridge.lastPrunedScreen?.nodeTargets?.get(resolvedId)
        val liveNode = accessibilityBridge.getLiveNode(resolvedId)

        if (liveNode != null) {
            val clicked = performClickOrAncestor(liveNode)
            if (clicked) {
                return ActionResult.Success("Tapped node #$resolvedId")
            }
        }

        if (target != null && target.bounds.isValidArea) {
            val tapped = accessibilityBridge.dispatchTapGesture(
                target.bounds.centerX.toFloat(),
                target.bounds.centerY.toFloat(),
            )
            if (tapped) {
                return ActionResult.Success("Gesture-tapped node #$resolvedId")
            }
        }

        return ActionResult.Failed("Node #$resolvedId not found or could not be tapped")
    }

    override suspend fun tapNormalizedCoordinates(
        xPct: Float,
        yPct: Float,
        expectedScreenHash: String?,
    ): ActionResult {
        checkBlocked()?.let { return it }
        when (val check = validateAndResolveTarget(expectedScreenHash, null, allowCoordinateContinuity = true)) {
            is TargetResolution.Ready -> Unit
            is TargetResolution.Abort -> return check.result
        }
        val (width, height) = accessibilityBridge.getScreenDimensions()
        val x = (xPct.coerceIn(0.02f, 0.98f) * width)
        val y = (yPct.coerceIn(0.02f, 0.98f) * height)
        val tapped = accessibilityBridge.dispatchTapGesture(x, y)
        return if (tapped) {
            ActionResult.Success("Tapped coordinates (${(xPct * 100).toInt()}%, ${(yPct * 100).toInt()}%)")
        } else {
            ActionResult.Failed("Coordinate tap failed at (${(xPct * 100).toInt()}%, ${(yPct * 100).toInt()}%)")
        }
    }

    override suspend fun typeText(
        nodeId: Int,
        text: String,
        submit: Boolean,
        expectedScreenHash: String?,
    ): ActionResult {
        checkBlocked()?.let { return it }
        val resolvedId = when (val check = validateAndResolveTarget(expectedScreenHash, nodeId)) {
            is TargetResolution.Ready -> check.nodeId ?: nodeId
            is TargetResolution.Abort -> return check.result
        }

        val targetNode = accessibilityBridge.getLiveNode(resolvedId)
            ?: return ActionResult.Failed("Input target #$resolvedId is no longer on the observed screen")

        // A real editable descendant is acceptable only when it belongs to the selected target.
        // Otherwise open the selected search/container control and require a focused input.
        var editableNode: AccessibilityNodeInfo? = if (targetNode.isEditable) {
            targetNode
        } else {
            findEditableChild(targetNode)
        }

        if (editableNode == null) {
            // Never tap obvious microphone/voice-recording buttons when trying to type text.
            val nodeMeta = listOfNotNull(
                targetNode.text?.toString(),
                targetNode.contentDescription?.toString(),
                targetNode.viewIdResourceName?.substringAfterLast('/'),
            ).joinToString(" ").lowercase()
            val isVoiceOrMicButton = listOf("recording", "voice typing", "microphone", "dictate", "voice note", "voice search", "speak now")
                .any { nodeMeta.contains(it) }
            if (isVoiceOrMicButton) {
                return ActionResult.Failed("Refused to type into voice/recording button #$resolvedId")
            }
            if (!performClickOrAncestor(targetNode)) {
                return ActionResult.Failed("Could not open input control #$nodeId")
            }
            delay(420)
            editableNode = accessibilityBridge.findFocusedEditableNode()
                ?: return ActionResult.Failed("Input control opened, but no focused text field appeared")
        }

        if (!editableNode.isVisibleToUser || !editableNode.isEnabled || !editableNode.isEditable) {
            return ActionResult.Failed("Selected input target is not an enabled editable field")
        }

        editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) {
            return ActionResult.Failed("Failed to type text into selected input #$resolvedId")
        }

        if (submit) {
            delay(180)
            val submitted = editableNode.performAction(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id,
            )
            if (!submitted) {
                return ActionResult.Failed("Text was entered, but the input did not accept submit")
            }
        }

        return ActionResult.Success(
            if (submit) "Typed into selected input and submitted" else "Typed into selected input #$resolvedId",
        )
    }

    override suspend fun scroll(
        direction: ScrollDirection,
        nodeId: Int?,
        expectedScreenHash: String?,
    ): ActionResult {
        checkBlocked()?.let { return it }
        val resolvedScrollId = when (
            val check = validateAndResolveTarget(expectedScreenHash, nodeId, allowScrollDrift = true)
        ) {
            is TargetResolution.Ready -> check.nodeId
            is TargetResolution.Abort -> return check.result
        }

        val scrollable = accessibilityBridge.findScrollableNode(resolvedScrollId)
        if (scrollable != null) {
            val action = when (direction) {
                ScrollDirection.DOWN -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                ScrollDirection.UP -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (scrollable.performAction(action)) {
                return ActionResult.Success("Scrolled $direction")
            }
        }

        val (width, height) = accessibilityBridge.getScreenDimensions()
        val x = width * 0.5f
        val (startY, endY) = when (direction) {
            ScrollDirection.DOWN -> (height * 0.75f) to (height * 0.25f)
            ScrollDirection.UP -> (height * 0.30f) to (height * 0.80f)
        }
        val swiped = accessibilityBridge.dispatchSwipeGesture(x, startY, x, endY)
        return if (swiped) {
            ActionResult.Success("Swiped $direction")
        } else {
            ActionResult.Failed("Scroll $direction failed")
        }
    }

    override fun back(): ActionResult {
        checkBlocked()?.let { return it }
        return if (accessibilityBridge.performGlobalBack()) {
            ActionResult.Success("Navigated back")
        } else {
            ActionResult.Failed("Global back action failed")
        }
    }

    override fun home(): ActionResult {
        return if (accessibilityBridge.performGlobalHome()) {
            ActionResult.Success("Navigated home")
        } else {
            ActionResult.Failed("Global home action failed")
        }
    }

    private sealed interface TargetResolution {
        data class Ready(val nodeId: Int?) : TargetResolution
        data class Abort(val result: ActionResult) : TargetResolution
    }

    private suspend fun validateAndResolveTarget(
        expectedScreenHash: String?,
        plannedNodeId: Int?,
        allowScrollDrift: Boolean = false,
        allowCoordinateContinuity: Boolean = false,
    ): TargetResolution {
        if (expectedScreenHash.isNullOrBlank()) return TargetResolution.Ready(plannedNodeId)
        val plannedScreen = accessibilityBridge.lastPrunedScreen
        var perception = accessibilityBridge.captureScreen()
        if (perception is PerceptionState.Unavailable) {
            delay(140)
            perception = accessibilityBridge.captureScreen()
        }
        return when (perception) {
            is PerceptionState.Ready -> {
                when (
                    val continuity = TargetContinuityResolver.verifyAndResolve(
                        plannedScreen = plannedScreen,
                        plannedNodeId = plannedNodeId,
                        expectedScreenHash = expectedScreenHash,
                        freshScreen = perception.screen,
                        allowScrollDrift = allowScrollDrift,
                        allowCoordinateContinuity = allowCoordinateContinuity,
                    )
                ) {
                    is TargetContinuityResult.Matched -> TargetResolution.Ready(continuity.resolvedNodeId)
                    is TargetContinuityResult.Drifted -> TargetResolution.Abort(
                        ActionResult.Failed(continuity.reason, isStaleTarget = true),
                    )
                }
            }
            is PerceptionState.Blocked -> TargetResolution.Abort(ActionResult.Blocked(perception.message))
            PerceptionState.Unavailable -> TargetResolution.Abort(
                ActionResult.Failed("Could not refresh the active window before acting", isStaleTarget = true),
            )
        }
    }

    private fun checkBlocked(): ActionResult.Blocked? {
        val pkg = accessibilityBridge.activePackage.value
        val guard = hardBlockGuard.evaluate(
            packageName = pkg,
            userBlockedPackages = configSource.currentConfig().protectedAppPackages,
        )
        return if (guard.isBlocked) {
            ActionResult.Blocked(guard.reason ?: HardBlockGuard.PAUSED_MESSAGE)
        } else {
            null
        }
    }

    private fun performClickOrAncestor(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 5) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            current = current.parent
            hops++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findEditableChild(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 6) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findEditableChild(child, depth + 1)
            if (match != null) return match
        }
        return null
    }
}
