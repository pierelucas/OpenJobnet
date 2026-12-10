package de.pierelucas.openjobnet

import android.content.SharedPreferences
import de.pierelucas.openjobnet.api.JobnewsClient
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class JobSearchTest {
    @Test
    fun newerQueryReplacesPendingSearchAndPagesDoNotDuplicate() = runBlocking {
        val preferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, _ -> error("Offline demo must not use preferences: ${method.name}") } as SharedPreferences
        val search = JobSearch(this, JobnewsClient(), preferences, demo = { true })

        search.query("kein passender Begriff")
        search.query("Elektriker")
        val first = withTimeout(3_000) { search.results.first { it.started && !it.busy } }
        assertEquals(20, first.jobs.size)
        assertEquals(2, first.nextPage)
        search.more()
        val second = withTimeout(3_000) { search.results.first { !it.busy && it.nextPage == null } }
        assertEquals(first.count, second.jobs.size)
        assertEquals(second.jobs.size, second.jobs.map { it.id }.distinct().size)

        search.query("kein passender Begriff")
        val empty = withTimeout(3_000) { search.results.first { !it.busy } }
        assertTrue(empty.jobs.isEmpty())
        assertNull(empty.nextPage)
    }
}
