package de.autoknigge.erechnung

/** Liest Kennzeichen, FIN, Erstzulassung, Hersteller und Modell aus dem erkannten Text einer Zulassungsbescheinigung Teil I (Fahrzeugschein). */
data class VehicleData(val plate: String = "", val fin: String = "", val ez: String = "", val make: String = "", val plates: List<String> = emptyList(), val hsn: String = "", val tsn: String = "", val holder: Party? = null, val hu: String = "")

object VehicleParser {
    private val FIN = Regex("""[A-HJ-NPR-Z0-9]{17}""")
    private val DATE = Regex("""\b(\d{2})\s?[.,]\s?(\d{2})\s?[.,]\s?((?:19|20)\d{2})\b""")
    private val PLATE = Regex("""(?<![A-Z0-9])([A-ZÄÖÜ]{1,3})\s?[-–]?\s?([A-Z]{1,2})\s?[-–]?\s?(\d{1,4})\s?([EH])?(?![A-Z0-9])""")
    private val MAKE_LABEL = Regex("""(?i)(?:\bD\s?[.,]?\s?1\b|\bMarke\b|\bHersteller\b)\s*[:.\-]?\s*(.*)""")
    private val MODEL_LABEL = Regex("""(?i)(?:\bD\s?[.,]?\s?3\b|Handelsbezeichnung)\s*[:.\-]?\s*(.*)""")
    private val STOP = Regex("""(?i)^(typ|variante|version|fahrzeug|amtliches|kennzeichen|tag|halter|name|anschrift|zulassung|hersteller|d\.?\s?[0-9]|e\b|[a-z]\.?\s?[0-9]\b)""")

    private val CODES = setOf("A","AA","AB","AC","AE","AIC","AK","AM","AN","AP","AS","AUR","AW","AZ","B","BA","BAD","BB","BC","BI","BIR","BIT","BL","BM","BN","BO","BOR","BOT","BRA","BS","BT","BZ","C","CA","CB","CE","CHA","CLP","CO","COC","COE","CUX","CW","D","DA","DAH","DAN","DAU","DB","DD","DE","DEG","DEL","DGF","DH","DL","DLG","DN","DO","DON","DU","DÜW","E","EA","EBE","ED","EF","EI","EL","EM","EMD","EMS","EN","ER","ERB","ES","ESW","EU","F","FB","FD","FDS","FF","FG","FL","FN","FO","FR","FRG","FS","FT","FÜ","G","GAP","GE","GER","GF","GG","GI","GL","GM","GN","GOA","GP","GR","GS","GT","GÜ","GZ","H","HA","HAL","HAM","HAS","HB","HBN","HD","HDH","HE","HEF","HEI","HEL","HER","HF","HG","HH","HI","HL","HM","HN","HO","HOL","HOM","HP","HR","HRO","HS","HSK","HST","HU","HV","HVL","HX","HZ","IGB","IK","IL","IN","IZ","J","JL","K","KA","KB","KC","KE","KEH","KF","KG","KH","KI","KL","KLE","KM","KN","KO","KR","KS","KT","KU","KÜN","KW","KYF","L","LA","LAU","LB","LD","LDK","LDS","LER","LEV","LG","LI","LIF","LIP","LL","LM","LÖ","LOS","LU","LWL","M","MA","MB","MD","ME","MEI","MG","MH","MI","MIL","MK","MKK","ML","MM","MN","MOL","MOS","MQ","MR","MS","MSP","MST","MTK","MÜ","MÜR","MW","MYK","MZ","MZG","N","NB","ND","NDH","NE","NEA","NEB","NES","NEU","NF","NI","NK","NM","NMS","NOH","NOM","NR","NU","NVP","NW","NWM","OA","OAL","OB","OD","OE","OF","OG","OH","OHA","OHV","OHZ","OK","OL","OPR","OS","OSL","OVL","OZ","P","PA","PAF","PAN","PB","PCH","PE","PF","PI","PIR","PL","PLÖ","PM","PN","PR","PS","R","RA","RD","RE","REG","RG","RH","RL","RO","ROW","RP","RPL","RS","RT","RU","RV","RW","RZ","S","SB","SBK","SC","SDL","SE","SG","SH","SHA","SHG","SI","SIG","SIM","SK","SL","SLF","SLK","SLS","SM","SN","SO","SOK","SON","SP","SPN","SR","ST","STA","STD","SU","SÜW","SW","SWA","SZ","TBB","TF","TG","THL","TIR","TO","TÖL","TR","TS","TÜ","TUT","UE","UH","UL","UM","UN","V","VB","VEC","VER","VIE","VK","VR","VS","W","WAF","WAK","WB","WE","WEN","WES","WF","WHV","WI","WIL","WL","WM","WN","WND","WO","WOB","WST","WT","WTM","WUG","WUN","WÜ","WW","WZL","Y","Z","ZI","ZW")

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

