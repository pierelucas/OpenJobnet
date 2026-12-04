package de.pierelucas.openjobnet.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFrameTest {
    @Test
    fun sendFrameMatchesOriginalKeys() {
        val raw = chatSendFrame(12, "Hallo", 1_700_000_000)
        val chat = Json.parseToJsonElement(raw).jsonObject.getValue("chat").jsonObject
        assertEquals("send", chat.getValue("a").jsonPrimitive.content)
        assertEquals("c12", chat.getValue("to").jsonPrimitive.content)
        assertEquals("Hallo", chat.getValue("body").jsonPrimitive.content)
        assertEquals("1700000000", chat.getValue("stamp").jsonPrimitive.content)
        assertEquals("false", chat.getValue("whatsapp").jsonPrimitive.content)
        assertEquals("false", chat.getValue("sms").jsonPrimitive.content)
    }

    @Test
    fun readAndCallFrames() {
        val read = Json.parseToJsonElement(chatReadFrame("khl", 9)).jsonObject.getValue("chat").jsonObject
        assertEquals("read", read.getValue("a").jsonPrimitive.content)
        assertEquals("khl", read.getValue("sid").jsonPrimitive.content)
        assertEquals("9", read.getValue("mark_read").jsonArray.first().jsonPrimitive.content)

        val call = Json.parseToJsonElement(chatOpenCallFrame(4, 10)).jsonObject.getValue("chat").jsonObject
        assertEquals("open_bbb", call.getValue("a").jsonPrimitive.content)
        assertEquals("c4", call.getValue("with").jsonArray.first().jsonPrimitive.content)
    }

    @Test
    fun historyAndSocketUrl() {
        assertEquals("wss://chat.job-server.net/ws/jwt/42/", chatSocketUrl(42))
        val history = Json.parseToJsonElement(chatHistoryFrame(7, 3)).jsonObject.getValue("chat").jsonObject
        assertEquals("get_history", history.getValue("a").jsonPrimitive.content)
        assertEquals("c7", history.getValue("frm").jsonPrimitive.content)
        assertEquals("3", history.getValue("stamp").jsonPrimitive.content)
        val contacts = Json.parseToJsonElement(chatContactsFrame()).jsonObject.getValue("chat").jsonObject
        assertEquals("get_contacts", contacts.getValue("a").jsonPrimitive.content)
        val init = Json.parseToJsonElement(chatInitFrame()).jsonObject.getValue("chat").jsonObject
        assertEquals("init", init.getValue("a").jsonPrimitive.content)
        assertEquals("false", init.getValue("rtc_supported").jsonPrimitive.content)
    }

    @Test
    fun imageUrlAndCallLink() {
        assertEquals(
            "https://chat.job-server.net/ws/jwt/foto.png",
            chatImageUrl("foto.png"),
        )
        assertEquals(
            "https://chat.job-server.net/ws/jwt/bild.png",
            chatImageUrl("ws/jwt/jobnet/chat/bild.png"),
        )
        assertEquals(
            listOf("https://chat.job-server.net/ws/jwt/a.png"),
            chatImageSources("""<img src="a.png">"""),
        )
        assertEquals("https://call.example/room", chatCallLink("""<a href="https://call.example/room">join</a>"""))
        assertNull(chatCallLink("""<a href="/relative">x</a>"""))
    }

    @Test
    fun parserFollowsOriginalOrder() {
        assertEquals(ChatEvent.TokenAccepted, parseChatEvent("""{"message":"token accepted"}"""))
        assertEquals(ChatEvent.InvalidToken, parseChatEvent("""{"message":"invalid token"}"""))
        val contacts = parseChatEvent("""{"chat":{"contacts":[{"id":3,"name":"Ada","is_rtc":1}],"unread":[{"id":1,"body":"x"}]}}""")
        assertTrue(contacts is ChatEvent.Contacts)
        assertEquals("Ada", (contacts as ChatEvent.Contacts).contacts.single().name)
        assertTrue((contacts.contacts.single().isRtc))
        val messages = parseChatEvent("""{"chat":{"unread":[{"id":8,"body":"Hi","iso_read_time":null}]}}""")
        assertTrue(messages is ChatEvent.Messages)
        val call = parseChatEvent("""{"chat":{"bbb":"<a href=\"https://bbb.example/j\">x</a>"}}""")
        assertEquals(ChatEvent.CallLink("https://bbb.example/j"), call)
        assertEquals(ChatEvent.Ignored, parseChatEvent("""{"chat":{"a":"unknown"}}"""))
    }
}
