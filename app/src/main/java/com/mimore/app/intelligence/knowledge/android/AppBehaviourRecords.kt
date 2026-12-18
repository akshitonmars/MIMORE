package com.mimore.app.intelligence.knowledge.android

import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole

object AppBehaviourRecords {
    val entries: List<AndroidKnowledgeRecord> = listOf(
        AndroidKnowledgeRecord(
            id = "app.search.results_vs_prompt",
            domain = AndroidKnowledgeDomain.APP_BEHAVIOUR,
            category = "navigation",
            topic = "Search Results Recognition & Selection",
            description = "Once search results populate with cards, filter chips, or media items, submitting the same query again causes a redundant loop.",
            applicableConditions = KnowledgeConditions(
                navigationStates = setOf(ScreenNavigationState.SEARCH_RESULTS),
                keywords = setOf("search", "video", "product", "results", "play", "open", "select", "youtube"),
            ),
            instructions = listOf(
                "When search_results already shows relevant items for the query, inspect and tap a matching result card—do NOT re-submit the same search query.",
            ),
            source = KnowledgeSource.OBSERVED_RUNTIME,
            sourceUrl = "runtime:mimore_search_verification",
            lastVerifiedStatus = KnowledgeVerificationStatus.RUNTIME_VERIFIED,
        ),
        AndroidKnowledgeRecord(
            id = "app.media.player_controls",
            domain = AndroidKnowledgeDomain.APP_BEHAVIOUR,
            category = "ui_components",
            topic = "Media Player Playback & Engagement",
            description = "Video/audio detail screens expose player surface, Pause/Play toggle, Like/Thumbs-up, Subscribe, and Share controls.",
            applicableConditions = KnowledgeConditions(
                navigationStates = setOf(ScreenNavigationState.DETAIL_VIEW, ScreenNavigationState.SEARCH_RESULTS),
                keywords = setOf("video", "watch", "play", "like", "subscribe", "pause", "youtube", "music"),
            ),
            instructions = listOf(
                "Verify playback screen opened (player/Pause/Like/Subscribe controls visible) before attempting Like or reporting video playback complete.",
            ),
            source = KnowledgeSource.OBSERVED_RUNTIME,
            sourceUrl = "runtime:mimore_media_workflow",
            lastVerifiedStatus = KnowledgeVerificationStatus.RUNTIME_VERIFIED,
        ),
        AndroidKnowledgeRecord(
            id = "app.commerce.cart_and_checkout",
            domain = AndroidKnowledgeDomain.APP_BEHAVIOUR,
            category = "execution",
            topic = "Add-to-Cart vs Cart Review vs Checkout",
            description = "Shopping apps separate item mutation (Add/+), cart inspection (View Cart), and payment commitment (Checkout/Pay).",
            applicableConditions = KnowledgeConditions(
                semanticRoles = setOf(UiSemanticRole.ADD_TO_CART, UiSemanticRole.CART_BUTTON, UiSemanticRole.CHECKOUT_CTA),
                navigationStates = setOf(ScreenNavigationState.SEARCH_RESULTS, ScreenNavigationState.CART_OR_REVIEW, ScreenNavigationState.CHECKOUT_OR_PAYMENT),
                keywords = setOf("cart", "add", "buy", "order", "checkout", "price"),
            ),
            instructions = listOf(
                "Stop add_to_cart taps immediately once requested quantity is met, open cart_button to verify items, and ask user before checkout_cta.",
            ),
            source = KnowledgeSource.OBSERVED_RUNTIME,
            sourceUrl = "runtime:mimore_commerce_verification",
            lastVerifiedStatus = KnowledgeVerificationStatus.RUNTIME_VERIFIED,
        ),
        AndroidKnowledgeRecord(
            id = "app.states.empty_and_error",
            domain = AndroidKnowledgeDomain.APP_BEHAVIOUR,
            category = "recovery",
            topic = "Empty States, No-Results & Error Recovery",
            description = "Empty search views ('No results found', 'Try different keywords') require stopping/clarifying rather than selecting unrelated items.",
            applicableConditions = KnowledgeConditions(
                keywords = setOf("no results", "empty", "retry", "error", "offline", "unavailable"),
            ),
            instructions = listOf(
                "If a search returns no matching results, do not tap unrelated suggestions; refine once if obvious or ask_user.",
            ),
            source = KnowledgeSource.OBSERVED_RUNTIME,
            sourceUrl = "runtime:mimore_empty_state_guard",
            lastVerifiedStatus = KnowledgeVerificationStatus.RUNTIME_VERIFIED,
        ),
    )
}