        // Erstzulassung: Datum an der Beschriftung, sonst das älteste plausible Datum (die Erstzulassung ist meist das früheste)
        var ez = ""
        for (i in lines.indices) {
            if (lines[i].contains("erstzulassung", true)) {
                val m = DATE.find(lines[i]) ?: lines.getOrNull(i + 1)?.let { DATE.find(it) }
                if (m != null) { ez = "${m.groupValues[1]}.${m.groupValues[2]}.${m.groupValues[3]}"; break }
            }
        }
        if (ez.isBlank()) {
            val all = DATE.findAll(text).mapNotNull { m ->
                val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt(); val y = m.groupValues[3].toInt()
                if (d in 1..31 && mo in 1..12 && y in 1950..2100) Triple(y, mo, d) else null
            }.toList()
            all.minWithOrNull(compareBy({ it.first }, { it.second }, { it.third }))?.let { ez = "%02d.%02d.%04d".format(it.third, it.second, it.first) }
        }

        // HSN (Feld 2.1, 4 Stellen) und TSN (Feld 2.2, 3 Zeichen, evtl. mit Prüfziffer)
        var hsn = ""; var tsn = ""
        fun tokAfter(i: Int, label: Regex, tok: Regex): String {
            val l = up[i]
            val m = label.find(l)
            val tail = if (m != null) l.substring(m.range.last + 1) else l
            tok.find(tail)?.let { return it.groupValues[1] }
            return up.getOrNull(i + 1)?.let { tok.find(it)?.groupValues?.get(1) } ?: ""
        }
        for (i in up.indices) {
            if (hsn.isBlank() && (Regex("""\b2\.?1\b|HSN|HERSTELLERSCHL""").containsMatchIn(up[i]))) hsn = tokAfter(i, Regex("""(HERSTELLERSCHL\S*|HSN|\b2\.?1\b)"""), Regex("""^\s*(\d{4})(?![A-Z0-9])"""))
            if (tsn.isBlank() && (Regex("""\b2\.?2\b|TSN|TYPSCHL""").containsMatchIn(up[i]))) tsn = tokAfter(i, Regex("""(TYPSCHL\S*|TSN|\b2\.?2\b)"""), Regex("""^\s*([A-Z0-9]{3})(?![A-Z0-9])""")).takeIf { t -> t.any { it.isLetter() } } ?: ""
        }
        if (hsn.isBlank() || tsn.isBlank()) for (l in up) {
            if (DATE.containsMatchIn(l)) continue
            val m = Regex("""(?<![A-Z0-9])(\d{4}) ([A-Z]{2}[A-Z0-9]|[A-Z][0-9]{2}|[0-9][A-Z]{2})(?![A-Z0-9])""").find(l) ?: continue
            if (hsn.isBlank()) hsn = m.groupValues[1]
            if (tsn.isBlank()) tsn = m.groupValues[2]
            break
        }

