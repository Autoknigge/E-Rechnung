package de.autoknigge.erechnung

import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.min

/**
 * Tolerante Suche in der Katalogliste: findet zu einem oder mehreren Suchbegriffen die passendsten Kataloge.
 * Versteht Abkürzungen und Synonyme (stehen in der Katalogliste), Plural und Wortteile, Tippfehler (Editierabstand)
 * und falsche Schreibweisen (Kölner Phonetik). Reiner Kotlin-Code ohne Android-Klassen.
 */
class CatalogSearch(private val entries: List<Entry>) {

    class Entry(val name: String, val file: String, val description: String, val keywords: String, val synonyms: String)
    class Hit(val entry: Entry, val score: Double)

    private class Idx(val e: Entry, val name: List<String>, val syn: List<String>, val key: List<String>)

    private val idx: List<Idx>
    private val df = HashMap<String, Int>()
    private val n: Int

    init {
        idx = entries.map { Idx(it, words(it.name), words(it.synonyms), words(it.keywords + " " + it.description)) }
        n = idx.size.coerceAtLeast(1)
        for (i in idx) for (w in (i.name + i.syn + i.key).toSet()) df[w] = (df[w] ?: 0) + 1
    }

    companion object {
        private val STOP = setOf(
            "und", "oder", "fur", "der", "die", "das", "ein", "eine", "mit", "ich", "bin", "suche", "brauche", "als", "im", "in", "von", "zu", "zum", "zur",
            "fuer", "auch", "bitte", "wie", "mein", "meine", "fur", "an", "am", "auf", "aus", "bei", "den", "dem", "des", "ist", "machen", "arbeite", "arbeiten", "beruf", "gewerbe", "firma", "katalog"
        )

        fun fold(s: String): String {
            var t = s.lowercase().replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("ß", "ss")
            t = Normalizer.normalize(t, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            t = t.replace(Regex("[^a-z0-9]"), "")
            // ae/oe/ue (Ersatzschreibung) und Umlaut gleich behandeln
            return t.replace("ae", "a").replace("oe", "o").replace("ue", "u")
        }

        fun words(s: String): List<String> =
            s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).map { fold(it) }.filter { it.length >= 2 }.distinct()

        fun queryTokens(q: String): List<String> =
            q.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).map { fold(it) }.filter { it.length >= 2 && it !in STOP }.distinct()

        /** Kölner Phonetik (für ähnlich klingende, falsch geschriebene Wörter). */
        fun koeln(word: String): String {
            val w = fold(word).uppercase()
            if (w.isEmpty()) return ""
            val sb = StringBuilder()
            for (i in w.indices) {
                val c = w[i]
                val prev = if (i > 0) w[i - 1] else ' '
                val next = if (i < w.length - 1) w[i + 1] else ' '
                val code = when (c) {
                    'A', 'E', 'I', 'J', 'O', 'U', 'Y' -> '0'
                    'H' -> '-'
                    'B' -> '1'
                    'P' -> if (next == 'H') '3' else '1'
                    'D', 'T' -> if (next == 'C' || next == 'S' || next == 'Z') '8' else '2'
                    'F', 'V', 'W' -> '3'
                    'G', 'K', 'Q' -> '4'
                    'C' -> if (i == 0) { if (next in "AHKLOQRUX") '4' else '8' } else { if (prev == 'S' || prev == 'Z') '8' else if (next in "AHKOQUX") '4' else '8' }
                    'X' -> if (prev == 'C' || prev == 'K' || prev == 'Q') '8' else 'x'
                    'L' -> '5'
                    'M', 'N' -> '6'
                    'R' -> '7'
                    'S', 'Z' -> '8'
                    else -> '-'
                }
                if (code == 'x') sb.append("48") else if (code != '-') sb.append(code)
            }
            val out = StringBuilder()
            var last = ' '
            for (ch in sb) { if (ch != last) out.append(ch); last = ch }
            val first = out.firstOrNull()
            return (if (first == '0') "0" else "") + out.toString().drop(if (first == '0') 1 else 0).replace("0", "")
        }

        /** Editierabstand mit Buchstabendreher (ein Dreher zählt als ein Fehler); bricht bei Abstand über [limit] früh ab. */
        fun lev(a: String, b: String, limit: Int): Int {
            if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
            val d = Array(a.length + 1) { IntArray(b.length + 1) }
            for (i in 0..a.length) d[i][0] = i
            for (j in 0..b.length) d[0][j] = j
            for (i in 1..a.length) for (j in 1..b.length) {
                var v = min(min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = min(v, d[i - 2][j - 2] + 1)
                d[i][j] = v
            }
            return d[a.length][b.length]
        }
    }

    private fun commonPrefix(a: String, b: String): Int { var i = 0; while (i < a.length && i < b.length && a[i] == b[i]) i++; return i }

    /** Wie gut passt das Suchwort [t] auf das Katalogwort [w]? 0 bis 1. */
    private fun match(t: String, w: String): Double {
        if (t == w) return 1.0
        if (t.length >= 4 && w.startsWith(t)) return 0.8
        if (w.length >= 4 && t.startsWith(w)) return 0.75
        if (t.length >= 5 && w.contains(t)) return 0.65
        if (w.length >= 5 && t.contains(w)) return 0.6
        if (t.length >= 4 && w.length >= 4) {
            val limit = if (t.length >= 8) 2 else 1
            val d = lev(t, w, limit)
            if (d <= limit) return 0.8 - 0.15 * d
            if (t.length >= 5 && koeln(t).length >= 3 && koeln(t) == koeln(w)) return 0.55
            val cp = commonPrefix(t, w)
            if (cp >= 5 && cp >= 0.75 * min(t.length, w.length)) return 0.5
        }
        return 0.0
    }

    private fun idf(w: String): Double = ln(1.0 + n.toDouble() / (df[w] ?: 1)) / ln(1.0 + n)

    private fun best(t: String, list: List<String>, weight: Double): Double {
        var b = 0.0
        for (w in list) {
            val m = match(t, w)
            if (m > 0) { val s = m * weight * (0.35 + 0.65 * idf(w)); if (s > b) b = s }
        }
        return b
    }

    /** Liefert höchstens [max] Kataloge, die am besten zu den Suchbegriffen passen (leer, wenn nichts passt). */
    fun search(query: String, max: Int = 5): List<Hit> {
        val tokens = queryTokens(query)
        if (tokens.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        for (i in idx) {
            var total = 0.0; var matched = 0
            for (t in tokens) {
                val s = maxOf(best(t, i.name, 2.2), best(t, i.syn, 1.7), best(t, i.key, 1.0))
                if (s >= 0.2) { total += s; matched++ }
            }
            if (matched == 0) continue
            if (matched == tokens.size && tokens.size > 1) total *= 1.25
            else if (tokens.size > 1) total *= 0.6 + 0.4 * matched / tokens.size
            hits.add(Hit(i.e, total))
        }
        if (hits.isEmpty()) return emptyList()
        hits.sortByDescending { it.score }
        val top = hits[0].score
        return hits.filter { it.score >= 0.3 && it.score >= top * 0.45 }.take(max)
    }
}
