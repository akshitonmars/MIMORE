package com.mimore.app.perception

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.mimore.app.brain.UiActionGateway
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
    data class Failed(val reason: String) : ActionResult
}

@Singleton
class ActionExecutor @Inject constructor(
    private val accessibilityBridge: AccessibilityBridge,
    private val hardBlockGuard: HardBlockGuard,
) : UiActionGateway {
    override suspend fun tap(nodeId: Int, expectedScreenHash: String?): ActionResult {
        checkBlocked()?.let { return it }
        validateExpectedScreen(expectedScreenHash)?.let { return it }

        val target = accessibilityBridge.lastPrunedScreen?.nodeTargets?.get(nodeId)
        val liveNode = accessibilityBridge.getLiveNode(nodeId)

        if (liveNode != null) {
            val clicked = performClickOrAncestor(liveNode)
            if (clicked) {
                return ActionResult.Success("Tapped node #$nodeId")
            }
        }

        if (target != null && target.bounds.isValidArea) {
            val tapped = accessibilityBridge.dispatchTapGesture(
                target.bounds.centerX.toFloat(),
                target.bounds.centerY.toFloat(),
            )
            if (tapped) {
                return ActionResult.Success("Gesture-tapped node #$nodeId")
            }
        }

        return ActionResult.Failed("Node #$nodeId not found or could not be tapped")
    }

    override suspend fun tapNormalizedCoordinates(
        xPct: Float,
        yPct: Float,
        expectedScreenHash: String?,
    ): ActionResult {
        checkBlocked()?.let { return it }
        validateExpectedScreen(expectedScreenHash)?.let { return it }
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
        validateExpectedScreen(expectedScreenHash)?.let { return it }

        val targetNode = accessibilityBridge.getLiveNode(nodeId)
            ?: return ActionResult.Failed("Input target #$nodeId is no longer on the observed screen")

        // A real editable descendant is acceptable only when it belongs to the selected target.
        // Otherwise open the selected search/container control and require a focused input.
        var editableNode: AccessibilityNodeInfo? = if (targetNode.isEditable) {
            targetNode
        } else {
            findEditableChild(targetNode)
        }

        if (editableNode == null) {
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
            return ActionResult.Failed("Failed to type text into selected input #$nodeId")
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
            if (submit) "Typed into selected input and submitted" else "Typed into selected input #$nodeId",
        )
    }

    override suspend fun scroll(
        direction: ScrollDirection,
        nodeId: Int?,
        expectedScreenHash: String?,
    ): ActionResult {
        checkBlocked()?.let { return it }
        validateExpectedScreen(expectedScreenHash)?.let { return it }

        val scrollable = accessibilityBridge.findScrollableNode(nodeId)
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

    private fun validateExpectedScreen(expectedScreenHash: String?): ActionResult? {
        if (expectedScreenHash.isNullOrBlank()) return null
        return when (val perception = accessibilityBridge.captureScreen()) {
            is PerceptionState.Ready -> {
                if (perception.screen.screenHash == expectedScreenHash) {
                    null
                } else {
                    ActionResult.Failed("Screen changed after planning; discarded the stale target")
                }
            }
            is PerceptionState.Blocked -> ActionResult.Blocked(perception.message)
            PerceptionState.Unavailable -> ActionResult.Failed("Could not refresh the screen before acting")
        }
    }

    private fun checkBlocked(): ActionResult.Blocked? {
        val pkg = accessibilityBridge.activePackage.value
        val guard = hardBlockGuard.evaluate(pkg)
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
