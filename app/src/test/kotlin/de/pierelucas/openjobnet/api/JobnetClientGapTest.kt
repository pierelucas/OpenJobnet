package de.pierelucas.openjobnet.api

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class JobnetClientGapTest {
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
    fun draftPostsSameBodyAsSend() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())
        val payload = buildJsonObject {
            put("type_receiver", 3)
            put("subject", "Frage")
            put("body", "Text")
        }

        client.saveMessageDraft("token", payload)

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/v1/message/draft", recorded.url.encodedPath)
        assertEquals("""{"type_receiver":3,"subject":"Frage","body":"Text"}""", recorded.body?.utf8())
        assertEquals("Bearer token", recorded.headers["Authorization"])
    }

    @Test
    fun existingDraftPutsToIdPath() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())

        client.saveMessageDraft("token", buildJsonObject { put("body", "neu") }, id = 15)

        val recorded = server.takeRequest()
        assertEquals("PUT", recorded.method)
        assertEquals("/v1/message/draft/15", recorded.url.encodedPath)
    }

}
