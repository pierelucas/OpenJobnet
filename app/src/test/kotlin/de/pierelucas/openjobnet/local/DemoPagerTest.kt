package de.pierelucas.openjobnet.local

import de.pierelucas.openjobnet.ui.DemoData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoPagerTest {
    @Test
    fun demoPagesChainUntilExhaustedWithoutRepeating() {
        val seen = mutableListOf<Int>()
        var offset: Int? = 0
        var last: Int? = null
        var pages = 0
        while (JobPager.shouldFetch(pages, seen.size, offset, last)) {
            val page = DemoData.page(offset!!)
            val before = seen.size
            seen += page.jobs.map { it.id }
            assertTrue(page.jobs.isNotEmpty())
            last = offset
            offset = page.nextOffset
            pages++
            if (seen.size == before) break
        }
        assertEquals(DemoData.allJobs().map { it.id }, seen.distinct())
        assertEquals(DemoData.allJobs().size, pageCountJobs(seen))
        assertNull(offset)
        assertTrue(pages > 1)
        assertEquals(DemoData.allJobs().size, DemoData.page(0).count)
        assertEquals(DemoData.PAGE_SIZE, DemoData.page(0).jobs.size)
        assertNotNull(DemoData.page(0).nextOffset)
        assertTrue(DemoData.allJobs().count { it.applyEmail != null } >= 6)
    }

    private fun pageCountJobs(seen: List<Int>) = seen.size
}
