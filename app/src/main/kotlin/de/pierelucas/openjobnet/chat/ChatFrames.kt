package de.pierelucas.openjobnet.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Socket base from el3.n. The path segment is UserInfo.applicant.id, not the access token. */
const val CHAT_SOCKET_BASE = "wss://chat.job-server.net/ws/jwt/"

data class ChatContact(
    val id: Int,
    val name: String = "",
    val lastName: String = "",
    val photo: String = "",
    val status: String = "",
    val type: String = "",
    val rname: String = "",
    val isRtc: Boolean = false,
) {
    val title: String get() = listOf(name, lastName).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Kontakt $id" }
}

data class ChatLine(
    val id: Int,
    val body: String = "",
    val fromId: Int = 0,
    val fromType: String = "",
    val toId: Int = 0,
    val isoReadTime: String? = null,
    val isoTime: String = "",
    val status: String = "",
    val type: String = "",
) {
    fun belongsTo(contactId: Int): Boolean = fromId == contactId || toId == contactId
}

sealed interface ChatEvent {
    data object TokenAccepted : ChatEvent
    data object InvalidToken : ChatEvent
    data class Contacts(val contacts: List<ChatContact>) : ChatEvent
    data class Messages(val lines: List<ChatLine>) : ChatEvent
    /** Incoming BBB HTML from the socket. [fromId]/[toId] only when the frame actually has them. */
    data class CallLink(val url: String, val fromId: Int? = null, val toId: Int? = null) : ChatEvent
    data object Ignored : ChatEvent
}

fun chatSocketUrl(applicantId: Int): String = "$CHAT_SOCKET_BASE$applicantId/"

/** The socket authenticates with a token frame after the upgrade, not with the path. */
fun chatTokenFrame(token: String): String = buildJsonObject {
    put("token", token)
}.toString()

/** q3.b: init. Sent after `token accepted`, before the server sends roster and contacts. */
fun chatInitFrame(): String = buildJsonObject {
    put("chat", buildJsonObject {
        put("a", "init")
        put("rtc_supported", "false")
    })
}.toString()

/** n90: the contact list is requested explicitly; the init frame does not include it. */
fun chatContactsFrame(): String = buildJsonObject {
    put("chat", buildJsonObject {
        put("a", "get_contacts")
    })
}.toString()

/** q3.x: text send. whatsapp and sms are part of the frame, always false. */
fun chatSendFrame(rosterId: Int, body: String, stampSeconds: Long): String = buildJsonObject {
    put("chat", buildJsonObject {
        put("a", "send")
        put("to", "c$rosterId")
        put("body", body)
        put("stamp", stampSeconds)
        put("whatsapp", false)
        put("sms", false)
    })
}.toString()

/** q3.r, sent after "token accepted" when a contact is open. */
fun chatHistoryFrame(rosterId: Int, stampSeconds: Long): String = buildJsonObject {
    put("chat", buildJsonObject {
        put("a", "get_history")
        put("frm", "c$rosterId")
        put("stamp", stampSeconds)
    })
}.toString()

/** h20.i: read receipt. No sid, no frame. */
fun chatReadFrame(sid: String, messageId: Int): String = buildJsonObject {
    put("chat", buildJsonObject {
        put("a", "read")
        put("sid", sid)
        put("mark_read", kotlinx.serialization.json.buildJsonArray { add(JsonPrimitive(messageId)) })
    })
}.toString()

/** g20.onMenuItemClick. */
fun chatOpenCallFrame(rosterId: Int, stampSeconds: Long): String = buildJsonObject {
    put("chat", buildJsonObject {
        put("a", "open_bbb")
        put("with", kotlinx.serialization.json.buildJsonArray { add(JsonPrimitive("c$rosterId")) })
        put("stamp", stampSeconds)
    })
}.toString()

/**
 * Relative image sources get the socket base, then wss becomes https and
 * `ws/jwt/jobnet/chat/` is removed. Absolute sources are left unchanged.
 */
fun chatImageUrl(src: String): String {
    val trimmed = src.trim()
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        return de.pierelucas.openjobnet.api.upgradeToHttps(trimmed)
    }
    val prefixed = CHAT_SOCKET_BASE + trimmed.removePrefix("/")
    return prefixed.replace("wss://", "https://").replace("ws/jwt/jobnet/chat/", "")
}

fun chatImageSources(body: String): List<String> =
    Regex("""<img[^>]*src\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        .findAll(body)
        .map { chatImageUrl(it.groupValues[1]) }
        .toList()

/** First absolute href in the BBB HTML. Relative links are not given a guessed host. */
fun chatCallLink(html: String): String? =
    Regex("""href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        .find(html)
        ?.groupValues
        ?.get(1)
        ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }

