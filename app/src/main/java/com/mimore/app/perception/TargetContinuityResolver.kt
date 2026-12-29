package com.mimore.app.perception

import kotlin.math.abs

sealed interface TargetContinuityResult {
    data class Matched(
        val resolvedNodeId: Int?,
        val remapped: Boolean = false,
    ) : TargetContinuityResult

    data class Drifted(
        val reason: String,
    ) : TargetContinuityResult
}

/**
 * Verifies whether a planned UI target remains valid on a newly captured screen
 * even if volatile timers/counters/previews (e.g., YouTube preview timers) shifted
 * the byte-level screenHash during model planning.
 */
object TargetContinuityResolver {

    private const val MAX_CENTER_DRIFT_PX = 160

    fun verifyAndResolve(
        plannedScreen: PrunedScreen?,
        plannedNodeId: Int?,
        expectedScreenHash: String?,
        freshScreen: PrunedScreen,
        allowScrollDrift: Boolean = false,
        allowCoordinateContinuity: Boolean = false,
    ): TargetContinuityResult {
        if (expectedScreenHash.isNullOrBlank() || freshScreen.screenHash == expectedScreenHash) {
            return TargetContinuityResult.Matched(plannedNodeId, remapped = false)
        }

        if (plannedScreen == null) {
            return TargetContinuityResult.Drifted("Screen changed after planning; re-observing current UI.")
        }

        if (!plannedScreen.packageName.equals(freshScreen.packageName, ignoreCase = true)) {
            val freshLower = freshScreen.packageName.lowercase()
            val isTransientOverlay = freshLower == "com.android.systemui" || freshLower == "com.mimore.app"
            if (!isTransientOverlay) {
                return TargetContinuityResult.Drifted(
                    "Foreground app changed from ${plannedScreen.packageName} to ${freshScreen.packageName}; re-observing.",
                )
            }
        }

        if (plannedScreen.dialogKind != freshScreen.dialogKind) {
            return TargetContinuityResult.Drifted(
                "Dialog state changed (${plannedScreen.dialogKind.wireValue} -> ${freshScreen.dialogKind.wireValue}); re-observing.",
            )
        }

        val sameStructure = plannedScreen.structuralFingerprint == freshScreen.structuralFingerprint

        if (plannedNodeId == null) {
            return when {
                allowScrollDrift && freshScreen.nodes.any { it.scrollable || it.clickable } ->
                    TargetContinuityResult.Matched(null, remapped = false)
                allowCoordinateContinuity && sameStructure ->
                    TargetContinuityResult.Matched(null, remapped = false)
                else ->
                    TargetContinuityResult.Drifted("Screen layout changed before coordinate/scroll action; re-observing.")
            }
        }

        val plannedNode = plannedScreen.nodes.firstOrNull { it.nodeId == plannedNodeId }
            ?: return TargetContinuityResult.Drifted("Planned target #$plannedNodeId missing; re-observing.")
        // Virtual OCR nodes live in screen coordinates (not AccessibilityNodeInfo tree),
        // so preserve them when the foreground app & dialog state haven't shifted.
        if (plannedNode.isVirtualOcr) {
            return TargetContinuityResult.Matched(plannedNodeId, remapped = false)
        }
        val plannedBounds = parseBounds(plannedNode.bounds)

        // Direct fast check: same nodeId and exact identity + stable region
        freshScreen.nodes.firstOrNull { it.nodeId == plannedNodeId }?.let { sameIdNode ->
            if (sameIdNode.enabled && nodesShareIdentity(plannedNode, sameIdNode, sameStructure, plannedBounds)) {
                return TargetContinuityResult.Matched(sameIdNode.nodeId, remapped = false)
            }
        }

        // Re-locate on refreshed screen when dynamic sibling updates shifted node indices or timers ticked
        val bestCandidate = freshScreen.nodes
            .asSequence()
            .filter { it.enabled && it.cls == plannedNode.cls }
            .mapNotNull { candidate ->
                val score = scoreMatch(plannedNode, candidate, sameStructure, plannedBounds)
                if (score > 0) candidate to score else null
            }
            .maxByOrNull { it.second }
            ?.first

        return if (bestCandidate != null) {
            TargetContinuityResult.Matched(
                resolvedNodeId = bestCandidate.nodeId,
                remapped = bestCandidate.nodeId != plannedNodeId,
            )
        } else {
            TargetContinuityResult.Drifted(
                "Screen changed after planning and target '${plannedNode.text ?: plannedNode.desc ?: plannedNode.resId ?: "#$plannedNodeId"}' moved or disappeared.",
            )
        }
    }

