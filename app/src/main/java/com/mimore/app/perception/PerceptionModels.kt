package com.mimore.app.perception

import kotlinx.serialization.Serializable

data class NodeBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val isValidArea: Boolean get() = width > 0 && height > 0

    fun toCompactString(): String = "[$left,$top,$right,$bottom]"
}

/**
 * Pure Kotlin snapshot of an AccessibilityNodeInfo so pruning and PII redaction
 * can run deterministically off the main binder thread and in JVM unit tests.
 */
data class RawUiNode(
    val packageName: String,
    val className: String,
    val viewIdResourceName: String? = null,
    val text: String? = null,
    val contentDescription: String? = null,
    val hintText: String? = null,
    val isClickable: Boolean = false,
    val isEditable: Boolean = false,
    val isScrollable: Boolean = false,
    val isCheckable: Boolean = false,
    val isChecked: Boolean = false,
    val isSelected: Boolean = false,
    val isPassword: Boolean = false,
    val isEnabled: Boolean = true,
    val isVisibleToUser: Boolean = true,
    val bounds: NodeBounds = NodeBounds(0, 0, 100, 40),
    val children: List<RawUiNode> = emptyList(),
)

@Serializable
data class PrunedUiNode(
    val nodeId: Int,
    val cls: String,
    val text: String? = null,
    val desc: String? = null,
    val hint: String? = null,
    val resId: String? = null,
    val bounds: String,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val enabled: Boolean = true,
    val selected: Boolean = false,
)

data class NodeTarget(
    val nodeId: Int,
    val bounds: NodeBounds,
    val viewIdResourceName: String?,
    val rawText: String?,
    val contentDescription: String?,
    val className: String,
)

data class PrunedScreen(
    val packageName: String,
    val nodes: List<PrunedUiNode>,
    val nodeTargets: Map<Int, NodeTarget>,
    val compactText: String,
    val screenHash: String,
    val structuralFingerprint: String,
    val clickableCount: Int,
    val estimatedTokens: Int,
    val isLoading: Boolean = false,
) {
    val isEmptyOrUnclickable: Boolean
        get() = nodes.isEmpty() || clickableCount == 0
}
