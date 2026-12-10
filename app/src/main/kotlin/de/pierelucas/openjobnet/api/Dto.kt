package de.pierelucas.openjobnet.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
    val type: String = "mobile_android",
)

@Serializable
data class LoginResponse(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
)

@Serializable
data class RefreshRequest(
    val token: String,
    val type: String = "",
)

data class JobContact(
    val email: String? = null,
    val phone: String? = null,
)

@Serializable
enum class JobSource { Jobagent, Jobnews }

/**
 * One job from `jobagent/list`. Parsed by hand in [JobnetClient] because the API mixes
 * snake_case, camelCase and loose boolean/number types between app versions.
 */
data class JobModel(
    val id: Int = 0,
    val position: String? = null,
    val companyName: String? = null,
    val location: String? = null,
    val jobLink: String? = null,
    val originalUrl: String? = null,
    val seen: Boolean = false,
    val inNotepad: Boolean = false,
    val workType: String? = null,
    val distance: Double? = null,
    val lastdate: String? = null,
    val contact: JobContact? = null,
    val active: Boolean = true,
    val raw: JsonObject? = null,
    val source: JobSource = JobSource.Jobagent,
) {
    /** The address the app sends to. Same rule everywhere, see [de.pierelucas.openjobnet.letter.EmailFinder.forJob]. */
    val applyEmail: String? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        de.pierelucas.openjobnet.letter.EmailFinder.forJob(contact?.email, raw)
    }

    /** Ad URL as the original app loads it: relative links live on applicant.jobnews.info. */
    val adUrl: String?
        get() = jobLink?.let { link ->
            when {
                // Absolute links stay as they are (http is upgraded: the app is https-only).
                // The old check only matched "https" and glued "http://" onto the Jobnet host.
                link.startsWith("https://") || link.startsWith("http://") -> upgradeToHttps(link)
                else -> "https://applicant.jobnews.info/" + link.trimStart('/')
            }
        }
}

/** One selectable option of a Jobnet filter (server-provided name + id + count). */
data class FilterOption(
    val id: String,
    val name: String,
    val count: String = "",
)

data class JobFilters(
    val professions: List<FilterOption> = emptyList(),
    val locations: List<FilterOption> = emptyList(),
    val employers: List<FilterOption> = emptyList(),
    val selected: Map<String, String> = emptyMap(),
) {
    val active: Boolean get() = selected.isNotEmpty()
}

data class JobsPage(
    val jobs: List<JobModel>,
    val count: Int = 0,
    val filters: JobFilters? = null,
    /** Next `offset` query value. Null when the server has no further page. Offset 0 is invalid. */
    val nextOffset: Int? = null,
)

data class NotepadPage(
    val rows: List<RawRow>,
    val statuses: List<FilterOption> = emptyList(),
)

/** Generic JSON object with stable identity for lists the app does not model field by field. */
data class RawRow(
    val id: Int,
    val title: String,
    val subtitle: String,
    val body: String,
    val raw: JsonObject,
)

data class UserSummary(
    val name: String?,
    val email: String?,
    val raw: JsonElement?,
) {
    fun rawObject(): JsonObject? = raw as? JsonObject
}

data class UserCounts(
    val all: Int = 0,
    val lastLogin: Int = 0,
    val messagesReceived: Int = 0,
    val messagesUnread: Int = 0,
    val messagesSent: Int = 0,
    val messagesDraft: Int = 0,
    val notepad: Int = 0,
    val notepadNew: Int = 0,
    val chat: Int = 0,
)

data class UploadResult(
    val ok: Boolean,
    val message: String,
)

/** Reads a string either as a plain string or a scalar JSON value. */
fun JsonObject.textOrNull(key: String): String? {
    val value = this[key] as? kotlinx.serialization.json.JsonPrimitive ?: return null
    return value.content.takeIf { it.isNotBlank() }
}
