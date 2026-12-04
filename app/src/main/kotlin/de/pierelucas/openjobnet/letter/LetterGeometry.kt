package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.session.LetterTemplate

/** Millimetres to PostScript points (A4 = 595 x 842 pt). No Android types: unit-testable. */
object Mm {
    const val PT_PER_MM = 72.0 / 25.4
    const val PAGE_WIDTH_MM = 210.0
    const val PAGE_HEIGHT_MM = 297.0

    fun pt(mm: Double): Float = (mm * PT_PER_MM).toFloat()
    fun mm(pt: Float): Double = pt / PT_PER_MM
}

/**
 * One DIN 5008:2020 letter form. All values in mm from the top-left corner of the A4 sheet.
 * Form A has a 27 mm letterhead (raised address field), Form B a 45 mm one (lowered field).
 */
data class DinForm(
    val name: String,
    val letterheadHeight: Double,
    val addressTop: Double,
    /** Zusatz- und Vermerkzone: return address and remarks (3 lines in A, 5 in B). */
    val extraZoneHeight: Double,
    val infoTop: Double,
    val fold1: Double,
    val fold2: Double,
) {
    val addressLeft: Double get() = Din5008.ADDRESS_LEFT
    val addressWidth: Double get() = Din5008.ADDRESS_WIDTH
    val addressZoneHeight: Double get() = Din5008.ADDRESS_ZONE_HEIGHT
    val addressHeight: Double get() = extraZoneHeight + addressZoneHeight
    val addressBottom: Double get() = addressTop + addressHeight
    val addressZoneTop: Double get() = addressTop + extraZoneHeight
    val infoLeft: Double get() = Din5008.INFO_LEFT
    val infoMaxWidth: Double get() = Din5008.INFO_MAX_WIDTH
    val punchMark: Double get() = Din5008.PUNCH_MARK

    /** The subject starts two blank lines below the lower of address field and information block. */
    fun subjectTop(infoBlockHeight: Double): Double =
        maxOf(addressBottom, infoTop + maxOf(infoBlockHeight, Din5008.INFO_MIN_HEIGHT)) + Din5008.SUBJECT_GAP
}

object Din5008 {
    const val TEXT_LEFT = 25.0
    const val TEXT_RIGHT_MIN = 20.0
    const val ADDRESS_LEFT = 20.0
    /** The address text starts 5 mm inside the field so that it lines up with the body at 25 mm. */
    const val ADDRESS_INSET = TEXT_LEFT - ADDRESS_LEFT
    const val ADDRESS_WIDTH = 85.0
    const val ADDRESS_ZONE_HEIGHT = 27.3
    const val INFO_LEFT = 125.0
    const val INFO_MAX_WIDTH = 75.0
    const val INFO_MIN_HEIGHT = 40.0
    const val INFO_GAP_BELOW_HEAD = 5.0
    const val PUNCH_MARK = 148.5
    const val FOLD_MARK_LENGTH = 5.0
    const val PUNCH_MARK_LENGTH = 4.0
    /** One line of the DIN grid (12 pt) in mm. */
    const val LINE = 4.23
    const val SUBJECT_GAP = 2 * LINE

    val FormA = DinForm("Form A", 27.0, 27.0, 12.7, 27.0 + INFO_GAP_BELOW_HEAD, 87.0, 192.0)
    val FormB = DinForm("Form B", 45.0, 45.0, 17.7, 45.0 + INFO_GAP_BELOW_HEAD, 105.0, 210.0)

    fun form(template: LetterTemplate): DinForm? = when (template) {
        LetterTemplate.DinA -> FormA
        LetterTemplate.DinB -> FormB
        else -> null
    }
}

/** Page margins, body size and header behaviour of one layout. Widths and margins in mm. */
data class LayoutMetrics(
    val leftMm: Double,
    val rightMm: Double,
    val bottomMm: Double,
    /** First body line of every follow-up page. */
    val nextTopMm: Double,
    val bodySize: Float,
    val lineSpacing: Float,
    /** Where the recipient block starts on page 1 for layouts without a DIN window (0 = not used). */
    val recipientTopMm: Double,
    /** Width of a coloured side column (Seitenleiste), 0 if none. */
    val sidebarMm: Double = 0.0,
    val foldMarks: Boolean = false,
) {
    val widthMm: Double get() = Mm.PAGE_WIDTH_MM - leftMm - rightMm
}

