package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.WritingStyle

/**
 * Local letter and mail text without an LLM. Pure functions, no Android types, so the
 * rendering is unit-testable.
 *
 * Rules the texts follow:
 * - Only facts the app knows: job title, place, the applicant's own profile text,
 *   start date and salary (if entered). Nothing is claimed that the applicant did not write.
 * - A missing field drops its sentence. It never leaves a gap, "null" or a double space.
 * - Salutation: "Sehr geehrte Frau X," / "Sehr geehrter Herr X," only when the job ad names a
 *   contact person next to a contact keyword; otherwise "Sehr geehrte Damen und Herren,".
 */
object LetterTemplates {
    // ---- field cleaning -------------------------------------------------------------------

    private val EMPTY_WORDS = setOf("null", "undefined", "nan", "n/a", "-", "–", "—")

    /** Trims, collapses all whitespace (including newlines) and maps "null"-like values to "". */
    fun clean(value: String?): String {
        val v = value.orEmpty().replace(Regex("\\s+"), " ").trim()
        return if (v.lowercase() in EMPTY_WORDS) "" else v
    }

    /** First non-empty line, cleaned. The company field may carry address lines. */
    fun firstLine(value: String?): String =
        value.orEmpty().lineSequence().map { clean(it) }.firstOrNull { it.isNotEmpty() }.orEmpty()

