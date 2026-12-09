package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.CoverDraft
import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.WritingStyle
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** An LLM failure must be visible to the caller, so nothing is sent with the template text. */
class LlmFailureTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = server.close()

    private val profile = ApplicantProfile("Max Mustermann", "Weg 1", "32423", "Minden", "0170", "max@example.org", "")
    private val job = JobSnapshot(id = 1, title = "Erzieher", company = "Kita", location = "Minden")

    @Test
    fun serverErrorMarksLlmFailed() = runBlocking {
        server.enqueue(MockResponse.Builder().code(500).body("{}").build())
        val result = LetterGenerator(OkHttpClient(), httpsOnly = false).generate(
            LlmConfig(server.url("/v1").toString(), "m", "k"), profile, job, WritingStyle.Standard, "",
        )
        assertTrue(result.llmFailed)
        assertFalse(result.usedLlm)
        assertTrue(result.letter.contains("Sehr geehrte Damen und Herren"))
    }

    @Test
    fun noLlmConfiguredIsNotAFailure() = runBlocking {
        val result = LetterGenerator(OkHttpClient()).generate(
            LlmConfig("", "", ""), profile, job, WritingStyle.Standard, "",
        )
        assertFalse(result.llmFailed)
        assertFalse(result.usedLlm)
    }

    @Test
    fun disabledLlmUsesTemplateAndCanBeReenabledWithTheSameConfiguration() = runBlocking {
        server.enqueue(MockResponse.Builder().code(500).body("{}").build())
        val config = LlmConfig(server.url("/v1").toString(), "m", "k", enabled = false)
        val generator = LetterGenerator(OkHttpClient(), httpsOnly = false)

        val disabled = generator.generate(config, profile, job, WritingStyle.Standard, "")

        assertTrue(config.configured)
        assertFalse(disabled.usedLlm)
        assertFalse(disabled.llmFailed)
        assertEquals(LetterTemplates.letter(WritingStyle.Standard, profile, job), disabled.letter)
        assertEquals(0, server.requestCount)

        val enabled = generator.generate(config.copy(enabled = true), profile, job, WritingStyle.Standard, "")

        assertTrue(enabled.llmFailed)
        assertEquals(1, server.requestCount)
        assertEquals("Bearer k", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun httpUrlIsRefusedWithoutAnyRequest() = runBlocking {
        val result = LetterGenerator(OkHttpClient()).generate(
            LlmConfig(server.url("/v1").toString(), "m", "k"), profile, job, WritingStyle.Standard, "",
        )
        assertTrue(result.llmFailed)
        assertTrue(result.warning!!.contains("https"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun templateFlagSurvivesSerializationAndOldFilesLoadWithoutIt() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val held = CoverDraft(id = "a", job = job, templateFallback = true)
        assertTrue(json.decodeFromString<CoverDraft>(json.encodeToString(held)).templateFallback)
        val old = """{"id":"b","job":{"id":1}}"""
        assertFalse(json.decodeFromString<CoverDraft>(old).templateFallback)
        assertEquals(null, json.decodeFromString<CoverDraft>(old).usedLlm)
        val withLlm = CoverDraft(id = "c", job = job, usedLlm = true)
        assertEquals(true, json.decodeFromString<CoverDraft>(json.encodeToString(withLlm)).usedLlm)
    }
}

class LlmConfigTest {
    @Test
    fun customEndpointWithoutKeyCountsAsConfigured() {
        // Otherwise a wrong or missing key silently turned into the template text.
        assertTrue(LlmConfig("https://llm.example.org/v1", "m", "").configured)
        assertFalse(LlmConfig("https://api.openai.com/v1", "m", "").configured)
        assertFalse(LlmConfig("https://llm.example.org/v1", "", "").configured)
    }
}