        // Nächste Hauptuntersuchung (HU/TÜV): Monat und Jahr, z. B. "07.2026" neben "Nächste HU"
        var hu = ""
        val HUX = Regex("""(?<![\d.])(0[1-9]|1[0-2])\s?[./]\s?(20\d{2})(?!\d)""")
        for (i in lines.indices) {
            if (Regex("""(?i)n(ä|ae|a)chste\s+hu|\bHU\b|monat und jahr""").containsMatchIn(lines[i])) {
                val m = (i..minOf(i + 2, lines.size - 1)).firstNotNullOfOrNull { k -> HUX.find(lines[k]) }
                if (m != null) { hu = "${m.groupValues[1]}/${m.groupValues[2]}"; break }
            }
        }
        if (hu.isBlank()) HUX.find(text)?.let { hu = "${it.groupValues[1]}/${it.groupValues[2]}" }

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
        val cands = LinkedHashMap<String, Int>()
        fun offer(p: String, sc: Int) { if (sc > (cands[p] ?: -1)) cands[p] = sc; if (sc > bestScore) { bestScore = sc; best = p } }
        for (i in lines.indices) {
            for (variant in 0..1) {
                val src = if (variant == 0) norm(lines[i]) else if (i + 1 < lines.size) norm(lines[i] + " " + lines[i + 1]) else continue
                if (src.isBlank()) continue
                val lineHasDate = DATE.containsMatchIn(lines[i])
                for (m in PL.findAll(src)) {
                    var a1 = m.groupValues[1]; val b1 = m.groupValues[2]; val n1 = m.groupValues[3]; val e1 = m.groupValues[4]
                    if (a1.length + b1.length + n1.length < 4 || a1 in BAD || b1 in BAD || n1.startsWith("0")) continue
                    if (lineHasDate && labelIdx.none { kotlin.math.abs(it - i) <= 3 }) continue
                    val rest = src.replace(m.value, " ").trim().length
                    var score = 1
                    val near = labelIdx.minOfOrNull { kotlin.math.abs(it - i) } ?: 99
                    if (near == 0) score += 8 else if (near <= 3) score += 10 - near
                    if (rest <= 3) score += 4 else if (rest <= 12) score += 1
                    if (m.range.first == 0) score += 1
                    if (variant == 1) score += if (m.range.first == 0 && Regex("""^[A-ZÄÖÜ]{1,3}$""").matches(norm(lines[i]))) 4 else -1
                    if (a1 in CODES) score += 5
                    val rel = i.toDouble() / lines.size.coerceAtLeast(1)
                    if (near > 3) { if (i < 3) score -= 3 else if (rel in 0.2..0.7) score += 2 }
                    offer("$a1-$b1 $n1$e1", score)
                }
                // führendes "D" (Länderkennzeichen) abtrennen: "D B XY 123"
                if (variant == 0) Regex("""^[DA] ([A-ZÄÖÜ]{1,3}) ([A-Z]{1,2}) ?(\d{1,4}) ?([EH])?$""").find(src)?.let { m ->
                    val sc = 12 + (if (labelIdx.any { kotlin.math.abs(it - i) <= 3 }) 4 else 0)
                    offer("${m.groupValues[1]}-${m.groupValues[2]} ${m.groupValues[3]}${m.groupValues[4]}", sc + (if (m.groupValues[1] in CODES) 5 else 0))
                }
            }
        }
        val plate = best
        val plates = cands.entries.sortedByDescending { it.value }.map { it.key }.take(6)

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
        var make = after(MAKE_LABEL); var model = after(MODEL_LABEL)
        if (make.isBlank() && fin.isNotBlank()) {
            // Ohne lesbare Beschriftung: die Zeilen nach der FIN sind Hersteller und Typ/Handelsbezeichnung
            val fi = up.indexOfFirst { it.replace(" ", "").contains(fin) }
            val after = lines.drop(fi + 1).map { clean(it.replace(Regex("""^(?i)(D\s?[.,]?\s?[123]|E)\b\s*[:.\-]?"""), "")) }
                .filter { it.count { c -> c.isLetter() } >= 2 && !STOP.containsMatchIn(it) && !it.contains("identifizierung", true) && !it.contains("schlüssel", true) }
            if (after.isNotEmpty()) { make = after[0]; if (model.isBlank() && after.size > 1) model = after[1] }
        }
        make = make.substringBefore(",").trim()
        var code = ""
        for (i in lines.indices) if (Regex("""(?i)\bD\s?[.,]?\s?1\b""").containsMatchIn(lines[i])) {
            val nxt = lines.drop(i + 1).take(2).map { clean(it.replace(Regex("""^(?i)D\s?[.,]?\s?2\b\s*[:.\-]?"""), "")) }
            code = nxt.firstOrNull { it.length in 1..8 && it.none { c -> c == ' ' } && !STOP.containsMatchIn(it) && it.any { c -> c.isLetterOrDigit() } && !it.equals(model, true) }.orEmpty()
            break
        }
        val full = (listOf(make, model).filter { it.isNotBlank() }.joinToString(" ") + (if (code.isNotBlank() && make.isNotBlank()) " ($code)" else "")).take(60)

