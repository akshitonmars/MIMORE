package com.mimore.app.intelligence.knowledge

import android.os.Build
import com.mimore.app.intelligence.knowledge.android.AndroidKnowledgeRecord
import com.mimore.app.intelligence.knowledge.android.AndroidKnowledgeRepository
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.ScreenDialogKind
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Structured Android OS knowledge base that selects only the OS interaction
 * patterns relevant to the current screen state, goal, SDK version, and OEM.
 */
@Singleton
class AndroidKnowledgeEngine @Inject constructor(
    private val repository: AndroidKnowledgeRepository,
) {
    constructor() : this(AndroidKnowledgeRepository())

    fun listKnowledgeRecords(): List<AndroidKnowledgeRecord> = repository.listRecords()

    fun registerKnowledgeRecord(record: AndroidKnowledgeRecord) {
        repository.registerOrUpdate(record)
    }

    fun recordOutcome(recordId: String, succeeded: Boolean) {
        repository.updateConfidence(recordId, succeeded)
    }

    fun retrieveStructuredGuidance(
        goal: String,
        screen: PrunedScreen?,
        sdkInt: Int = Build.VERSION.SDK_INT,
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        isImeVisible: Boolean = false,
        milestone: String = "",
        previousAction: String = "",
        isLoopRecovery: Boolean = false,
    ): List<String> {
        val repoRecords = repository.retrieveRelevant(
            goal = goal,
            screen = screen,
            sdkInt = sdkInt,
            manufacturer = manufacturer,
            isImeVisible = isImeVisible,
            milestone = milestone,
            previousAction = previousAction,
            isLoopRecovery = isLoopRecovery,
        )
        if (repoRecords.isNotEmpty()) {
            return repoRecords.map { it.formatCompact() }.take(3)
        }
        return retrieveOsGuidance(goal, screen, sdkInt, manufacturer, isImeVisible)
    }

    fun retrieveOsGuidance(
        goal: String,
        screen: PrunedScreen?,
        sdkInt: Int = Build.VERSION.SDK_INT,
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        isImeVisible: Boolean = false,
    ): List<String> {
        val notes = mutableListOf<String>()
        val goalLower = goal.lowercase()
        val roles = screen?.nodes?.map { it.semanticRole }.orEmpty().toSet()

        if (screen != null) {
            when (screen.dialogKind) {
                ScreenDialogKind.PERMISSION ->
                    notes += "OS Dialog: Android runtime permission prompt. Grant 'While using the app' / 'Allow' ONLY if needed for the goal; avoid permanent deny."
                ScreenDialogKind.PROMO_NUDGE ->
                    notes += "OS Pattern: Promo/rating modal blocking task. Dismiss via 'Not now', 'Skip', or Back before interacting underneath."
                ScreenDialogKind.CONFIRMATION ->
                    notes += "OS Dialog: Confirmation modal requiring review. Verify label semantics carefully before tapping confirm/cancel."
                ScreenDialogKind.INFORMATIONAL ->
                    notes += "OS Dialog: Informational dialog. Acknowledge ('OK'/'Got it') or Back once read."
                ScreenDialogKind.NONE -> Unit
            }

            if (roles.contains(UiSemanticRole.SEARCH_TRIGGER.wireValue) && !roles.contains(UiSemanticRole.SEARCH_INPUT.wireValue)) {
                notes += "UI Pattern: Visible search bar is a clickable trigger, not editable yet. Tap search_trigger first, then wait for search_input + keyboard."
            }

            when (screen.navigationState) {
                ScreenNavigationState.WEBVIEW_OR_CUSTOM ->
                    notes += "Rendering Hint: WebView/custom canvas detected. If accessibility nodeId is missing or inert, use normalized screenshot coordinates (x_pct, y_pct) or scroll."
                ScreenNavigationState.SHARE_CHOOSER ->
                    notes += "System Share Sheet (Android SDK $sdkInt): Pick target app or scroll the horizontal share row cleanly."
                ScreenNavigationState.ATTACHMENT_SHEET ->
                    notes += "Picker Pattern: Choose Document/Files for PDFs/docs rather than Gallery/Photos."
                ScreenNavigationState.SETTINGS_PANEL ->
                    notes += "Settings UI ($manufacturer SDK $sdkInt): Use list search or scroll categories; prefer direct open_settings intent when switching panels."
                else -> Unit
            }
        }

        if (isImeVisible) {
            notes += "IME Active: Soft keyboard is open; submit=true triggers IME Search/Enter cleanly."
        }

        if (sdkInt >= 33 && (goalLower.contains("photo") || goalLower.contains("file") || goalLower.contains("pdf") || goalLower.contains("document"))) {
            notes += "Storage Model (Android $sdkInt): Photos use Android Photo Picker; PDFs/documents use System Document Picker or Mimore share_file shortcut."
        }

        if (notes.isEmpty()) {
            notes += "OS Rule: Interpret UI from live semantic roles (nav/search/input/action) rather than hardcoded coordinates; verify screen state changes after every step."
        }

        return notes.take(3)
    }
}
