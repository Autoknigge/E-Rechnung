package de.autoknigge.erechnung

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.max

/**
 * Liest Firmendaten aus einem Foto oder PDF (Briefbogen, Rechnung, Visitenkarte).
 * Die Texterkennung (Google ML Kit) läuft vollständig auf dem Gerät; das Bild wird nirgendwohin hochgeladen.
 */
object Scan {
    private const val MAX_SIDE = 2400

    /** Lädt ein Foto oder die ersten Seiten eines PDFs als Bilder. */
    private fun bitmaps(ctx: Context, uri: Uri): List<Bitmap> {
        val type = ctx.contentResolver.getType(uri) ?: ""
        val isPdf = type.contains("pdf", true) || uri.toString().endsWith(".pdf", true) || looksLikePdf(ctx, uri)
        return if (isPdf) pdfPages(ctx, uri) else listOfNotNull(photo(ctx, uri))
    }

    /** Manche Handys melden für PDFs aus Messengern/Downloads einen falschen Typ; der Dateianfang "%PDF" entscheidet. */
    private fun looksLikePdf(ctx: Context, uri: Uri): Boolean = try {
        ctx.contentResolver.openInputStream(uri)?.use { val b = ByteArray(4); it.read(b) == 4 && String(b, Charsets.ISO_8859_1) == "%PDF" } ?: false
    } catch (e: Throwable) { false }

    private fun photo(ctx: Context, uri: Uri): Bitmap? = try {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        if (bytes == null) null else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var s = 1
            while (max(o.outWidth, o.outHeight) / (s * 2) >= MAX_SIDE) s *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
        }
    } catch (e: Throwable) { null }

    private fun pdfPages(ctx: Context, uri: Uri): List<Bitmap> {
        val out = ArrayList<Bitmap>()
        try {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                PdfRenderer(fd).use { r ->
                    for (i in 0 until minOf(2, r.pageCount)) {
                        r.openPage(i).use { page ->
                            val scale = 1800f / max(page.width, page.height)
                            val w = (page.width * scale).toInt().coerceAtLeast(200)
                            val h = (page.height * scale).toInt().coerceAtLeast(200)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            out.add(bmp)
                        }
                    }
                }
            }
        } catch (e: Throwable) { }
        return out
    }

    /** Erkennt den Text; [done] erhält den Text (null bei Fehler) und wird im Hauptthread aufgerufen. */
    fun readText(ctx: Context, uri: Uri, done: (String?) -> Unit) {
        val bmps = try { bitmaps(ctx, uri) } catch (e: Throwable) { emptyList() }
        if (bmps.isEmpty()) { done(null); return }
        val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val texts = arrayOfNulls<String>(bmps.size)
        var left = bmps.size
        var failed = 0
        fun finish() {
            rec.close()
            val all = texts.filterNotNull().joinToString("\n")
            done(if (all.isBlank() && failed == bmps.size) null else all)
        }
        bmps.forEachIndexed { i, b ->
            rec.process(InputImage.fromBitmap(b, 0))
                .addOnSuccessListener { texts[i] = it.text; if (--left == 0) finish() }
                .addOnFailureListener { failed++; if (--left == 0) finish() }
        }
    }
}