const val CHAT_LINE_CALL_LINK = "bbb_link"

/**
 * Quiet stand-in for the incoming ring dialog while [de.pierelucas.openjobnet.session.Features.VIDEO_CALL]
 * is off. The body holds the (https) link so the thread can open it with ACTION_VIEW.
 */
fun callLinkChatLine(
    url: String,
    contactId: Int,
    selfId: Int,
    nowMillis: Long,
    id: Int,
): ChatLine = ChatLine(
    id = id,
    body = "Gesprächslink: " + de.pierelucas.openjobnet.api.upgradeToHttps(url.trim()),
    fromId = contactId,
    toId = selfId,
    isoTime = java.time.Instant.ofEpochMilli(nowMillis).toString(),
    type = CHAT_LINE_CALL_LINK,
)

/** Prefer the open thread, then a known from/to on the frame. Null: nowhere to attach. */
fun resolveCallLinkContact(
    fromId: Int?,
    toId: Int?,
    selfId: Int,
    currentThreadId: Int?,
    contactIds: Set<Int>,
): Int? {
    currentThreadId?.let { return it }
    fromId?.takeIf { it != selfId && (contactIds.isEmpty() || it in contactIds) }?.let { return it }
    toId?.takeIf { it != selfId && (contactIds.isEmpty() || it in contactIds) }?.let { return it }
    fromId?.takeIf { it in contactIds }?.let { return it }
    toId?.takeIf { it in contactIds }?.let { return it }
    return null
}

fun parseChatEvent(raw: String): ChatEvent {
    val root = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        ?: return ChatEvent.Ignored
    val message = root["message"]
    if (message is JsonPrimitive) {
        return when (message.content) {
            "token accepted" -> ChatEvent.TokenAccepted
            "invalid token" -> ChatEvent.InvalidToken
            else -> ChatEvent.Ignored
        }
    }
    val chat = root["chat"] as? JsonObject ?: return ChatEvent.Ignored
    val contacts = chat.array("contacts")?.mapNotNull { (it as? JsonObject)?.toContact() }.orEmpty()
    if (contacts.isNotEmpty()) return ChatEvent.Contacts(contacts)
    // The server uses `unread` for both offline messages and get_history responses.
    val lines = listOf("unread", "history", "messages")
        .firstNotNullOfOrNull { key -> chat.array(key)?.mapNotNull { (it as? JsonObject)?.toLine() } }
        .orEmpty()
    if (lines.isNotEmpty()) return ChatEvent.Messages(lines)
    val bbb = chat.string("bbb")
    if (!bbb.isNullOrBlank()) {
        // A frame without a usable link is ignored: nothing to show, and no ring dialog.
        val link = chatCallLink(bbb) ?: return ChatEvent.Ignored
        return ChatEvent.CallLink(
            url = link,
            fromId = chat.int("from_id") ?: chat.int("from"),
            toId = chat.int("to_id") ?: chat.int("to"),
        )
    }
    return ChatEvent.Ignored
}

private fun JsonObject.toContact(): ChatContact? {
    val id = int("id") ?: return null
    return ChatContact(
        id = id,
        name = string("name").orEmpty(),
        lastName = string("lastName") ?: string("last_name").orEmpty(),
        photo = string("photo").orEmpty(),
        status = string("status").orEmpty(),
        type = string("type").orEmpty(),
        rname = string("rname").orEmpty(),
        isRtc = bool("is_rtc") == true,
    )
}

private fun JsonObject.toLine(): ChatLine? {
    val id = int("id") ?: return null
    return ChatLine(
        id = id,
        body = string("body").orEmpty(),
        fromId = contactId("fromId") ?: contactId("from_id") ?: contactId("from") ?: 0,
        fromType = string("fromType") ?: string("from_type").orEmpty(),
        toId = contactId("toId") ?: contactId("to_id") ?: contactId("to") ?: 0,
        isoReadTime = string("isoReadTime") ?: string("iso_read_time"),
        isoTime = string("isoTime") ?: string("iso_time").orEmpty(),
        status = string("status").orEmpty(),
        type = string("type").orEmpty(),
    )
}

private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.contactId(key: String): Int? =
    int(key) ?: string(key)?.removePrefix("c")?.toIntOrNull()

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }

private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

private fun JsonObject.bool(key: String): Boolean? = when ((this[key] as? JsonPrimitive)?.content) {
    "true", "1" -> true
    "false", "0" -> false
    else -> null
}

