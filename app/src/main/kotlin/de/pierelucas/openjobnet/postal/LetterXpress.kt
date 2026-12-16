package de.pierelucas.openjobnet.postal

import cz.msebera.android.httpclient.client.config.RequestConfig
import cz.msebera.android.httpclient.client.methods.HttpEntityEnclosingRequestBase
import cz.msebera.android.httpclient.entity.ContentType
import cz.msebera.android.httpclient.entity.StringEntity
import cz.msebera.android.httpclient.impl.client.HttpClients
import cz.msebera.android.httpclient.util.EntityUtils
import kotlinx.serialization.json.*
import java.net.URI
import java.security.MessageDigest
import java.util.Base64

interface PostalProvider {
    fun balance(): Int
    fun price(options: PrintOptions, pages: Int): Int
    fun submit(order: Order, options: PrintOptions, bytes: ByteArray): Order
    fun refresh(order: Order): Order
    fun cancel(order: Order): Order
}

private fun JsonObject.cents(key: String) = getValue(key).jsonPrimitive.content.toBigDecimal()
    .movePointRight(2).intValueExact().also { require(it >= 0) }

class LetterXpress(private val auth: Credentials, private val transport: (String, String, String) -> String = ::exchange) : PostalProvider {
    private fun request(method: String, path: String, letter: JsonObject? = null): JsonObject {
        require(auth.configured) { "Bitte LetterXpress einrichten." }
        val payload = buildJsonObject {
            putJsonObject("auth") {
                put("username", auth.user)
                put("apikey", auth.key)
                put("mode", if (auth.test) "test" else "live")
            }
            if (letter != null) put("letter", letter)
        }
        val response = Json.parseToJsonElement(transport(method, path, payload.toString())).jsonObject
        val status = response.getValue("status").jsonPrimitive.int
        check(status in 200..299) { "LetterXpress meldet Fehler $status. Zugang und Auftrag prüfen." }
        return response
    }

    override fun balance(): Int {
        val data = request("GET", "balance").getValue("data").jsonObject
        require(data.getValue("currency").jsonPrimitive.content == "EUR")
        return data.cents("balance")
    }

    private fun spec(options: PrintOptions, pages: Int? = null) = buildJsonObject {
        put("color", if (options.color) "4" else "1")
        put("mode", if (options.duplex) "duplex" else "simplex")
        put("shipping", "national")
        if (pages != null) put("pages", pages)
        if (options.c4) put("c4", 1)
    }

    override fun price(options: PrintOptions, pages: Int) = request("GET", "price", buildJsonObject {
        put("specification", spec(options, pages))
    }).getValue("data").jsonObject.cents("price").also { require(it > 0) }

    override fun submit(order: Order, options: PrintOptions, bytes: ByteArray): Order {
        require(order.test == auth.test && order.account == auth.user && order.id == null)
        val encoded = Base64.getEncoder().encodeToString(bytes)
        val sum = MessageDigest.getInstance("MD5").digest(encoded.toByteArray()).joinToString("") { "%02x".format(it) }
        val data = request("POST", "printjobs", buildJsonObject {
            put("base64_file", encoded)
            put("base64_file_checksum", sum)
            put("filename_original", order.reference + ".pdf")
            put("specification", spec(options))
        }).getValue("data")
        return readOrder(order, if (data is JsonArray) data.single().jsonObject else data.jsonObject)
    }

    private fun readOrder(order: Order, data: JsonObject): Order {
        val id = data.getValue("id").jsonPrimitive.long
        require(id > 0 && (order.id == null || order.id == id))
        return order.copy(id = id, status = data.getValue("status").jsonPrimitive.content)
    }

    override fun refresh(order: Order): Order {
        require(auth.user == order.account && auth.test == order.test)
        if (order.id != null) return readOrder(order, request("GET", "printjobs/${order.id}").getValue("data").jsonObject)
        val jobs = request("GET", "printjobs").getValue("data").jsonObject.getValue("printjobs").jsonArray
        val match = jobs.map { it.jsonObject }.singleOrNull {
            it["filename_original"]?.jsonPrimitive?.content == order.reference + ".pdf"
        } ?: error("Auftrag nicht eindeutig gefunden. Bitte im LetterXpress-Konto prüfen.")
        return readOrder(order, match)
    }

    override fun cancel(order: Order): Order {
        require(auth.user == order.account && auth.test == order.test && order.cancellable(System.currentTimeMillis()))
        request("DELETE", "printjobs/${order.id}")
        return order.copy(status = "canceled")
    }
}

// LXP requires a JSON body even on GET and DELETE. Never redirect credentials or retry a paid POST.
private fun exchange(verb: String, path: String, body: String): String {
    val request = object : HttpEntityEnclosingRequestBase() {
        override fun getMethod() = verb
    }.apply {
        uri = URI.create("https://api.letterxpress.de/v3/$path")
        entity = StringEntity(body, ContentType.APPLICATION_JSON)
        config = RequestConfig.custom().setConnectTimeout(15000).setSocketTimeout(60000).build()
    }
    return HttpClients.custom().disableAutomaticRetries().disableRedirectHandling().disableCookieManagement()
        .build().use { client ->
            client.execute(request).use {
                val status = it.statusLine.statusCode
                check(status in 200..299) { "LetterXpress meldet HTTP $status. Zugang und Auftrag prüfen." }
                EntityUtils.toString(it.entity, Charsets.UTF_8)
            }
        }
}
