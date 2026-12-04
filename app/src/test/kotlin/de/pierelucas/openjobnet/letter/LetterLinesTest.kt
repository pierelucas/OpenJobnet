package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.session.ApplicantProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LetterLinesTest {
    private val profile = ApplicantProfile("Max Mustermann", "Musterstraße 12", "32423", "Minden", "0571 1", "max@example.org", "")
    private val empty = ApplicantProfile("", "", "", "", "", "", "")
    private val job = JobSnapshot(id = 7, title = "Koch", company = "Hotel Muster\nPersonalabteilung", location = "32423 Minden, Westfalen")

    @Test
    fun recipientGetsThePlaceWhenTheCompanyFieldLacksIt() {
        assertEquals(listOf("Hotel Muster", "Personalabteilung", "32423 Minden"), LetterLines.recipientLines(job))
    }

    @Test
    fun recipientDoesNotRepeatAPlaceThatIsThereAlready() {
        val j = job.copy(company = "Hotel Muster\nBeispielweg 5\n32423 Minden")
        assertEquals(listOf("Hotel Muster", "Beispielweg 5", "32423 Minden"), LetterLines.recipientLines(j))
    }

    @Test
    fun recipientFallsBackWithoutCompanyAndLocation() {
        assertEquals(listOf("Unternehmen"), LetterLines.recipientLines(JobSnapshot(title = "x")))
        assertEquals(listOf("Unternehmen"), LetterLines.recipientLines(JobSnapshot(company = "null", location = "-")))
    }

    @Test
    fun recipientNeverExceedsTheAddressZoneAndKeepsThePlace() {
        val j = job.copy(company = (1..9).joinToString("\n") { "Zeile $it" })
        val lines = LetterLines.recipientLines(j, 6)
        assertEquals(6, lines.size)
        assertEquals("32423 Minden", lines.last())
        assertEquals("Zeile 1", lines.first())
    }

    @Test
    fun infoRowsEndWithTheDateAndSkipMissingFields() {
        val full = LetterLines.infoRows(profile, job, "04.12.2026")
        assertEquals(listOf("Telefon", "E-Mail", "Ihre Anzeige", "Datum"), full.map { it.first })
        assertEquals("Jobnet, ID 7", full[2].second)
        val bare = LetterLines.infoRows(empty, job.copy(id = 0), "04.12.2026")
        assertEquals(listOf("Datum" to "04.12.2026"), bare)
    }

    @Test
    fun senderLinesHaveNoEmptyPartsAndNoNull() {
        assertEquals("Max Mustermann · Musterstraße 12 · 32423 Minden", LetterLines.returnAddress(profile))
        assertEquals("", LetterLines.returnAddress(empty))
        assertEquals("Musterstraße 12 · 32423 Minden", LetterLines.senderAddressLine(profile))
        assertEquals("0571 1 · max@example.org", LetterLines.senderContactLine(profile))
        assertEquals("", LetterLines.senderContactLine(empty))
        val noCity = profile.copy(zip = "", city = "")
        assertEquals("Musterstraße 12", LetterLines.senderAddressLine(noCity))
    }

    @Test
    fun subjectHasNoBetreffWordAndFallsBackToTheTitle() {
        assertEquals("Bewerbung als Koch", LetterLines.subjectOf("", job))
        assertEquals("Meine Zeile", LetterLines.subjectOf("  Meine Zeile ", job))
        assertFalse(LetterLines.subjectOf("", job).startsWith("Betreff"))
    }

    @Test
    fun letterIsCutAtTheClosingAndTheNameComesFromTheProfile() {
        val text = "Sehr geehrte Damen und Herren,\n\nText eins.\n\nText zwei.\n\nMit freundlichen Grüßen\nSomeone Else\nTel. 123"
        val c = LetterLines.compose(profile, job, text, listOf("a.pdf", "a.pdf", "b.pdf"))
        assertEquals(listOf("Sehr geehrte Damen und Herren,", "Text eins.", "Text zwei."), c.paragraphs)
        assertEquals("Mit freundlichen Grüßen", c.closing)
        assertEquals("Max Mustermann", c.name)
        assertEquals(listOf("a.pdf", "b.pdf"), c.attachments)
    }

    @Test
    fun missingClosingIsAdded() {
        val c = LetterLines.compose(profile, job, "Hallo,\n\nText.", emptyList())
        assertEquals("Mit freundlichen Grüßen", c.closing)
        assertEquals(listOf("Hallo,", "Text."), c.paragraphs)
    }

    @Test
    fun blankTextFallsBackToTheTemplateAndMarkdownIsStripped() {
        val c = LetterLines.compose(profile, job, "   ", emptyList())
        assertTrue(c.paragraphs.first().startsWith("Sehr geehrte"))
        val md = LetterLines.compose(profile, job, "## Titel\n\n**Fett** und - Punkt\n\nMit freundlichen Grüßen", emptyList())
        assertFalse(md.paragraphs.joinToString().contains("#"))
        assertFalse(md.paragraphs.joinToString().contains("**"))
    }

    @Test
    fun missingNameYieldsAnEmptyNameButNoCrash() {
        val c = LetterLines.compose(empty, job, "Hallo,\n\nMit freundlichen Grüßen", listOf("  ", "x.pdf"))
        assertEquals("", c.name)
        assertEquals(listOf("x.pdf"), c.attachments)
    }

    @Test
    fun umlautsSurvive() {
        val c = LetterLines.compose(profile, job.copy(title = "Köchin"), "Grüße aus Düsseldorf: äöüß ÄÖÜ\n\nMit freundlichen Grüßen", emptyList())
        assertEquals("Grüße aus Düsseldorf: äöüß ÄÖÜ", c.paragraphs.single())
    }
}
