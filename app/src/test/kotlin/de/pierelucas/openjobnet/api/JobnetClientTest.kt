package de.pierelucas.openjobnet.api

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class JobnetClientTest {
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
    fun loginPostsMobileTypeAndParsesTokens() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"access_token":"access","refresh_token":"refresh","expires_in":3600}""")
                .build(),
        )

        val result = client.login("nutzer", "geheim")

        assertEquals("access", result.accessToken)
        assertEquals("refresh", result.refreshToken)
        assertEquals(3600L, result.expiresIn)
        val recorded = server.takeRequest()
        assertEquals("/v1/login", recorded.url.encodedPath)
        val body = recorded.body?.utf8().orEmpty()
        assertTrue(body.contains("\"type\":\"mobile_android\""))
        assertTrue(body.contains("\"username\":\"nutzer\""))
    }

    @Test
    fun passwordRecoveryPostsEmailWithoutToken() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("{}").build())

        client.recoverPassword("max@example.org")

        val recorded = server.takeRequest()
        assertEquals("/v1/user/password_recovery", recorded.url.encodedPath)
        assertEquals("""{"email":"max@example.org"}""", recorded.body?.utf8().orEmpty())
        assertEquals(null, recorded.headers["Authorization"])
    }

    @Test
    fun refreshUsesEmptyType() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"access_token":"new","refresh_token":"next","expires_in":60}""")
                .build(),
        )

        client.refresh("old")

        val recorded = server.takeRequest()
        assertEquals("/v1/refresh_token", recorded.url.encodedPath)
        assertEquals("PUT", recorded.method)
        assertEquals("""{"token":"old","type":""}""", recorded.body?.utf8().orEmpty())
    }

    @Test
    fun jobsReadsNestedArrayAndKeepsRawObject() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(
                    """
                    {"data":{"jobs":[
                      {"id":11,"position":"Erzieher","companyName":"Kita","location":"Minden",
                       "jobLink":"https://example.org/11","seen":true,"in_notepad":true,
                       "work_type":"Vollzeit","contact":{"email":"karriere@kita.de"}}
                    ]}}
                    """.trimIndent(),
                )
                .build(),
        )

        val jobs = client.jobs("token")

        assertEquals(1, jobs.size)
        val job = jobs.single()
        assertEquals(11, job.id)
        assertEquals("Erzieher", job.position)
        assertEquals("Kita", job.companyName)
        assertTrue(job.seen)
        assertTrue(job.inNotepad)
        assertNotNull(job.raw)
        val recorded = server.takeRequest()
        assertEquals("/v1/jobagent/list", recorded.url.encodedPath)
        assertEquals(null, recorded.url.queryParameter("offset"))
    }

    @Test
    fun jobsPageStopsOnRepeatingOrEmptyNextPage() = runBlocking {
        server.enqueue(MockResponse.Builder().body(
            """{"jobs":[{"id":11}],"next_url":"/v1/jobagent/list?offset=12"}""",
        ).build())
        server.enqueue(MockResponse.Builder().body(
            """{"jobs":[],"next_url":"/v1/jobagent/list?offset=24"}""",
        ).build())
        server.enqueue(MockResponse.Builder().body(
            """{"jobs":[{"id":12}],"next_url":"/v1/jobagent/list?offset=24"}""",
        ).build())
        assertEquals(null, client.jobsPage("t", offset = 12).nextOffset)
        assertEquals(null, client.jobsPage("t", offset = 12).nextOffset)
        assertEquals(24, client.jobsPage("t", offset = 12).nextOffset)
    }

    @Test
    fun jobsUnescapeRepeatedEntities() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"jobs":[{"id":1,"position":"Service &amp;amp; Empfang"}]}""")
                .build(),
        )

        assertEquals("Service & Empfang", client.jobs("token").single().position)
    }

    @Test
    fun jobsReadSnakeCaseAndLooseTypes() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(
                    """
                    {"jobs":[
                      {"id":"12","position":"Erzieher","company_name":"Kita","location":"Minden",
                       "job_link":"/view/12","original_url":"https://firma.de/12","seen":1,
                       "in_notepad":0,"work_type":"Vollzeit","distance":"12.5","lastdate":"2026-11-30",
                       "contact_data":{"email":"bewerbung@firma.de","phone":"0571 123"},
                       "job_active":1}
                    ],"count":1}
                    """.trimIndent(),
                )
                .build(),
        )

        val jobs = client.jobs("token")

        assertEquals(1, jobs.size)
        val job = jobs.single()
        assertEquals(12, job.id)
        assertEquals("Kita", job.companyName)
        assertEquals("Vollzeit", job.workType)
        assertEquals(12.5, job.distance!!, 0.001)
        assertTrue(job.seen)
        assertTrue(!job.inNotepad)
        assertTrue(job.active)
        assertEquals("bewerbung@firma.de", job.applyEmail)
        assertEquals("https://applicant.jobnews.info/view/12", job.adUrl)
    }

    @Test
    fun unauthorizedJobsThrowsStatus401() = runBlocking {
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"expired"}""").build())

        val error = runCatching { client.jobs("token") }.exceptionOrNull()

        assertTrue(error is JobnetException)
        assertEquals(401, (error as JobnetException).status)
    }

    @Test
    fun uploadUsesMultipartFieldUploadDoc() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("""{"ok":true}""").build())

        client.uploadDocument("token", byteArrayOf(1, 2, 3), "lebenslauf.pdf", "application/pdf")

        val recorded = server.takeRequest()
        assertEquals("/v1/user/upload", recorded.url.encodedPath)
        assertTrue(recorded.headers["Content-Type"].orEmpty().startsWith("multipart/form-data"))
        val body = recorded.body?.utf8().orEmpty()
        assertTrue(body.contains("name=\"upload_doc\""))
        assertTrue(body.contains("filename=\"lebenslauf.pdf\""))
    }

    @Test
    fun userInfoReadsApplicantName() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(
                    """
                    {"applicant":{"firstName":"Max","lastName":"Mustermann","email":"max@example.org"},
                     "app":{"title":"Konto"}}
                    """.trimIndent(),
                )
                .build(),
        )

        val summary = client.userInfo("token")

        assertEquals("Max Mustermann", summary.name)
        assertEquals("max@example.org", summary.email)
    }

    @Test
    fun notepadRowsAreMapped() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(
                    """{"records":[{"id":3,"title":"Notiz","companyName":"Kita","text":"Inhalt"}]}""",
                )
                .build(),
        )

        val rows = client.notepad("token")

        assertEquals(1, rows.size)
        assertEquals(3, rows.single().id)
        assertEquals("Notiz", rows.single().title)
        assertEquals("Kita", rows.single().subtitle)
        assertEquals("Inhalt", rows.single().body)
    }

    @Test
    fun attachmentPathEncodesFileName() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("PDF").build())

        val bytes = client.messageAttachment("token", 9, "lebens lauf.pdf")

        assertEquals(3, bytes.size)
        assertEquals(
            "/v1/message/9/attachment/lebens%20lauf.pdf",
            server.takeRequest().url.encodedPath,
        )
    }
}
