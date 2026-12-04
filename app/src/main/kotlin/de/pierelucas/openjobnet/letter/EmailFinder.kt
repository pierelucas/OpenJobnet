package de.pierelucas.openjobnet.letter

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Finds application addresses in the job JSON the Jobnet API already returned. */
object EmailFinder {
    private val emailRegex = Regex("(?i)[a-z0-9._%+\\-]+@[a-z0-9\\-]+(?:\\.[a-z0-9\\-]+)*\\.[a-z]{2,24}")
    private val goodKeys = listOf(
        "email", "mail", "contact", "kontakt", "bewerbung", "application", "karriere", "career", "ansprech",
    )
    private val goodLocal = setOf(
        "bewerbung", "bewerbungen", "bewerber", "karriere", "career", "jobs", "job",
        "recruiting", "application", "applications", "apply", "stellen", "ausbildung",
    )
    private val badLocal = setOf(
        "noreply", "no-reply", "donotreply", "do-not-reply", "datenschutz", "privacy",
        "dsb", "dpo", "abuse", "postmaster", "webmaster", "newsletter", "unsubscribe",
    )
    private val badPrefixes = listOf("noreply", "no-reply", "no_reply", "donotreply", "do-not-reply")
    private val ownDomains = listOf("job-server.net", "jobnetzwerk.de", "jobnews.info")
    private val fakeTlds = setOf("png", "jpg", "jpeg", "gif", "webp", "svg", "css", "js", "ico")

    fun candidates(raw: JsonObject?): List<String> {
        if (raw == null) return emptyList()
        val scored = linkedMapOf<String, Int>()
        collect(raw, "", scored)
        return scored.entries
            .sortedByDescending { it.value }
            .map { it.key }
    }

    fun best(raw: JsonObject?): String? = candidates(raw).firstOrNull()

    /**
     * One recipient rule for the whole app: the job's own contact address first, if it
     * passes the same filters, otherwise the best scored address from the raw JSON.
     * The detail screen, the 1-click dialog, drafts and the batch all use this, so the
     * address shown before sending is the address that is used.
     */
    fun candidatesForJob(contactEmail: String?, raw: JsonObject?): List<String> {
        val contact = contactEmail?.trim()?.lowercase()?.takeIf { acceptable(it) }
        val rest = candidates(raw)
        return (listOfNotNull(contact) + rest).distinct()
    }

    fun forJob(contactEmail: String?, raw: JsonObject?): String? =
        candidatesForJob(contactEmail, raw).firstOrNull()

    /** True when [email] is a plausible application address after all filters. */
    fun acceptable(email: String): Boolean {
        val value = email.trim().lowercase()
        if (!emailRegex.matches(value)) return false
        val scored = linkedMapOf<String, Int>()
        score(value, 0, scored)
        return value in scored
    }

    private fun collect(element: JsonElement, path: String, out: MutableMap<String, Int>) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                collect(value, if (path.isBlank()) key else "$path.$key", out)
            }
            is JsonArray -> element.forEach { collect(it, path, out) }
            is JsonPrimitive -> {
                if (!element.isString) return
                val text = element.content
                if (text.length > 4000) return
                val keyScore = if (goodKeys.any { path.contains(it, ignoreCase = true) }) 4 else 0
                emailRegex.findAll(text).forEach { match ->
                    val email = match.value.lowercase().trimEnd('.', ',', ';', ')')
                    score(email, keyScore, out)
                }
            }
        }
    }

    private fun score(email: String, keyScore: Int, out: MutableMap<String, Int>) {
        val at = email.indexOf('@')
        if (at <= 0 || at == email.lastIndex) return
        val local = email.substring(0, at).lowercase()
        if (local in badLocal || badPrefixes.any { local.startsWith(it) }) return
        val domain = email.substring(at + 1)
        if (domain.substringAfterLast('.', "") in fakeTlds) return
        var score = keyScore
        if (local in goodLocal) score += 3
        if (ourOwn(email)) return
        out[email] = maxOf(out[email] ?: Int.MIN_VALUE, score)
    }

    private fun ourOwn(email: String): Boolean {
        val domain = email.substringAfter('@')
        return ownDomains.any { domain == it || domain.endsWith(".$it") }
    }
}

/** Pulls readable job description text out of the Jobnet JSON without another request. */
object JobText {
    private val keys = listOf(
        "description", "beschreibung", "jobdescription", "details", "aufgaben", "tasks",
        "requirements", "anforderungen", "profil", "qualifikation", "benefits", "content", "text",
    )

    fun description(raw: JsonObject?): String {
        if (raw == null) return ""
        val found = mutableListOf<String>()
        walk(raw, "", found, 0)
        return found
            .map { htmlToText(it) }
            .filter { it.length > 40 }
            .distinct()
            .joinToString("\n\n")
            .take(6000)
    }

    fun htmlToText(input: String): String = input
        .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</p\\s*>"), "\n\n")
        .replace(Regex("(?i)<li[^>]*>"), "• ")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace(Regex("[ \\t]{2,}"), " ")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

    private fun walk(element: JsonElement, path: String, out: MutableList<String>, depth: Int) {
        if (depth > 6 || out.size >= 12) return
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                if (keys.any { key.contains(it, ignoreCase = true) }) {
                    if (value is JsonPrimitive && value.isString && value.content.length > 40) {
                        out += value.content
                    } else if (value is JsonObject) {
                        value.values.forEach { child ->
                            if (child is JsonPrimitive && child.isString && child.content.length > 40) {
                                out += child.content
                            }
                        }
                    }
                }
                walk(value, "$path.$key", out, depth + 1)
            }
            is JsonArray -> element.forEach { walk(it, path, out, depth + 1) }
            else -> Unit
        }
    }
}
