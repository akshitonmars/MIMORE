package com.mimore.app.context

import com.mimore.app.perception.NodeBounds
import com.mimore.app.perception.RawUiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MimoreContextTest {

    private fun node(
        pkg: String = "com.whatsapp",
        cls: String = "android.widget.TextView",
        id: String? = null,
        text: String? = null,
        desc: String? = null,
        bounds: NodeBounds = NodeBounds(0, 0, 1080, 100),
        clickable: Boolean = false,
        editable: Boolean = false,
        scrollable: Boolean = false,
        canScrollDown: Boolean = false,
        children: List<RawUiNode> = emptyList(),
    ) = RawUiNode(
        packageName = pkg,
        className = cls,
        viewIdResourceName = id,
        text = text,
        contentDescription = desc,
        hintText = null,
        isClickable = clickable,
        isEditable = editable,
        isScrollable = scrollable,
        canScrollUp = false,
        canScrollDown = canScrollDown,
        isCheckable = false,
        isChecked = false,
        isPassword = false,
        isEnabled = true,
        isVisibleToUser = true,
        bounds = bounds,
        children = children,
    )

    @Test
    fun `isSendButtonSafe strictly rejects voice mic and accepts only explicit send`() {
        assertTrue(WhatsAppChatParser.isSendButtonSafe("com.whatsapp:id/send", "Send", null))
        assertTrue(WhatsAppChatParser.isSendButtonSafe(null, "Send", null))
        assertFalse(WhatsAppChatParser.isSendButtonSafe("com.whatsapp:id/voice_note_btn", "Voice message", null))
        assertFalse(WhatsAppChatParser.isSendButtonSafe("com.whatsapp:id/send", "Voice message", null))
        assertFalse(WhatsAppChatParser.isSendButtonSafe("com.whatsapp:id/send", "Record audio", null))
        assertFalse(WhatsAppChatParser.isSendButtonSafe("com.whatsapp:id/camera_btn", "Camera", null))
        assertFalse(WhatsAppChatParser.isSendButtonSafe("com.whatsapp:id/input_attach_button", "Attach", null))
    }

    @Test
    fun `parseFromRawTree classifies speakers presence media tags and ignores system banners`() {
        val listRows = listOf(
            // System encryption banner — must be ignored
            node(
                bounds = NodeBounds(80, 260, 1000, 340),
                children = listOf(
                    node(text = "Messages and calls are end-to-end encrypted.", bounds = NodeBounds(100, 270, 980, 330)),
                ),
            ),
            // Date divider — must be ignored
            node(
                bounds = NodeBounds(420, 350, 660, 400),
                children = listOf(
                    node(text = "Today", bounds = NodeBounds(440, 355, 640, 395)),
                ),
            ),
            // Left-aligned incoming text (THEM)
            node(
                bounds = NodeBounds(24, 420, 760, 520),
                children = listOf(
                    node(id = "com.whatsapp:id/message_text", text = "yo u free tonight? 9:12 pm", bounds = NodeBounds(32, 430, 700, 500)),
                    node(text = "9:12 pm", bounds = NodeBounds(560, 470, 690, 500)),
                ),
            ),
            // Right-aligned outgoing text with Read tick (ME)
            node(
                bounds = NodeBounds(260, 540, 1056, 640),
                children = listOf(
                    node(id = "com.whatsapp:id/message_text", text = "haan bro sunday 6pm works", bounds = NodeBounds(280, 550, 1020, 610)),
                    node(id = "com.whatsapp:id/status", desc = "Read", bounds = NodeBounds(980, 590, 1030, 620)),
                ),
            ),
            // Incoming voice note (THEM)
            node(
                bounds = NodeBounds(24, 660, 720, 760),
                children = listOf(
                    node(id = "com.whatsapp:id/voice_note_player", desc = "Voice message 0:12", bounds = NodeBounds(32, 670, 690, 750)),
                ),
            ),
        )

        val root = node(
            bounds = NodeBounds(0, 0, 1080, 2400),
            children = listOf(
                node(id = "com.whatsapp:id/conversation_contact_name", text = "Rohan", bounds = NodeBounds(140, 90, 520, 150)),
                node(id = "com.whatsapp:id/conversation_contact_status", text = "typing…", bounds = NodeBounds(140, 155, 420, 195)),
                node(
                    cls = "android.widget.ListView",
                    id = "com.whatsapp:id/list",
                    bounds = NodeBounds(0, 240, 1080, 2100),
                    scrollable = true,
                    children = listRows,
                ),
                node(
                    cls = "android.widget.EditText",
                    id = "com.whatsapp:id/entry",
                    editable = true,
                    bounds = NodeBounds(120, 2180, 860, 2300),
                ),
            ),
        )

        val snap = WhatsAppChatParser.parseFromRawTree(root, 1080, 2400)
        assertTrue(snap.isActiveChatThread)
        assertEquals("Rohan", snap.contactName)
        assertEquals(WhatsAppPresence.TYPING, snap.presence)
        assertEquals(3, snap.messages.size)
        assertEquals("THEM", snap.messages[0].speaker)
        assertEquals("yo u free tonight?", snap.messages[0].text)
        assertEquals("ME", snap.messages[1].speaker)
        assertEquals("haan bro sunday 6pm works", snap.messages[1].text)
        assertEquals("THEM", snap.messages[2].speaker)
        assertTrue(snap.messages[2].text.contains("[VOICE_NOTE]"))
        assertEquals("THEM", snap.latestSpeaker)
        assertTrue(snap.latestThemFingerprint.isNotBlank())
    }

    @Test
    fun `parseFromRawTree rejects Chats list without composer`() {
        val chatsList = node(
            bounds = NodeBounds(0, 0, 1080, 2400),
            children = listOf(
                node(text = "WhatsApp", bounds = NodeBounds(40, 90, 400, 150)),
                node(
                    cls = "androidx.recyclerview.widget.RecyclerView",
                    bounds = NodeBounds(0, 240, 1080, 2200),
                    children = listOf(node(text = "Rohan", bounds = NodeBounds(160, 280, 600, 340))),
                ),
            ),
        )
        val snap = WhatsAppChatParser.parseFromRawTree(chatsList, 1080, 2400)
        assertFalse(snap.isActiveChatThread)
    }

    @Test
    fun `ContextCommandMatcher routes natural chat handling intents`() {
        val rohan = ContextCommandMatcher.match("handle Rohan's chat on WhatsApp")
        assertNotNull(rohan)
        assertEquals("Rohan", rohan?.contactHint)

        val mom = ContextCommandMatcher.match("reply to Mom live")
        assertNotNull(mom)
        assertEquals("Mom", mom?.contactHint)

        val explicit = ContextCommandMatcher.match("open Mimore Context")
        assertNotNull(explicit)

        assertNull(ContextCommandMatcher.match("Find my latest PDF in Downloads"))
        assertNull(ContextCommandMatcher.match("Compare milk prices on Blinkit and Zepto"))
    }

    @Test
    fun `ContextMicroCopy and safety flags match human wingman phrasing`() {
        assertEquals("Your turn — money came up.", ContextMicroCopy.safetyPause("money_or_otp"))
        assertEquals("Your turn — voice note sent.", ContextMicroCopy.safetyPause("unreadable_media"))
        assertEquals("Your turn — needs your take.", ContextMicroCopy.safetyPause("emotional_conflict"))
        assertNotEquals(
            WhatsAppChatParser.computeLatestThemFingerprint(listOf(ContextTranscriptMessage("THEM", "hi"))),
            WhatsAppChatParser.computeLatestThemFingerprint(listOf(ContextTranscriptMessage("THEM", "hi"), ContextTranscriptMessage("THEM", "u free?"))),
        )
    }
}