    private fun nodesShareIdentity(
        planned: PrunedUiNode,
        fresh: PrunedUiNode,
        sameStructure: Boolean,
        plannedBounds: NodeBounds?,
    ): Boolean {
        if (planned.cls != fresh.cls || planned.clickable != fresh.clickable || planned.editable != fresh.editable) {
            return false
        }
        val sameResId = !planned.resId.isNullOrBlank() && planned.resId == fresh.resId
        val plannedText = normalizeLabel(planned.text)
        val freshText = normalizeLabel(fresh.text)
        val plannedDesc = normalizeLabel(planned.desc)
        val freshDesc = normalizeLabel(fresh.desc)

        val exactTextMatch = (plannedText.isNotEmpty() && plannedText == freshText) ||
            (plannedDesc.isNotEmpty() && plannedDesc == freshDesc)
        if (exactTextMatch && centerDistance(plannedBounds, parseBounds(fresh.bounds)) <= MAX_CENTER_DRIFT_PX) {
            return true
        }
        val digitNormalizedMatch = sameStructure && (
            (plannedText.isNotEmpty() && stripDigits(plannedText) == stripDigits(freshText)) ||
                (plannedDesc.isNotEmpty() && stripDigits(plannedDesc) == stripDigits(freshDesc)) ||
                (sameResId && planned.semanticRole == fresh.semanticRole)
            )
        return digitNormalizedMatch && centerDistance(plannedBounds, parseBounds(fresh.bounds)) <= 64
    }

    private fun scoreMatch(
        planned: PrunedUiNode,
        candidate: PrunedUiNode,
        sameStructure: Boolean,
        plannedBounds: NodeBounds?,
    ): Int {
        if (planned.clickable != candidate.clickable || planned.editable != candidate.editable) {
            return 0
        }
        val freshBounds = parseBounds(candidate.bounds)
        val dist = centerDistance(plannedBounds, freshBounds)
        if (dist > MAX_CENTER_DRIFT_PX) return 0

        val plannedText = normalizeLabel(planned.text)
        val freshText = normalizeLabel(candidate.text)
        val plannedDesc = normalizeLabel(planned.desc)
        val freshDesc = normalizeLabel(candidate.desc)

        val textMatch = plannedText.isNotEmpty() && plannedText == freshText
        val descMatch = plannedDesc.isNotEmpty() && plannedDesc == freshDesc
        val resIdMatch = !planned.resId.isNullOrBlank() && planned.resId == candidate.resId
        val fuzzyDigitMatch = sameStructure && (
            (plannedText.isNotEmpty() && stripDigits(plannedText) == stripDigits(freshText)) ||
                (plannedDesc.isNotEmpty() && stripDigits(plannedDesc) == stripDigits(freshDesc))
            )

        if (!textMatch && !descMatch && !fuzzyDigitMatch && !(sameStructure && resIdMatch)) {
            return 0
        }

        var score = 100 - dist.coerceAtMost(100)
        if (textMatch) score += 200
        if (descMatch) score += 160
        if (resIdMatch) score += 80
        if (fuzzyDigitMatch) score += 60
        if (planned.semanticRole == candidate.semanticRole) score += 40
        return score
    }

    private fun normalizeLabel(value: String?): String {
        return value.orEmpty().trim().lowercase().replace(Regex("\\s+"), " ")
    }

    private fun stripDigits(value: String): String {
        return value.replace(Regex("\\d+"), "#")
    }

    private fun parseBounds(raw: String): NodeBounds? {
        val cleaned = raw.trim().removePrefix("[").removeSuffix("]")
        val parts = cleaned.split(',')
        if (parts.size != 4) return null
        val l = parts[0].trim().toIntOrNull() ?: return null
        val t = parts[1].trim().toIntOrNull() ?: return null
        val r = parts[2].trim().toIntOrNull() ?: return null
        val b = parts[3].trim().toIntOrNull() ?: return null
        return NodeBounds(l, t, r, b)
    }

    private fun centerDistance(a: NodeBounds?, b: NodeBounds?): Int {
        if (a == null || b == null) return 0
        return abs(a.centerX - b.centerX) + abs(a.centerY - b.centerY)
    }
}
