package com.mimore.app.perception

import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Aggressively strips non-interactive layout wrappers from an Accessibility tree,
 * applies mandatory PII redaction, detects loading states, and compacts the
 * screen under ~850 tokens with a volatile-digit-resistant structural fingerprint.
 */
@Singleton
class UiTreePruner @Inject constructor(
    private val piiRedactor: PiiRedactor,
    private val semanticUiAnalyzer: SemanticUiAnalyzer = SemanticUiAnalyzer(),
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
        screenHeightPx: Int = 2400,
    ): PrunedScreen {
        if (root == null) {
            return PrunedScreen(
                packageName = "",
                nodes = emptyList(),
                nodeTargets = emptyMap(),
                compactText = "PKG:unknown\nEMPTY_SCREEN",
                screenHash = sha256("EMPTY_SCREEN"),
                structuralFingerprint = sha256("EMPTY_SCREEN"),
                clickableCount = 0,
                estimatedTokens = 4,
            )
        }

        val redactedRoot = piiRedactor.redactNode(root)
        val candidates = mutableListOf<CandidateNode>()
        var hasProgressSpinner = false

        fun scan(node: RawUiNode) {
            if (!node.isVisibleToUser) return
            val shortCls = shortenClassName(node.className)
            if (shortCls.contains("ProgressBar", ignoreCase = true) ||
                shortCls.contains("CircularProgress", ignoreCase = true)
            ) {
                hasProgressSpinner = true
            }
            if (!node.bounds.isValidArea) return

            val hasText = !node.text.isNullOrBlank()
            val hasDesc = !node.contentDescription.isNullOrBlank()
            val hasHint = !node.hintText.isNullOrBlank()
            val isInteractive = node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
            val isPureWrapper = shortCls in wrapperClasses && !isInteractive && !hasText && !hasDesc && !hasHint

            if (!isPureWrapper && (isInteractive || hasText || hasDesc || hasHint)) {
                candidates += CandidateNode(
                    raw = node,
                    shortClass = shortCls,
                    isInteractive = isInteractive,
                )
            }
            for (child in node.children) {
                scan(child)
            }
        }
        scan(redactedRoot)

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
        val structureBuilder = StringBuilder(redactedRoot.packageName).append('|')

        val priorityRoles = setOf(
            UiSemanticRole.CART_BUTTON,
            UiSemanticRole.CHECKOUT_CTA,
            UiSemanticRole.SEARCH_INPUT,
            UiSemanticRole.SEARCH_TRIGGER,
            UiSemanticRole.DIALOG_DISMISS,
            UiSemanticRole.CONFIRMATION_CTA,
            UiSemanticRole.SEND_ACTION,
        )
        val preClassified = limitedCandidates.map { candidate ->
            val role = semanticUiAnalyzer.classifyNodeRole(
                node = candidate.raw,
                shortClass = candidate.shortClass,
                packageName = redactedRoot.packageName,
                screenHeightPx = screenHeightPx,
            )
            candidate to role
        }
        val reservedPriorityChars = preClassified
            .filter { (_, role) -> role in priorityRoles }
            .sumOf { (cand, role) ->
                (cand.raw.text?.length ?: cand.raw.contentDescription?.length ?: 12).coerceAtMost(60) + role.wireValue.length + 34
            }
            .coerceAtMost(maxChars / 3)

        var nextId = 1
        var clickableCount = 0
        var hasLoadingCopy = false
        var remainingPriorityChars = reservedPriorityChars

        for ((candidate, role) in preClassified) {
            val nodeId = nextId
            val flags = buildList {
                if (candidate.raw.isClickable) add("click")
                if (candidate.raw.isEditable) add("edit")
                if (candidate.raw.isScrollable) add("scroll")
                if (!candidate.raw.isEnabled) add("disabled")
                if (candidate.raw.isSelected) add("selected")
                if (candidate.raw.isCheckable) {
                    add(if (candidate.raw.isChecked) "checked" else "unchecked")
                }
            }.joinToString(",")

            val directText = candidate.raw.text?.normalizeWhitespace(MAX_TEXT_LEN)
            val directDesc = candidate.raw.contentDescription?.normalizeWhitespace(MAX_DESC_LEN)
            val hintSnippet = candidate.raw.hintText?.normalizeWhitespace(MAX_HINT_LEN)
            // Harvest a concise label from visible child nodes when a clickable container is unlabeled
            val harvestedLabel = if (candidate.raw.isClickable && directText.isNullOrBlank() && directDesc.isNullOrBlank() && hintSnippet.isNullOrBlank()) {
                extractChildLabel(candidate.raw, maxDepth = 2)?.normalizeWhitespace(MAX_DESC_LEN)
            } else {
                null
            }
            val textSnippet = directText
            val descSnippet = directDesc?.takeIf { it != textSnippet } ?: harvestedLabel
            val shortResId = candidate.raw.viewIdResourceName
                ?.substringAfterLast("/")
                ?.takeIf { it.isNotBlank() && it.length <= 28 }

            if (textSnippet?.contains("loading", ignoreCase = true) == true ||
                textSnippet?.contains("fetching", ignoreCase = true) == true
            ) {
                hasLoadingCopy = true
            }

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
                enabled = candidate.raw.isEnabled,
                selected = candidate.raw.isSelected,
                semanticRole = role.wireValue,
            )

            val formattedLine = formatCompactLine(pruned, flags, role)
            val isPriority = role in priorityRoles
            val effectiveMax = if (isPriority) maxChars else (maxChars - remainingPriorityChars)
            if (lineBuilder.length + formattedLine.length + 1 > effectiveMax) {
                continue
            }
            if (isPriority) {
                remainingPriorityChars = (remainingPriorityChars - (formattedLine.length + 1)).coerceAtLeast(0)
            }

            nextId++
            if (pruned.clickable && pruned.enabled) clickableCount++
            prunedNodes += pruned
            targets[nodeId] = NodeTarget(
                nodeId = nodeId,
                bounds = candidate.raw.bounds,
                viewIdResourceName = candidate.raw.viewIdResourceName,
                rawText = candidate.raw.text,
                contentDescription = candidate.raw.contentDescription,
                className = candidate.raw.className,
                semanticRole = role,
            )
            lineBuilder.append(formattedLine).append('\n')

            // Build structural signature ignoring transient numeric counters/timestamps.
            structureBuilder
                .append(pruned.cls).append(':')
                .append(pruned.resId ?: "").append(':')
                .append(flags).append(':')
                .append((pruned.text ?: pruned.desc ?: "").replace(Regex("""\d+"""), "#"))
                .append(';')
        }

        val isLoadingState = (hasProgressSpinner || hasLoadingCopy) && clickableCount <= 2
        val assessment = semanticUiAnalyzer.assessScreen(
            packageName = redactedRoot.packageName,
            nodes = prunedNodes,
            isLoading = isLoadingState,
        )
        val semanticsHeader = "STATE:${assessment.semanticSummary}\n"
        val rawBody = lineBuilder.toString().trimEnd()
        val combinedText = if (semanticsHeader.length + rawBody.length <= maxChars) {
            semanticsHeader + rawBody
        } else {
            rawBody
        }
        return PrunedScreen(
            packageName = redactedRoot.packageName,
            nodes = prunedNodes,
            nodeTargets = targets,
            compactText = combinedText,
            screenHash = sha256(rawBody),
            structuralFingerprint = sha256(structureBuilder.toString()),
            clickableCount = clickableCount,
            estimatedTokens = (combinedText.length + 3) / 4,
            isLoading = isLoadingState,
            navigationState = assessment.navigationState,
            dialogKind = assessment.dialogKind,
            semanticSummary = assessment.semanticSummary,
        )
    }

    private fun formatCompactLine(node: PrunedUiNode, flags: String, role: UiSemanticRole): String {
        val roleTag = when (role) {
            UiSemanticRole.SEARCH_INPUT,
            UiSemanticRole.SEARCH_TRIGGER,
            UiSemanticRole.LOCATION_SELECTOR,
            UiSemanticRole.ADDRESS_INPUT,
            UiSemanticRole.CART_BUTTON,
            UiSemanticRole.CHECKOUT_CTA,
            UiSemanticRole.SEND_ACTION,
            UiSemanticRole.ATTACHMENT_BUTTON,
            UiSemanticRole.FILE_PICKER_OPTION,
            UiSemanticRole.MEDIA_OR_GALLERY,
            UiSemanticRole.FILTER_SORT_CONTROL,
            UiSemanticRole.CONFIRMATION_CTA,
            UiSemanticRole.DIALOG_DISMISS,
            -> "|role=${role.wireValue}"
            else -> ""
        }
        return buildString {
            append('#').append(node.nodeId).append(' ').append(node.cls)
            if (flags.isNotEmpty() || roleTag.isNotEmpty()) {
                append(" [").append(flags).append(roleTag).append(']')
            }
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

    private fun extractChildLabel(node: RawUiNode, maxDepth: Int): String? {
        if (maxDepth <= 0) return null
        val collected = mutableListOf<String>()
        fun walk(current: RawUiNode, depth: Int) {
            if (depth > maxDepth || collected.size >= 2) return
            for (child in current.children) {
                if (!child.isVisibleToUser || child.isClickable) continue
                val label = child.text?.takeIf { it.isNotBlank() }
                    ?: child.contentDescription?.takeIf { it.isNotBlank() }
                if (label != null) {
                    collected += label.trim()
                    if (collected.size >= 2) return
                } else {
                    walk(child, depth + 1)
                }
            }
        }
        walk(node, 1)
        return collected.takeIf { it.isNotEmpty() }?.joinToString(" · ")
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
        const val DEFAULT_MAX_NODES = 60
        const val DEFAULT_MAX_CHARS = 3200
        private const val MAX_TEXT_LEN = 80
        private const val MAX_DESC_LEN = 60
        private const val MAX_HINT_LEN = 40
    }
}
