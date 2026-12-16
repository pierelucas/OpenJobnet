package de.pierelucas.openjobnet.postal

import android.content.Context
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File
import kotlin.math.abs

class PrintFile(val file: File, val pages: Int)

fun assemble(context: Context, cover: ByteArray, extras: List<Pair<String, ByteArray>>): PrintFile {
    PDFBoxResourceLoader.init(context.applicationContext)
    val file = File.createTempFile("postal-", ".pdf", context.cacheDir)
    try {
        PDDocument.load(cover).use { output ->
            val merger = PDFMergerUtility()
            for ((name, bytes) in extras) {
                if (bytes.take(5).toByteArray().decodeToString() == "%PDF-") {
                    PDDocument.load(bytes).use { input ->
                        require(!input.isEncrypted && input.numberOfPages > 0) { "$name ist geschützt oder leer." }
                        require(input.pages.all {
                            abs(it.mediaBox.width - 595f) < 4 && abs(it.mediaBox.height - 842f) < 4 &&
                                abs(it.cropBox.width - 595f) < 4 && abs(it.cropBox.height - 842f) < 4
                        }) { "$name bitte im A4-Hochformat bereitstellen." }
                        merger.appendDocument(output, input)
                    }
                } else {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    require(opts.outWidth > 0) { "$name bitte als PDF oder Bild bereitstellen." }
                    opts.inJustDecodeBounds = false
                    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 3200)
                        opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
                    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts))
                    val image = try { JPEGFactory.createFromImage(output, bitmap, 0.94f) } finally { bitmap.recycle() }
                    val page = PDPage(PDRectangle.A4)
                    output.addPage(page)
                    val scale = minOf(555f / image.width, 802f / image.height)
                    val w = image.width * scale
                    val h = image.height * scale
                    PDPageContentStream(output, page).use { it.drawImage(image, (595-w)/2, (842-h)/2, w, h) }
                }
            }
            output.save(file)
            require(file.length() <= 12_000_000) { "Druckdatei über 12 MB. Bitte Anlagen verkleinern." }
            return PrintFile(file, output.numberOfPages)
        }
    } catch (e: Exception) {
        file.delete()
        throw e
    }
}
