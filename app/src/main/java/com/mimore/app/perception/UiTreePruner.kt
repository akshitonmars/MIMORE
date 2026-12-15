package com.mimore.app.perception

import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Aggressively strips non-interactive layout wrappers from an Accessibility tree,
 * applies mandatory PII redaction, and compacts the screen under ~800 tokens.
 */
@Singleton
class UiTreePruner @Inject constructor(
    private val piiRedactor: PiiRedactor,
) {
    private val wrapperClasses = setOf(
        "FrameLayout",
        "LinearLayout",
        "RelativeLayout",
        "ConstraintLayout",
        "CoordinatorLayout",
        "ViewGroup",
        "ComposeView",
        "AndroidComposeView",
        "ScrollView",
        "NestedScrollView",
        "HorizontalScrollView",
        "CardView",
        "MaterialCardView",
        "AppBarLayout",
        "Toolbar",
        "View",
    )

    fun prune(
        root: RawUiNode?,
        maxNodes: Int = DEFAULT_MAX_NODES,
        maxChars: Int = DEFAULT_MAX_CHARS,
    ): PrunedScreen {
        if (root == null) {
            return PrunedScreen(
                packageName = "",
                nodes = emptyList(),
                nodeTargets = emptyMap(),
                compactText = "PKG:unknown\nEMPTY_SCREEN",
                screenHash = sha256("EMPTY_SCREEN"),
                clickableCount = 0,
                estimatedTokens = 4,
            )
        }

        val redactedRoot = piiRedactor.redactNode(root)
        val candidates = mutableListOf<CandidateNode>()
        collectRelevantNodes(redactedRoot, candidates)

        // Prioritize interactive controls first while preserving visual order within budget.
        val limitedCandidates = if (candidates.size > maxNodes) {
            val interactive = candidates.filter { it.isInteractive }
            val passive = candidates.filterNot { it.isInteractive }
            val keep = (interactive + passive.take((maxNodes - interactive.size).coerceAtLeast(0)))
                .take(maxNodes)
            val keepSet = keep.toSet()
            candidates.filter { it in keepSet }
        } else {
            candidates
        }

        val prunedNodes = mutableListOf<PrunedUiNode>()
        val targets = linkedMapOf<Int, NodeTarget>()
        val lineBuilder = StringBuilder("PKG:${redactedRoot.packageName}\n")

        var nextId = 1
        var clickableCount = 0

        for (candidate in limitedCandidates) {
            val nodeId = nextId++
            val flags = buildList {
                if (candidate.raw.isClickable) add("click")
                if (candidate.raw.isEditable) add("edit")
                if (candidate.raw.isScrollable) add("scroll")
                if (candidate.raw.isCheckable) {
                    add(if (candidate.raw.isChecked) "checked" else "unchecked")
                }
            }.joinToString(",")

            val textSnippet = candidate.raw.text?.normalizeWhitespace(MAX_TEXT_LEN)
            val descSnippet = candidate.raw.contentDescription?.normalizeWhitespace(MAX_DESC_LEN)
            val hintSnippet = candidate.raw.hintText?.normalizeWhitespace(MAX_HINT_LEN)
            val shortResId = candidate.raw.viewIdResourceName
                ?.substringAfterLast("/")
                ?.takeIf { it.isNotBlank() && it.length <= 28 }

            val pruned = PrunedUiNode(
                nodeId = nodeId,
                cls = candidate.shortClass,
                text = textSnippet,
                desc = descSnippet?.takeIf { it != textSnippet },
                hint = hintSnippet?.takeIf { it != textSnippet && it != descSnippet },
                resId = shortResId,
                bounds = candidate.raw.bounds.toCompactString(),
                clickable = candidate.raw.isClickable,
                editable = candidate.raw.isEditable,
                scrollable = candidate.raw.isScrollable,
            )

            val formattedLine = formatCompactLine(pruned, flags)
            if (lineBuilder.length + formattedLine.length + 1 > maxChars) {
                break
            }

            if (pruned.clickable) clickableCount++
            prunedNodes += pruned
            targets[nodeId] = NodeTarget(
                nodeId = nodeId,
                bounds = candidate.raw.bounds,
                viewIdResourceName = candidate.raw.viewIdResourceName,
                rawText = candidate.raw.text,
                contentDescription = candidate.raw.contentDescription,
                className = candidate.raw.className,
            )
            lineBuilder.append(formattedLine).append('\n')
        }

        val compactText = lineBuilder.toString().trimEnd()
        return PrunedScreen(
            packageName = redactedRoot.packageName,
            nodes = prunedNodes,
            nodeTargets = targets,
            compactText = compactText,
            screenHash = sha256(compactText),
            clickableCount = clickableCount,
            estimatedTokens = (compactText.length + 3) / 4,
        )
    }

    private fun collectRelevantNodes(
        node: RawUiNode,
        out: MutableList<CandidateNode>,
    ) {
        if (!node.isVisibleToUser || !node.bounds.isValidArea) {
            return
        }

        val shortCls = shortenClassName(node.className)
        val hasText = !node.text.isNullOrBlank()
        val hasDesc = !node.contentDescription.isNullOrBlank()
        val hasHint = !node.hintText.isNullOrBlank()
        val isInteractive = node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
        val isPureWrapper = shortCls in wrapperClasses && !isInteractive && !hasText && !hasDesc && !hasHint

        if (!isPureWrapper && (isInteractive || hasText || hasDesc || hasHint)) {
            out += CandidateNode(
                raw = node,
                shortClass = shortCls,
                isInteractive = isInteractive,
            )
        }

        for (child in node.children) {
            collectRelevantNodes(child, out)
        }
    }

    private fun formatCompactLine(node: PrunedUiNode, flags: String): String {
        return buildString {
            append('#').append(node.nodeId).append(' ').append(node.cls)
            if (flags.isNotEmpty()) append(" [").append(flags).append(']')
            node.text?.let { append(" \"").append(it).append('"') }
            node.desc?.let { append(" desc=\"").append(it).append('"') }
            node.hint?.let { append(" hint=\"").append(it).append('"') }
            node.resId?.let { append(" id=").append(it) }
            append(' ').append(node.bounds)
        }
    }

    fun shortenClassName(fullClassName: String): String {
        val raw = fullClassName.substringAfterLast('.').ifBlank { "View" }
        return when {
            raw.startsWith("AppCompat") && raw.length > 9 -> raw.removePrefix("AppCompat")
            raw.startsWith("Material") && raw.endsWith("Button") -> "Button"
            raw == "TextInputEditText" -> "EditText"
            else -> raw
        }
    }

    private fun String.normalizeWhitespace(maxLen: Int): String {
        val cleaned = trim().replace(Regex("\\s+"), " ")
        return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen - 1) + "…"
    }

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }.take(16)
    }

    private data class CandidateNode(
        val raw: RawUiNode,
        val shortClass: String,
        val isInteractive: Boolean,
    )

    companion object {
        const val DEFAULT_MAX_NODES = 55
        const val DEFAULT_MAX_CHARS = 3000 // ~750 tokens (< 800 tokens target)
        private const val MAX_TEXT_LEN = 80
        private const val MAX_DESC_LEN = 60
        private const val MAX_HINT_LEN = 40
    }
}
