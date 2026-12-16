package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.ApplicationContacts
import de.pierelucas.openjobnet.session.ContactPrivacy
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

    @Test
    fun hiddenContactsProduceExactlyTheSameRequestsAsEmptyFields() = runBlocking {
        val generator = LetterGenerator(OkHttpClient(), httpsOnly = false)
        val config = LlmConfig(server.url("/v1").toString(), "m", "k")
        suspend fun request(person: ApplicantProfile, privacy: ContactPrivacy): String {
            server.enqueue(reply("### ANSCHREIBEN\nText.\n### E-MAIL\nAnbei."))
            val contacts = ApplicationContacts(person, privacy)
            generator.generate(config, contacts.profile, job, WritingStyle.Formal, contacts.text("Kurz schreiben."))
            return server.takeRequest().body!!.utf8()
        }
        for (privacy in listOf(ContactPrivacy(true, false), ContactPrivacy(false, true), ContactPrivacy(true, true))) {
            val empty = profile.copy(phone = if (privacy.hidePhone) "" else profile.phone,
                email = if (privacy.hideEmail) "" else profile.email)
            val actual = request(profile, privacy)
            assertEquals(request(empty, ContactPrivacy()), actual)
            assertEquals(!privacy.hidePhone, actual.contains("Telefon: 0571 1"))
            assertEquals(!privacy.hideEmail, actual.contains("E-Mail: max@example.org"))
            assertFalse(actual.contains("ausgeblendet"))
            assertFalse(actual.contains("verborgen"))
        }
    }

    @Test
    fun removesContactCommentaryAndInventedDataInBothSections() = runBlocking {
        server.enqueue(reply("""
            ### ANSCHREIBEN
            Sehr geehrter Herr Meier,

            Ich arbeite gern im Team. Meine Kontaktdaten wurden ausgeblendet. Ich kenne die Küche.
            Telefon: +49 171 1234567
            E-Mail: erfunden@example.org
            ### E-MAIL
            Anbei meine Bewerbung. Aus Datenschutzgründen wurde meine E-Mail-Adresse entfernt.
            Meine Telefonnummer ist nicht hinterlegt.
        """.trimIndent()))
        val result = LetterGenerator(OkHttpClient(), httpsOnly = false).generate(
            LlmConfig(server.url("/v1").toString(), "m", "k"), profile.copy(phone = "", email = ""),
            job, WritingStyle.Formal, "",
        )
        assertTrue(result.usedLlm)
        assertTrue(result.letter.contains("Ich arbeite gern im Team. Ich kenne die Küche."))
        assertTrue(result.mail.contains("Anbei meine Bewerbung."))
        for (term in listOf("ausgeblendet", "Kontaktdaten", "1234567", "@", "Datenschutz", "Telefon", "hinterlegt")) {
            assertFalse(term, (result.letter + result.mail).contains(term, ignoreCase = true))
        }
    }

    @Test
    fun keepsLegitimateTelephoneExperienceAndVisibleEmail() = runBlocking {
        server.enqueue(reply("""
            ### ANSCHREIBEN
            Die Beratung am Telefon ist für mich keine Herausforderung. Meine Telefonnummer wurde verborgen.
            ### E-MAIL
            Anbei meine Bewerbung.
            max@example.org
        """.trimIndent()))
        val result = LetterGenerator(OkHttpClient(), httpsOnly = false).generate(
            LlmConfig(server.url("/v1").toString(), "m", "k"), profile.copy(phone = ""),
            job, WritingStyle.Formal, "",
        )
        assertTrue(result.letter.contains("Beratung am Telefon"))
        assertFalse(result.letter.contains("verborgen"))
        assertTrue(result.mail.contains(profile.email))
    }
}
