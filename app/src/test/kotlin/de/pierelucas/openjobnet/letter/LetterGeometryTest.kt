package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.session.LetterTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** DIN 5008:2020 measures (mm) for Form A and Form B and the page logic of the other layouts. */
class LetterGeometryTest {
    private val eps = 0.001

    @Test
    fun millimetresConvertToPoints() {
        assertEquals(595.0, Mm.pt(210.0).toDouble(), 0.5)
        assertEquals(842.0, Mm.pt(297.0).toDouble(), 0.5)
        assertEquals(70.866, Mm.pt(25.0).toDouble(), 0.01)
        assertEquals(25.0, Mm.mm(Mm.pt(25.0)), 0.01)
    }

    @Test
    fun formBLoweredAddressField() {
        val b = Din5008.FormB
        assertEquals(45.0, b.letterheadHeight, eps)
        assertEquals(45.0, b.addressTop, eps)
        assertEquals(20.0, b.addressLeft, eps)
        assertEquals(85.0, b.addressWidth, eps)
        assertEquals(17.7, b.extraZoneHeight, eps) // Zusatz- und Vermerkzone laut Norm: 17,7 mm
        assertEquals(27.3, b.addressZoneHeight, eps)
        assertEquals(45.0, b.addressHeight, 0.1)
        assertEquals(90.0, b.addressBottom, 0.1)
        assertEquals(50.0, b.infoTop, eps)
        assertEquals(125.0, b.infoLeft, eps)
        assertEquals(75.0, b.infoMaxWidth, eps)
        assertEquals(105.0, b.fold1, eps)
        assertEquals(210.0, b.fold2, eps)
        assertEquals(148.5, b.punchMark, eps)
    }

    @Test
    fun formARaisedAddressField() {
        val a = Din5008.FormA
        assertEquals(27.0, a.letterheadHeight, eps)
        assertEquals(27.0, a.addressTop, eps)
        assertEquals(12.7, a.extraZoneHeight, eps) // laut Norm: 12,7 mm
        assertEquals(40.0, a.addressHeight, 0.05)
        assertEquals(67.0, a.addressBottom, 0.05)
        assertEquals(32.0, a.infoTop, eps)
        assertEquals(87.0, a.fold1, eps)
        assertEquals(192.0, a.fold2, eps)
        assertEquals(148.5, a.punchMark, eps)
    }

    @Test
    fun addressFieldFitsTheWindowAndStartsAtTheBodyEdge() {
        for (form in listOf(Din5008.FormA, Din5008.FormB)) {
            // The text inside starts 5 mm in, so it lines up with the 25 mm body margin.
            assertEquals(Din5008.TEXT_LEFT, form.addressLeft + Din5008.ADDRESS_INSET, eps)
            // 6 lines of 4.23 mm fit into the address zone.
            assertTrue(6 * Din5008.LINE <= form.addressZoneHeight)
            // The information block stays 10 mm clear of the right edge.
            assertTrue(form.infoLeft + form.infoMaxWidth <= Mm.PAGE_WIDTH_MM - 10.0 + eps)
            // Fold marks: three equal-ish panels for DL, punch mark in the middle of the sheet.
            assertEquals(Mm.PAGE_HEIGHT_MM / 2, form.punchMark, 0.01)
            assertTrue(form.fold1 < form.punchMark && form.punchMark < form.fold2)
        }
    }

    @Test
    fun subjectStartsTwoBlankLinesBelowAddressFieldOrInfoBlock() {
        // Info block at its 40 mm minimum: Form B 50 + 40 = 90 mm, + 8.46 mm = 98.46 mm (old Bezugszeichenzeile spot).
        assertEquals(98.46, Din5008.FormB.subjectTop(0.0), 0.01)
        assertEquals(98.46, Din5008.FormB.subjectTop(40.0), 0.01)
        // Form A: address field ends at 67, info block at 32 + 40 = 72, so the info block decides.
        assertEquals(80.46, Din5008.FormA.subjectTop(0.0), 0.01)
        // A taller information block pushes the subject down.
        assertEquals(50.0 + 55.0 + 8.46, Din5008.FormB.subjectTop(55.0), 0.01)
    }

    @Test
    fun onlyTheDinTemplatesHaveAForm() {
        assertNotNull(Din5008.form(LetterTemplate.DinA))
        assertNotNull(Din5008.form(LetterTemplate.DinB))
        LetterTemplate.entries.filter { it != LetterTemplate.DinA && it != LetterTemplate.DinB }
            .forEach { assertNull(it.name, Din5008.form(it)) }
    }

    @Test
    fun dinLayoutsUseTheNormMarginsAndFoldMarks() {
        for (t in listOf(LetterTemplate.DinA, LetterTemplate.DinB)) {
            val m = LetterMetrics.of(t)
            assertEquals(25.0, m.leftMm, eps)
            assertTrue(m.rightMm >= 20.0)
            assertTrue(m.foldMarks)
        }
        LetterTemplate.entries.filter { Din5008.form(it) == null }
            .forEach { assertFalse(it.name, LetterMetrics.of(it).foldMarks) }
    }

    @Test
    fun everyLayoutLeavesRoomForTheTextAndTheSidebar() {
        for (t in LetterTemplate.entries) {
            val m = LetterMetrics.of(t)
            assertTrue("$t width ${m.widthMm}", m.widthMm >= 110.0)
            assertTrue(m.leftMm >= 18.0 && m.rightMm >= 15.0)
            assertTrue(m.bottomMm >= 15.0)
            assertTrue(m.nextTopMm in 18.0..30.0)
            assertTrue(m.sidebarMm < m.leftMm)
            assertTrue(m.bodySize in 10f..12f)
        }
        assertTrue(LetterMetrics.of(LetterTemplate.Sidebar).sidebarMm > 0)
        assertEquals(0.0, LetterMetrics.of(LetterTemplate.Minimal).sidebarMm, eps)
    }

    @Test
    fun windowLayoutsKeepTheRecipientWhereAnEnvelopeWindowIs() {
        // DL window: 20 mm from the left, 45 mm from the top, 45 mm high. Own designs put the address at 50 mm.
        listOf(LetterTemplate.ModernBar, LetterTemplate.ModernCenter, LetterTemplate.Minimal).forEach {
            val top = LetterMetrics.of(it).recipientTopMm
            assertTrue("$it $top", top in 45.0..55.0)
        }
    }
}
