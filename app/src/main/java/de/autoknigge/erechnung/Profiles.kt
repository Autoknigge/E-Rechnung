package de.autoknigge.erechnung

import android.content.Context
import java.io.File

/**
 * Bis zu drei Unternehmen (Profile) in einer App. Jedes Profil hat eigene Daten (Kunden, Belege, Katalog, Einstellungen),
 * eigenes Logo, eigenes Archiv und eigene Dateien im Sicherungsordner. Profil 1 behält die bisherigen Dateinamen,
 * es muss also nichts umgezogen werden.
 */
object Profiles {
    const val MAX = 3
    private const val PREFS = "profile"
    @Volatile private var cached = -1

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun count(ctx: Context): Int = prefs(ctx).getInt("count", 1).coerceIn(1, MAX)
    fun setCount(ctx: Context, n: Int) { prefs(ctx).edit().putInt("count", n.coerceIn(1, MAX)).apply() }

    fun active(ctx: Context): Int {
        if (cached < 0) cached = prefs(ctx).getInt("active", 0).coerceIn(0, count(ctx) - 1)
        return cached
    }
    fun setActive(ctx: Context, i: Int) { cached = i.coerceIn(0, MAX - 1); prefs(ctx).edit().putInt("active", cached).apply() }

    /** Dateiendung der Profile: Profil 1 leer (wie bisher), Profil 2 "-2", Profil 3 "-3". */
    fun suffix(i: Int) = if (i <= 0) "" else "-${i + 1}"
    /** Vorsatz für Dateinamen im Sicherungsordner (Profil 1 ohne). */
    fun tag(i: Int) = if (i <= 0) "" else "P${i + 1}-"

    fun dataFile(ctx: Context, i: Int) = File(ctx.filesDir, "daten${suffix(i)}.json")

    /** Anzeigename: Firmenname, sonst "Unternehmen 2". */
    fun name(ctx: Context, i: Int): String {
        val n = try { Store.load(ctx, i).company.name.trim() } catch (e: Exception) { "" }
        return n.ifBlank { "Unternehmen ${i + 1}" }
    }

    /** Entfernt das zuletzt angelegte Profil. Daten und Archiv bleiben als Kopie im App-Speicher (…-geloescht-…). */
    fun removeLast(ctx: Context): Boolean {
        val n = count(ctx); if (n <= 1) return false
        val i = n - 1; val stamp = System.currentTimeMillis()
        try {
            val f = dataFile(ctx, i); if (f.exists()) f.renameTo(File(ctx.filesDir, "daten${suffix(i)}-geloescht-$stamp.json"))
            val lg = File(ctx.filesDir, "firmenlogo${suffix(i)}.jpg"); if (lg.exists()) lg.renameTo(File(ctx.filesDir, "firmenlogo${suffix(i)}-geloescht-$stamp.jpg"))
            val ar = File(ctx.filesDir, "archiv${suffix(i)}"); if (ar.exists()) ar.renameTo(File(ctx.filesDir, "archiv${suffix(i)}-geloescht-$stamp"))
        } catch (e: Exception) { return false }
        setCount(ctx, n - 1)
        if (active(ctx) >= n - 1) setActive(ctx, 0)
        return true
    }
}
