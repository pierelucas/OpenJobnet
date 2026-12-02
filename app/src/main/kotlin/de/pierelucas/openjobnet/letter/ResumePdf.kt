package de.pierelucas.openjobnet.letter

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import de.pierelucas.openjobnet.session.ApplicantProfile
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.OutputStream

/** One-page oriented CV built from the Jobnet resume editor fields. */
object ResumePdf {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MM = 72f / 25.4f
    private const val LEFT = 25 * MM
    private const val RIGHT = 20 * MM
    private const val TOP = 18 * MM
    private const val BOTTOM = PAGE_HEIGHT - 18 * MM

    fun render(profile: ApplicantProfile, resume: JsonObject?, out: OutputStream) {
        val doc = PdfDocument()
        val writer = Writer(doc)
        writer.newPage()

        val first = resume.text("firstname")
        val last = resume.text("lastname")
        val name = listOf(first, last).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { profile.name }
        val street = resume.text("address").ifBlank { profile.street }
        val place = listOf(resume.text("plz").ifBlank { profile.zip }, resume.text("ort").ifBlank { profile.city })
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val contact = listOf(
            listOf(street, place).filter { it.isNotBlank() }.joinToString(", "),
            resume.text("phone").ifBlank { resume.text("handy") }.ifBlank { profile.phone },
            resume.text("email").ifBlank { profile.email },
        ).filter { it.isNotBlank() }.joinToString(" · ")

        writer.paragraph(name, 18f, bold = true, gapAfter = 3f)
        writer.paragraph(contact, 9f, gapAfter = 8f)
        writer.line()

        val headline = resume.text("berufswun_headline").ifBlank { resume.text("berufswun") }
        val profileText = resume.text("zusqual").ifBlank { profile.profileText }
        if (headline.isNotBlank()) {
            writer.section("Profil")
            writer.paragraph(headline, 10f, gapAfter = 8f)
        }
        if (profileText.isNotBlank()) {
            writer.section("Berufserfahrung und Qualifikationen")
            writer.paragraph(profileText, 10f, gapAfter = 8f)
        }

        val wishes = listOf(
            "Berufswunsch" to resume.text("berufswun"),
            "Einsatzraum" to resume.text("einsraum"),
            "Gehaltswunsch" to resume.text("gehalt"),
            "Verfügbar ab" to (resume?.get("availability") as? JsonObject).text("date"),
        ).filter { it.second.isNotBlank() }
        if (wishes.isNotEmpty()) {
            writer.section("Wünsche")
            wishes.forEach { (label, value) ->
                writer.paragraph("$label: $value", 10f, gapAfter = 2f)
            }
            writer.paragraph("", 10f, gapAfter = 4f)
        }

        writer.finish()
        doc.writeTo(out)
        doc.close()
    }

    private fun JsonObject?.text(key: String): String {
        val value = this?.get(key) as? JsonPrimitive ?: return ""
        val content = value.content.trim()
        if (content.isEmpty() || content == "null") return ""
        return content
    }

    private class Writer(private val doc: PdfDocument) {
        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var y = TOP
        private var pageNumber = 0

        fun newPage() {
            page?.let { doc.finishPage(it) }
            pageNumber += 1
            val next = doc.startPage(
                PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create(),
            )
            page = next
            canvas = next.canvas
            y = TOP
        }

        fun finish() {
            page?.let { doc.finishPage(it) }
            page = null
        }

        fun section(title: String) {
            if (y + 28 * MM > BOTTOM) newPage()
            val paint = paint(11f, bold = true)
            canvas?.drawText(title, LEFT, y + paint.textSize, paint)
            y += paint.textSize + 5f
            line(short = true)
        }

        fun line(short: Boolean = false) {
            if (y + 8f > BOTTOM) newPage()
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                strokeWidth = if (short) 0.6f else 1.0f
            }
            canvas?.drawLine(LEFT, y, if (short) PAGE_WIDTH - RIGHT else PAGE_WIDTH - RIGHT, y, paint)
            y += if (short) 6f else 10f
        }

        fun paragraph(text: String, size: Float, bold: Boolean = false, gapAfter: Float = 4f) {
            if (text.isBlank()) {
                y += gapAfter
                return
            }
            val paint = paint(size, bold)
            val layout = StaticLayout.Builder
                .obtain(text, 0, text.length, paint, (PAGE_WIDTH - LEFT - RIGHT).toInt())
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.3f)
                .setIncludePad(false)
                .build()
            var line = 0
            while (line < layout.lineCount) {
                if (y >= BOTTOM) newPage()
                val top = layout.getLineTop(line).toFloat()
                var end = line
                while (end < layout.lineCount && y + (layout.getLineBottom(end) - top) <= BOTTOM) {
                    end++
                }
                if (end == line) {
                    newPage()
                    continue
                }
                val height = layout.getLineBottom(end - 1).toFloat() - top
                val target = canvas ?: return
                target.save()
                target.clipRect(LEFT, y, PAGE_WIDTH - RIGHT, y + height)
                target.translate(LEFT, y - top)
                layout.draw(target)
                target.restore()
                y += height
                line = end
            }
            y += gapAfter
        }

        private fun paint(size: Float, bold: Boolean): TextPaint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
                color = Color.BLACK
            }
    }
}