    private val genderMarker = Regex(
        """\s*[(\[]\s*(?:(?:[mwdfx]\*?\s*[/|]\s*){1,2}[mwdfx]\*?|gn|all genders|geschlechtsneutral)\s*[)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val bareGender = Regex("""\s+(?:[mwdfx]\s*/\s*){1,2}[mwdfx]\b""", RegexOption.IGNORE_CASE)
    private val workTime = Regex(
        """\s+(?:in|auf)\s+(?:Voll|Teil)zeit(?:\s*(?:/|und|oder|,)\s*(?:Voll|Teil)zeit)?\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun tidyEnds(value: String): String =
        value.replace(Regex("\\s{2,}"), " ").trim().trim('-', '–', '|', ',', ':', ' ').trim()

    /**
     * Title for running text: no gender marker, no "in Vollzeit", no Jobnet category suffix in
     * brackets ("Pizzabäcker / Küchenhilfe (m/w/d) (Pizzabäcker/in)" becomes "Pizzabäcker / Küchenhilfe").
     */
    fun jobTitle(raw: String?): String {
        val t = firstLine(raw)
        val m = genderMarker.find(t) ?: bareGender.find(t)
        val prose = if (m != null) {
            val before = t.substring(0, m.range.first)
            if (before.isBlank()) t.removeRange(m.range) else before
        } else {
            t
        }
        return tidyEnds(workTime.replace(prose, ""))
    }

    /** Title for the subject line: keeps the gender marker (AGG), drops what follows it. */
    fun subjectTitle(raw: String?): String {
        val t = firstLine(raw)
        val m = genderMarker.find(t) ?: bareGender.find(t)
        return tidyEnds(if (m != null) t.substring(0, m.range.last + 1) else workTime.replace(t, ""))
    }

    fun subject(job: JobSnapshot): String {
        val title = subjectTitle(job.title)
        return when {
            title.isBlank() -> "Bewerbung um die ausgeschriebene Stelle"
            title.startsWith("Ausbildung", ignoreCase = true) -> "Bewerbung um $title"
            else -> "Bewerbung als $title"
        }
    }

    /** "32423 Minden, Westfalen" becomes "Minden". Blank when there is nothing usable. */
    fun placeName(raw: String?): String =
        firstLine(raw).replace(Regex("^\\d{4,5}\\s+"), "").substringBefore(',').substringBefore('(').trim()

    // ---- contact person and salutation ------------------------------------------------------

    data class ContactPerson(val female: Boolean, val title: String, val surname: String)

    private val personRegex = Regex(
        """\b(Frau|Herrn?)[ \t]+((?:(?:Prof\.|Dr\.|Dipl\.-\p{L}+\.?)[ \t]+)*)""" +
            """([A-ZÄÖÜ][\p{L}'’-]+(?:[ \t]+[A-ZÄÖÜ][\p{L}'’-]+){0,2})""",
    )
    private val contextWords = listOf(
        "ansprech", "kontakt", "rückfrage", "rueckfrage", "fragen", "wenden sie sich", "bewerbung an",
        "bewerbungen an", "richten sie", "händen", "hd.", "auskunft", "auskünfte", "steht ihnen", "stehen ihnen",
        "freut sich", "freuen sich", "erreichen sie", "telefon", "tel.", "mail",
    )
    private val stopTokens = setOf(
        "Tel", "Telefon", "Telefonnummer", "Mobil", "Fax", "Mail", "Email", "E", "Per", "Unter", "Oder", "Und",
        "Gerne", "Gern", "Steht", "Stehen", "Freut", "Freuen", "Zur", "Für", "Bei", "Ist", "Sind", "Erreichbar",
        "Rufnummer", "Durchwahl", "Zentrale", "Personal", "Personalabteilung", "Personalleitung", "Leitung",
        "Geschäftsführung", "Verwaltung", "Bewerbungen", "Bewerbung", "Rückfragen", "Fragen", "Auskünfte",
        "Auskunft", "Kita", "Haus", "Team", "GmbH", "Ansprechpartner", "Ansprechpartnerin", "Kontakt", "Sie",
        "Ihnen", "Ihre", "Ihr", "Wir", "Die", "Der", "Das", "Den", "Dem", "Im", "In", "Am", "An", "Auf", "Mit",
        "Von", "Vom", "Zum", "Dann", "Bitte", "Vor", "Nach", "Ab", "Als",
    )
    private val upperStart = Regex("^[ \t]+[A-ZÄÖÜ]")

    /**
     * A person named in the ad next to a contact word ("Ansprechpartnerin: Frau Müller", "Bei Fragen
     * wenden Sie sich an Herrn Dr. Meier"). Conservative: when the name is ambiguous (more capitalised
     * words follow) nothing is returned and the neutral salutation is used.
     */
    fun findContact(description: String?): ContactPerson? {
        val text = description.orEmpty().replace('\n', ' ').replace('\r', ' ')
        if (text.isBlank()) return null
        for (m in personRegex.findAll(text)) {
            val before = text.substring(maxOf(0, m.range.first - 90), m.range.first).lowercase()
            val after = text.substring(m.range.last + 1, minOf(text.length, m.range.last + 71)).lowercase()
            if (contextWords.none { before.contains(it) || after.contains(it) }) continue
            val tokens = m.groupValues[3].split(Regex("[ \t]+"))
            if (tokens.first() in stopTokens) continue
            val name = tokens.takeWhile { it !in stopTokens }
            if (name.isEmpty()) continue
            // Three capitalised words and a fourth follows: cannot tell where the name ends.
            if (tokens.size == 3 && name.size == 3 && upperStart.containsMatchIn(text.substring(m.range.last + 1))) continue
            val surname = name.last().trim('\'', '’', '-')
            if (surname.length < 2) continue
            val titles = m.groupValues[2].split(Regex("[ \t]+")).filter { it == "Dr." || it == "Prof." }
            return ContactPerson(
                female = m.groupValues[1] == "Frau",
                title = titles.joinToString(" "),
                surname = surname,
            )
        }
        return null
    }

    fun salutation(style: WritingStyle, job: JobSnapshot): String = salutation(style, findContact(job.description))

    fun salutation(style: WritingStyle, contact: ContactPerson?): String {
        val who = contact?.let { (if (it.title.isNotEmpty()) it.title + " " else "") + it.surname }
        return when {
            contact == null && style.casualSalutation -> "Guten Tag,"
            contact == null -> "Sehr geehrte Damen und Herren,"
            style.casualSalutation -> "Guten Tag ${if (contact.female) "Frau" else "Herr"} $who,"
            contact.female -> "Sehr geehrte Frau $who,"
            else -> "Sehr geehrter Herr $who,"
        }
    }

    // ---- automatic variant ------------------------------------------------------------------

    private val trainingTitle = Regex(
        """(?i)^(?:ausbildung\b|duales studium|auszubildende|azubi\b|ausbildungsplatz)|\b(?:auszubildende[rn]?|azubi)\b|\bausbildung\s+(?:zum|zur|als|im|in)\b""",
    )
    private val helperTitle = Regex("""(?i)\b(?:aushilfe|aushilfskraft|minijob|mini-job|geringfügig\w*|450[- ]?euro|538[- ]?euro|556[- ]?euro)\b""")

    /**
     * Only from the job title (and "Minijob" wording in the first 400 characters of the ad), so a
     * title such as "Erzieher mit abgeschlossener Ausbildung" is not taken for a training place.
     */
    fun autoStyle(job: JobSnapshot): WritingStyle {
        val title = firstLine(job.title)
        return when {
            title.contains("quereinsteig", ignoreCase = true) -> WritingStyle.Career
            trainingTitle.containsMatchIn(title) && !Regex("(?i)abgeschlossen").containsMatchIn(title) -> WritingStyle.Training
            helperTitle.containsMatchIn(title) || helperTitle.containsMatchIn(job.description.take(400)) -> WritingStyle.Helper
            else -> WritingStyle.Standard
        }
    }

    // ---- sentence builders ------------------------------------------------------------------

    private fun joinGerman(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " und " + items.last()
    }

    private fun trimToSentences(text: String, max: Int): String {
        if (text.length <= max) return text
        val cut = text.substring(0, max)
        val end = Regex("[.!?](?=\\s|$)").findAll(cut).lastOrNull()?.range?.last
        return if (end != null && end >= 40) {
            cut.substring(0, end + 1)
        } else {
            cut.substringBeforeLast(' ').trimEnd(',', ';', ':', '-', ' ') + "."
        }
    }

    private fun endWithPeriod(s: String): String =
        if (s.isEmpty() || s.last() in ".!?") s else "$s."

    /**
     * The applicant's own profile text as a paragraph. A list of short lines ("- Kita, 5 Jahre") becomes
     * one sentence; prose is kept, cut at a sentence end if long. [label] introduces a short, single
     * sentence ("Zu meiner Qualifikation: ..."); long prose is used as written.
     */
    fun profileParagraph(text: String?, label: String?, maxChars: Int = 600): String {
        val lines = text.orEmpty().lines()
            .map { it.trim().trimStart('•', '-', '*', '–', '·', ' ').trim() }
            .filter { it.isNotEmpty() }
            .map { clean(it) }
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ""
        val isList = lines.size >= 2 && lines.all { it.length <= 90 && it.last() !in ".!?" }
        if (isList) {
            val items = lines.map { it.trimEnd(';', ',') }
            return (label ?: "Dazu bringe ich mit:") + " " + joinGerman(items) + "."
        }
        val prose = trimToSentences(endWithPeriod(lines.joinToString(" ")), maxChars)
        val sentences = Regex("[.!?](?=\\s|$)").findAll(prose).count()
        // "Ich habe ..." / "Meine ..." already speaks for itself; a label in front would double it.
        val firstPerson = Regex("(?i)^(ich|mein\\w*)\\b").containsMatchIn(prose)
        return if (label != null && !firstPerson && sentences <= 1 && prose.length <= 160) "$label $prose" else prose
    }

    private val dateLike = Regex("""\d{1,2}\.\d{1,2}\.(?:\d{2}|\d{4})""")

    fun availabilitySentence(text: String?): String {
        val v = clean(text).trimEnd('.', ' ')
        if (v.isEmpty()) return ""
        val low = v.lowercase()
        return when {
            "sofort" in low -> "Ich kann ab sofort bei Ihnen beginnen."
            dateLike.matches(v) -> "Ich kann zum $v bei Ihnen beginnen."
            low.startsWith("ab ") || low.startsWith("zum ") || low.startsWith("frühestens ") ->
                "Ich kann $v bei Ihnen beginnen."
            else -> "Mein frühestmöglicher Eintritt: $v."
        }
    }

    private val asksForSalary = Regex(
        "(?i)gehaltsvorstell|gehaltswunsch|gehaltserwartung|gehaltsangabe|lohnvorstell|salary expectation",
    )

    /** Salary is named only if the ad asks for it and the applicant entered a value. */
    fun salarySentence(profile: ApplicantProfile, job: JobSnapshot): String {
        val v = clean(profile.salary).trimEnd('.', ' ')
        if (v.isEmpty() || !asksForSalary.containsMatchIn(job.description)) return ""
        return "Meine Gehaltsvorstellung liegt bei $v."
    }

    fun salaryAsked(job: JobSnapshot): Boolean = asksForSalary.containsMatchIn(job.description)

    // ---- rendering --------------------------------------------------------------------------

    private class Ctx(val style: WritingStyle, val profile: ApplicantProfile, val job: JobSnapshot) {
        val title = jobTitle(job.title)
        val place = placeName(job.location)
        val inPlace = if (place.isEmpty()) "" else " in $place"

        /** "die Stelle als Erzieher", "die Ausbildung zum Koch" or the neutral phrase. */
        val position: String = when {
            title.isEmpty() -> "die ausgeschriebene Stelle"
            title.startsWith("Ausbildung", ignoreCase = true) -> "die $title"
            else -> "die Stelle als $title"
        }
        val name = clean(profile.name)
    }

    private fun joinParagraphs(vararg parts: String?): String =
        parts.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")

    fun letter(style: WritingStyle, profile: ApplicantProfile, job: JobSnapshot): String {
        val c = Ctx(style, profile, job)
        val start = listOf(availabilitySentence(profile.availability), salarySentence(profile, job))
            .filter { it.isNotEmpty() }.joinToString(" ")
        val position = c.position + c.inPlace
        val titleBlank = c.title.isEmpty()
        val body = when (style) {
            WritingStyle.Standard -> joinParagraphs(
                "Ihre Anzeige für $position habe ich bei Jobnet gefunden. Die Tätigkeit passt zu dem, was ich " +
                    "beruflich machen möchte, und ich bewerbe mich gern bei Ihnen.",
                profileParagraph(profile.profileText, null),
                start,
                "Über die Einladung zu einem persönlichen Gespräch freue ich mich.",
            )
            WritingStyle.Formal -> joinParagraphs(
                if (titleBlank) {
                    "ich bewerbe mich um die bei Jobnet ausgeschriebene Stelle${c.inPlace}."
                } else {
                    "ich bewerbe mich um $position, die Sie bei Jobnet ausgeschrieben haben."
                },
                profileParagraph(profile.profileText, "Zu meiner Qualifikation:"),
                start,
                "Für ein persönliches Vorstellungsgespräch stehe ich Ihnen gern zur Verfügung.",
            )
            WritingStyle.Short -> joinParagraphs(
                "ich bewerbe mich um $position. Ihre Anzeige habe ich bei Jobnet gefunden.",
                profileParagraph(profile.profileText, null, 320),
                start,
                "Ich freue mich auf ein Gespräch.",
            )
            WritingStyle.Career -> joinParagraphs(
                "Ihre Anzeige für $position habe ich bei Jobnet gefunden. Ich komme aus einem anderen " +
                    "Berufsfeld und möchte in diesen Beruf wechseln.",
                listOf(
                    profileParagraph(profile.profileText, "Aus meinem bisherigen Berufsweg bringe ich mit:"),
                    "Wie ich mich in die neuen Aufgaben einarbeite, erkläre ich Ihnen gern im Gespräch.",
                ).filter { it.isNotEmpty() }.joinToString(" "),
                start,
                "Über die Einladung zu einem persönlichen Gespräch freue ich mich.",
            )
            WritingStyle.Training -> joinParagraphs(
                "ich bewerbe mich um $position. Ihre Anzeige habe ich bei Jobnet gefunden. Ich möchte diesen " +
                    "Beruf von Grund auf lernen und im Betrieb mitarbeiten.",
                profileParagraph(profile.profileText, "Zu meinem Hintergrund:"),
                start,
                "Über die Einladung zu einem Gespräch oder einem Probetag freue ich mich.",
            )
            WritingStyle.Helper -> {
                val phone = clean(profile.phone)
                joinParagraphs(
                    "ich möchte bei Ihnen arbeiten und bewerbe mich um $position. Die Anzeige habe ich bei " +
                        "Jobnet gefunden.",
                    profileParagraph(profile.profileText, null, 320),
                    start.ifEmpty { "Einsatzzeiten und Umfang besprechen wir gern persönlich." },
                    if (phone.isNotEmpty()) {
                        "Am besten erreichen Sie mich telefonisch unter $phone. Ich freue mich auf Ihre Rückmeldung."
                    } else {
                        "Ich freue mich auf Ihre Rückmeldung."
                    },
                )
            }
        }
        return buildString {
            append(salutation(style, job))
            append("\n\n")
            append(body)
            append("\n\nMit freundlichen Grüßen")
            if (c.name.isNotEmpty()) append("\n").append(c.name)
        }
    }

    fun mail(style: WritingStyle, profile: ApplicantProfile, job: JobSnapshot): String {
        val c = Ctx(style, profile, job)
        val position = c.position + c.inPlace
        val middle = when (style) {
            WritingStyle.Formal ->
                "anbei übersende ich Ihnen meine Bewerbung um $position. Die Bewerbungsunterlagen finden Sie im Anhang." +
                    "\n\nFür Rückfragen stehe ich Ihnen gern zur Verfügung."
            WritingStyle.Short, WritingStyle.Helper ->
                "anbei meine Bewerbung um $position. Die Unterlagen finden Sie im Anhang.\n\nIch freue mich auf Ihre Rückmeldung."
            else ->
                "anbei sende ich Ihnen meine Bewerbung um $position. Meine Bewerbungsunterlagen finden Sie im Anhang." +
                    "\n\nÜber eine Rückmeldung freue ich mich."
        }
        val signature = listOf(c.name, clean(profile.phone), clean(profile.email)).filter { it.isNotEmpty() }
        return buildString {
            append(salutation(style, job))
            append("\n\n")
            append(middle)
            append("\n\nMit freundlichen Grüßen")
            if (signature.isNotEmpty()) append("\n").append(signature.joinToString("\n"))
        }
    }

    // ---- LLM output clean-up ----------------------------------------------------------------

    private val salutationLine = Regex("(?i)^(sehr geehrte[rsn]?\\b.*|guten (tag|morgen)\\b.*|hallo\\b.*|liebe[rs]?\\b.*)$")

    /**
     * Makes the first line the intended salutation (a named contact person from the ad is not replaced
     * by a generic one) and removes bracket placeholders and double spaces.
     */
    fun finishLlmText(text: String, salutation: String): String {
        val cleaned = text
            .replace(Regex("\\[[^\\]\\n]{1,40}]"), "")
            .lines()
            .joinToString("\n") { it.replace(Regex("[ \\t]{2,}"), " ").trimEnd() }
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
        if (cleaned.isEmpty()) return cleaned
        val lines = cleaned.lines()
        return if (salutationLine.matches(lines.first().trim())) {
            (listOf(salutation) + lines.drop(1)).joinToString("\n")
        } else {
            "$salutation\n\n$cleaned"
        }
    }

    /** Demo job for the layout preview, matched to the text variant so the sample reads naturally. */
    fun sampleJob(style: WritingStyle?): JobSnapshot {
        val title = when (style) {
            WritingStyle.Formal -> "Verwaltungsfachangestellte (m/w/d)"
            WritingStyle.Short -> "Küchenhelfer (m/w/d)"
            WritingStyle.Career -> "Quereinsteiger Pflegeassistenz (m/w/d)"
            WritingStyle.Training -> "Ausbildung zum Koch (m/w/d)"
            WritingStyle.Helper -> "Servicekraft Aushilfe (m/w/d)"
            else -> "Küchenhilfe (m/w/d)"
        }
        return JobSnapshot(
            id = 0,
            title = title,
            company = "Muster GmbH\nPersonalabteilung\nBeispielweg 5",
            location = "32423 Minden",
        )
    }
}
