package de.pierelucas.openjobnet.api

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class JobnewsClientTest {
    @Test
    fun searchUsesGuestContractAndDecodesPage() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body(
                """{"amt":57,"jobs":[["08.12.2026",12,"Elektriker &amp; Monteur","Minden","Firma"],[null,null,"Ungültig"]],"profession_filter":[{"id":"262","tit":"Energietechnik","amt":57}],"firms":[["Firma",[57,24]]]}""",
            ).build())
            val result = JobnewsClient(server.url("/")).search(
                "Elektriker & Monteur", mapOf("prof" to "262", "location" to "1206NW31006", "employer" to "24"), 2,
            )
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/v1/jobnews/form_job_list", request.url.encodedPath)
            assertEquals("mi", request.url.queryParameter("sid"))
            assertEquals("Elektriker & Monteur", request.url.queryParameter("q"))
            assertEquals("1", request.url.queryParameter("qmode"))
            assertEquals("2", request.url.queryParameter("page"))
            assertEquals("20", request.url.queryParameter("per_page"))
            assertEquals("262", request.url.queryParameter("location_profession_id"))
            assertEquals("1206NW31006", request.url.queryParameter("location_id"))
            assertEquals("24", request.url.queryParameter("idcomp"))
            assertNull(request.headers["Authorization"])
            assertNull(request.headers["Cookie"])
            assertEquals(57, result.count)
            assertEquals(3, result.nextOffset)
            assertEquals("Elektriker & Monteur", result.jobs.single().position)
            assertEquals(JobSource.Jobnews, result.jobs.single().source)
            assertEquals("24", result.filters?.employers?.single()?.id)
        }
    }

    @Test
    fun detailKeepsIdentityAndReadsDescription() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""{"jobinfo":"<p>Beschreibung</p>"}""").build())
            val client = JobnewsClient(server.url("/"))
            val job = client.job(123, "Titel", null, null)
            val detail = client.detail(job)
            val url = server.takeRequest().url
            assertEquals("/api/v1/jobnews/jobinfo", url.encodedPath)
            assertEquals("123", url.queryParameter("job_id"))
            assertEquals(job, detail.copy(raw = null, contact = null))
            assertEquals("{\"description\":\"<p>Beschreibung</p>\"}", detail.raw.toString())
        }
    }

    @Test
    fun detailUsesContactFromTheJsonResponse() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body(
                """{"jobinfo":"<p>Beschreibung</p>","contact_data":{"email":"bewerbung@example.org","phone":"+49511123456"}}""",
            ).build())
            val client = JobnewsClient(server.url("/"))
            val result = client.detail(client.job(123, "Titel", null, null))

            assertEquals("bewerbung@example.org", result.applyEmail)
            assertEquals("+49511123456", result.contact?.phone)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun malformedAndHttpErrorsAreDifferentFromAnEmptyPage() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = JobnewsClient(server.url("/"))
            server.enqueue(MockResponse.Builder().body("""{"amt":0,"jobs":[]}""").build())
            server.enqueue(MockResponse.Builder().body("""{"message":"keine Jobs"}""").build())
            server.enqueue(MockResponse.Builder().body("""{"jobs":[]}""").build())
            server.enqueue(MockResponse.Builder().code(503).build())

            assertNull(client.search("", emptyMap(), 1).nextOffset)
            assertTrue(client.search("no match", emptyMap(), 1).jobs.isEmpty())
            val invalid = runCatching { client.search("", emptyMap(), 1) }.exceptionOrNull()
            assertTrue(invalid is JobnetException)
            assertNull((invalid as JobnetException).status)
            val unavailable = runCatching { client.search("", emptyMap(), 1) }.exceptionOrNull()
            assertEquals(503, (unavailable as JobnetException).status)
        }
    }
}
