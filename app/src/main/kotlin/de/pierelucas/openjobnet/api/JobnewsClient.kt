package de.pierelucas.openjobnet.api

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl
import de.pierelucas.openjobnet.letter.EmailFinder
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class JobnewsClient(
    private val baseUrl: HttpUrl = "https://www.arbeit-im-muehlenkreis.de/".toHttpUrl(),
    private val http: OkHttpClient = OkHttpClient(),
) {
    suspend fun search(query: String, filters: Map<String, String>, page: Int): JobsPage {
        val params = buildMap {
            put("jobnews_type", "0")
            put("fulltext", "1")
            put("mode", "AND")
            put("qmode", "1")
            put("q", query)
            put("page", page.toString())
            put("per_page", PAGE_SIZE.toString())
            filterParameters.forEach { (key, parameter) -> filters[key]?.let { put(parameter, it) } }
        }
        val root = get("form_job_list", params) as? JsonObject ?: invalidResponse()
        if (root.text("message") == "keine Jobs") {
            return JobsPage(emptyList(), filters = JobFilters(selected = filters))
        }
        val rows = root["jobs"] as? JsonArray ?: invalidResponse()
        val count = (root["amt"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 } ?: invalidResponse()
        val jobs = rows.mapNotNull { item ->
            val row = item as? JsonArray ?: return@mapNotNull null
            val id = row.text(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            val title = row.text(2)?.let(::htmlText)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            job(id, title, row.text(4)?.let(::htmlText), row.text(3)?.let(::htmlText), row.text(0))
        }
        return JobsPage(
            jobs, count, JobFilters(
                professions = options(root["profession_filter"], "tit"),
                employers = (root["firms"] as? JsonArray).orEmpty().mapNotNull { item ->
                    val row = item as? JsonArray ?: return@mapNotNull null
                    val values = row.getOrNull(1) as? JsonArray ?: return@mapNotNull null
                    FilterOption(values.text(1) ?: return@mapNotNull null, row.text(0) ?: return@mapNotNull null, values.text(0).orEmpty())
                },
                selected = filters,
            ),
            nextOffset = (page + 1).takeIf { jobs.isNotEmpty() && page.toLong() * PAGE_SIZE < count },
        )
    }

    suspend fun locations(query: String): List<FilterOption> =
        options(get("location_query", mapOf("q" to query)), "name")

    suspend fun detail(job: JobModel): JobModel {
        val root = get("jobinfo", mapOf("job_id" to job.id.toString())) as? JsonObject ?: invalidResponse()
        val description = root.text("jobinfo") ?: invalidResponse()
        val raw = buildJsonObject { put("description", description) }
        val fields = (root["contact_data"] ?: root["contact_data_email"] ?: root["contact"]) as? JsonObject
        val email = (fields?.text("email") ?: root.text("email"))?.trim()?.takeIf(EmailFinder::acceptable)
            ?: EmailFinder.best(raw)
        val phone = (fields?.text("phone") ?: root.text("phone"))?.trim()?.takeIf(String::isNotBlank)
        return job.copy(raw = raw, contact = JobContact(email, phone))
    }

    internal fun job(id: Int, title: String, company: String?, location: String?, date: String? = null) =
        JobModel(
            id = id, position = title, companyName = company, location = location, lastdate = date,
            jobLink = baseUrl.newBuilder()
                .addPathSegments("jobnet/ang/showangex.php")
                .addQueryParameter("sid", SID)
                .addQueryParameter("jobnews", "1")
                .addQueryParameter("portal", "1")
                .addQueryParameter("idang", id.toString()).build().toString(),
            source = JobSource.Jobnews,
        )

    private suspend fun get(endpoint: String, params: Map<String, String>): JsonElement {
        val url = baseUrl.newBuilder().addPathSegments("api/v1/jobnews/$endpoint")
            .addQueryParameter("sid", SID)
        params.forEach { (key, value) -> url.addQueryParameter(key, value) }
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(Request.Builder().url(url.build()).build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (!it.isSuccessful) throw JobnetException("Stellensuche fehlgeschlagen (HTTP ${it.code}).", it.code)
                            Json.parseToJsonElement(it.body.string())
                        }
                        continuation.resume(result)
                    } catch (error: SerializationException) {
                        continuation.resumeWithException(JobnetException("Ungültige Antwort der Stellensuche."))
                    } catch (error: IOException) {
                        continuation.resumeWithException(error)
                    }
                }
            })
        }
    }

    private fun options(value: JsonElement?, label: String): List<FilterOption> =
        (value as? JsonArray).orEmpty().mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val id = obj.text("id")?.takeUnless { it == "all" } ?: return@mapNotNull null
            FilterOption(id, obj.text(label) ?: return@mapNotNull null, obj.text("amt").orEmpty())
        }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun JsonArray.text(index: Int) = (getOrNull(index) as? JsonPrimitive)?.contentOrNull
    private fun invalidResponse(): Nothing = throw JobnetException("Ungültige Antwort der Stellensuche.")

    companion object {
        private const val SID = "mi"
        internal const val PAGE_SIZE = 20
        private val filterParameters = mapOf(
            "prof" to "location_profession_id", "location" to "location_id", "employer" to "idcomp",
            "no_contractors" to "tmpjob", "no_recruiters" to "recruit", "email_contact" to "email_contact",
        )
    }
}
