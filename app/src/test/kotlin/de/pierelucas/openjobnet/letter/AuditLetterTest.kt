package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.DocumentStore
import de.pierelucas.openjobnet.local.ExportService
import de.pierelucas.openjobnet.local.CoverDraft
import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.mail.SmtpSender
import de.pierelucas.openjobnet.session.SmtpSecurity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regressions from the audit on 2026-12-04. */
class AuditLetterTest {
    private fun raw(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test
    fun contactAddressWinsAndMatchesDialog() {
        val job = raw("""{"application_email":"karriere@firma.de","contact_data":{"email":"anna@firma.de"}}""")
        assertEquals("anna@firma.de", EmailFinder.forJob("anna@firma.de", job))
    }

    @Test
    fun filteredContactFallsBackToRaw() {
        val job = raw("""{"application_email":"bewerbung@firma.de"}""")
        assertEquals("bewerbung@firma.de", EmailFinder.forJob("noreply@firma.de", job))
        assertEquals("bewerbung@firma.de", EmailFinder.forJob("info@mail.job-server.net", job))
    }

    @Test
    fun noReplyVariantsAndOwnSubdomainsAreDropped() {
        assertFalse(EmailFinder.acceptable("noreply.jobs@firma.de"))
        assertFalse(EmailFinder.acceptable("x@applicant.jobnews.info"))
        assertTrue(EmailFinder.acceptable("bewerbung@firma.de"))
        assertNull(EmailFinder.forJob(null, raw("""{"x":"no-reply-hr@firma.de"}""")))
    }

    @Test
    fun geminiModelsAreNotDuplicated() {
        val body = """{"models":[
            {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"]},
            {"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]}
        ]}"""
        assertEquals(listOf("gemini-2.5-flash"), LlmCatalog().parse(body))
    }

    @Test
    fun smtpChecksServerIdentityForTls() {
        val ssl = SmtpSender.tlsProperties(SmtpSecurity.Ssl)
        val starttls = SmtpSender.tlsProperties(SmtpSecurity.StartTls)
        assertEquals("true", ssl.getProperty("mail.smtp.ssl.checkserveridentity"))
        assertEquals("true", starttls.getProperty("mail.smtp.ssl.checkserveridentity"))
    }

    @Test
    fun documentNamesKeepUmlauts() {
        assertEquals("Zeugnis Bäckerei Müller.pdf", DocumentStore.sanitizeName("/sdcard/Zeugnis Bäckerei Müller.pdf"))
        assertEquals("a_b.pdf", DocumentStore.sanitizeName("a*b.pdf"))
    }

    @Test
    fun csvNeutralisesFormulas() {
        val draft = CoverDraft(id = "1", job = JobSnapshot(company = "=HYPERLINK(\"x\")", title = "Koch"))
        val csv = ExportService.csv(listOf(draft))
        assertTrue(csv.contains("'=HYPERLINK"))
    }
}
