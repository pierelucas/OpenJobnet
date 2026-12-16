package de.pierelucas.openjobnet.session

import de.pierelucas.openjobnet.letter.LetterLines
import de.pierelucas.openjobnet.letter.LetterTemplates
import de.pierelucas.openjobnet.local.CoverDraft
import de.pierelucas.openjobnet.local.ExportService
import de.pierelucas.openjobnet.local.JobSnapshot
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ContactPrivacyTest {
    private val personal = ApplicantProfile("Erika Muster", "Testweg 3", "12345", "Teststadt",
        "0171 1234567", "erika@example.org", "Kontakt: +49 (0)171-1234567 · ERIKA@example.org")
    private val job = JobSnapshot(id = 123, company = "Firma", title = "Helferin")
    private val old = CoverDraft(id = "test", job = job, recipient = "firma@example.org",
        letterText = LetterTemplates.letter(WritingStyle.Helper, personal, job),
        mailText = LetterTemplates.mail(WritingStyle.Helper, personal, job))

    @Test fun defaultsAreUnchanged() {
        val filter = ApplicationContacts(personal, ContactPrivacy())
        assertSame(personal, filter.profile)
        assertSame(old, filter.draft(old))
    }

    @Test fun flagsAreIndependentForOldDraftsSignaturesAndPdfLines() {
        for (phone in listOf(false, true)) for (email in listOf(false, true)) {
            val filter = ApplicationContacts(personal, ContactPrivacy(phone, email))
            val draft = filter.draft(old)
            val signature = ExportService.mailText(draft)
            val rows = LetterLines.infoRows(filter.profile, job, "Heute").map { it.second }
            assertEquals(!phone, personal.phone in signature)
            assertEquals(!email, personal.email in signature)
            assertEquals(!phone, personal.phone in rows)
            assertEquals(!email, personal.email in rows)
            assertEquals(!phone, "telefonisch unter" in draft.letterText)
            assertEquals(old.recipient, draft.recipient)
            assertTrue(signature.contains(old.recipient))
            assertTrue(LetterLines.returnAddress(filter.profile).contains("Testweg 3"))
        }
    }

    @Test fun manualContactsAndFormattingVariantsAreRemoved() {
        val filter = ApplicationContacts(personal, ContactPrivacy(true, true))
        assertFalse(filter.profile.profileText.contains("1234567"))
        assertFalse(filter.profile.profileText.contains("@"))
        assertEquals("Erika\n\n", filter.text("Erika\nTelefon: 0049 171 / 123 45 67\nE-Mail: alt+privat@example.com"))
        assertEquals("Freitext mit Leerzeichen \n", filter.text("Freitext mit Leerzeichen \n"))
        for (date in listOf("01/2021 - 02/2023", "01-02-2025", "01.02.2025", "01/02/2025", "01.01.2020 – 01.02.2025")) {
            assertEquals(date, filter.text(date))
        }
    }

    @Test fun resumeHasIndependentContactSource() {
        val resume = buildJsonObject {
            put("phone", "0571 123456")
            put("handy", "+49 151 23456789")
            put("email", "jobnet@example.org")
            put("zusqual", "Beratung\nalt@example.org")
            put("address", "Testweg 3")
        }
        val safe = ApplicationContacts(personal, ContactPrivacy(true, true)).resume(resume)!!
        assertEquals(setOf("zusqual", "address"), safe.keys)
        assertFalse(safe.toString().contains("@"))
        assertTrue("handy" in resume)
    }
}
