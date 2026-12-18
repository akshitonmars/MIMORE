package com.mimore.app.intelligence.knowledge.android

import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole

object CrossAppRecords {
    val entries: List<AndroidKnowledgeRecord> = listOf(
        AndroidKnowledgeRecord(
            id = "cross_app.sharesheet.resolver",
            domain = AndroidKnowledgeDomain.CROSS_APP,
            category = "cross_app",
            topic = "Android Sharesheet & Intent Resolver",
            description = "ACTION_SEND triggers Android Sharesheet/Chooser across packages; targeted setPackage skips chooser when destination app is known.",
            applicableConditions = KnowledgeConditions(
                navigationStates = setOf(ScreenNavigationState.SHARE_CHOOSER, ScreenNavigationState.ATTACHMENT_SHEET),
                semanticRoles = setOf(UiSemanticRole.ATTACHMENT_BUTTON, UiSemanticRole.FILE_PICKER_OPTION),
                keywords = setOf("share", "send", "pdf", "file", "document", "whatsapp", "email", "forward"),
            ),
            instructions = listOf(
                "In Sharesheet/Resolver, select the destination app row directly; for local PDFs to a chat app, prefer Mimore's share_file intent.",
            ),
            sourceUrl = "https://developer.android.com/training/sharing/send",
        ),
        AndroidKnowledgeRecord(
            id = "cross_app.deep_links.web_vs_app",
            domain = AndroidKnowledgeDomain.CROSS_APP,
            category = "cross_app",
            topic = "Cross-App Deep Links & Browser Routing",
            description = "External URI intents may route to native App Links unless scoped to a browser package.",
            applicableConditions = KnowledgeConditions(
                keywords = setOf("website", "link", "open in", "chrome", "browser", "from"),
            ),
            instructions = listOf(
                "Maintain the original goal context across package switches; verify the newly opened app/host matches the requested destination.",
            ),
            sourceUrl = "https://developer.android.com/training/app-links",
        ),
        AndroidKnowledgeRecord(
            id = "cross_app.context.activity_return",
            domain = AndroidKnowledgeDomain.CROSS_APP,
            category = "cross_app",
            topic = "Returning From External Pickers & Interrupted Flows",
            description = "Document pickers and OAuth/chooser activities return results back into the calling app's task stack.",
            applicableConditions = KnowledgeConditions(
                keywords = setOf("pick", "choose", "select file", "attach", "resume", "back"),
            ),
            instructions = listOf(
                "After selecting an item in an external picker/chooser, wait for return to the calling app before tapping Send/Submit.",
            ),
            sourceUrl = "https://developer.android.com/training/basics/intents/result",
        ),
    )
}