object LetterMetrics {
    fun of(template: LetterTemplate): LayoutMetrics = when (template) {
        LetterTemplate.DinB, LetterTemplate.DinA -> LayoutMetrics(
            leftMm = Din5008.TEXT_LEFT, rightMm = Din5008.TEXT_RIGHT_MIN, bottomMm = 20.0,
            nextTopMm = 25.0, bodySize = 11f, lineSpacing = 1.15f, recipientTopMm = 0.0, foldMarks = true,
        )
        LetterTemplate.ModernBar -> LayoutMetrics(
            leftMm = 25.0, rightMm = 20.0, bottomMm = 20.0, nextTopMm = 25.0,
            bodySize = 11f, lineSpacing = 1.2f, recipientTopMm = 50.0,
        )
        LetterTemplate.ModernCenter -> LayoutMetrics(
            leftMm = 25.0, rightMm = 20.0, bottomMm = 20.0, nextTopMm = 25.0,
            bodySize = 11f, lineSpacing = 1.2f, recipientTopMm = 50.0,
        )
        LetterTemplate.Minimal -> LayoutMetrics(
            leftMm = 25.0, rightMm = 25.0, bottomMm = 22.0, nextTopMm = 25.0,
            bodySize = 10.5f, lineSpacing = 1.35f, recipientTopMm = 52.0,
        )
        LetterTemplate.Sidebar -> LayoutMetrics(
            leftMm = 72.0, rightMm = 15.0, bottomMm = 18.0, nextTopMm = 22.0,
            bodySize = 10.5f, lineSpacing = 1.25f, recipientTopMm = 38.0, sidebarMm = 58.0,
        )
        LetterTemplate.Compact -> LayoutMetrics(
            leftMm = 20.0, rightMm = 18.0, bottomMm = 16.0, nextTopMm = 20.0,
            bodySize = 10.5f, lineSpacing = 1.15f, recipientTopMm = 0.0,
        )
    }
}

/** Page break logic without text measurement: callers give line heights, this places them. */
object Paginator {
    /** [lineHeights] of one paragraph. [spaceBefore] is dropped at the top of a page. */
    data class Block(
        val lineHeights: List<Float>,
        val spaceBefore: Float = 0f,
        /** false: moved to the next page as a whole, unless it is taller than a page. */
        val splittable: Boolean = true,
        /** The block stays on the page of the next block's first lines (subject before salutation). */
        val keepWithNext: Boolean = false,
    )

    data class Frame(val top: Float, val bottom: Float) {
        val height: Float get() = bottom - top
    }

    /** Lines [from] until [to] of [block] sit on [page] (0-based) with their top at [y]. */
    data class Slice(val block: Int, val from: Int, val to: Int, val page: Int, val y: Float)

    const val MIN_LINES = 2

    fun paginate(blocks: List<Block>, first: Frame, next: Frame): List<Slice> {
        val out = ArrayList<Slice>()
        var page = 0
        var frame = first
        var y = frame.top
        var empty = true // nothing placed on this page yet

        fun newPage() {
            page += 1
            frame = next
            y = frame.top
            empty = true
        }

        for ((index, block) in blocks.withIndex()) {
            val total = block.lineHeights.size
            if (total == 0) continue
            var from = 0
            while (from < total) {
                val space = if (empty) 0f else block.spaceBefore
                val avail = frame.bottom - (y + space)
                var fit = 0
                var used = 0f
                while (from + fit < total && used + block.lineHeights[from + fit] <= avail + 0.01f) {
                    used += block.lineHeights[from + fit]
                    fit++
                }
                val remaining = total - from
                val whole = block.lineHeights.drop(from).sum()
                var take = fit
                if (fit >= remaining) {
                    // Everything fits. A heading may not be left alone at the bottom.
                    val following = blocks.getOrNull(index + 1)
                    if (block.keepWithNext && following != null && following.lineHeights.isNotEmpty() && !empty) {
                        val need = following.spaceBefore +
                            following.lineHeights.take(minOf(MIN_LINES, following.lineHeights.size)).sum()
                        if (whole + need > avail + 0.01f) take = 0
                    }
                } else if (!block.splittable && whole <= frame.height + 0.01f) {
                    take = 0
                } else {
                    // Split: keep at least two lines at the bottom and two on the next page.
                    if (remaining - take < MIN_LINES) take -= (MIN_LINES - (remaining - take))
                    if (take < MIN_LINES) take = 0
                }
                if (take <= 0) {
                    if (empty) {
                        // A page must always take something, otherwise we would loop forever.
                        take = maxOf(1, fit)
                    } else {
                        newPage()
                        continue
                    }
                }
                val sliceHeight = block.lineHeights.subList(from, from + take).sum()
                out += Slice(index, from, from + take, page, y + space)
                y += space + sliceHeight
                empty = false
                from += take
                if (from < total) newPage()
            }
        }
        return out
    }

    fun pageCount(slices: List<Slice>): Int = (slices.maxOfOrNull { it.page } ?: 0) + 1
}
