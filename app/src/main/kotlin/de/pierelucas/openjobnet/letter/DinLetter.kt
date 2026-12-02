package de.pierelucas.openjobnet.letter

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import de.pierelucas.openjobnet.local.CoverDraft
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.LetterTemplate
import java.io.OutputStream

/** A4 letter rendering for the five selectable templates. */
object DinLetter {
    const val PAGE_WIDTH = 595
    const val PAGE_HEIGHT = 842
    private const val MM = 72f / 25.4f

    private enum class Header { SingleLine, Centered, Bar }

    private data class Spec(
        val left: Float,
        val right: Float,
        val top: Float,
        val senderTop: Float,
        val recipientTop: Float,
        val bottom: Float,
        val header: Header,
    )

    private fun spec(template: LetterTemplate): Spec = when (template) {
        LetterTemplate.DinB -> Spec(
            25 * MM, 20 * MM, 45 * MM, 18 * MM, 45 * MM, PAGE_HEIGHT - 20 * MM, Header.SingleLine,
        )
        LetterTemplate.DinA -> Spec(
            25 * MM, 20 * MM, 27 * MM, 14 * MM, 27 * MM, PAGE_HEIGHT - 20 * MM, Header.SingleLine,
        )
        LetterTemplate.ModernCenter -> Spec(
            25 * MM, 20 * MM, 45 * MM, 16 * MM, 45 * MM, PAGE_HEIGHT - 20 * MM, Header.Centered,
        )
        LetterTemplate.ModernBar -> Spec(
            25 * MM, 20 * MM, 48 * MM, 16 * MM, 48 * MM, PAGE_HEIGHT - 20 * MM, Header.Bar,
        )
        LetterTemplate.Compact -> Spec(
            20 * MM, 18 * MM, 20 * MM, 10 * MM, 20 * MM, PAGE_HEIGHT - 16 * MM, Header.SingleLine,
        )
    }

    fun render(
        profile: ApplicantProfile,
        draft: CoverDraft,
        template: LetterTemplate,
        out: OutputStream,
        attachmentNames: List<String> = emptyList(),
    ): Int {
        val spec = spec(template)
        val doc = PdfDocument()
        val writer = Writer(doc, spec)
        writer.newPage()

        val namePaint = textPaint(12f, bold = true)
        val smallPaint = textPaint(8.5f)
        val recipientPaint = textPaint(11f)
        val datePaint = textPaint(10f)
        val subjectPaint = textPaint(12f, bold = true)
        val bodyPaint = textPaint(11f)
        val width = PAGE_WIDTH - spec.left - spec.right

        var senderBottom = spec.senderTop
        when (spec.header) {
            Header.SingleLine -> {
                val line = listOf(profile.name, profile.street, profile.addressLine, profile.phone, profile.email)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (line.isNotBlank()) {
                    writer.drawLine(line, smallPaint, spec.left, spec.senderTop)
                    senderBottom = spec.senderTop + 5 * MM
                }
            }
            Header.Centered -> {
                writer.drawCentered(profile.name, namePaint, PAGE_WIDTH / 2f, spec.senderTop)
                var y = spec.senderTop + 14f
                val contact = listOf(profile.street, profile.addressLine, profile.phone, profile.email)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (contact.isNotBlank()) {
                    writer.drawCentered(contact, smallPaint, PAGE_WIDTH / 2f, y)
                    y += 12f
                }
                writer.drawHorizontalLine(y + 2 * MM, spec.left, PAGE_WIDTH - spec.right, 0.8f)
                senderBottom = y + 3 * MM
            }
            Header.Bar -> {
                writer.drawBar(30 * MM)
                writer.drawLine(profile.name, namePaint, spec.left, spec.senderTop)
                val contact = listOf(profile.street, profile.addressLine, profile.phone, profile.email)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (contact.isNotBlank()) {
                    writer.drawLine(contact, smallPaint, spec.left, spec.senderTop + 14f)
                }
                writer.drawHorizontalLine(32 * MM, spec.left, PAGE_WIDTH - spec.right, 1.6f)
                senderBottom = 34 * MM
            }
        }

        val recipientY = maxOf(spec.recipientTop, senderBottom + 4 * MM)
        var y = recipientY
        val company = draft.job.company.ifBlank { "Unternehmen" }
        company.split('\n').take(3).forEach { line ->
            writer.drawLine(line.take(70), recipientPaint, spec.left, y)
            y += 15f
        }
        writer.drawRight(dateText(draft.createdAt), datePaint, PAGE_WIDTH - spec.right, recipientY)

        y += 8 * MM
        val subject = draft.subject.ifBlank {
            if (draft.job.title.isBlank()) "Bewerbung" else "Bewerbung als ${draft.job.title}"
        }
        y = writer.drawParagraph(subject, subjectPaint, y, width, 10 * MM)
        y += 3 * MM

        writer.drawBody(bodyText(profile, draft, attachmentNames), bodyPaint, y, width)

        writer.finish()
        doc.writeTo(out)
        val pages = writer.pageNumber
        doc.close()
        return pages
    }

