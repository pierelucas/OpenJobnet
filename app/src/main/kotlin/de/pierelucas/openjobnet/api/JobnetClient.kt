package de.pierelucas.openjobnet.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Thrown for API failures the UI should show without leaking secrets. */
class JobnetException(message: String, val status: Int? = null) : IOException(message)

data class HttpResult(val body: String, val code: Int, val bytes: ByteArray? = null)

class JobnetClient(
    private val baseUrl: String = "https://api.job-server.net/v1/",
    private val http: OkHttpClient = defaultClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
    }

    // ---- Auth ----

    suspend fun login(username: String, password: String): LoginResponse = withContext(Dispatchers.IO) {
        val body = json.encodeToString(LoginRequest.serializer(), LoginRequest(username, password))
        val result = execute(
            Request.Builder()
                .url(baseUrl + "login")
                .post(body.toRequestBody(JSON))
                .build(),
        )
        if (result.code != 200) throw JobnetException("Anmeldung abgelehnt (${result.code})", result.code)
        json.decodeFromString(LoginResponse.serializer(), result.body)
    }

    suspend fun refresh(refreshToken: String): LoginResponse = withContext(Dispatchers.IO) {
        val body = json.encodeToString(RefreshRequest.serializer(), RefreshRequest(refreshToken))
        // The live endpoint answers POST with 405; the original APK uses PUT.
        val result = execute(
            Request.Builder()
                .url(baseUrl + "refresh_token")
                .put(body.toRequestBody(JSON))
                .build(),
        )
        if (result.code != 200) throw JobnetException("Sitzung abgelaufen (${result.code})", result.code)
        json.decodeFromString(LoginResponse.serializer(), result.body)
    }

    /** Unauthenticated reset mail. The original app posts `{email}` to `user/password_recovery`. */
    suspend fun recoverPassword(email: String) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("email", email) }
        val result = execute(
            Request.Builder()
                .url(baseUrl + "user/password_recovery")
                .post(payload.toString().toRequestBody(JSON))
                .build(),
        )
        if (result.code !in 200..299) {
            throw JobnetException("Zurücksetzen abgelehnt (${result.code})", result.code)
        }
    }

    // ---- Jobs ----

    suspend fun jobs(token: String, type: Int = 0): List<JobModel> =
        jobsPage(token, type = type).jobs

    suspend fun jobsPage(
        token: String,
        type: Int = 0,
        offset: Int = 0,
        filters: Map<String, String> = emptyMap(),
    ): JobsPage = withContext(Dispatchers.IO) {
        val params = buildList {
            add("type" to type.toString())
            // The live API rejects offset=0 with offset_out_of_range. The first page omits it.
            if (offset > 0) add("offset" to offset.toString())
            filters.forEach { (key, value) -> if (value.isNotBlank()) add(key to value) }
        }
        val body = get("jobagent/list", token, params)
        val root = body as? JsonObject
        val array = findArray(body, "jobs") ?: JsonArray(emptyList())
        val jobs = array.mapNotNull { element -> (element as? JsonObject)?.let(::parseJob) }
        JobsPage(
            jobs = jobs,
            count = root?.int("count") ?: jobs.size,
            filters = root?.get("filters")?.let { parseJobFilters(it, filters) },
            nextOffset = root?.string("next_url")?.let(::nextOffsetOf)?.takeIf { it > offset && jobs.isNotEmpty() },
        )
    }

    private fun unescape(value: String): String = htmlText(value)

    private fun nextOffsetOf(nextUrl: String): Int? =
        Regex("""(?:^|[?&])offset=(\d+)""").find(nextUrl)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it > 0 }

    /**
     * Tolerant reader for job rows: the API is not consistent between endpoints and
     * versions (snake_case vs camelCase, `0/1` vs `true/false`, string distances).
     */
    private fun parseJob(raw: JsonObject): JobModel {
        fun text(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
            val value = raw[key] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
            if (!value.isString) null else unescape(value.content).trim().takeIf { it.isNotBlank() }
        }
        fun number(vararg keys: String): Double? = keys.firstNotNullOfOrNull { key ->
            val value = raw[key] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
            value.content.replace(',', '.').toDoubleOrNull()
        }
        fun flag(vararg keys: String, default: Boolean = false): Boolean {
            keys.forEach { key ->
                val value = raw[key] as? JsonPrimitive ?: return@forEach
                return when (value.content.trim().lowercase()) {
                    "true", "1", "yes", "ja" -> true
                    "false", "0", "no", "nein" -> false
                    else -> default
                }
            }
            return default
        }
        val contactObject = (raw["contact_data"] ?: raw["contact_data_email"] ?: raw["contact"]) as? JsonObject
        val contact = contactObject?.let { obj ->
            JobContact(
                email = (obj["email"] as? JsonPrimitive)?.content
                    ?.trim()?.takeIf { it.contains('@') },
                phone = (obj["phone"] as? JsonPrimitive)?.content
                    ?.trim()?.takeIf { it.isNotBlank() },
            )
        }
        return JobModel(
            id = (number("id", "job_id", "idang") ?: 0.0).toInt(),
            position = text("position", "title", "job_title"),
            companyName = text("company_name", "companyName", "employer_firmname", "company"),
            location = text("location", "ort", "city"),
            jobLink = text("job_link", "jobLink"),
            originalUrl = text("original_url", "originalUrl"),
            seen = flag("seen"),
            inNotepad = flag("in_notepad", "inNotepad"),
            workType = text("work_type", "workType"),
            distance = number("distance"),
            lastdate = text("lastdate", "last_date"),
            contact = contact,
            active = flag("job_active", "active", default = true),
            raw = raw,
        )
    }

    private fun parseJobFilters(element: JsonElement, selected: Map<String, String>): JobFilters? {
        val obj = element as? JsonObject ?: return null
        fun options(key: String): List<FilterOption> {
            val list = obj[key] as? JsonArray ?: return emptyList()
            return list.mapNotNull { entry ->
                val item = entry as? JsonObject ?: return@mapNotNull null
                val id = item.string("id") ?: return@mapNotNull null
                val name = item.string("itemName") ?: item.string("item_name") ?: item.string("name") ?: id
                FilterOption(id = id, name = name, count = item.string("count").orEmpty())
            }
        }
        val professions = options("prof")
        val locations = options("location")
        val employers = options("employer")
        if (professions.isEmpty() && locations.isEmpty() && employers.isEmpty()) return null
        return JobFilters(professions, locations, employers, selected)
    }

    suspend fun markSeen(token: String, id: Int) {
        withContext(Dispatchers.IO) {
            val result = execute(
                Request.Builder()
                    .url(baseUrl + "jobagent/seen/$id")
                    .post("{}".toRequestBody(JSON))
                    .header("Authorization", "Bearer $token")
                    .build(),
            )
            if (result.code !in 200..299) {
                throw JobnetException("Stelle konnte nicht markiert werden (${result.code})", result.code)
            }
        }
    }

    // ---- Notepad ----

    suspend fun notepad(token: String): List<RawRow> = withContext(Dispatchers.IO) {
        notepadRows(get("notepad/list", token))
    }

    suspend fun notepadPage(token: String, status: Int? = null): NotepadPage = withContext(Dispatchers.IO) {
        val params = buildList {
            add("archive" to "-1")
            add("added_type" to "0")
            if (status != null && status > 0) add("status" to status.toString())
        }
        val body = get("notepad/list", token, params)
        val root = body as? JsonObject
        val filters = (root?.get("filter") ?: root?.get("filters")) as? JsonObject
        val statuses = (filters?.get("notepad_status") as? JsonArray)
            .orEmpty()
            .mapNotNull { entry ->
                val item = entry as? JsonObject ?: return@mapNotNull null
                val id = item.string("id") ?: return@mapNotNull null
                val name = listOf("str", "itemName", "name", "label")
                    .firstNotNullOfOrNull { key ->
                        item.string(key)?.takeIf { it.isNotBlank() && it != "null" }
                    } ?: return@mapNotNull null
                FilterOption(
                    id = id,
                    name = name,
                    count = item.string("count").orEmpty().takeIf { it != "null" }.orEmpty(),
                )
            }
        NotepadPage(
            rows = notepadRows(body),
            statuses = statuses,
        )
    }

    suspend fun notepadRaw(token: String, offset: Int = 0): JsonElement =
        withContext(Dispatchers.IO) {
            val params = if (offset > 0) listOf("offset" to offset.toString()) else emptyList()
            get("notepad/list", token, params)
        }

    suspend fun notepadDetail(token: String, id: Int): JsonObject? = withContext(Dispatchers.IO) {
        optional { get("notepad/$id", token) as? JsonObject }
    }

    suspend fun notepadDocumentation(token: String, id: Int): JsonElement? = withContext(Dispatchers.IO) {
        optional { get("notepad/$id/documentation", token) }
    }

    suspend fun archiveNotepad(token: String, id: Int) {
        withContext(Dispatchers.IO) {
            val result = execute(
                Request.Builder()
                    .url(baseUrl + "notepad/archive/$id")
                    .post("{}".toRequestBody(JSON))
                    .header("Authorization", "Bearer $token")
                    .build(),
            )
            if (result.code !in 200..299) {
                throw JobnetException("Notiz konnte nicht archiviert werden (${result.code})", result.code)
            }
        }
    }

    suspend fun deleteNotepad(token: String, id: Int) {
        withContext(Dispatchers.IO) {
            val result = delete("notepad/$id", token)
            if (result.code !in 200..299) {
                throw JobnetException("Notiz konnte nicht gelöscht werden (${result.code})", result.code)
            }
        }
    }

    suspend fun addJobToNotepad(token: String, jobId: Int) {
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject { put("job_id", jobId) }
            val result = post("notepad", token, payload)
            if (result.code !in 200..299) {
                throw JobnetException("Stelle konnte nicht gemerkt werden (${result.code})", result.code)
            }
        }
    }

    suspend fun updateNoteStatus(token: String, noteId: Int, statusId: Int) {
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject { put("status_id", statusId) }
            val result = post("notepad/$noteId/documentation", token, payload)
            if (result.code !in 200..299) {
                throw JobnetException("Status konnte nicht gespeichert werden (${result.code})", result.code)
            }
        }
    }

    // ---- Messages ----

    /** [type]: 0 = Posteingang, 1 = Gesendet, 2 = Entwürfe. */
    suspend fun messages(token: String, type: Int = 0): List<RawRow> = withContext(Dispatchers.IO) {
        val body = get(
            "message/list",
            token,
            listOf("type" to type.toString()),
        )
        rows(body, "messages", "message", "data")
    }

    suspend fun messageDetail(token: String, id: Int, type: Int = 0): JsonObject? = withContext(Dispatchers.IO) {
        optional { get("message/$id", token, listOf("type" to type.toString())) as? JsonObject }
    }

    suspend fun messageAttachment(
        token: String,
        messageId: Int,
        fileName: String,
        type: Int = 0,
    ): ByteArray = withContext(Dispatchers.IO) {
        // addPathSegment encodes every reserved character, not only spaces (#, ?, /, Umlaute).
        val url = buildUrl("message/$messageId/attachment", listOf("type" to type.toString()))
            .newBuilder()
            .addPathSegment(fileName)
            .build()
        val result = execute(
            Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "Bearer $token")
                .build(),
            wantBytes = true,
        )
        if (result.code !in 200..299) throw JobnetException("Anhang nicht geladen (${result.code})", result.code)
        result.bytes ?: ByteArray(0)
    }

    suspend fun deleteMessage(token: String, id: Int, type: Int = 0) {
        withContext(Dispatchers.IO) {
            val result = delete("message/$id", token, listOf("type" to type.toString()))
            if (result.code !in 200..299) {
                throw JobnetException("Nachricht konnte nicht gelöscht werden (${result.code})", result.code)
            }
        }
    }

    suspend fun sendMessage(token: String, payload: JsonObject) {
        withContext(Dispatchers.IO) {
            val result = post("message/send", token, payload)
            if (result.code !in 200..299) {
                throw JobnetException("Nachricht nicht gesendet (${result.code})", result.code)
            }
        }
    }

    /**
     * New draft: POST message/draft. Existing draft: PUT message/draft/{id}.
     * MessageWrite.I passes true only for an open draft, and that flag selects PUT.
     */
    suspend fun saveMessageDraft(token: String, payload: JsonObject, id: Int? = null) {
        withContext(Dispatchers.IO) {
            val result = if (id == null) {
                post("message/draft", token, payload)
            } else {
                put("message/draft/$id", token, payload)
            }
            if (result.code !in 200..299) {
                throw JobnetException("Entwurf nicht gespeichert (${result.code})", result.code)
            }
        }
    }

    // ---- User / account ----

    suspend fun userInfo(token: String): UserSummary = withContext(Dispatchers.IO) {
        val body = get("user/info", token)
        val root = body as? JsonObject
        val app = root?.get("app") as? JsonObject
        val applicant = root?.get("applicant") as? JsonObject
        UserSummary(
            name = listOfNotNull(
                applicant?.string("firstName") ?: applicant?.string("firstname"),
                applicant?.string("lastName") ?: applicant?.string("lastname"),
            ).joinToString(" ").ifBlank { app?.string("title").orEmpty() },
            email = applicant?.string("email") ?: app?.string("email"),
            raw = root,
        )
    }

    suspend fun counts(token: String): UserCounts = withContext(Dispatchers.IO) {
        val root = get("user/counts", token) as? JsonObject ?: JsonObject(emptyMap())
        val jobagent = root["jobagent"] as? JsonObject
        val messages = root["messages"] as? JsonObject
        val received = messages?.get("received") as? JsonObject
        val notepad = root["notepad"] as? JsonObject
        UserCounts(
            all = jobagent?.int("all") ?: 0,
            lastLogin = jobagent?.int("last_login") ?: 0,
            messagesReceived = received?.int("all") ?: received?.int("count") ?: 0,
            messagesUnread = received?.int("new") ?: 0,
            messagesSent = messages?.int("sent") ?: 0,
            messagesDraft = messages?.int("draft") ?: 0,
            notepad = notepad?.int("all") ?: notepad?.int("count") ?: 0,
            notepadNew = notepad?.int("active") ?: notepad?.int("new") ?: 0,
            chat = root.int("chat") ?: 0,
        )
    }

    suspend fun editor(token: String, lang: String = "de"): JsonObject? = withContext(Dispatchers.IO) {
        optional { readEditor(token, lang) }
    }

    suspend fun readEditor(token: String, lang: String): JsonObject = withContext(Dispatchers.IO) {
        get("user", token, listOf("lang" to lang)) as? JsonObject
            ?: throw JobnetException("Ungültige Antwort beim Laden des Profils.")
    }

    suspend fun professionCatalog(
        sid: String, query: String, parent: String?, levels: Set<Int>, training: Boolean,
    ): List<ProfessionOption> = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("sid", sid)
            put("count", 0)
            put("add_all", 1)
            put("all", 1)
            put("modifyOut", "old_prof")
            if (query.isNotBlank()) put("filter", query)
            if (parent != null) put("parent_id", parent)
            if (training) put("filter_radio", 1)
            put("filter_cb[]", JsonArray(levels.sorted().map(::JsonPrimitive)))
        }
        // Like the public catalogue in the original app, this POST performs a lookup.
        val result = post("professions/vam", "", body)
        if (result.code !in 200..299) throw JobnetException("Berufskatalog konnte nicht geladen werden", result.code)
        professionOptions(json.parseToJsonElement(result.body))
    }

    suspend fun profileLocations(sid: String, query: String): List<FilterOption> = withContext(Dispatchers.IO) {
        val data = get("jobnews/location_query", "", listOf("sid" to sid, "q" to query, "only_start_location" to "1"))
        (data as? JsonArray).orEmpty().mapNotNull { row ->
            FilterOption(row.field("id") ?: return@mapNotNull null, row.field("name") ?: return@mapNotNull null)
        }
    }

    suspend fun saveEditor(token: String, patch: JsonObject, lang: String = "de"): Boolean =
        withContext(Dispatchers.IO) {
            val result = execute(
                Request.Builder()
                    .url(buildUrl("user", listOf("lang" to lang)))
                    .patch(patch.toString().toRequestBody(JSON))
                    .header("Authorization", "Bearer $token")
                    .build(),
            )
            if (result.code == 401) throw JobnetException("Sitzung abgelaufen", 401)
            if (result.code !in 200..299) {
                throw JobnetException("Profil konnte nicht gespeichert werden (HTTP ${result.code}).", result.code)
            }
            if (result.body.isBlank()) return@withContext true
            val response = json.parseToJsonElement(result.body) as? JsonObject
            response?.int("status") == 0
        }

    suspend fun uploadDocument(
        token: String,
        bytes: ByteArray,
        fileName: String,
        mime: String,
    ): UploadResult = withContext(Dispatchers.IO) {
        val part = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("upload_doc", fileName, bytes.toRequestBody(mime.toMediaType()))
            .build()
        val result = execute(
            Request.Builder()
                .url(baseUrl + "user/upload")
                .post(part)
                .header("Authorization", "Bearer $token")
                .build(),
        )
        if (result.code !in 200..299) {
            throw JobnetException("Upload fehlgeschlagen (${result.code})", result.code)
        }
        UploadResult(true, "Hochgeladen")
    }

    suspend fun uploadPhoto(token: String, bytes: ByteArray, fileName: String, mime: String): Boolean =
        withContext(Dispatchers.IO) {
            val part = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("photo", fileName, bytes.toRequestBody(mime.toMediaType()))
                .build()
            val result = execute(
                Request.Builder()
                    .url(baseUrl + "user/photo")
                    .post(part)
                    .header("Authorization", "Bearer $token")
                    .build(),
            )
            if (result.code == 401) throw JobnetException("Sitzung abgelaufen", 401)
            result.code in 200..299
        }

    suspend fun deleteAccount(token: String) {
        withContext(Dispatchers.IO) {
            val result = delete("user", token)
            if (result.code !in 200..299) {
                throw JobnetException("Konto konnte nicht gelöscht werden (${result.code})", result.code)
            }
        }
    }

    suspend fun changePassword(token: String, old: String, new: String, confirm: String) {
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject {
                put("old_password", old)
                put("password_new", new)
                put("password_new_confirm", confirm)
            }
            val result = post("user/change_password", token, payload)
            if (result.code !in 200..299) {
                throw JobnetException("Passwort konnte nicht geändert werden (${result.code})", result.code)
            }
        }
    }

    suspend fun privacyPolicy(token: String, lang: String, sid: String, type: String): String =
        withContext(Dispatchers.IO) {
            val body = requireNotNull(get("user/privacy_policy", token, listOf("lang" to lang, "sid" to sid, "type" to type)))
            when (body) {
                is JsonPrimitive -> body.content
                is JsonObject -> body.string("text") ?: body.string("body") ?: body.toString()
                else -> body.toString()
            }
        }

    // ---- Questionnaire ----

    suspend fun questionnaire(token: String, lang: String = "de"): JsonObject? = withContext(Dispatchers.IO) {
        optional { get("questionnaire", token, listOf("lang" to lang)) as? JsonObject }
    }

    suspend fun answerQuestionnaire(token: String, answers: JsonArray) {
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject { put("answers", answers) }
            val result = post("questionnaire/answer", token, payload)
            if (result.code !in 200..299) {
                throw JobnetException("Antworten nicht gespeichert (${result.code})", result.code)
            }
        }
    }

    // ---- Low level ----

    /**
     * Reads that may fail without an error banner. A 401 still escapes, otherwise an
     * expired token silently produced empty screens and never triggered the refresh.
     */
    private inline fun <T> optional(block: () -> T?): T? = try {
        block()
    } catch (error: JobnetException) {
        if (error.status == 401) throw error
        null
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (error: Exception) {
        null
    }

    private fun buildUrl(path: String, params: List<Pair<String, String>> = emptyList()): HttpUrl {
        val builder = (baseUrl.trimEnd('/') + "/" + path.trimStart('/')).toHttpUrl().newBuilder()
        params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private fun get(path: String, token: String, params: List<Pair<String, String>> = emptyList()): JsonElement {
        val result = execute(
            Request.Builder()
                .url(buildUrl(path, params))
                .get()
                .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
                .build(),
        )
        if (result.code == 401) throw JobnetException("Sitzung abgelaufen", 401)
        if (result.code !in 200..299) {
            throw JobnetException("Anfrage fehlgeschlagen (${result.code})", result.code)
        }
        if (result.body.isBlank()) return JsonNull
        return json.parseToJsonElement(result.body)
    }

    private fun post(path: String, token: String, payload: JsonElement? = null): HttpResult = execute(
        Request.Builder()
            .url(buildUrl(path))
            .post((payload?.toString() ?: "{}").toRequestBody(JSON))
            .apply { if (token.isNotEmpty()) header("Authorization", "Bearer $token") }
            .build(),
    )

    internal fun httpClient(): OkHttpClient = http

    private fun put(
        path: String,
        token: String,
        payload: JsonElement,
        params: List<Pair<String, String>> = emptyList(),
    ): HttpResult = execute(
        Request.Builder()
            .url(buildUrl(path, params))
            .put(payload.toString().toRequestBody(JSON))
            .header("Authorization", "Bearer $token")
            .build(),
    )

    private fun delete(
        path: String,
        token: String,
        params: List<Pair<String, String>> = emptyList(),
    ): HttpResult = execute(
        Request.Builder()
            .url(buildUrl(path, params))
            .delete()
            .header("Authorization", "Bearer $token")
            .build(),
    )

    private fun execute(request: Request, wantBytes: Boolean = false): HttpResult {
        http.newCall(request).execute().use { response ->
            val body = response.body
            val bytes = if (wantBytes) body.bytes() else null
            val text = if (wantBytes) "" else body.string()
            return HttpResult(text, response.code, bytes)
        }
    }

    private fun findArray(element: JsonElement, key: String): JsonArray? {
        if (element is JsonArray) return element
        val obj = element as? JsonObject ?: return null
        (obj[key] as? JsonArray)?.let { return it }
        obj.values.forEach { value ->
            if (value is JsonObject) findArray(value, key)?.let { return it }
        }
        return null
    }

    private fun notepadRows(element: JsonElement): List<RawRow> {
        val array = findArray(element, "records")
            ?: findArray(element, "notes")
            ?: findArray(element, "notepad")
            ?: return emptyList()
        return array.mapIndexedNotNull { index, item ->
            val obj = item as? JsonObject ?: return@mapIndexedNotNull null
            val title = field(obj, "position", "title", "job_title", "jobtitle", "name")
                ?: "Gemerkte Stelle"
            val company = field(obj, "employer_firmname", "company_name", "companyName", "company", "employer")
            val location = field(obj, "location", "ort", "city", "employer_location")
            val date = formatStamp(field(obj, "created", "added", "date", "lastdate", "created_at", "insert_date"))
            val note = field(obj, "note", "comment", "notice", "bemerkung", "text", "description")
                ?.let(::plainText)
                .orEmpty()
            RawRow(
                id = obj.int("id") ?: obj.int("note_id") ?: syntheticId(index),
                title = title,
                subtitle = listOfNotNull(company, location, date).joinToString(" · "),
                body = note,
                raw = obj,
            )
        }
    }

    private fun field(obj: JsonObject, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key ->
            val value = obj[key] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
            htmlText(value.content).trim().takeIf { it.isNotBlank() && it != "null" }
        }

    private fun formatStamp(value: String?): String? {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val digits = raw.all { it.isDigit() }
        if (digits && raw.length >= 10) {
            val millis = if (raw.length >= 13) raw.toLong() else raw.toLong() * 1000
            return java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.GERMANY)
                .format(java.util.Date(millis))
        }
        val iso = Regex("""(\d{4})-(\d{2})-(\d{2})""").find(raw)
        if (iso != null) {
            return "${iso.groupValues[3]}.${iso.groupValues[2]}.${iso.groupValues[1]}"
        }
        return raw
    }

    private fun rows(element: JsonElement, vararg keys: String): List<RawRow> {
        val array = keys.firstNotNullOfOrNull { findArray(element, it) } ?: return emptyList()
        return array.mapIndexedNotNull { index, item ->
            val obj = item as? JsonObject ?: return@mapIndexedNotNull null
            RawRow(
                id = obj.int("id") ?: syntheticId(index),
                title = htmlText(
                    obj.string("title")
                        ?: obj.string("subject")
                        ?: obj.string("position")
                        ?: obj.string("name")
                        ?: "Eintrag ${index + 1}",
                ),
                subtitle = listOfNotNull(
                    obj.string("companyName") ?: obj.string("company_name") ?: obj.string("employer_firmname")
                        ?: obj.string("sender_name") ?: obj.string("sender"),
                    obj.string("date") ?: obj.string("lastdate"),
                ).joinToString(" · ").let(::htmlText),
                body = plainText(
                    obj.string("text")
                        ?: obj.string("message")
                        ?: obj.string("content")
                        ?: obj.string("body")
                        ?: "",
                ),
                raw = obj,
            )
        }
    }

    private fun JsonObject.string(key: String): String? {
        val value = this[key] as? JsonPrimitive ?: return null
        if (value is JsonNull) return null
        return value.content.takeIf { it.isNotBlank() }
    }

    /**
     * Rows without a server id get a negative id. The list index used before could
     * equal a real id, and delete or archive would then hit another server entry.
     */
    private fun syntheticId(index: Int): Int = -(index + 1)

    private fun JsonObject.int(key: String): Int? =
        ((this[key] as? JsonPrimitive)?.intOrNull)

    private fun JsonPrimitive.booleanOrNull(): Boolean? = when (content) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }

    companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()

        private val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

