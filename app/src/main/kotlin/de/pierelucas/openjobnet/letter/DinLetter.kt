package de.pierelucas.openjobnet.letter

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.StyleSpan
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import de.pierelucas.openjobnet.local.CoverDraft
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.LetterTemplate
import de.pierelucas.openjobnet.session.PdfStyle
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Photo and signature image for the letter, both optional. Bitmaps are downscaled on load. */
class LetterAssets(val photo: Bitmap? = null, val signature: Bitmap? = null) {
    companion object {
        val None = LetterAssets()

        fun decode(bytes: ByteArray?, maxEdge: Int = 900): Bitmap? {
            if (bytes == null || bytes.isEmpty()) return null
            return runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
                BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            }.getOrNull()
        }
    }
}

/**
 * A4 cover-letter rendering. The two DIN 5008:2020 forms follow the norm (address field, zones,
 * information block, fold and punch marks); the other layouts are own designs on the same page
 * logic. Page breaks come from [Paginator], geometry from [LetterGeometry].
 */
object DinLetter {
    const val PAGE_WIDTH = 595
    const val PAGE_HEIGHT = 842

    fun render(
        profile: ApplicantProfile,
        draft: CoverDraft,
        style: PdfStyle,
        out: OutputStream,
        attachmentNames: List<String> = emptyList(),
        assets: LetterAssets = LetterAssets.None,
    ): Int {
        val renderer = Renderer(profile, draft, style, attachmentNames, assets)
        return renderer.write(out)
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

    private const val GAP_LINES = 3

    private fun pt(mm: Double) = Mm.pt(mm)

    private fun blend(rgb: Int, whiteShare: Float): Int {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        fun mix(c: Int) = (c + (255 - c) * whiteShare).toInt().coerceIn(0, 255)
        return Color.rgb(mix(r), mix(g), mix(b))
    }

    private class Renderer(
        val profile: ApplicantProfile,
        val draft: CoverDraft,
        val pdf: PdfStyle,
        val attachmentNames: List<String>,
        val assets: LetterAssets,
    ) {
        val template = pdf.template
        val m = LetterMetrics.of(template)
        val form = Din5008.form(template)
        val accent = Color.rgb((pdf.accent.rgb shr 16) and 0xFF, (pdf.accent.rgb shr 8) and 0xFF, pdf.accent.rgb and 0xFF)
        val dark = Color.rgb(34, 34, 34)
        val gray = Color.rgb(100, 100, 100)
        val pageW = PAGE_WIDTH.toFloat()
        val pageH = PAGE_HEIGHT.toFloat()
        val left = pt(m.leftMm)
        val bodyWidth = pageW - left - pt(m.rightMm)
        val bottom = pageH - pt(m.bottomMm)
        val dateText: String = SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(Date(draft.createdAt))
        val subject = LetterLines.subjectOf(draft.subject, draft.job)
        val composed = LetterLines.compose(profile, draft.job, draft.letterText, attachmentNames)
        val name = LetterTemplates.clean(profile.name)

        fun paint(size: Float, bold: Boolean = false, color: Int = dark, serif: Boolean = pdf.useSerif): TextPaint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = Typeface.create(
                    if (serif) Typeface.SERIF else Typeface.SANS_SERIF,
                    if (bold) Typeface.BOLD else Typeface.NORMAL,
                )
            }

        val bodyPaint = paint(m.bodySize)
        val boldPaint = paint(m.bodySize + 0.5f, bold = true)
        val lead: Float = bodyPaint.fontSpacing * m.lineSpacing

        fun layout(text: CharSequence, paint: TextPaint, width: Float, spacing: Float = m.lineSpacing, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(1))
                .setAlignment(align)
                .setLineSpacing(0f, spacing)
                .setIncludePad(false)
                .build()

        fun heights(l: StaticLayout): List<Float> =
            (0 until l.lineCount).map { (l.getLineBottom(it) - l.getLineTop(it)).toFloat() }

        // ---- first page head: computed before pagination because it decides where the body starts ----

        /** Items drawn on page one, and the y where the subject starts. */
        class Head(val bodyTop: Float, val draw: (Canvas) -> Unit)

        fun fitted(text: String, base: TextPaint, width: Float, minSize: Float): String {
            while (base.measureText(text) > width && base.textSize > minSize) base.textSize -= 0.5f
            return TextUtils.ellipsize(text, base, width, TextUtils.TruncateAt.END).toString()
        }

        /**
         * Breaks long address lines at spaces. If that needs more than [maxLines] the lines stay as they
         * are (callers shrink or ellipsize them) so that street and place are never dropped.
         */
        fun wrapLines(lines: List<String>, paint: TextPaint, width: Float, maxLines: Int): List<String> {
            val out = ArrayList<String>()
            for (line in lines) {
                var rest = line
                while (rest.isNotEmpty()) {
                    val n = paint.breakText(rest, true, width, null)
                    if (n >= rest.length) { out += rest; break }
                    var cut = rest.lastIndexOf(' ', n)
                    if (cut <= 0) cut = maxOf(1, n)
                    out += rest.substring(0, cut).trim()
                    rest = rest.substring(cut).trim()
                }
            }
            if (out.size <= maxLines) return out
            return if (lines.size <= maxLines) lines else lines.take(maxLines - 1) + lines.last()
        }

        fun text(canvas: Canvas, text: String, paint: TextPaint, x: Float, top: Float, align: Paint.Align = Paint.Align.LEFT) {
            if (text.isEmpty()) return
            paint.textAlign = align
            canvas.drawText(text, x, top - paint.ascent(), paint)
            paint.textAlign = Paint.Align.LEFT
        }

        fun rule(canvas: Canvas, y: Float, x1: Float, x2: Float, width: Float, color: Int) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeWidth = width }
            canvas.drawLine(x1, y, x2, y, p)
        }

        fun dinHead(f: DinForm): Head {
            val rows = LetterLines.infoRows(profile, draft.job, dateText)
            val rowH = pt(8.4)
            val infoH = Mm.mm(rows.size * rowH)
            val subjectTop = pt(f.subjectTop(infoH))
            return Head(subjectTop) { c ->
                // Briefkopf: name and sender lines inside the letterhead height
                val a = template == LetterTemplate.DinA
                val nameTop = pt(if (a) 8.0 else 12.0)
                val np = paint(if (a) 13f else 15f, bold = true)
                text(c, fitted(name, np, bodyWidth, 10f), np, left, nameTop)
                var y = nameTop + np.fontSpacing + pt(1.0)
                val sp = paint(8.5f, color = gray)
                listOf(LetterLines.senderAddressLine(profile), LetterLines.senderContactLine(profile))
                    .filter { it.isNotEmpty() }
                    .forEach { line ->
                        text(c, fitted(line, sp, bodyWidth, 7f), sp, left, y)
                        y += sp.fontSpacing + pt(0.4)
                    }
                // Zusatz- und Vermerkzone: return address, 8 pt, directly above the address zone
                val rp = paint(8f).apply { flags = flags or Paint.UNDERLINE_TEXT_FLAG }
                val ret = fitted(LetterLines.returnAddress(profile), rp, pt(Din5008.ADDRESS_WIDTH - Din5008.ADDRESS_INSET - 1), 7f)
                if (draft.postal.enabled) require(ret == LetterLines.returnAddress(profile)) {
                    "Bitte Absender verkürzen. Die Rücksendezeile ist zu lang."
                }
                text(c, ret, rp, left, pt(f.addressZoneTop) - rp.fontSpacing - pt(0.8))
                // Anschriftzone: up to six lines on the 4.23 mm grid
                var ay = pt(f.addressZoneTop) + pt(0.6)
                val aw = pt(Din5008.ADDRESS_WIDTH - Din5008.ADDRESS_INSET - 1)
                val recipient = if (draft.postal.enabled) draft.postal.address.lines else LetterLines.recipientLines(draft.job, 99)
                val lines = wrapLines(recipient, paint(11f), aw, 6)
                if (draft.postal.enabled) require(lines.last() == draft.postal.address.lines.last() &&
                    lines.all { paint(11f).measureText(it) <= aw }) {
                    "Bitte Anschrift verkürzen. Sie passt nicht ins Adressfenster."
                }
                lines.forEach { line ->
                    val p = paint(11f)
                    text(c, fitted(line, p, aw, 8.5f), p, left, ay)
                    ay += pt(Din5008.LINE)
                }
                // Informationsblock: 125 mm from the left, at most 75 mm wide
                val ix = pt(f.infoLeft)
                val iw = pt(f.infoMaxWidth).coerceAtMost(pageW - ix - pt(10.0))
                var iy = pt(f.infoTop)
                rows.forEach { (label, value) ->
                    val lp = paint(7.5f, color = gray)
                    text(c, label, lp, ix, iy)
                    val vp = paint(10f)
                    text(c, fitted(value, vp, iw, 8f), vp, ix, iy + lp.fontSpacing)
                    iy += rowH
                }
            }
        }

        val hasSender = name.isNotEmpty() || LetterLines.senderAddressLine(profile).isNotEmpty() ||
            LetterLines.senderContactLine(profile).isNotEmpty()

        fun windowHead(): Head {
            val tint = blend(pdf.accent.rgb, 0.9f)
            return when (template) {
                LetterTemplate.ModernBar -> {
                    val recipientTop = pt(m.recipientTopMm)
                    windowBody(recipientTop) { c ->
                        if (!hasSender) return@windowBody
                        val band = Paint().apply { color = tint }
                        c.drawRect(0f, 0f, pageW, pt(32.0), band)
                        val np = paint(19f, bold = true, color = accent)
                        text(c, fitted(name, np, bodyWidth, 12f), np, left, pt(8.5))
                        val sp = paint(8.5f, color = dark)
                        var y = pt(8.5) + np.fontSpacing + pt(1.2)
                        listOf(LetterLines.senderAddressLine(profile), LetterLines.senderContactLine(profile))
                            .filter { it.isNotEmpty() }
                            .forEach { line ->
                                text(c, fitted(line, sp, bodyWidth, 7f), sp, left, y)
                                y += sp.fontSpacing
                            }
                        rule(c, pt(32.0), left, pageW - pt(m.rightMm), 1.6f, accent)
                    }
                }
                LetterTemplate.ModernCenter -> {
                    windowBody(pt(m.recipientTopMm)) { c ->
                        if (!hasSender) return@windowBody
                        val np = paint(17f, bold = false, color = dark)
                        val cx = pageW / 2
                        text(c, fitted(name, np, bodyWidth, 11f), np, cx, pt(13.0), Paint.Align.CENTER)
                        var y = pt(13.0) + np.fontSpacing + pt(1.5)
                        val sp = paint(9f, color = gray)
                        listOf(LetterLines.senderAddressLine(profile), LetterLines.senderContactLine(profile))
                            .filter { it.isNotEmpty() }
                            .forEach { line ->
                                text(c, fitted(line, sp, bodyWidth, 7f), sp, cx, y, Paint.Align.CENTER)
                                y += sp.fontSpacing
                            }
                        rule(c, y + pt(2.5), left, pageW - pt(m.rightMm), 0.9f, accent)
                    }
                }
                LetterTemplate.Minimal -> {
                    windowBody(pt(m.recipientTopMm)) { c ->
                        val np = paint(10f, bold = true, color = accent)
                        text(c, fitted(name, np, bodyWidth, 8f), np, left, pt(16.0))
                        var y = pt(16.0) + np.fontSpacing + pt(0.8)
                        val sp = paint(8.5f, color = gray)
                        listOf(profile.street, profile.addressLine, profile.phone, profile.email)
                            .map { LetterTemplates.clean(it) }.filter { it.isNotEmpty() }
                            .forEach { line ->
                                text(c, fitted(line, sp, bodyWidth, 7f), sp, left, y)
                                y += sp.fontSpacing
                            }
                    }
                }
                else -> { // Compact: wrapped one-paragraph sender line
                    val line = listOf(name, LetterLines.senderAddressLine(profile), LetterLines.senderContactLine(profile))
                        .filter { it.isNotEmpty() }.joinToString(" · ")
                    val sp = paint(8.5f, color = gray)
                    val l = layout(line, sp, bodyWidth, 1.1f)
                    val top = pt(10.0)
                    windowBody(top + l.height + pt(8.0)) { c ->
                        c.withTranslation(left, top) { l.draw(this) }
                    }
                }
            }
        }

        /** Recipient block and date for the layouts without a DIN window; returns the body start. */
        fun windowBody(recipientTop: Float, drawHead: (Canvas) -> Unit): Head {
            val lines = wrapLines(LetterLines.recipientLines(draft.job, 99), paint(11f), bodyWidth * 0.62f, 7)
            val pitch = paint(11f).fontSpacing + 1.5f
            val bottomOfRecipient = recipientTop + lines.size * pitch
            return Head(bottomOfRecipient + pt(9.0)) { c ->
                drawHead(c)
                var y = recipientTop
                lines.forEach { line ->
                    val p = paint(11f)
                    text(c, fitted(line, p, bodyWidth * 0.62f, 9f), p, left, y)
                    y += pitch
                }
                val dp = paint(10f, color = gray)
                text(c, dateText, dp, pageW - pt(m.rightMm), recipientTop, Paint.Align.RIGHT)
            }
        }

        // ---- Seitenleiste: own head with photo and a tinted side column ----

        val sideX = pt(8.0)
        val sideW = pt(m.sidebarMm) - pt(8.0) - pt(6.0)

        fun sidebarHead(): Head {
            val top = pt(12.0)
            val photo = assets.photo
            val photoH = if (photo != null) pt(45.0) else 0f
            val namePaint = paint(13f, bold = true, color = accent)
            // Shrink until the longest word fits the column, so that names are not broken in the middle.
            while (((name.split(" ", "-").maxOfOrNull { namePaint.measureText(it) }) ?: 0f) > sideW && namePaint.textSize > 9f) {
                namePaint.textSize -= 0.5f
            }
            val nameLayout = layout(name, namePaint, sideW, 1.1f)
            val contact = buildList {
                LetterTemplates.clean(profile.street).takeIf { it.isNotEmpty() }?.let { add(it) }
                profile.addressLine.takeIf { it.isNotBlank() }?.let { add(it) }
                LetterTemplates.clean(profile.phone).takeIf { it.isNotEmpty() }?.let { add(it) }
                LetterTemplates.clean(profile.email).takeIf { it.isNotEmpty() }?.let { add(it) }
            }
            val contactLayout = if (contact.isEmpty()) null else layout(contact.joinToString("\n"), paint(8.5f), sideW, 1.35f)
            val recipientTop = pt(m.recipientTopMm)
            return windowBodyCustom(recipientTop) { c ->
                sidebarBackground(c)
                var y = top
                if (photo != null) {
                    val dst = RectF(sideX, y, sideX + pt(34.0), y + photoH)
                    drawPhoto(c, photo, dst)
                    y += photoH + pt(7.0)
                }
                c.withTranslation(sideX, y) { nameLayout.draw(this) }
                y += nameLayout.height + pt(6.0)
                if (contactLayout != null) {
                    val lp = paint(7f, bold = true, color = accent).apply { letterSpacing = 0.12f }
                    text(c, "KONTAKT", lp, sideX, y)
                    y += lp.fontSpacing + pt(1.5)
                    c.withClip(sideX, y, sideX + sideW, pageH - pt(10.0)) {
                        withTranslation(sideX, y) { contactLayout.draw(this) }
                    }
                }
            }
        }

        fun windowBodyCustom(recipientTop: Float, drawHead: (Canvas) -> Unit): Head {
            val lines = wrapLines(LetterLines.recipientLines(draft.job, 99), paint(10.5f), bodyWidth * 0.8f, 7)
            val pitch = paint(10.5f).fontSpacing + 1.5f
            val bottomOfRecipient = recipientTop + lines.size * pitch
            return Head(bottomOfRecipient + pt(9.0)) { c ->
                drawHead(c)
                val w = bodyWidth
                val dp = paint(9.5f, color = gray)
                text(c, dateText, dp, pageW - pt(m.rightMm), pt(16.0), Paint.Align.RIGHT)
                var y = recipientTop
                lines.forEach { line ->
                    val p = paint(10.5f)
                    text(c, fitted(line, p, w * 0.8f, 8.5f), p, left, y)
                    y += pitch
                }
            }
        }

        fun sidebarBackground(c: Canvas) {
            val p = Paint().apply { color = blend(pdf.accent.rgb, 0.92f) }
            c.drawRect(0f, 0f, pt(m.sidebarMm), pageH, p)
        }

        fun drawPhoto(c: Canvas, bitmap: Bitmap, dst: RectF) {
            // Centre crop to the target aspect ratio, rounded corners.
            val target = dst.width() / dst.height()
            val source = bitmap.width.toFloat() / bitmap.height
            val srcW: Int
            val srcH: Int
            if (source > target) { srcH = bitmap.height; srcW = (bitmap.height * target).toInt() }
            else { srcW = bitmap.width; srcH = (bitmap.width / target).toInt() }
            val sx = (bitmap.width - srcW) / 2
            val sy = ((bitmap.height - srcH) * 0.25f).toInt() // faces sit in the upper part
            c.withClip(Path().apply { addRoundRect(dst, pt(2.5), pt(2.5), Path.Direction.CW) }) {
                drawBitmap(bitmap, android.graphics.Rect(sx, sy, sx + srcW, sy + srcH), dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            }
        }

        // ---- body blocks ----

        class Item(val block: Paginator.Block, val layout: StaticLayout, val signature: IntRange? = null)

        fun buildItems(first: Float, nextTop: Float): List<Item> {
            val items = ArrayList<Item>()
            val subjectLayout = layout(subject, paint(m.bodySize + 1f, bold = true, color = if (template == LetterTemplate.ModernBar || template == LetterTemplate.Minimal) accent else dark), bodyWidth, 1.15f)
            items += Item(Paginator.Block(heights(subjectLayout), 0f, splittable = false, keepWithNext = true), subjectLayout)

            val paragraphs = composed.paragraphs.toMutableList()
            val greeting = if (paragraphs.isNotEmpty()) paragraphs.removeAt(0) else ""
            // The salutation follows the subject after one blank line (DIN 5008) and stays with the text.
            var spaceBefore = if (form != null) pt(Din5008.LINE) else pt(5.0)
            if (greeting.isNotEmpty()) {
                val l = layout(greeting, bodyPaint, bodyWidth)
                items += Item(Paginator.Block(heights(l), spaceBefore, splittable = false, keepWithNext = paragraphs.isNotEmpty()), l)
            }
            // The last paragraph travels with the closing so that a page never ends before the greeting.
            val last = if (paragraphs.isNotEmpty()) paragraphs.removeAt(paragraphs.size - 1) else null
            paragraphs.forEach { para ->
                val l = layout(para, bodyPaint, bodyWidth)
                items += Item(Paginator.Block(heights(l), lead * 0.85f), l)
            }
            // Closing, three blank lines for the signature, then the name. A no-break space keeps the
            // last line (and so the signature space) when the profile has no name.
            fun closingLayout(prefix: String?): Pair<StaticLayout, IntRange> {
                val head = if (prefix != null) prefix + "\n\n" else ""
                val text = head + composed.closing + "\n".repeat(GAP_LINES + 1) + composed.name.ifEmpty { "\u00A0" }
                val l = layout(text, bodyPaint, bodyWidth)
                val firstGap = l.getLineForOffset(head.length + composed.closing.length + 1)
                return l to (firstGap until firstGap + GAP_LINES)
            }
            val (merged, mergedGap) = closingLayout(last)
            val mergeLast = last != null && heights(merged).sum() <= (bottom - nextTop) * 0.45f
            if (mergeLast) {
                items += Item(Paginator.Block(heights(merged), lead * 0.85f, splittable = false), merged, mergedGap)
            } else {
                if (last != null) {
                    val l = layout(last, bodyPaint, bodyWidth)
                    items += Item(Paginator.Block(heights(l), lead * 0.85f, keepWithNext = true), l)
                }
                val (only, onlyGap) = closingLayout(null)
                items += Item(Paginator.Block(heights(only), lead * 0.85f, splittable = false), only, onlyGap)
            }
            if (composed.attachments.isNotEmpty()) {
                val text = SpannableString("Anlagen\n" + composed.attachments.joinToString("\n"))
                text.setSpan(StyleSpan(Typeface.BOLD), 0, "Anlagen".length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val l = layout(text, bodyPaint, bodyWidth)
                items += Item(Paginator.Block(heights(l), lead * 0.9f), l)
            }
            return items
        }

        // ---- output ----

        fun followHeader(c: Canvas, page: Int, total: Int) {
            val p = paint(8.5f, color = gray)
            val label = buildString {
                if (name.isNotEmpty()) append(name).append(" · ")
                append(subject.take(70)).append(" · Seite ").append(page + 1).append(" von ").append(total)
            }
            val x = if (template == LetterTemplate.Sidebar) left else left
            text(c, fitted(label, p, bodyWidth, 7f), p, x, pt(12.5))
        }

        fun foldMarks(c: Canvas) {
            val f = form ?: return
            val color = Color.rgb(90, 90, 90)
            rule(c, pt(f.fold1), 0f, pt(Din5008.FOLD_MARK_LENGTH), 0.6f, color)
            rule(c, pt(f.fold2), 0f, pt(Din5008.FOLD_MARK_LENGTH), 0.6f, color)
            rule(c, pt(f.punchMark), 0f, pt(Din5008.PUNCH_MARK_LENGTH), 0.6f, color)
        }

        fun write(out: OutputStream): Int {
            val head = when {
                form != null -> dinHead(form)
                template == LetterTemplate.Sidebar -> sidebarHead()
                else -> windowHead()
            }
            val nextTop = pt(m.nextTopMm)
            val items = buildItems(head.bodyTop, nextTop)
            val slices = Paginator.paginate(
                items.map { it.block },
                Paginator.Frame(head.bodyTop, bottom),
                Paginator.Frame(nextTop, bottom),
            )
            val total = Paginator.pageCount(slices)
            val doc = PdfDocument()
            try {
                for (page in 0 until total) {
                    val pdfPage = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, page + 1).create())
                    val c = pdfPage.canvas
                    if (page == 0) {
                        head.draw(c)
                    } else {
                        if (template == LetterTemplate.Sidebar) {
                            sidebarBackground(c)
                            val np = layout(name, paint(9f, bold = true, color = accent), sideW, 1.1f)
                            c.withTranslation(sideX, pt(12.0)) { np.draw(this) }
                        }
                        followHeader(c, page, total)
                    }
                    if (!draft.postal.enabled) foldMarks(c)
                    slices.filter { it.page == page }.forEach { s ->
                        val item = items[s.block]
                        val l = item.layout
                        val topOfFirst = l.getLineTop(s.from).toFloat()
                        val height = l.getLineBottom(s.to - 1) - topOfFirst
                        c.withClip(left, s.y, left + bodyWidth, s.y + height) {
                            withTranslation(left, s.y - topOfFirst) { l.draw(this) }
                        }
                        drawSignature(c, item, s, topOfFirst)
                    }
                    doc.finishPage(pdfPage)
                }
                doc.writeTo(out)
            } finally {
                doc.close()
            }
            return total
        }

        fun drawSignature(c: Canvas, item: Item, s: Paginator.Slice, topOfFirst: Float) {
            val sig = assets.signature ?: return
            val range = item.signature ?: return
            if (range.first < s.from || range.last >= s.to) return
            val l = item.layout
            val gapTop = s.y + (l.getLineTop(range.first) - topOfFirst)
            val gapBottom = s.y + (l.getLineBottom(range.last) - topOfFirst)
            val maxH = (gapBottom - gapTop).coerceAtLeast(pt(8.0))
            val maxW = pt(48.0)
            val scale = minOf(maxW / sig.width, maxH / sig.height)
            val w = sig.width * scale
            val h = sig.height * scale
            val dst = RectF(left, gapBottom - h, left + w, gapBottom)
            c.drawBitmap(sig, null, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
    }
}