        return VehicleData(plate = plate, fin = fin, ez = ez, make = full, plates = plates, hsn = hsn, tsn = tsn, holder = holder(lines), hu = hu)
    }

    private val AUTH = Regex("""(?i)landkreis|landratsamt|stadt\b|gemeinde|zulassung|straßenverkehr|bürgerservice|behörde|amt\b|kfz-|kreis|regierung|polizei|tüv|dekra|prüf""")
    private val LABELC = Regex("""(?i)^\s*(?:C\.?\s?1\.?\s?[123]?|C\.?\s?2\.?\s?[123]?)\s*[:.\-]?\s*""")
    private val COMPANY = Regex("""(?i)gmbh|\bkg\b|\bug\b|\bag\b|e\.\s?k|gbr|\bohg\b|\bse\b|\bco\b|verein|stiftung|firma""")
    private val CLEANLABEL = Regex("""(?i)^(name|vornamen?(?:\s*\(n\))?|anschrift|halter|name oder firmenname|c\.?\s?1\.?\s?[123])\b[:.\- ]*""")

    /** Fahrzeughalter (Name, Anschrift) von Seite 1: Zeile mit PLZ + Ort, davor Straße, davor der Name. */
    fun holder(lines: List<String>): Party? {
        val zipRx = Regex("""^(?:D[- ]?)?(\d{5})\s+([A-Za-zÄÖÜäöüß][A-Za-zÄÖÜäöüß .\-/()]{1,40})$""")
        for (i in lines.indices) {
            val l = lines[i].replace(LABELC, "").trim()
            val m = zipRx.find(l) ?: continue
            if (i < 2) continue
            if ((maxOf(0, i - 4)..i).any { AUTH.containsMatchIn(lines[it]) }) continue
            val street = lines[i - 1].replace(LABELC, "").replace(CLEANLABEL, "").trim()
            if (!Regex("""\p{L}.*\d""").containsMatchIn(street) || street.length < 5) continue
            val names = ArrayList<String>()
            var k = i - 2
            while (k >= 0 && names.size < 2 && i - k <= 9) {
                val t = lines[k].replace(LABELC, "").replace(CLEANLABEL, "").trim()
                if (t.count { it.isLetter() } < 3) { k--; continue }
                if (t.any { it.isDigit() } || t.length < 2 || AUTH.containsMatchIn(t) || t.contains("Zulassungsbescheinigung", true)) break
                names.add(0, t); k--
            }
            if (names.isEmpty()) continue
            fun tc(w: String) = if (w == w.uppercase()) w.lowercase().split(" ").joinToString(" ") { x -> x.split("-").joinToString("-") { y -> y.replaceFirstChar { c -> c.uppercase() } } } else w
            val name = if (names.size == 2 && !COMPANY.containsMatchIn(names.joinToString(" "))) tc(names[1]) + " " + tc(names[0]) else names.joinToString(" ") { tc(it) }
            return Party(name = name, street = tc(street.replace(Regex("""\s+"""), " ")), zip = m.groupValues[1], city = tc(m.groupValues[2].trim()))
        }
        return null
    }

    fun count(v: VehicleData): Int = listOf(v.plate, v.fin, v.ez, v.make, v.hsn, v.tsn, v.hu).count { it.isNotBlank() } + (if (v.holder != null) 1 else 0)
}