    fun normalize(input: String): String = input
        .replace("\r\n", "\n")
        .replace("\r", "\n")
        .replace(Regex("```[a-zA-Z]*\\n?"), "")
        .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
        .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
        .replace(Regex("__(.+?)__"), "$1")
        .replace(Regex("(?m)^\\s*[-*]\\s+"), "• ")
        .replace(Regex("[ \\t]+\\n"), "\n")
        .replace(Regex("\\n{3,}"), "\n\n")
        .lines()
        .joinToString("\n") { it.trimStart() }
        .trim()

    /** Keeps the closing, reserves three blank lines and appends the attachment list. */
    private fun bodyText(
        profile: ApplicantProfile,
        draft: CoverDraft,
        attachmentNames: List<String>,
    ): String {
        val raw = normalize(draft.letterText).ifBlank {
            "Sehr geehrte Damen und Herren,\n\n" +
                "hiermit bewerbe ich mich um die Stelle als ${draft.job.title}. " +
                "Meine Unterlagen habe ich beigefügt. Für Rückfragen stehe ich Ihnen gerne zur Verfügung."
        }
        val closing = Regex(
            "(?im)^(mit freundlichen grüßen|freundliche grüße|mit freundlichem gruß|hochachtungsvoll)\\s*$",
        ).find(raw)
        val body = if (closing != null) {
            raw.substring(0, closing.range.last + 1).trimEnd()
        } else {
            raw.trimEnd() + "\n\nMit freundlichen Grüßen"
        }
        return buildString {
            append(body)
            append("\n\n\n\n")
            if (profile.name.isNotBlank()) append(profile.name)
            if (attachmentNames.isNotEmpty()) {
                append("\n\nAnlagen: ")
                append(attachmentNames.distinct().joinToString(", "))
            }
        }.trimEnd()
    }

    private fun dateText(millis: Long): String {
        val format = java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.GERMANY)
        return format.format(java.util.Date(millis))
    }

    private fun textPaint(size: Float, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        color = android.graphics.Color.BLACK
    }

    private class Writer(private val doc: PdfDocument, private val spec: Spec) {
        var pageNumber = 0
            private set
        private lateinit var canvas: android.graphics.Canvas
        private var currentPage: PdfDocument.Page? = null
        private var y = 0f
        private val bottom = spec.bottom
        private val width = PAGE_WIDTH - spec.left - spec.right

        fun newPage() {
            currentPage?.let { doc.finishPage(it) }
            pageNumber += 1
            val page = doc.startPage(
                PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create(),
            )
            currentPage = page
            canvas = page.canvas
            y = spec.top
        }

        fun finish() {
            currentPage?.let { doc.finishPage(it) }
            currentPage = null
        }

        fun drawLine(text: String, paint: Paint, x: Float, baseline: Float) {
            canvas.drawText(text, x, baseline + paint.textSize, paint)
        }

        fun drawCentered(text: String, paint: Paint, centerX: Float, baseline: Float) {
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(text, centerX, baseline + paint.textSize, paint)
            paint.textAlign = Paint.Align.LEFT
        }

        fun drawRight(text: String, paint: Paint, right: Float, baseline: Float) {
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(text, right, baseline + paint.textSize, paint)
            paint.textAlign = Paint.Align.LEFT
        }

        fun drawHorizontalLine(baseline: Float, left: Float, right: Float, stroke: Float) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                strokeWidth = stroke
            }
            canvas.drawLine(left, baseline, right, baseline, paint)
        }

        fun drawBar(height: Float) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.rgb(242, 242, 242)
            }
            canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), height, paint)
        }

        fun drawParagraph(
            text: String,
            paint: Paint,
            startY: Float,
            maxWidth: Float,
            gapAfter: Float,
        ): Float {
            if (text.isBlank()) return startY
            y = startY
            val layout = static(text, paint, maxWidth)
            ensure(layout.height.toFloat())
            canvas.save()
            canvas.translate(spec.left, y)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height + gapAfter
            return y
        }

        fun drawBody(text: String, paint: Paint, startY: Float, maxWidth: Float) {
            y = startY
            val layout = static(text, paint, maxWidth)
            var line = 0
            while (line < layout.lineCount) {
                val top = layout.getLineTop(line).toFloat()
                var end = line
                while (end < layout.lineCount &&
                    y + (layout.getLineBottom(end) - top) <= bottom
                ) {
                    end++
                }
                if (end == line) {
                    if (y > spec.top + 0.5f) {
                        newPage()
                        continue
                    }
                    end = line + 1
                }
                val blockBottom = layout.getLineBottom(end - 1).toFloat()
                val blockHeight = blockBottom - top
                canvas.save()
                canvas.clipRect(spec.left, y, spec.left + maxWidth, y + blockHeight)
                canvas.translate(spec.left, y - top)
                layout.draw(canvas)
                canvas.restore()
                y += blockHeight
                line = end
                if (line < layout.lineCount) newPage()
            }
        }

        private fun ensure(height: Float) {
            if (y + height > bottom) newPage()
        }

        private fun static(text: String, paint: Paint, maxWidth: Float): StaticLayout {
            val textPaint = TextPaint(paint)
            return StaticLayout.Builder
                .obtain(text, 0, text.length, textPaint, maxWidth.toInt())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.25f)
                .setIncludePad(false)
                .build()
        }
    }
}
