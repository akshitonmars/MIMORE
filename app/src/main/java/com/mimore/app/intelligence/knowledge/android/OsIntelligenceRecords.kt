package com.mimore.app.intelligence.knowledge.android

import com.mimore.app.perception.ScreenDialogKind
import com.mimore.app.perception.ScreenNavigationState

object OsIntelligenceRecords {
    val entries: List<AndroidKnowledgeRecord> = listOf(
        AndroidKnowledgeRecord(
            id = "os.intents.explicit_vs_implicit",
            domain = AndroidKnowledgeDomain.OS_INTELLIGENCE,
            category = "intents",
            topic = "Explicit vs Implicit Intents & App Links",
            description = "Android uses explicit component/package intents for deterministic app launches and implicit ACTION_VIEW/ACTION_SEND intents for system resolution.",
            applicableConditions = KnowledgeConditions(
                keywords = setOf("open", "website", "link", "url", "browser", "app", "intent", "share"),
            ),
            instructions = listOf(
                "Use explicit package launch for native apps, and browser-targeted ACTION_VIEW for explicit website goals so App Links do not hijack into native apps.",
            ),
            sourceUrl = "https://developer.android.com/guide/components/intents-filters",
        ),
        AndroidKnowledgeRecord(
            id = "os.lifecycle.activity_tasks",
            domain = AndroidKnowledgeDomain.OS_INTELLIGENCE,
            category = "lifecycle",
            topic = "Activity Back Stack & Task Transitions",
            description = "Launching or returning between activities pushes/pops the Android task back stack; foreground windows settle asynchronously.",
            applicableConditions = KnowledgeConditions(
                keywords = setOf("back", "return", "previous", "switch", "launch", "screen"),
            ),
            instructions = listOf(
                "Allow activity transitions to settle before acting; use global Back to pop modal/detail activities without resetting the app root.",
            ),
            sourceUrl = "https://developer.android.com/guide/components/activities/tasks-and-back-stack",
        ),
        AndroidKnowledgeRecord(
            id = "os.permissions.runtime_dialogs",
            domain = AndroidKnowledgeDomain.OS_INTELLIGENCE,
            category = "permissions",
            topic = "Runtime Permission Dialogs",
            description = "Android 6.0+ (and scoped photo/notification rules on SDK 33+) prompts dangerous permissions at runtime via PermissionController.",
            applicableConditions = KnowledgeConditions(
                dialogKinds = setOf(ScreenDialogKind.PERMISSION),
                navigationStates = setOf(ScreenNavigationState.PERMISSION_PROMPT),
                keywords = setOf("permission", "allow", "deny", "location", "microphone", "camera", "notification"),
            ),
            instructions = listOf(
                "Grant 'While using the app' / 'Allow' only when required for the current goal; avoid 'Don't ask again' unless the user rejects.",
            ),
            sourceUrl = "https://developer.android.com/training/permissions/requesting",
        ),
        AndroidKnowledgeRecord(
            id = "os.storage.scoped_and_pickers",
            domain = AndroidKnowledgeDomain.OS_INTELLIGENCE,
            category = "storage",
            topic = "Scoped Storage, Photo Picker & SAF",
            description = "Android 11+ (SDK 30+) enforces Scoped Storage and SAF; Android 13+ (SDK 33+) splits media permissions and uses Photo Picker.",
            applicableConditions = KnowledgeConditions(
                minSdk = 30,
                navigationStates = setOf(ScreenNavigationState.ATTACHMENT_SHEET, ScreenNavigationState.SHARE_CHOOSER),
                keywords = setOf("file", "pdf", "document", "photo", "image", "storage", "download", "attach"),
            ),
            instructions = listOf(
                "On SDK 30+, pick documents via System Document Picker (SAF) or Mimore share_file rather than raw filesystem paths; keep Document separate from Photo Picker.",
            ),
            sourceUrl = "https://developer.android.com/training/data-storage/shared/documents-and-other-files",
        ),
        AndroidKnowledgeRecord(
            id = "os.notifications.shade_and_quick_settings",
            domain = AndroidKnowledgeDomain.OS_INTELLIGENCE,
            category = "notifications",
            topic = "Notifications & Quick Settings",
            description = "Notifications live in SystemUI shade and support inline RemoteInput/actions; hardware toggles sit in Quick Settings or Settings panels.",
            applicableConditions = KnowledgeConditions(
                navigationStates = setOf(ScreenNavigationState.SETTINGS_PANEL),
                keywords = setOf("notification", "wifi", "bluetooth", "brightness", "do not disturb", "quick settings", "toggle"),
            ),
            instructions = listOf(
                "Prefer direct open_settings intents for Wi-Fi, Bluetooth, Display, Sound, or Battery instead of manually pulling down Quick Settings.",
            ),
            sourceUrl = "https://developer.android.com/develop/ui/views/notifications",
        ),
        AndroidKnowledgeRecord(
            id = "os.system_dialogs.modals",
            domain = AndroidKnowledgeDomain.OS_INTELLIGENCE,
            category = "system_dialogs",
            topic = "System & Confirmation Dialogs",
            description = "Modal AlertDialogs and bottom sheets intercept input until acknowledged or dismissed.",
            applicableConditions = KnowledgeConditions(
                dialogKinds = setOf(ScreenDialogKind.CONFIRMATION, ScreenDialogKind.INFORMATIONAL, ScreenDialogKind.PROMO_NUDGE),
                navigationStates = setOf(ScreenNavigationState.SYSTEM_DIALOG),
            ),
            instructions = listOf(
                "Clear blocking promo/update modals with Skip/Not now/Back before acting underneath; pause for user confirmation on destructive/consequential prompts.",
            ),
            sourceUrl = "https://developer.android.com/develop/ui/views/components/dialogs",
        ),
        AndroidKnowledgeRecord(
            id = "os.ime.keyboard_input",
            domain = AndroidKnowledgeDomain.OS_INTELLIGENCE,
            category = "navigation",
            topic = "Soft Keyboard (IME) & Search Submission",
            description = "Focused EditText fields open the IME; IME_ACTION_SEARCH/DONE submits forms cleanly.",
            applicableConditions = KnowledgeConditions(
                requiresIme = true,
                navigationStates = setOf(ScreenNavigationState.SEARCH_PROMPT),
                keywords = setOf("type", "search", "enter", "keyboard", "input"),
            ),
            instructions = listOf(
                "When IME is active on an editable search field, type with submit=true to trigger IME_ENTER without needing a separate search-button tap.",
            ),
            sourceUrl = "https://developer.android.com/develop/ui/views/touch-and-input/creating-input-method",
        ),
        AndroidKnowledgeRecord(
            id = "os.background.execution_restrictions",
            domain = AndroidKnowledgeDomain.OS_INTELLIGENCE,
            category = "os",
            topic = "Background Execution & Foreground Services",
            description = "Android 12+ restricts background activity starts unless initiated from an active foreground service or AccessibilityService.",
            applicableConditions = KnowledgeConditions(
                minSdk = 31,
                keywords = setOf("background", "battery", "service", "accessibility", "restriction"),
            ),
            instructions = listOf(
                "Wait briefly for foreground transitions when launching external activities; if rootInActiveWindow is transiently null, inspect active application windows.",
            ),
            sourceUrl = "https://developer.android.com/guide/background",
        ),
    )
}
