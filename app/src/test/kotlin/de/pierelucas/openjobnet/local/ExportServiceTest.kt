package de.pierelucas.openjobnet.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportServiceTest {
    @Test
    fun fileNameStripsPathCharacters() {
        val name = ExportService.fileName(
            sample().copy(job = sample().job.copy(company = "A/B", title = "C:D")),
            "pdf",
        )
        assertTrue(name.startsWith("Bewerbung_"))
        assertTrue(name.endsWith(".pdf"))
        assertFalse(name.contains('/'))
        assertFalse(name.contains(':'))
    }

    @Test
    fun csvEscapesSeparatorsAndFlattensNewlines() {
        val csv = ExportService.csv(
            listOf(
                sample().copy(
                    job = JobSnapshot(company = "A;B", title = "Titel \"X\""),
                    error = "Zeile\n2",
                ),
            ),
        )
        assertTrue(csv.startsWith("\uFEFFStatus;Firma;Titel;"))
        assertTrue(csv.contains("\"A;B\""))
        assertTrue(csv.contains("\"Titel \"\"X\"\"\""))
        assertTrue(csv.contains("Zeile 2"))
        assertFalse(csv.contains("Zeile\n2"))
    }

    private fun sample() = CoverDraft(
        id = "1",
        job = JobSnapshot(id = 1, title = "Erzieher", company = "Kita"),
        recipient = "a@b.de",
        subject = "Bewerbung",
    )
}
