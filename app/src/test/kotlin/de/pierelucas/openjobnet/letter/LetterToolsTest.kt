package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.WritingStyle
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LetterToolsTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun findsApplicationMailboxAndSkipsNoReply() {
        val raw = buildJsonObject {
            put("companyName", "Kita")
            put(
                "contact",
                buildJsonObject {
                    put("email", "noreply@kita.de")
                    put("applicationEmail", "karriere@kita.de")
                },
            )
        }
        val found = EmailFinder.candidates(raw)
        assertEquals("karriere@kita.de", found.first())
        assertFalse(found.contains("noreply@kita.de"))
    }

    @Test
    fun skipsOwnDomainImageTldAndPrefersApplicationMailbox() {
        val raw = buildJsonObject {
            put("note", "logo@cdn.png info@job-server.net personal@firma.de bewerbung@firma.de")
        }
        assertEquals(listOf("bewerbung@firma.de", "personal@firma.de"), EmailFinder.candidates(raw))
    }

    @Test
    fun stripsHtmlFromJobDescription() {
        val raw = buildJsonObject {
            put("description", "<p>Wir suchen <b>Erzieher</b> mit Erfahrung.</p><p>Vollzeit ab sofort.</p>")
        }
        val text = JobText.description(raw)
        assertTrue(text.contains("Erzieher"))
        assertFalse(text.contains("<b>"))
    }

    @Test
    fun normalizeRemovesMarkdown() {
        val text = DinLetter.normalize("## Anschreiben\n\n**Sehr geehrte** Damen,\n\n- Punkt")
        assertTrue(text.contains("Anschreiben"))
        assertTrue(text.contains("Sehr geehrte"))
        assertFalse(text.contains("**"))
    }

    @Test
    fun parsesLlmSections() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(
                    """
                    {"choices":[{"message":{"content":"### ANSCHREIBEN\nSehr geehrte Damen und Herren,\n\nIch bewerbe mich.\n\nMit freundlichen Grüßen\nMax\n### E-MAIL\nGuten Tag,\n\nanbei meine Bewerbung.\n\nGrüße"}}]}
                    """.trimIndent(),
                )
                .build(),
        )
        val generator = LetterGenerator(OkHttpClient(), httpsOnly = false)
        val result = generator.generate(
            LlmConfig(server.url("/v1").toString(), "test-model", "key"),
            profile(),
            job(),
            WritingStyle.Standard,
            "",
        )
        assertTrue(result.usedLlm)
        assertTrue(result.letter.contains("Ich bewerbe mich."))
        assertTrue(result.mail.contains("anbei meine Bewerbung."))
        assertFalse(result.letter.contains("###"))

        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.url.encodedPath)
        assertEquals("Bearer key", recorded.headers["Authorization"])
    }

    @Test
    fun usesFallbackWithoutConfig() = runBlocking {
        val generator = LetterGenerator(OkHttpClient())
        val result = generator.generate(
            LlmConfig("", "", ""),
            profile(),
            job(),
            WritingStyle.Short,
            "",
        )
        assertFalse(result.usedLlm)
        assertTrue(result.letter.contains("Guten Tag,"))
        assertTrue(result.letter.contains("Max Mustermann"))
        assertTrue(result.mail.contains("Bewerbung um die Stelle als Erzieher in Minden"))
    }

    @Test
    fun fallbackHasNoLeadingIndentAndStylesDiffer() = runBlocking {
        val generator = LetterGenerator(OkHttpClient())
        val formal = generator.generate(LlmConfig("", "", ""), profile(), job(), WritingStyle.Formal, "")
        val short = generator.generate(LlmConfig("", "", ""), profile(), job(), WritingStyle.Short, "")

        assertTrue(formal.letter.lines().none { it.startsWith(" ") })
        assertTrue(short.letter.lines().none { it.startsWith(" ") })
        assertTrue(formal.letter.contains("die Sie bei Jobnet ausgeschrieben haben"))
        assertTrue(short.letter.startsWith("Guten Tag,"))
        assertTrue(formal.letter != short.letter)
        assertTrue(formal.mail.lines().none { it.startsWith(" ") })
    }

    private fun profile() = ApplicantProfile(
        name = "Max Mustermann",
        street = "Musterweg 1",
        zip = "32423",
        city = "Minden",
        phone = "0170 000000",
        email = "max@example.org",
        profileText = "Erzieher mit fünf Jahren Erfahrung.",
    )

    private fun job() = JobSnapshot(
        id = 7,
        title = "Erzieher",
        company = "Kita Sonnenschein",
        location = "Minden",
        description = "Wir suchen eine erfahrene Kraft.",
    )
}
