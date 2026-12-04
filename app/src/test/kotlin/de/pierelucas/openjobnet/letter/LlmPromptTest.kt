package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.WritingStyle
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The prompt carries the chosen variant, the salutation and only the optional fields that exist. */
class LlmPromptTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = server.close()

    private val profile = ApplicantProfile(
        "Max Mustermann", "Weg 1", "32423", "Minden", "0571 1", "max@example.org",
        "Drei Jahre Gastronomie.", availability = "ab sofort", salary = "3.000 €",
    )
    private val job = JobSnapshot(
        id = 1, title = "Koch (m/w/d)", company = "Hotel Muster\nPersonalabteilung", location = "32423 Minden, Westfalen",
        description = "Ansprechpartner: Herr Meier. Bitte mit Gehaltsvorstellung.",
    )

    private fun reply(content: String) = MockResponse.Builder().code(200)
        .body("""{"choices":[{"message":{"content":${kotlinx.serialization.json.JsonPrimitive(content)}}}]}""").build()

    @Test
    fun promptHasVariantSalutationAndOptionalFields() = runBlocking {
        server.enqueue(reply("### ANSCHREIBEN\nSehr geehrte Damen und Herren,\n\nText.\n\nMit freundlichen Grüßen\nMax\n### E-MAIL\nGuten Tag,\n\nanbei."))
        val result = LetterGenerator(OkHttpClient(), httpsOnly = false).generate(
            LlmConfig(server.url("/v1").toString(), "m", "k"), profile, job, WritingStyle.Formal, "",
        )
        val body = server.takeRequest().body!!.utf8()
        assertTrue(body.contains("ANREDE: Sehr geehrter Herr Meier,"))
        assertTrue(body.contains("VARIANTE: Sachlich-förmlich"))
        assertTrue(body.contains("Frühester Eintritt: ab sofort"))
        assertTrue(body.contains("Gehaltsvorstellung (die Anzeige fragt danach): 3.000 €"))
        assertTrue(body.contains("Titel: Koch"))
        assertFalse(body.contains("Titel: Koch (m/w/d)"))
        assertTrue(body.contains("Unternehmen: Hotel Muster"))
        assertFalse(body.contains("Personalabteilung"))
        assertTrue(body.contains("Ort: Minden"))
        assertTrue(body.contains("höchstens 300 Wörter"))
        // The model wrote a generic salutation although the ad names a contact: ours wins, in letter and mail.
        assertTrue(result.letter.startsWith("Sehr geehrter Herr Meier,"))
        assertTrue(result.mail.startsWith("Sehr geehrter Herr Meier,"))
        assertTrue(result.usedLlm)
    }

    @Test
    fun salaryAndAvailabilityStayOutOfThePromptWhenNotAskedOrEmpty() = runBlocking {
        server.enqueue(reply("### ANSCHREIBEN\nGuten Tag,\n\nText.\n\nMit freundlichen Grüßen\nMax\n### E-MAIL\nGuten Tag,\n\nanbei."))
        LetterGenerator(OkHttpClient(), httpsOnly = false).generate(
            LlmConfig(server.url("/v1").toString(), "m", "k"),
            profile.copy(availability = ""), job.copy(description = "Wir suchen Verstärkung."), WritingStyle.Short, "",
        )
        val body = server.takeRequest().body!!.utf8()
        assertFalse(body.contains("Gehaltsvorstellung ("))
        assertFalse(body.contains("Frühester Eintritt"))
        assertTrue(body.contains("ANREDE: Guten Tag,"))
        assertTrue(body.contains("höchstens 150 Wörter"))
    }

    @Test
    fun emptyLlmLetterFallsBackToTheLocalTemplateOfTheVariant() = runBlocking {
        server.enqueue(reply("### ANSCHREIBEN\n\n### E-MAIL\n"))
        val result = LetterGenerator(OkHttpClient(), httpsOnly = false).generate(
            LlmConfig(server.url("/v1").toString(), "m", "k"), profile, job, WritingStyle.Short, "",
        )
        assertEquals(LetterTemplates.letter(WritingStyle.Short, profile, job), result.letter)
        assertEquals(LetterTemplates.mail(WritingStyle.Short, profile, job), result.mail)
    }
}
