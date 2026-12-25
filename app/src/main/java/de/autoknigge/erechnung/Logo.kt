package de.autoknigge.erechnung

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import java.io.File
import kotlin.math.max

/** Firmenlogo für den Rechnungskopf: wird verkleinert, auf weißem Grund als JPEG im geschützten App-Speicher abgelegt. */
object Logo {
    const val BACKUP_NAME = "E-Rechnung-Logo.jpg"
    private fun file(ctx: Context, i: Int = Profiles.active(ctx)) = File(ctx.filesDir, "firmenlogo${Profiles.suffix(i)}.jpg")
    fun bytesOf(ctx: Context, i: Int): ByteArray? = file(ctx, i).let { if (it.exists()) it.readBytes() else null }
    fun putBytesTo(ctx: Context, i: Int, b: ByteArray) { file(ctx, i).writeBytes(b) }

    fun exists(ctx: Context) = file(ctx).exists()
    fun delete(ctx: Context) { file(ctx).delete() }
    fun bytes(ctx: Context): ByteArray? = if (exists(ctx)) file(ctx).readBytes() else null
    fun putBytes(ctx: Context, b: ByteArray) { file(ctx).writeBytes(b) }

    fun load(ctx: Context): Bitmap? = try { if (exists(ctx)) BitmapFactory.decodeFile(file(ctx).path) else null } catch (e: Exception) { null }

    fun save(ctx: Context, uri: Uri): Boolean = try {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= 800) s *= 2
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: return false
        val bg = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(bg).apply { drawColor(Color.WHITE); drawBitmap(src, 0f, 0f, null) }
        file(ctx).outputStream().use { bg.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        true
    } catch (e: Exception) { false }
}
