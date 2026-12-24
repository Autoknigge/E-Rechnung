package de.autoknigge.erechnung

/** Liest Kennzeichen, FIN, Erstzulassung, Hersteller und Modell aus dem erkannten Text einer Zulassungsbescheinigung Teil I (Fahrzeugschein). */
data class VehicleData(val plate: String = "", val fin: String = "", val ez: String = "", val make: String = "")

object VehicleParser {
    private val FIN = Regex("""[A-HJ-NPR-Z0-9]{17}""")
    private val DATE = Regex("""\b(\d{2})\s?[.,]\s?(\d{2})\s?[.,]\s?((?:19|20)\d{2})\b""")
    private val PLATE = Regex("""(?<![A-Z0-9])([A-ZÄÖÜ]{1,3})\s?[-–]?\s?([A-Z]{1,2})\s?[-–]?\s?(\d{1,4})\s?([EH])?(?![A-Z0-9])""")
    private val MAKE_LABEL = Regex("""(?i)(?:\bD\s?[.,]?\s?1\b|\bMarke\b|\bHersteller\b)\s*[:.\-]?\s*(.*)""")
    private val MODEL_LABEL = Regex("""(?i)(?:\bD\s?[.,]?\s?3\b|Handelsbezeichnung)\s*[:.\-]?\s*(.*)""")
    private val STOP = Regex("""(?i)^(typ|variante|version|fahrzeug|amtliches|kennzeichen|tag|halter|name|anschrift|zulassung|hersteller|d\.?\s?[0-9]|e\b|[a-z]\.?\s?[0-9]\b)""")

    private fun clean(s: String) = s.trim().trim(':', '.', '-', ' ').replace(Regex("""\s+"""), " ")

    fun parse(text: String): VehicleData {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val up = lines.map { it.uppercase() }

        // FIN: 17 Zeichen ohne I, O, Q; bevorzugt in Zeile mit "Identifizierungsnummer"/"E"
        var fin = ""
        fun finOk(t: String) = FIN.matches(t) && t.count { it.isDigit() } >= 4 && t.count { it.isLetter() } >= 4 && !t.contains("ZULASSUNG")
        loop@ for (l in up) {
            val toks = l.split(Regex("""\s+""")).filter { it.isNotEmpty() }
            for (t in toks) if (finOk(t)) { fin = t; break@loop }
            for (i in 0 until toks.size - 1) { val t = toks[i] + toks[i + 1]; if (finOk(t)) { fin = t; break@loop } }
        }

        // Erstzulassung
        var ez = ""
        for (i in lines.indices) {
            if (lines[i].contains("erstzulassung", true) || lines[i].contains("Tag der", true)) {
                val m = DATE.find(lines[i]) ?: lines.getOrNull(i + 1)?.let { DATE.find(it) }
                if (m != null) { ez = "${m.groupValues[1]}.${m.groupValues[2]}.${m.groupValues[3]}"; break }
            }
        }
        if (ez.isBlank()) DATE.find(text)?.let { ez = "${it.groupValues[1]}.${it.groupValues[2]}.${it.groupValues[3]}" }

        // Kennzeichen: Feld "Amtliches Kennzeichen" (umrandetes Feld, Text steht davor/darunter/daneben).
        // Alle Kandidaten sammeln und nach Nähe zur Beschriftung bewerten.
        val labelIdx = lines.indices.filter { lines[it].contains("kennzeichen", true) || lines[it].contains("amtliches", true) }
        val finU = fin
        fun norm(l: String): String {
            var t = l.uppercase()
            if (finU.isNotBlank()) t = t.replace(finU, " ")
            t = t.replace(Regex("""[^A-ZÄÖÜ0-9]+"""), " ").trim()
            return t
        }
        val PL = Regex("""(?<![A-Z0-9ÄÖÜ])([A-ZÄÖÜ]{1,3}) ?([A-Z]{1,2}) ?(\d{1,4}) ?([EH])?(?![A-Z0-9ÄÖÜ])""")
        val BAD = setOf("DE", "EU", "TEIL", "TYP", "NR", "TAG", "AM", "ZU", "UND", "DER", "DIE", "DAS", "VON", "FÜR", "BEI", "MIT", "KG", "KW", "CM", "MM", "NO")
        var best = ""; var bestScore = -1
        for (i in lines.indices) {
            for (variant in 0..1) {
                val src = if (variant == 0) norm(lines[i]) else if (i + 1 < lines.size) norm(lines[i] + " " + lines[i + 1]) else continue
                if (src.isBlank()) continue
                val lineHasDate = DATE.containsMatchIn(lines[i])
                for (m in PL.findAll(src)) {
                    var a1 = m.groupValues[1]; val b1 = m.groupValues[2]; val n1 = m.groupValues[3]; val e1 = m.groupValues[4]
                    if (a1.length + b1.length + n1.length < 4 || a1 in BAD || b1 in BAD) continue
                    if (lineHasDate && labelIdx.none { kotlin.math.abs(it - i) <= 3 }) continue
                    val rest = src.replace(m.value, " ").trim().length
                    var score = 1
                    val near = labelIdx.minOfOrNull { kotlin.math.abs(it - i) } ?: 99
                    if (near == 0) score += 8 else if (near <= 3) score += 10 - near
                    if (rest <= 3) score += 4 else if (rest <= 12) score += 1
                    if (m.range.first == 0) score += 1
                    if (variant == 1) score += if (m.range.first == 0 && Regex("""^[A-ZÄÖÜ]{1,3}$""").matches(norm(lines[i]))) 4 else -1
                    if (score > bestScore) { bestScore = score; best = "$a1-$b1 $n1$e1" }
                }
                // führendes "D" (Länderkennzeichen) abtrennen: "D B XY 123"
                if (variant == 0) Regex("""^[DA] ([A-ZÄÖÜ]{1,3}) ([A-Z]{1,2}) ?(\d{1,4}) ?([EH])?$""").find(src)?.let { m ->
                    val sc = 12 + (if (labelIdx.any { kotlin.math.abs(it - i) <= 3 }) 4 else 0)
                    if (sc > bestScore) { bestScore = sc; best = "${m.groupValues[1]}-${m.groupValues[2]} ${m.groupValues[3]}${m.groupValues[4]}" }
                }
            }
        }
        val plate = best

        // Hersteller und Modell
        fun after(rx: Regex): String {
            for (i in lines.indices) {
                val m = rx.find(lines[i]) ?: continue
                var v = clean(m.groupValues[1])
                if (v.isBlank()) v = clean(lines.getOrNull(i + 1) ?: "")
                if (v.isNotBlank() && !STOP.containsMatchIn(v)) return v
            }
            return ""
        }
        val make = after(MAKE_LABEL); val model = after(MODEL_LABEL)
        val full = listOf(make, model).filter { it.isNotBlank() }.joinToString(" ").take(60)

        return VehicleData(plate = plate, fin = fin, ez = ez, make = full)
    }

    fun count(v: VehicleData): Int = listOf(v.plate, v.fin, v.ez, v.make).count { it.isNotBlank() }
}
