package de.pierelucas.openjobnet.session

import de.pierelucas.openjobnet.local.CoverDraft
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class ContactPrivacy(val hidePhone: Boolean = false, val hideEmail: Boolean = false) {
    val active get() = hidePhone || hideEmail
}

/** Filter at output time as stored drafts can predate the visibility settings. */
class ApplicationContacts(private val original: ApplicantProfile, val privacy: ContactPrivacy) {
    private val knownNumber = original.phone.filter(Char::isDigit).takeIf { it.length >= 5 }?.let { digits ->
        val national = when {
            original.phone.trim().startsWith("+49") -> digits.drop(2).trimStart('0')
            digits.startsWith("0049") -> digits.drop(4).trimStart('0')
            digits.startsWith("0") && !digits.startsWith("00") -> digits.drop(1)
            else -> null
        }
        val gap = """[\t ./()–-]*"""
        val prefix = if (national != null) """(?:0|(?:\+|00)49$gap(?:0)?)$gap""" else """\+?"""
        Regex("""(?<!\d)$prefix""" + (national ?: digits).toList().joinToString(gap) + """(?!\d)""")
    }

    val profile: ApplicantProfile get() = if (!privacy.active) original else original.copy(
        phone = if (privacy.hidePhone) "" else original.phone,
        email = if (privacy.hideEmail) "" else original.email,
        profileText = text(original.profileText),
        availability = text(original.availability),
        salary = text(original.salary),
    )

    fun text(input: String): String {
        if (!privacy.active || input.isBlank()) return input
        return ContactNotes.clean(input).lines().joinToString("\n") { line ->
            var result = line
            if (privacy.hidePhone) {
                result = knownNumber?.replace(result, "") ?: result
                result = phone.replace(result) { if (dateOrPeriod.matches(it.value)) it.value else "" }
                if (line != result) result = result.replace(callback, "").replace(phoneLabel, "")
            }
            if (privacy.hideEmail) {
                val before = result
                result = result.replace(email, "")
                if (original.email.contains('@')) result = result.replace(original.email.trim(), "", ignoreCase = true)
                if (before != result) result = result.replace(emailLabel, "")
            }
            if (result != line && emptyLabel.matches(result)) return@joinToString ""
            if (result == line) line else result.trim(' ', '\t', '·', '|', ',', ';').let {
                if (it == ".") "" else it
            }
        }
    }

    fun draft(value: CoverDraft) = if (!privacy.active) value else value.copy(
        subject = text(value.subject), letterText = text(value.letterText), mailText = text(value.mailText),
    )

    /** Jobnet may supply its own contact values even when the local profile fields are empty. */
    fun resume(value: JsonObject?): JsonObject? {
        if (value == null || !privacy.active) return value
        return JsonObject(value.filterKeys {
            !(privacy.hidePhone && it in setOf("phone", "handy")) && !(privacy.hideEmail && it == "email")
        }.mapValues { (key, field) ->
            if (key in resumeText && field is JsonPrimitive && field.isString) JsonPrimitive(text(field.content)) else field
        })
    }

    private companion object {
        val resumeText = setOf("berufswun_headline", "berufswun", "zusqual", "einsraum", "gehalt")
        val email = Regex("""[\p{L}\d._%+'-]+@[\p{L}\d.-]+\.[\p{L}]{2,}""")
        val phone = Regex("""(?<![\d\p{L}])(?:\+\d{1,3}|00\d{1,3}|0[1-9])(?:[ \t()/–-]*\d){6,14}(?!\d)""")
        val dateOrPeriod = Regex("""(?:\d{1,2}[-/])?\d{1,2}[-/]\d{4}(?:\s*[-–]\s*(?:\d{1,2}[-/])?\d{1,2}[-/]\d{4})?""")
        val emptyLabel = Regex("""(?i)\s*(?:Kontakt(?:daten)?|Telefon|E-?Mail)\s*:[ ·|,;]*""")
        val callback = Regex("""(?i)Am besten erreichen Sie mich telefonisch unter\s*\.\s*""")
        val phoneLabel = Regex("""(?i)(?:Telefon(?:nummer)?|Tel\.?|Mobil|Handy)\s*:\s*""")
        val emailLabel = Regex("""(?i)E-?Mail(?:-Adresse)?\s*:\s*""")
    }
}

/** Treat comments about omitted contact fields as metadata, never as application prose. */
internal object ContactNotes {
    private val field = Regex(
        """(?i)\b(?:kontakt(?:daten|angaben|informationen|möglichkeiten)|telefon(?:nummer|isch)?|rufnummer|handy(?:nummer)?|mobilnummer|e[-‑ ]?mail(?:[-‑ ]?adresse)?|mailadresse|erreichbarkeit)\b""",
    )
    private val omitted = Regex(
        """(?i)\b(?:ausgeblendet|ausblenden|blende.{0,60}aus|ausgespart|verschwiegen|verborgen|verbergen|versteckt|entfernt|geschwärzt|unterdrückt|weggelassen|ausgelassen|zurückgehalten|anonymisiert|vertraulich|fehlt|fehlen|fehlende\w*|kein\w* (?:(?:privat|weiter|persönlich)\w* )?(?:kontakt\w*|telefon\w*|rufnummer|e[-‑ ]?mail\w*)|nicht (?:enthalten|ersichtlich|einsehbar|angegeben|hinterlegt|verfügbar|vorhanden|angeführt|aufgeführt|genannt|sichtbar|mitgeteilt|veröffentlicht|weitergegeben|bereitgestellt)|datenschutzgründen|verzichte auf|auf anfrage)\b""",
    )
    private val boundary = Regex("""(?<=[.!?])(?=[ \t])""")

    fun clean(value: String): String {
        if (!field.containsMatchIn(value) || !omitted.containsMatchIn(value)) return value
        return value.lines().joinToString("\n") { line ->
            line.split(boundary).filterNot { field.containsMatchIn(it) && omitted.containsMatchIn(it) }
                .joinToString("").trimStart()
        }.trim()
    }
}
