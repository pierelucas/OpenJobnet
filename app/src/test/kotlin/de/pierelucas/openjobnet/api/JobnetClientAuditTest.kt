package de.pierelucas.openjobnet.api

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Regressions from the audit on 2026-12-04. */
class JobnetClientAuditTest {
    private lateinit var server: MockWebServer
    private lateinit var client: JobnetClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = JobnetClient(baseUrl = server.url("/v1/").toString())
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun rowsWithoutIdGetNegativeIds() = runBlocking {
        server.enqueue(
            MockResponse.Builder().code(200)
                .body("""{"messages":[{"subject":"A"},{"id":7,"subject":"B"}]}""").build(),
        )
        val rows = client.messages("t")
        assertEquals(-1, rows[0].id)
        assertEquals(7, rows[1].id)
    }

    @Test
    fun jsonNullIsNotTheWordNull() = runBlocking {
        server.enqueue(
            MockResponse.Builder().code(200)
                .body("""{"applicant":{"firstName":"Max","lastName":null,"email":null}}""").build(),
        )
        val info = client.userInfo("t")
        assertEquals("Max", info.name)
        assertNull(info.email)
    }

    @Test
    fun attachmentNameIsFullyEncoded() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("x").build())
        client.messageAttachment("t", 5, "Zeugnis #1 Müller?.pdf")
        val path = server.takeRequest().url.encodedPath
        assertEquals("/v1/message/5/attachment/Zeugnis%20%231%20M%C3%BCller%3F.pdf", path)
    }

    @Test
    fun optionalReadStillReports401() = runBlocking {
        server.enqueue(MockResponse.Builder().code(401).body("{}").build())
        try {
            client.editor("t")
            fail("401 must escape so the session can refresh")
        } catch (error: JobnetException) {
            assertEquals(401, error.status)
        }
    }

    @Test
    fun optionalReadSwallowsOtherErrors() = runBlocking {
        server.enqueue(MockResponse.Builder().code(500).body("{}").build())
        assertNull(client.questionnaire("t"))
    }

    @Test
    fun editorUsesPatchAndRequiresJobnetSuccessStatus() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"status":0}""").build())
        server.enqueue(MockResponse.Builder().body("""{"status":1}""").build())
        val changes = kotlinx.serialization.json.buildJsonObject {
            put("ready_move", kotlinx.serialization.json.JsonPrimitive(1))
        }

        assertTrue(client.saveEditor("t", changes, "de"))
        val request = server.takeRequest()
        assertTrue(request.method == "PATCH")
        assertTrue(request.url.encodedPath == "/v1/user")
        assertTrue(request.url.queryParameter("lang") == "de")
        assertTrue(request.body?.utf8() == changes.toString())
        assertFalse(client.saveEditor("t", changes, "de"))
    }

    @Test
    fun saveEditorReports401() = runBlocking {
        server.enqueue(MockResponse.Builder().code(401).body("{}").build())
        val result = runCatching { client.saveEditor("t", kotlinx.serialization.json.JsonObject(emptyMap())) }
        assertTrue((result.exceptionOrNull() as? JobnetException)?.status == 401)
    }

    @Test
    fun absoluteHttpAdLinkIsNotPrefixed() {
        assertEquals("https://example.org/ad", JobModel(jobLink = "http://example.org/ad").adUrl)
        assertEquals("https://applicant.jobnews.info/job/1", JobModel(jobLink = "/job/1").adUrl)
    }
}
