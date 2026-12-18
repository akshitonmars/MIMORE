package com.mimore.app.intelligence.knowledge

import com.mimore.app.perception.PrunedScreen
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

data class AppWorkflowHint(
    val workflowName: String,
    val semanticSequence: List<String>,
    val adaptabilityNote: String = "Match against live screen semantic roles; adapt if app layout changed.",
)

data class AppKnowledgeModule(
    val moduleId: String,
    val displayName: String,
    val domainCategory: String,
    val packagePrefixes: List<String>,
    val goalKeywords: List<String>,
    val workflows: List<AppWorkflowHint>,
    val interfaceGuidance: List<String>,
    val safetyGuidance: String = "",
)

/**
 * Modular, extensible application intelligence registry.
 * Retrieves only the single relevant domain/app module for the current screen or goal
 * instead of packing all app rules into one giant prompt.
 */
@Singleton
class AppKnowledgeRegistry @Inject constructor() {

    private val modules = CopyOnWriteArrayList<AppKnowledgeModule>(defaultModules())

    fun registerModule(module: AppKnowledgeModule) {
        modules.removeAll { it.moduleId == module.moduleId }
        modules.add(0, module)
    }

    fun listModules(): List<AppKnowledgeModule> = modules.toList()

    fun matchRelevantModule(
        packageName: String,
        goal: String,
        screen: PrunedScreen? = null,
    ): AppKnowledgeModule? {
        val pkgLower = packageName.trim().lowercase()
        val goalLower = goal.trim().lowercase()

        // 1. Strongest signal: live foreground package match
        if (pkgLower.isNotBlank()) {
            modules.firstOrNull { mod ->
                mod.packagePrefixes.any { prefix -> pkgLower.startsWith(prefix.lowercase()) }
            }?.let { return it }
        }

        // 2. Goal keywords + screen content match
        val screenSignals = screen?.nodes?.take(12)?.joinToString(" ") {
            listOfNotNull(it.text, it.desc).joinToString(" ")
        }?.lowercase().orEmpty()
        val searchText = "$goalLower $screenSignals"

        var bestModule: AppKnowledgeModule? = null
        var bestScore = 0
        for (mod in modules) {
            val score = mod.goalKeywords.count { kw -> searchText.contains(kw) }
            if (score > bestScore) {
                bestScore = score
                bestModule = mod
            }
        }
        return if (bestScore > 0) bestModule else null
    }

    fun formatCompactModuleContext(module: AppKnowledgeModule, goal: String): String {
        val goalLower = goal.lowercase()
        val prioritizedWorkflow = module.workflows
            .maxByOrNull { wf ->
                wf.workflowName.lowercase().split(" ").count { word ->
                    word.length >= 3 && goalLower.contains(word)
                }
            } ?: module.workflows.firstOrNull()

        return buildString {
            append(module.displayName).append(" (").append(module.domainCategory).append("): ")
            if (module.interfaceGuidance.isNotEmpty()) {
                append(module.interfaceGuidance.joinToString("; ")).append(". ")
            }
            if (prioritizedWorkflow != null) {
                append("Workflow[").append(prioritizedWorkflow.workflowName).append("]: ")
                append(prioritizedWorkflow.semanticSequence.joinToString(" -> ")).append(". ")
            }
            if (module.safetyGuidance.isNotBlank()) {
                append("Safety: ").append(module.safetyGuidance).append(' ')
            }
            append("Adaptability: Verify against live accessibility roles; adapt if layout differs.")
        }.trim()
    }

