package de.pierelucas.openjobnet

import android.content.SharedPreferences
import de.pierelucas.openjobnet.api.JobnewsClient
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class JobSearchTest {
    @Test
    fun failedRefreshKeepsResultsAndPagination() = runBlocking {
        val preferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getBoolean", "contains" -> false
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""{"amt":21,"jobs":[[null,12,"Elektriker"]]}""").build())
            server.enqueue(MockResponse.Builder().code(503).build())
            val search = JobSearch(this, JobnewsClient(server.url("/")), preferences, demo = { false })
            search.start()
            val loaded = withTimeout(3_000) { search.results.first { it.started && !it.busy } }
            search.refresh()
            val failed = withTimeout(3_000) { search.results.first { !it.busy && it.error != null } }
            assertEquals(loaded.jobs, failed.jobs)
            assertEquals(2, failed.nextPage)
        }
    }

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
