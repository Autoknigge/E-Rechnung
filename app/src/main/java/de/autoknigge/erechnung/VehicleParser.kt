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

        // Kennzeichen: bevorzugt in/nach der Zeile "Amtliches Kennzeichen"
        var plate = ""
        fun plateIn(s: String): String? {
            val t = if (fin.isBlank()) s.uppercase() else s.uppercase().replace(fin, "")
            for (m in PLATE.findAll(t)) {
                val a = m.groupValues[1]; val b = m.groupValues[2]; val n = m.groupValues[3]; val e = m.groupValues[4]
                if (a.length + b.length + n.length < 4) continue
                if (a in setOf("DE", "EU", "TEIL", "TYP", "NR", "TAG", "AM")) continue
                return "$a-$b $n$e"
            }
            return null
        }
        for (i in lines.indices) if (lines[i].contains("kennzeichen", true)) {
            plate = plateIn(lines[i].substringAfter("ennzeichen", lines[i])) ?: lines.getOrNull(i + 1)?.let { plateIn(it) } ?: ""
            if (plate.isNotBlank()) break
        }
        if (plate.isBlank()) for (l in lines.take(8)) { plateIn(l)?.let { plate = it } ; if (plate.isNotBlank()) break }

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