    companion object {
        private fun defaultModules(): List<AppKnowledgeModule> = listOf(
            AppKnowledgeModule(
                moduleId = "whatsapp_messaging",
                displayName = "WhatsApp & Messaging",
                domainCategory = "messaging",
                packagePrefixes = listOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram", "com.google.android.apps.messaging"),
                goalKeywords = listOf("whatsapp", "message", "chat", "reply", "send", "document", "pdf", "attachment", "contact"),
                interfaceGuidance = listOf(
                    "Chat list uses search_trigger or chat row items",
                    "Conversation thread exposes attachment_button, message_input, and send_action",
                    "Attachment sheet separates file_picker_option (Document/PDF) from media_gallery (Photos/Camera)",
                ),
                workflows = listOf(
                    AppWorkflowHint(
                        workflowName = "Send document or PDF",
                        semanticSequence = listOf(
                            "Open contact chat (or search contact)",
                            "Tap attachment_button",
                            "Select file_picker_option ('Document') — NOT media_gallery",
                            "Pick requested file",
                            "Pause/confirm before tapping send_action",
                        ),
                    ),
                    AppWorkflowHint(
                        workflowName = "Draft and send chat reply",
                        semanticSequence = listOf(
                            "Open target chat thread",
                            "Type text in message_input",
                            "Require confirmation before final send_action unless VIP auto-approved",
                        ),
                    ),
                ),
                safetyGuidance = "Always distinguish preparing a draft message or selecting a recipient from actually pressing Send.",
            ),
            AppKnowledgeModule(
                moduleId = "ecommerce_quickcommerce",
                displayName = "E-Commerce & Quick Commerce",
                domainCategory = "ecommerce",
                packagePrefixes = listOf(
                    "in.amazon.mShop",
                    "com.flipkart",
                    "com.application.zomato",
                    "in.swiggy",
                    "com.zeptoconsumerapp",
                    "com.grofers.customerapp",
                    "com.myntra",
                    "com.meesho",
                ),
                goalKeywords = listOf("amazon", "flipkart", "zomato", "swiggy", "zepto", "blinkit", "buy", "order", "price", "compare", "cart", "checkout", "deliver", "pincode", "product", "filter", "sort"),
                interfaceGuidance = listOf(
                    "Top location_selector sets delivery address/pincode vs editable address_input in address sheets",
                    "Search is usually a two-stage search_trigger -> search_input",
                    "Results expose filter_sort and product cards with item buttons labeled role=add_to_cart",
                    "Opening cart (cart_button) for review is distinct from add_to_cart and final payment (checkout_cta)",
                ),
                workflows = listOf(
                    AppWorkflowHint(
                        workflowName = "Add items to cart or order",
                        semanticSequence = listOf(
                            "Tap search_trigger -> type item in search_input -> tap role=add_to_cart on matching product",
                            "Stop add_to_cart immediately once requested item quantities are met; do not add extra unrelated items",
                            "Tap role=cart_button to open cart_review and verify requested items/quantities before done",
                            "Stop for user confirmation before any checkout_cta or payment tap",
                        ),
                    ),
                    AppWorkflowHint(
                        workflowName = "Compare prices & inspect product",
                        semanticSequence = listOf(
                            "Verify delivery location_selector if relevant",
                            "Tap search_trigger -> type item in search_input",
                            "Use filter_sort if requested, capture product titles/prices in summary_cards",
                        ),
                    ),
                ),
                safetyGuidance = "Never tap Place Order, Proceed to Pay, or Checkout without explicit confirmation.",
            ),
            AppKnowledgeModule(
                moduleId = "maps_navigation",
                displayName = "Maps & Places",
                domainCategory = "maps",
                packagePrefixes = listOf("com.google.android.apps.maps", "net.osmand", "com.ubercab", "com.olacabs"),
                goalKeywords = listOf("map", "maps", "directions", "route", "navigate", "nearby", "distance", "eta", "restaurant near", "petrol", "hospital", "address"),
                interfaceGuidance = listOf(
                    "Search trigger at top opens place search_input",
                    "Place sheets show ratings, hours, ETA, and Directions vs Start buttons",
                ),
                workflows = listOf(
                    AppWorkflowHint(
                        workflowName = "Find place & inspect route/ETA",
                        semanticSequence = listOf(
                            "Tap search_trigger -> type place query",
                            "Select matching place listing or inspect top results",
                            "Tap Directions to view travel time and distance",
                        ),
                    ),
                ),
            ),
            AppKnowledgeModule(
                moduleId = "browser_media",
                displayName = "Browser & Media Apps",
                domainCategory = "browser_media",
                packagePrefixes = listOf("com.android.chrome", "org.mozilla.firefox", "com.google.android.youtube", "com.google.android.googlequicksearchbox"),
                goalKeywords = listOf("chrome", "browser", "search web", "website", "article", "youtube", "video", "open link"),
                interfaceGuidance = listOf(
                    "Top address/omnibox acts as search_trigger then search_input",
                    "Web content may render inside WebView — scroll or use normalized coordinates if nodes lack clickable flags",
                ),
                workflows = listOf(
                    AppWorkflowHint(
                        workflowName = "Search & summarize web/media page",
                        semanticSequence = listOf(
                            "Focus search_trigger / omnibox -> type query + submit",
                            "Open result -> wait for page settle -> inspect/scroll content -> summarize cleanly",
                        ),
                    ),
                ),
            ),
            AppKnowledgeModule(
                moduleId = "system_files_settings",
                displayName = "Android System, Files & Settings",
                domainCategory = "system",
                packagePrefixes = listOf("com.android.settings", "com.google.android.documentsui", "com.android.documentsui", "com.android.intentresolver", "com.android.systemui"),
                goalKeywords = listOf("wifi", "wi-fi", "bluetooth", "brightness", "battery", "settings", "volume", "notifications", "storage", "file", "pdf"),
                interfaceGuidance = listOf(
                    "Prefer open_settings shortcut for device toggles when package isn't already open",
                    "Document picker lists PDFs/downloads via searchable header or list items",
                ),
                workflows = listOf(
                    AppWorkflowHint(
                        workflowName = "Adjust system setting",
                        semanticSequence = listOf(
                            "Use open_settings target if applicable",
                            "Inspect toggle/list item semantic state before tapping",
                        ),
                    ),
                ),
            ),
        )
    }
}
