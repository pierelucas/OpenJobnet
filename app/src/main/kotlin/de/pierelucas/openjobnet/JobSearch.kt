package de.pierelucas.openjobnet

import android.content.SharedPreferences
import de.pierelucas.openjobnet.api.FilterOption
import de.pierelucas.openjobnet.api.JobFilters
import de.pierelucas.openjobnet.api.JobModel
import de.pierelucas.openjobnet.api.JobnewsClient
import de.pierelucas.openjobnet.api.JobsPage
import de.pierelucas.openjobnet.local.JobPager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class JobSearchState(
    val query: String = "",
    val filters: Map<String, String> = emptyMap(),
    val options: JobFilters? = null,
    val jobs: List<JobModel> = emptyList(),
    val count: Int = 0,
    val nextPage: Int? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val started: Boolean = false,
)

internal class JobSearch(
    private val scope: CoroutineScope,
    private val client: JobnewsClient,
    private val preferences: SharedPreferences,
    private val demo: () -> Boolean,
) {
    private val state = MutableStateFlow(JobSearchState())
    val results = state.asStateFlow()
    private var request: Job? = null
    private var locationOptions = emptyList<FilterOption>()
    private val demoFlags = mutableMapOf<Int, JobModel>()

    fun start() {
        if (!state.value.started) refresh()
    }

    fun query(value: String) {
        if (state.value.query == value) return
        state.update { it.copy(query = value) }
        fetch(1, replaceCriteria = true, debounce = true)
    }

    fun filters(value: Map<String, String>) {
        if (state.value.filters == value) return
        state.update { it.copy(filters = value) }
        fetch(1, replaceCriteria = true)
    }

    fun refresh() = fetch(1)

    fun more() {
        val current = state.value
        if (!current.busy) current.nextPage?.let { fetch(it) }
    }

    fun dismiss() = state.update { it.copy(error = null) }

    fun reset() {
        request?.cancel()
        locationOptions = emptyList()
        demoFlags.clear()
        state.value = JobSearchState()
    }

    private fun fetch(page: Int, replaceCriteria: Boolean = false, debounce: Boolean = false) {
        request?.cancel()
        val snapshot = state.value
        state.value = if (replaceCriteria) {
            snapshot.copy(jobs = emptyList(), count = 0, nextPage = null, busy = true, error = null, started = true)
        } else {
            snapshot.copy(busy = true, error = null, started = true)
        }
        request = scope.launch {
            try {
                if (debounce) delay(350)
                val response = if (demo()) demoPage(snapshot, page) else client.search(snapshot.query.trim(), snapshot.filters, page)
                ensureActive()
                val existing = if (page == 1) emptyList() else state.value.jobs
                val jobs = JobPager.merge(existing, response.jobs.map(::withFlags))
                val options = response.filters?.let { available ->
                    val previous = snapshot.options
                    available.copy(
                        professions = keepSelected(available.professions, previous?.professions, snapshot.filters["prof"]),
                        employers = keepSelected(available.employers, previous?.employers, snapshot.filters["employer"]),
                        locations = keepSelected(available.locations, locationOptions + previous?.locations.orEmpty(), snapshot.filters["location"]),
                    )
                }
                state.update {
                    it.copy(
                        jobs = jobs, count = response.count, options = options,
                        nextPage = response.nextOffset.takeIf { page == 1 || jobs.size > snapshot.jobs.size },
                        busy = false,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                state.update { it.copy(busy = false, error = error.localizedMessage ?: "Stellensuche fehlgeschlagen.") }
            }
        }
    }

    private fun keepSelected(
        available: List<FilterOption>, previous: List<FilterOption>?, selected: String?,
    ): List<FilterOption> =
        (available + previous.orEmpty().filter { it.id == selected }).distinctBy { it.id }

    suspend fun locations(text: String): List<FilterOption> {
        val options = if (demo()) listOf(FilterOption("minden", "Minden")).filter { it.name.contains(text, ignoreCase = true) }
        else client.locations(text)
        locationOptions = keepSelected(options, locationOptions, state.value.filters["location"])
        return options
    }

    suspend fun detail(job: JobModel): JobModel = withFlags(if (demo()) job else client.detail(job))

    private fun withFlags(job: JobModel): JobModel {
        if (demo()) return demoFlags[job.id]
            ?.let { job.copy(seen = it.seen, inNotepad = it.inNotepad) } ?: job
        return job.copy(seen = preferences.getBoolean("seen.${job.id}", false), inNotepad = preferences.contains("note.${job.id}"))
    }

    fun mark(job: JobModel, bookmark: Boolean): JobModel {
        if (!demo()) {
            val edit = preferences.edit()
            if (bookmark) {
                val row = buildJsonObject {
                    put("title", job.position.orEmpty())
                    put("company", job.companyName.orEmpty())
                    put("location", job.location.orEmpty())
                }
                edit.putString("note.${job.id}", row.toString())
            } else {
                edit.putBoolean("seen.${job.id}", true)
            }
            edit.apply()
        }
        val updated = if (bookmark) job.copy(inNotepad = true) else job.copy(seen = true)
        if (demo()) demoFlags[job.id] = updated
        state.update { current ->
            current.copy(jobs = current.jobs.map { if (it.id == job.id) updated else it })
        }
        return updated
    }

    fun bookmarks(): List<JobModel> = if (demo()) {
        demoFlags.values.filter { it.inNotepad }.sortedBy { it.position }
    } else {
        preferences.all.mapNotNull { (key, value) ->
            if (!key.startsWith("note.")) return@mapNotNull null
            val id = key.removePrefix("note.").toIntOrNull() ?: return@mapNotNull null
            val row = runCatching { Json.parseToJsonElement(value as String).jsonObject }.getOrNull()
                ?: return@mapNotNull null
            withFlags(client.job(id, row["title"]?.jsonPrimitive?.content.orEmpty(),
                row["company"]?.jsonPrimitive?.content, row["location"]?.jsonPrimitive?.content))
        }.sortedBy { it.position }
    }

    fun removeBookmark(job: JobModel): JobModel {
        if (demo()) demoFlags[job.id] = job.copy(inNotepad = false)
        else preferences.edit().remove("note.${job.id}").apply()
        state.update { current ->
            current.copy(jobs = current.jobs.map { if (it.id == job.id) it.copy(inNotepad = false) else it })
        }
        return job.copy(inNotepad = false)
    }

    private fun demoPage(snapshot: JobSearchState, page: Int): JobsPage {
        val options = JobFilters(
            professions = listOf(FilterOption("technik", "Elektrotechnik")),
            locations = listOf(FilterOption("minden", "Minden")),
            employers = listOf(FilterOption("werke", "Stadtwerke Minden")),
        )
        val jobs = List(25) { index ->
            client.job(2000000000 + index, "Elektriker · Betriebstechnik ${index + 1}", "Stadtwerke Minden", "Minden")
                .copy(jobLink = null, raw = buildJsonObject {
                    put("description", "Beispielstelle für die allgemeine Jobsuche. Instandhaltung und Prüfung elektrischer Anlagen.")
                })
        }.filter { job ->
            listOf(job.position, job.companyName, job.location).any { it.orEmpty().contains(snapshot.query.trim(), true) }
        }.map(::withFlags)
        return JobsPage(jobs.drop((page - 1) * JobnewsClient.PAGE_SIZE).take(JobnewsClient.PAGE_SIZE), jobs.size,
            options, (page + 1).takeIf { page * JobnewsClient.PAGE_SIZE < jobs.size })
    }
}
