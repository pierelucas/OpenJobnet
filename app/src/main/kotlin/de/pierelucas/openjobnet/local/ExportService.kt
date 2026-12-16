package de.pierelucas.openjobnet.local

import de.pierelucas.openjobnet.letter.DinLetter
import de.pierelucas.openjobnet.letter.LetterAssets
import de.pierelucas.openjobnet.letter.ResumePdf
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.PdfStyle
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ExportService {
    fun pdfBytes(
        profile: ApplicantProfile,
        draft: CoverDraft,
        style: PdfStyle,
        attachmentNames: List<String> = emptyList(),
        assets: LetterAssets = LetterAssets.None,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        DinLetter.render(profile, draft, style, out, attachmentNames, assets)
        return out.toByteArray()
    }

    fun resumePdfBytes(profile: ApplicantProfile, resume: JsonObject?): ByteArray {
        val out = ByteArrayOutputStream()
        ResumePdf.render(profile, resume, out)
        return out.toByteArray()
    }

    fun fileName(draft: CoverDraft, extension: String): String {
        val prefix = if (draft.kind == DraftKind.Application) "Bewerbung" else "Anschreiben"
        val company = draft.job.company.ifBlank { "Firma" }
        val title = draft.job.title.ifBlank { "Stelle" }
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date(draft.createdAt))
        return sanitize("${prefix}_${company}_${title}_$date") + "." + extension
    }

    fun writeZip(
        out: OutputStream,
        drafts: List<CoverDraft>,
        profile: ApplicantProfile,
        style: PdfStyle,
        assets: LetterAssets = LetterAssets.None,
        attachmentNames: (CoverDraft) -> List<String> = { emptyList() },
    ) {
        ZipOutputStream(out.buffered()).use { zip ->
            val names = mutableSetOf<String>()
            drafts.forEach { draft ->
                var name = fileName(draft, "pdf").removeSuffix(".pdf")
                var suffix = 2
                while (!names.add(name)) {
                    name = fileName(draft, "pdf").removeSuffix(".pdf") + "_" + suffix
                    suffix += 1
                }
                zip.putNextEntry(ZipEntry("$name.pdf"))
                // Same "Anlagen" block as the single PDF export and the sent mail.
                zip.write(pdfBytes(profile, draft, style, attachmentNames(draft), assets))
                zip.closeEntry()

                zip.putNextEntry(ZipEntry("$name.txt"))
                zip.write(mailText(draft).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            zip.putNextEntry(ZipEntry("index.csv"))
            zip.write(csv(drafts).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }

    fun mailText(draft: CoverDraft): String = buildString {
        if (draft.postal.enabled) {
            appendLine("Brief · ${draft.postal.summary}")
            draft.postal.address.lines.forEach { appendLine(it) }
            return@buildString
        }
        appendLine("An: ${draft.recipient}")
        appendLine("Betreff: ${draft.subject}")
        appendLine()
        appendLine(draft.mailText)
    }

    fun csv(drafts: List<CoverDraft>): String {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.GERMANY)
        val builder = StringBuilder("\uFEFF")
        builder.append("Status;Firma;Titel;Empfänger;Betreff;Erstellt;Gesendet;Fehler\r\n")
        drafts.forEach { draft ->
            builder.append(cell(if (draft.postal.enabled) "Brief · " + draft.postal.summary else statusLabel(draft)))
            builder.append(';').append(cell(draft.job.company))
            builder.append(';').append(cell(draft.job.title))
            builder.append(';').append(cell(if (draft.postal.enabled) draft.postal.address.lines.joinToString(", ") else draft.recipient))
            builder.append(';').append(cell(draft.subject))
            builder.append(';').append(cell(format.format(Date(draft.createdAt))))
            builder.append(';').append(cell(draft.sentAt?.let { format.format(Date(it)) } ?: ""))
            builder.append(';').append(cell(draft.error.orEmpty()))
            builder.append("\r\n")
        }
        return builder.toString()
    }

    fun statusLabel(draft: CoverDraft): String = when (draft.status) {
        DraftStatus.Sent -> "gesendet"
        DraftStatus.Failed -> "Fehler"
        DraftStatus.Draft -> "offen"
    }

    private fun cell(value: String): String {
        var clean = value.replace('\n', ' ').replace('\r', ' ')
        // Job data comes from third parties. A leading =, +, -, @ would run as a formula in Excel.
        if (clean.isNotEmpty() && clean.first() in "=+-@\t") clean = "'" + clean
        return if (clean.contains(';') || clean.contains('"')) {
            "\"" + clean.replace("\"", "\"\"") + "\""
        } else {
            clean
        }
    }

    private fun sanitize(value: String): String =
        value.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.', ' ')
            .take(90)
            .ifBlank { "Dokument" }
}
