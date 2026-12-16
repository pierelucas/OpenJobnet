package de.pierelucas.openjobnet.postal

import de.pierelucas.openjobnet.local.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LetterXpressTest {
    private val auth = Credentials("test-user", "secret", true)
    private val pending = Order("abc", auth.user, true, 3, 119, System.currentTimeMillis())

    @Test fun oldDraftAndBatchSafety() {
        val old = Json.decodeFromString<CoverDraft>("""{"id":"a","job":{},"recipient":"a@example.org"}""")
        val letter = old.copy(id = "b", postal = Postal(enabled = true))
        assertFalse(old.postal.enabled)
        assertFalse(BatchPlanner.isSendable(letter))
        assertEquals(listOf(old), BatchPlanner.plan(setOf("a", "b"), listOf(old, letter), 10).toSend)
        assertTrue(letter.postal.copy(order = pending).locked)
        assertFalse(pending.copy(id = 3, status = "queue").cancellable(pending.created + 900000))
    }

    @Test fun priceAndBalance() {
        val api = LetterXpress(auth) { method, path, body ->
            assertEquals("GET", method)
            val json = Json.parseToJsonElement(body).jsonObject
            assertEquals("test", json.getValue("auth").jsonObject.getValue("mode").jsonPrimitive.content)
            if (path == "price") {
                assertFalse(body.contains("base64"))
                assertTrue(body.contains("\"pages\":3"))
                """{"status":200,"data":{"price":1.19}}"""
            } else """{"status":200,"data":{"balance":12.3,"currency":"EUR"}}"""
        }
        assertEquals(119, api.price(PrintOptions(), 3))
        assertEquals(1230, api.balance())
    }

    @Test fun testOrderAndCancel() {
        val api = LetterXpress(auth) { method, path, body ->
            if (method == "POST") {
                assertEquals("printjobs", path)
                assertTrue(body.contains("YWJj"))
                assertTrue(body.contains("f4c0128178a6a21b7a3dd76729725d91"))
                """{"status":200,"data":{"id":17,"status":"draft"}}"""
            } else {
                assertEquals("DELETE", method)
                assertEquals("printjobs/17", path)
                """{"status":200}"""
            }
        }
        val test = api.submit(pending, PrintOptions(), "abc".toByteArray())
        assertEquals(17L, test.id)
        assertEquals("canceled", api.cancel(test).status)
    }

    @Test fun missingResponseReconcilesByFilename() {
        val api = LetterXpress(auth) { method, path, _ ->
            assertEquals("GET", method)
            assertEquals("printjobs", path)
            """{"status":200,"data":{"printjobs":[{"id":28,"filename_original":"abc.pdf","status":"queue"}]}}"""
        }
        assertEquals(28L, api.refresh(pending).id)
    }

    @Test fun onlySuggestCompleteUnambiguousAddress() {
        val text = """Anschrift
Beispielstraße 15
33602 Bielefeld"""
        val a = requireNotNull(suggestedAddress(text, "Firma"))
        assertTrue(a.valid)
        assertFalse(a.confirmed)
        assertNull(suggestedAddress("Arbeitsort 33602 Bielefeld", "Firma"))
        assertNull(suggestedAddress("""$text
$text""", "Firma"))
    }

    @Test fun wrongModeCannotSubmit() {
        val api = LetterXpress(auth) { _, _, _ -> error("unexpected network call") }
        assertThrows(IllegalArgumentException::class.java) {
            api.submit(pending.copy(test = false), PrintOptions(), byteArrayOf())
        }
    }
}
