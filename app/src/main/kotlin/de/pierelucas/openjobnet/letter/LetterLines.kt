package de.pierelucas.openjobnet.letter

import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.WritingStyle

/** Text content of the PDF that does not depend on Android. Unit-tested. */
object LetterLines {
    /** Recipient address lines: company lines, plus the place when the company field does not hold it. */
    fun recipientLines(job: JobSnapshot, max: Int = 6): List<String> {
        val lines = job.company.lineSequence()
            .map { LetterTemplates.clean(it) }
            .filter { it.isNotEmpty() }
            .toMutableList()
        if (lines.isEmpty()) lines += "Unternehmen"
        val place = LetterTemplates.placeName(job.location)
        if (place.isNotEmpty() && lines.none { it.contains(place, ignoreCase = true) }) {
            val withZip = LetterTemplates.firstLine(job.location).substringBefore(',').trim()
            lines += withZip.ifEmpty { place }
        }
        // The address zone holds six lines. Keep the last one (the place) when there are more.
        return if (lines.size <= max) lines else lines.take(max - 1) + lines.last()
    }

    /** Information block rows (label, value) in DIN 5008:2020 order: contact, reference, date last. */
    fun infoRows(profile: ApplicantProfile, job: JobSnapshot, date: String): List<Pair<String, String>> =
        buildList {
            LetterTemplates.clean(profile.phone).takeIf { it.isNotEmpty() }?.let { add("Telefon" to it) }
            LetterTemplates.clean(profile.email).takeIf { it.isNotEmpty() }?.let { add("E-Mail" to it) }
            if (job.id > 0) add("Ihre Anzeige" to "Jobnet, ID ${job.id}")
            add("Datum" to date)
        }

    /** One-line return address for the Zusatz- und Vermerkzone. */
    fun returnAddress(profile: ApplicantProfile): String =
        listOf(profile.name, profile.street, profile.addressLine)
            .map { LetterTemplates.clean(it) }
            .filter { it.isNotEmpty() }
            .joinToString(" · ")

    /** Sender block lines without the name: address, then contact. */
    fun senderAddressLine(profile: ApplicantProfile): String =
        listOf(profile.street, profile.addressLine).map { LetterTemplates.clean(it) }
            .filter { it.isNotEmpty() }.joinToString(" · ")

    fun senderContactLine(profile: ApplicantProfile): String =
        listOf(profile.phone, profile.email).map { LetterTemplates.clean(it) }
            .filter { it.isNotEmpty() }.joinToString(" · ")

    fun subjectOf(draftSubject: String, job: JobSnapshot): String =
        draftSubject.trim().ifBlank { LetterTemplates.subject(job) }

    /** Text split for layout: paragraphs, the closing line, the name and the attachment names. */
    data class Composed(
        val paragraphs: List<String>,
        val closing: String,
        val name: String,
        val attachments: List<String>,
    )

    private val closingRegex = Regex(
        "(?im)^(mit freundlichen grüßen|freundliche grüße|mit freundlichem gruß|hochachtungsvoll)\\s*$",
    )

    /**
     * Cuts the letter at the closing (the name below it is added from the profile, so the LLM may not
     * repeat it), adds the standard closing if missing and falls back to the template for blank text.
     */
    fun compose(
        profile: ApplicantProfile,
        job: JobSnapshot,
        letterText: String,
        attachmentNames: List<String>,
    ): Composed {
        val raw = DinLetter.normalize(letterText).ifBlank {
            LetterTemplates.letter(WritingStyle.Standard, profile, job)
        }
        val match = closingRegex.find(raw)
        val body: String
        val closing: String
        if (match != null) {
            body = raw.substring(0, match.range.first).trimEnd()
            closing = match.value.trim()
        } else {
            body = raw.trimEnd()
            closing = "Mit freundlichen Grüßen"
        }
        val paragraphs = body.split(Regex("\\n{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
        return Composed(
            paragraphs = paragraphs,
            closing = closing,
            name = LetterTemplates.clean(profile.name),
            attachments = attachmentNames.map { LetterTemplates.clean(it) }.filter { it.isNotEmpty() }.distinct(),
        )
    }
}
