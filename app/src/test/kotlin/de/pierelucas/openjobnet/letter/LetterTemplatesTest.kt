package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.WritingStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LetterTemplatesTest {
    private val full = ApplicantProfile(
        name = "Max Mustermann",
        street = "Musterweg 1",
        zip = "32423",
        city = "Minden",
        phone = "0571 123456",
        email = "max@example.org",
        profileText = "Ich habe drei Jahre in einer Großküche gearbeitet. Hygiene und Zeitabläufe kenne ich.",
        availability = "ab sofort",
        salary = "3.200 € brutto",
    )
    private val empty = ApplicantProfile("", "", "", "", "", "", "")
    private val job = JobSnapshot(
        id = 1,
        title = "Koch (m/w/d)",
        company = "Kita Sonnenschein\nPersonalabteilung\n32423 Minden",
        location = "32423 Minden, Westfalen",
        description = "Wir suchen Verstärkung. Bei Fragen wenden Sie sich an Frau Dr. Anna Müller, Telefon 0571 1.",
    )
    private val bare = JobSnapshot()

    private fun assertClean(text: String) {
        assertFalse("null in: $text", Regex("(?i)\\bnull\\b").containsMatchIn(text))
        assertFalse("double space in: $text", text.lines().any { it.trim().contains("  ") })
        assertFalse("leading space: $text", text.lines().any { it.startsWith(" ") })
        assertFalse("triple newline: $text", text.contains("\n\n\n"))
        assertFalse("brackets: $text", Regex("[\\[\\]{}]").containsMatchIn(text))
        assertFalse("unfilled \$: $text", text.contains("$"))
        assertTrue(text.endsWith(text.trimEnd()))
    }

    @Test
    fun everyStyleRendersCleanWithFullEmptyAndBareData() {
        for (style in WritingStyle.entries) {
            for (profile in listOf(full, empty)) {
                for (j in listOf(job, bare)) {
                    val letter = LetterTemplates.letter(style, profile, j)
                    val mail = LetterTemplates.mail(style, profile, j)
                    assertClean(letter)
                    assertClean(mail)
                    assertTrue(letter.contains("Mit freundlichen Grüßen"))
                    assertTrue(mail.contains("Mit freundlichen Grüßen"))
                    // The closing is the last thing without a name, never an empty trailing line.
                    if (profile.name.isBlank()) assertTrue(letter.endsWith("Mit freundlichen Grüßen"))
                    if (profile === full) assertTrue(letter.endsWith("Max Mustermann"))
                }
            }
        }
    }

    @Test
    fun lengthsFitLetterAndMail() {
        for (style in WritingStyle.entries) {
            val words = LetterTemplates.letter(style, full, job).split(Regex("\\s+")).size
            assertTrue("${style.name} letter has $words words", words <= style.letterWords + 40)
            val mailWords = LetterTemplates.mail(style, full, job).split(Regex("\\s+")).size
            assertTrue("${style.name} mail has $mailWords words", mailWords <= 70)
        }
    }

    @Test
    fun variantsDiffer() {
        val letters = WritingStyle.entries.map { LetterTemplates.letter(it, full, job) }
        assertEquals(letters.size, letters.toSet().size)
    }

    @Test
    fun titleLosesGenderMarkerAndCategorySuffix() {
        assertEquals("Pizzabäcker / Küchenhilfe", LetterTemplates.jobTitle("Pizzabäcker / Küchenhilfe (m/w/d) (Pizzabäcker/in)"))
        assertEquals("Küchenhelfer", LetterTemplates.jobTitle("Küchenhelfer (m/w/d) in Vollzeit"))
        assertEquals("Erzieher", LetterTemplates.jobTitle("Erzieher w/m/d"))
        assertEquals("Pflegefachkraft", LetterTemplates.jobTitle("Pflegefachkraft ( m / w / d )"))
        assertEquals("Koch", LetterTemplates.jobTitle("(m/w/d) Koch"))
        assertEquals("Elektroniker in Teilzeit und Vollzeit".let { "Elektroniker" }, LetterTemplates.jobTitle("Elektroniker in Teilzeit und Vollzeit"))
        assertEquals("", LetterTemplates.jobTitle("null"))
        assertEquals("", LetterTemplates.jobTitle(null))
    }

    @Test
    fun subjectKeepsGenderMarkerAndDropsSuffix() {
        assertEquals("Bewerbung als Koch (m/w/d)", LetterTemplates.subject(JobSnapshot(title = "Koch (m/w/d) (Koch/Köchin)")))
        assertEquals("Bewerbung um Ausbildung zum Koch (m/w/d)", LetterTemplates.subject(JobSnapshot(title = "Ausbildung zum Koch (m/w/d)")))
        assertEquals("Bewerbung um die ausgeschriebene Stelle", LetterTemplates.subject(JobSnapshot()))
    }

    @Test
    fun placeNameAndCompanyFirstLine() {
        assertEquals("Minden", LetterTemplates.placeName("32423 Minden, Westfalen"))
        assertEquals("Bad Oeynhausen", LetterTemplates.placeName("Bad Oeynhausen"))
        assertEquals("", LetterTemplates.placeName("null"))
        assertEquals("Kita Sonnenschein", LetterTemplates.firstLine("\n Kita   Sonnenschein \nPersonalabteilung"))
    }

    @Test
    fun missingFieldsLeaveNoGapsOrPlaceholders() {
        val letter = LetterTemplates.letter(WritingStyle.Standard, empty, bare)
        assertTrue(letter.startsWith("Sehr geehrte Damen und Herren,"))
        assertTrue(letter.contains("die ausgeschriebene Stelle"))
        assertFalse(letter.contains(" in ."))
        assertFalse(letter.contains("Frühester"))
        assertFalse(letter.contains("Gehalt"))
        val mail = LetterTemplates.mail(WritingStyle.Standard, empty, bare)
        assertFalse(mail.contains("\n\n\n"))
        assertTrue(mail.endsWith("Mit freundlichen Grüßen"))
        // Profile without a name, phone or e-mail: no empty signature lines.
        val mailNoName = LetterTemplates.mail(WritingStyle.Standard, full.copy(name = "", phone = ""), job)
        assertTrue(mailNoName.endsWith("max@example.org"))
    }

    @Test
    fun nullStringsInFieldsAreDropped() {
        val j = JobSnapshot(title = "Koch", company = "null", location = "null")
        val letter = LetterTemplates.letter(WritingStyle.Standard, full.copy(phone = "null"), j)
        assertFalse(letter.contains("null"))
        assertFalse(letter.contains("Koch in "))
        assertTrue(letter.contains("die Stelle als Koch habe ich"))
    }

    @Test
    fun salutationNamesContactPersonOnlyWithContext() {
        val c = LetterTemplates.findContact("Ansprechpartnerin: Frau Müller, Telefon 05 71")
        assertEquals(LetterTemplates.ContactPerson(true, "", "Müller"), c)
        assertEquals("Sehr geehrte Frau Müller,", LetterTemplates.salutation(WritingStyle.Standard, c))
        assertEquals("Guten Tag Frau Müller,", LetterTemplates.salutation(WritingStyle.Short, c))

        val dr = LetterTemplates.findContact("Bei Fragen wenden Sie sich an Frau Dr. Anna Müller, Telefon 0571 1.")
        assertEquals("Sehr geehrte Frau Dr. Müller,", LetterTemplates.salutation(WritingStyle.Formal, dr))

        val herr = LetterTemplates.findContact("Kontakt: Herrn Peter Meier unter 0571 12")
        assertEquals("Sehr geehrter Herr Meier,", LetterTemplates.salutation(WritingStyle.Standard, herr))
        assertEquals("Sehr geehrte Damen und Herren,", LetterTemplates.salutation(WritingStyle.Standard, null as LetterTemplates.ContactPerson?))
        assertEquals("Guten Tag,", LetterTemplates.salutation(WritingStyle.Helper, null as LetterTemplates.ContactPerson?))
    }

    @Test
    fun contactPersonIsNotGuessed() {
        // No contact context.
        assertNull(LetterTemplates.findContact("Unser Team aus Frau Müller und Herr Meier wächst."))
        // Name end ambiguous: a fourth capitalised word follows.
        assertNull(LetterTemplates.findContact("Ansprechpartner: Herr Hans Peter Meier Kita Sonnenschein"))
        // Stop word right after the title.
        assertNull(LetterTemplates.findContact("Kontakt: Frau Telefon 0571"))
        assertNull(LetterTemplates.findContact(""))
        assertNull(LetterTemplates.findContact(null))
        // "Frau Müller Telefon" must not turn "Telefon" into the surname.
        assertEquals("Müller", LetterTemplates.findContact("Ansprechpartnerin Frau Müller Telefon 0571")!!.surname)
    }

    @Test
    fun letterUsesContactSalutation() {
        val letter = LetterTemplates.letter(WritingStyle.Standard, full, job)
        assertTrue(letter.startsWith("Sehr geehrte Frau Dr. Müller,"))
        assertTrue(LetterTemplates.mail(WritingStyle.Formal, full, job).startsWith("Sehr geehrte Frau Dr. Müller,"))
    }

    @Test
    fun availabilityPhrases() {
        assertEquals("Ich kann ab sofort bei Ihnen beginnen.", LetterTemplates.availabilitySentence("ab sofort"))
        assertEquals("Ich kann ab sofort bei Ihnen beginnen.", LetterTemplates.availabilitySentence(" Sofort. "))
        assertEquals("Ich kann zum 01.03.2027 bei Ihnen beginnen.", LetterTemplates.availabilitySentence("01.03.2027"))
        assertEquals("Ich kann ab 01.03.2027 bei Ihnen beginnen.", LetterTemplates.availabilitySentence("ab 01.03.2027"))
        assertEquals("Mein frühestmöglicher Eintritt: nach drei Monaten Kündigungsfrist.", LetterTemplates.availabilitySentence("nach drei Monaten Kündigungsfrist"))
        assertEquals("", LetterTemplates.availabilitySentence("  "))
        assertEquals("", LetterTemplates.availabilitySentence("null"))
    }

    @Test
    fun salaryOnlyWhenTheAdAsksForIt() {
        val asks = job.copy(description = "Bitte nennen Sie Ihre Gehaltsvorstellung.")
        assertEquals("Meine Gehaltsvorstellung liegt bei 3.200 € brutto.", LetterTemplates.salarySentence(full, asks))
        assertEquals("", LetterTemplates.salarySentence(full, job))
        assertEquals("", LetterTemplates.salarySentence(full.copy(salary = ""), asks))
        assertTrue(LetterTemplates.letter(WritingStyle.Standard, full, asks).contains("Gehaltsvorstellung liegt bei 3.200 € brutto."))
        assertFalse(LetterTemplates.letter(WritingStyle.Standard, full, job).contains("Gehalt"))
    }

    @Test
    fun profileTextBecomesProseOrOneSentence() {
        val list = LetterTemplates.profileParagraph("- Kita, fünf Jahre\n• Erste-Hilfe-Kurs\n* Führerschein B", null)
        assertEquals("Dazu bringe ich mit: Kita, fünf Jahre, Erste-Hilfe-Kurs und Führerschein B.", list)
        assertEquals("Zu meiner Qualifikation: Erzieher mit fünf Jahren Erfahrung.",
            LetterTemplates.profileParagraph("Erzieher mit fünf Jahren Erfahrung", "Zu meiner Qualifikation:"))
        assertEquals("Ich bin Koch.", LetterTemplates.profileParagraph("Ich bin Koch", "Zu meiner Qualifikation:"))
        assertEquals("Meine Stärke ist Ruhe.", LetterTemplates.profileParagraph("Meine Stärke ist Ruhe", "Zu meiner Qualifikation:"))
        val prose = "Erste Aussage. Zweite Aussage."
        assertEquals(prose, LetterTemplates.profileParagraph(prose, "Label:"))
        assertEquals("", LetterTemplates.profileParagraph("  \n  ", null))
        // Long text is cut at a sentence end, not in the middle of a word.
        val long = (1..60).joinToString(" ") { "Satz Nummer $it ist hier." }
        val cut = LetterTemplates.profileParagraph(long, null, 200)
        assertTrue(cut.length <= 200)
        assertTrue(cut.endsWith("."))
        assertTrue(Regex("Satz Nummer \\d+ ist hier\\.$").containsMatchIn(cut))
    }

    @Test
    fun autoStyleFromTitleOnly() {
        fun style(title: String, description: String = "") = LetterTemplates.autoStyle(JobSnapshot(title = title, description = description))
        assertEquals(WritingStyle.Training, style("Ausbildung zum Koch (m/w/d)"))
        assertEquals(WritingStyle.Training, style("Auszubildende/r Fachkraft für Gastronomie"))
        assertEquals(WritingStyle.Standard, style("Erzieher mit abgeschlossener Ausbildung (m/w/d)"))
        assertEquals(WritingStyle.Standard, style("Ausbilder (m/w/d)"))
        assertEquals(WritingStyle.Helper, style("Aushilfe Küche (m/w/d)"))
        assertEquals(WritingStyle.Helper, style("Küchenhilfe", "Wir bieten einen Minijob auf 538-Euro-Basis."))
        assertEquals(WritingStyle.Career, style("Quereinsteiger Pflege (m/w/d)"))
        assertEquals(WritingStyle.Standard, style("Erzieher (m/w/d)"))
    }

    @Test
    fun legacyStyleNamesStillParse() {
        assertEquals(WritingStyle.Standard, WritingStyle.parse("Personal"))
        assertEquals(WritingStyle.Standard, WritingStyle.parse(null))
        assertEquals(WritingStyle.Standard, WritingStyle.parse("Unbekannt"))
        assertEquals(WritingStyle.Short, WritingStyle.parse("Short"))
        assertEquals(WritingStyle.Formal, WritingStyle.parse("Formal"))
        assertEquals(WritingStyle.Training, WritingStyle.parse("Training"))
    }

    @Test
    fun ausbildungReadsNaturally() {
        val letter = LetterTemplates.letter(WritingStyle.Training, full, JobSnapshot(title = "Ausbildung zum Koch (m/w/d)", location = "Minden"))
        assertTrue(letter.contains("um die Ausbildung zum Koch in Minden"))
        assertFalse(letter.contains("Stelle als Ausbildung"))
    }

    @Test
    fun helperMentionsPhoneOnlyWhenPresent() {
        assertTrue(LetterTemplates.letter(WritingStyle.Helper, full, job).contains("telefonisch unter 0571 123456"))
        assertFalse(LetterTemplates.letter(WritingStyle.Helper, full.copy(phone = ""), job).contains("telefonisch"))
        assertTrue(LetterTemplates.letter(WritingStyle.Helper, full.copy(availability = ""), job).contains("Einsatzzeiten"))
    }

    @Test
    fun llmTextGetsSalutationAndLosesPlaceholders() {
        val out = LetterTemplates.finishLlmText(
            "Sehr geehrte Damen und Herren,\n\nich  bewerbe mich [Name der Firma] gern.\n\n\n\nMit freundlichen Grüßen\nMax",
            "Sehr geehrte Frau Müller,",
        )
        assertTrue(out.startsWith("Sehr geehrte Frau Müller,\n\n"))
        assertFalse(out.contains("["))
        assertFalse(out.contains("  "))
        assertFalse(out.contains("\n\n\n"))
        // Salutation missing: it is put in front.
        val missing = LetterTemplates.finishLlmText("ich bewerbe mich.", "Guten Tag,")
        assertEquals("Guten Tag,\n\nich bewerbe mich.", missing)
        assertEquals("", LetterTemplates.finishLlmText("  ", "Guten Tag,"))
        assertNotEquals("", LetterTemplates.finishLlmText("Hallo zusammen,\n\nText", "Guten Tag,"))
    }
}