/** Folds HTML entities, including values the API escapes more than once. */
fun htmlText(value: String): String {
    var result = value
    repeat(4) {
        val next = result
            .replace("&amp;", "&")
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("&#(\\d+);")) { match ->
                match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
            }
            .replace(Regex("&#x([0-9a-fA-F]+);")) { match ->
                match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
            }
        if (next == result) return result
        result = next
    }
    return result
}

fun plainText(value: String): String = htmlText(value)
    .replace(Regex("(?s)<[^>]+>"), " ")
    .replace(Regex("[ \\t]{2,}"), " ")
    .replace(Regex("\\n{3,}"), "\n\n")
    .trim()

/** Turns a documentation payload into readable lines. Never returns raw JSON. */
fun formatNoteText(element: JsonElement?): String {
    if (element == null || element is kotlinx.serialization.json.JsonNull) return ""
    return when (element) {
        is JsonPrimitive -> plainText(element.content).takeIf { it != "null" && it != "false" }.orEmpty()
        is JsonArray -> element.map { formatNoteText(it) }.filter { it.isNotBlank() }.joinToString("\n\n")
        is JsonObject -> {
            val text = listOf("text", "note", "comment", "body", "content", "message", "documentation")
                .firstNotNullOfOrNull { key ->
                    (element[key] as? JsonPrimitive)?.content?.let(::plainText)?.takeIf { it.isNotBlank() }
                }
            val head = listOf("date", "created", "created_at", "user", "name", "author")
                .mapNotNull { key ->
                    (element[key] as? JsonPrimitive)?.content?.let(::plainText)?.takeIf { it.isNotBlank() }
                }
                .joinToString(" · ")
            val nested = element.values.mapNotNull { child ->
                if (child is JsonArray || child is JsonObject) formatNoteText(child).takeIf { it.isNotBlank() } else null
            }.joinToString("\n\n")
            listOfNotNull(
                head.takeIf { it.isNotBlank() && text != null },
                text,
                nested.takeIf { text == null },
            ).joinToString("\n").trim()
        }
        else -> ""
    }
}
