package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.letter.Paginator.Block
import de.pierelucas.openjobnet.letter.Paginator.Frame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaginatorTest {
    private fun lines(n: Int, h: Float = 10f) = List(n) { h }
    private val first = Frame(100f, 300f) // 200 pt = 20 lines
    private val next = Frame(50f, 300f) // 250 pt = 25 lines

    @Test
    fun everythingFitsOnOnePage() {
        val s = Paginator.paginate(listOf(Block(lines(5)), Block(lines(5), spaceBefore = 10f)), first, next)
        assertEquals(1, Paginator.pageCount(s))
        assertEquals(100f, s[0].y, 0.01f)
        assertEquals(100f + 50f + 10f, s[1].y, 0.01f)
    }

    @Test
    fun emptyInputGivesOnePage() {
        assertEquals(1, Paginator.pageCount(Paginator.paginate(emptyList(), first, next)))
    }

    @Test
    fun longParagraphSplitsAcrossPages() {
        val s = Paginator.paginate(listOf(Block(lines(30))), first, next)
        assertEquals(2, Paginator.pageCount(s))
        assertEquals(0, s[0].from); assertEquals(20, s[0].to)
        assertEquals(20, s[1].from); assertEquals(30, s[1].to)
        assertEquals(50f, s[1].y, 0.01f) // next frame top
        assertEquals(1, s[1].page)
    }

    @Test
    fun noWidowOrOrphanLine() {
        // 21 lines, 20 fit: one line would be left alone on the next page. Two move over instead.
        val s = Paginator.paginate(listOf(Block(lines(21))), first, next)
        assertEquals(19, s[0].to - s[0].from)
        assertEquals(2, s[1].to - s[1].from)
        // Two lines left on the first page after another block: not enough for a split, whole block moves.
        val t = Paginator.paginate(listOf(Block(lines(19)), Block(lines(5), spaceBefore = 0f)), first, next)
        assertEquals(1, t[1].page)
        assertEquals(5, t[1].to - t[1].from)
    }

    @Test
    fun atomicBlockMovesToTheNextPage() {
        val s = Paginator.paginate(
            listOf(Block(lines(18)), Block(lines(6), splittable = false)), first, next,
        )
        assertEquals(1, s[1].page)
        assertEquals(50f, s[1].y, 0.01f)
        assertEquals(0, s[1].from); assertEquals(6, s[1].to)
    }

    @Test
    fun atomicBlockTallerThanAPageIsSplitInsteadOfLost() {
        val s = Paginator.paginate(listOf(Block(lines(60), splittable = false)), first, next)
        assertEquals(60, s.sumOf { it.to - it.from })
        assertTrue(Paginator.pageCount(s) >= 3)
    }

    @Test
    fun headingStaysWithTheFollowingText() {
        // The heading fits at the bottom, but the next block does not even start there: both move.
        val heading = Block(lines(1), keepWithNext = true, splittable = false)
        val s = Paginator.paginate(listOf(Block(lines(19)), heading, Block(lines(10), spaceBefore = 10f)), first, next)
        assertEquals(1, s[1].page)
        assertEquals(1, s[2].page)
        assertEquals(50f, s[1].y, 0.01f)
    }

    @Test
    fun spaceBeforeIsDroppedAtThePageTop() {
        val s = Paginator.paginate(listOf(Block(lines(20)), Block(lines(3), spaceBefore = 40f)), first, next)
        assertEquals(1, s[1].page)
        assertEquals(50f, s[1].y, 0.01f)
    }

    @Test
    fun hugeSingleLineStillMakesProgress() {
        val s = Paginator.paginate(listOf(Block(listOf(900f)), Block(lines(2))), first, next)
        assertEquals(2, s.size)
        assertTrue(Paginator.pageCount(s) >= 2)
    }

    @Test
    fun everyLineIsPlacedExactlyOnce() {
        val blocks = List(12) { i -> Block(lines(3 + i * 2), spaceBefore = 6f, splittable = i % 3 != 0) }
        val s = Paginator.paginate(blocks, first, next)
        blocks.forEachIndexed { i, b ->
            val parts = s.filter { it.block == i }.sortedBy { it.from }
            assertEquals(0, parts.first().from)
            assertEquals(b.lineHeights.size, parts.last().to)
            parts.zipWithNext().forEach { (a, c) -> assertEquals(a.to, c.from) }
        }
        // Nothing starts below the frame bottom.
        s.forEach { assertTrue(it.y <= 300f) }
    }
}
