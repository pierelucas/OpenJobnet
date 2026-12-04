package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.DocKind
import de.pierelucas.openjobnet.session.LetterAccent
import de.pierelucas.openjobnet.session.LetterFont
import de.pierelucas.openjobnet.session.LetterTemplate
import de.pierelucas.openjobnet.session.PdfStyle
import de.pierelucas.openjobnet.session.WritingStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings migration for the PDF layouts: old stored values keep working. */
class PdfStyleTest {
    @Test
    fun theOriginalFiveNamesStillExist() {
        listOf("DinB", "DinA", "ModernCenter", "ModernBar", "Compact").forEach { name ->
            assertEquals(name, LetterTemplate.parse(name, null).name)
        }
    }

    @Test
    fun noSettingMeansTheFormerDefaultFormB() {
        assertEquals(LetterTemplate.DinB, LetterTemplate.parse(null, null))
        assertEquals(PdfStyle(), PdfStyle(LetterTemplate.DinB, LetterAccent.Graphite, LetterFont.Auto))
    }

    @Test
    fun legacyLayoutKeyIsMappedAsBefore() {
        assertEquals(LetterTemplate.DinB, LetterTemplate.parse(null, "Standard"))
        assertEquals(LetterTemplate.DinA, LetterTemplate.parse(null, "FormB"))
        assertEquals(LetterTemplate.Compact, LetterTemplate.parse(null, "Compact"))
        assertEquals(LetterTemplate.DinB, LetterTemplate.parse(null, "irgendwas"))
    }

    @Test
    fun currentKeyWinsAndUnknownValuesFallBack() {
        assertEquals(LetterTemplate.Sidebar, LetterTemplate.parse("Sidebar", "FormB"))
        assertEquals(LetterTemplate.DinB, LetterTemplate.parse("GibtEsNicht", "FormB"))
    }

    @Test
    fun accentAndFontDefaultsAreTheOldLook() {
        assertEquals(LetterAccent.Graphite, LetterAccent.parse(null))
        assertEquals(LetterAccent.Graphite, LetterAccent.parse("Pink"))
        assertEquals(LetterAccent.Blue, LetterAccent.parse("Blue"))
        assertEquals(LetterFont.Auto, LetterFont.parse(null))
        assertEquals(LetterFont.Serif, LetterFont.parse("Serif"))
    }

    @Test
    fun fontAutoFollowsTheLayout() {
        assertTrue(PdfStyle(LetterTemplate.ModernCenter).useSerif)
        LetterTemplate.entries.filter { it != LetterTemplate.ModernCenter }
            .forEach { assertFalse(it.name, PdfStyle(it).useSerif) }
        assertTrue(PdfStyle(LetterTemplate.DinB, font = LetterFont.Serif).useSerif)
        assertFalse(PdfStyle(LetterTemplate.ModernCenter, font = LetterFont.Sans).useSerif)
    }

    @Test
    fun paletteIsSmallAndDistinct() {
        assertTrue(LetterAccent.entries.size in 4..6)
        assertEquals(LetterAccent.entries.size, LetterAccent.entries.map { it.rgb }.toSet().size)
        LetterAccent.entries.forEach { assertTrue(it.rgb in 0..0xFFFFFF) }
    }

    @Test
    fun layoutsAreFewEnoughForOneScreen() {
        assertEquals(7, LetterTemplate.entries.size)
        assertEquals(LetterTemplate.entries.size, LetterTemplate.entries.map { it.label }.toSet().size)
    }

    @Test
    fun signatureKindDoesNotBreakOldDocumentFiles() {
        // New enum value appended; old files only contain the old names.
        listOf("Zeugnis", "Zertifikat", "Foto", "Arbeitsprobe", "Sonstiges").forEach { DocKind.valueOf(it) }
        assertTrue(DocKind.entries.any { it == DocKind.Unterschrift })
    }

    @Test
    fun sampleJobMatchesTheVariantAndHasNoNull() {
        WritingStyle.entries.forEach { style ->
            val job = LetterTemplates.sampleJob(style)
            assertFalse(job.title.contains("null"))
            assertTrue(LetterTemplates.letter(style, de.pierelucas.openjobnet.session.ApplicantProfile("Max Mustermann", "", "", "", "", "", ""), job).isNotBlank())
        }
        assertEquals(WritingStyle.Training, LetterTemplates.autoStyle(LetterTemplates.sampleJob(WritingStyle.Training)))
        assertEquals(WritingStyle.Helper, LetterTemplates.autoStyle(LetterTemplates.sampleJob(WritingStyle.Helper)))
        assertEquals(WritingStyle.Career, LetterTemplates.autoStyle(LetterTemplates.sampleJob(WritingStyle.Career)))
        assertEquals(WritingStyle.Standard, LetterTemplates.autoStyle(LetterTemplates.sampleJob(null)))
    }
}
