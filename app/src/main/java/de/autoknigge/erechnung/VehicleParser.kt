package de.autoknigge.erechnung

/** Liest Kennzeichen, FIN, Erstzulassung, Hersteller und Modell aus dem erkannten Text einer Zulassungsbescheinigung Teil I (Fahrzeugschein). */
data class VehicleData(val plate: String = "", val fin: String = "", val ez: String = "", val make: String = "", val plates: List<String> = emptyList(), val hsn: String = "", val tsn: String = "", val holder: Party? = null, val hu: String = "")

object VehicleParser {
    private val FIN = Regex("""[A-HJ-NPR-Z0-9]{17}""")
    private val DATE = Regex("""\b(\d{2})\s?[.,]\s?(\d{2})\s?[.,]\s?((?:19|20)\d{2})\b""")
    private val DATE2 = Regex("""(?<!\d)(\d{2})\s?[.,]\s?(\d{2})\s?[.,]?\s?((?:19|20)\d{2})(?!\d)""")
    private val PLATE = Regex("""(?<![A-Z0-9])([A-ZÄÖÜ]{1,3})\s?[-–]?\s?([A-Z]{1,2})\s?[-–]?\s?(\d{1,4})\s?([EH])?(?![A-Z0-9])""")
    private val MAKE_LABEL = Regex("""(?i)(?:\bD\s?[.,]?\s?1\b|\bMarke\b|\bHersteller\b)\s*[:.\-]?\s*(.*)""")
    private val MODEL_LABEL = Regex("""(?i)(?:\bD\s?[.,]?\s?3\b|Handelsbezeichnung)\s*[:.\-]?\s*(.*)""")
    private val STOP = Regex("""(?i)^(typ|variante|version|fahrzeug|amtliches|kennzeichen|tag|halter|name|anschrift|zulassung|hersteller|d\.?\s?[0-9]|e\b|[a-z]\.?\s?[0-9]\b)""")

    private val CODES = setOf("A","AA","AB","AC","AE","AIC","AK","AM","AN","AP","AS","AUR","AW","AZ","B","BA","BAD","BB","BC","BI","BIR","BIT","BL","BM","BN","BO","BOR","BOT","BRA","BS","BT","BZ","C","CA","CB","CE","CHA","CLP","CO","COC","COE","CUX","CW","D","DA","DAH","DAN","DAU","DB","DD","DE","DEG","DEL","DGF","DH","DL","DLG","DN","DO","DON","DU","DÜW","E","EA","EBE","ED","EF","EI","EL","EM","EMD","EMS","EN","ER","ERB","ES","ESW","EU","F","FB","FD","FDS","FF","FG","FL","FN","FO","FR","FRG","FS","FT","FÜ","G","GAP","GE","GER","GF","GG","GI","GL","GM","GN","GOA","GP","GR","GS","GT","GÜ","GZ","H","HA","HAL","HAM","HAS","HB","HBN","HD","HDH","HE","HEF","HEI","HEL","HER","HF","HG","HH","HI","HL","HM","HN","HO","HOL","HOM","HP","HR","HRO","HS","HSK","HST","HU","HV","HVL","HX","HZ","IGB","IK","IL","IN","IZ","J","JL","K","KA","KB","KC","KE","KEH","KF","KG","KH","KI","KL","KLE","KM","KN","KO","KR","KS","KT","KU","KÜN","KW","KYF","L","LA","LAU","LB","LD","LDK","LDS","LER","LEV","LG","LI","LIF","LIP","LL","LM","LÖ","LOS","LU","LWL","M","MA","MB","MD","ME","MEI","MG","MH","MI","MIL","MK","MKK","ML","MM","MN","MOL","MOS","MQ","MR","MS","MSP","MST","MTK","MÜ","MÜR","MW","MYK","MZ","MZG","N","NB","ND","NDH","NE","NEA","NEB","NES","NEU","NF","NI","NK","NM","NMS","NOH","NOM","NR","NU","NVP","NW","NWM","OA","OAL","OB","OD","OE","OF","OG","OH","OHA","OHV","OHZ","OK","OL","OPR","OS","OSL","OVL","OZ","P","PA","PAF","PAN","PB","PCH","PE","PF","PI","PIR","PL","PLÖ","PM","PN","PR","PS","R","RA","RD","RE","REG","RG","RH","RL","RO","ROW","RP","RPL","RS","RT","RU","RV","RW","RZ","S","SB","SBK","SC","SDL","SE","SG","SH","SHA","SHG","SI","SIG","SIM","SK","SL","SLF","SLK","SLS","SM","SN","SO","SOK","SON","SP","SPN","SR","ST","STA","STD","SU","SÜW","SW","SWA","SZ","TBB","TF","TG","THL","TIR","TO","TÖL","TR","TS","TÜ","TUT","UE","UH","UL","UM","UN","V","VB","VEC","VER","VIE","VK","VR","VS","W","WAF","WAK","WB","WE","WEN","WES","WF","WHV","WI","WIL","WL","WM","WN","WND","WO","WOB","WST","WT","WTM","WUG","WUN","WÜ","WW","WZL","Y","Z","ZI","ZW")

    private fun unglue(s: String) = s.replace(Regex("""^[a-zäöüß]{2,3}(?=[A-ZÄÖÜ])"""), "")
    private fun clean(s: String) = unglue(s.trim()).trim(':', '.', '-', ' ').replace(Regex("""\s+"""), " ")

    fun parse(text: String): VehicleData {
        val segs = text.lines().flatMap { it.split(Regex("""\s{2,}""")) }.map { it.trim() }.filter { it.isNotEmpty() }
        val kz = segs.indexOfFirst { it.contains("kennzeichen", true) }
        val zb = segs.indexOfFirst { it.contains("bescheinigung", true) }
        val prefRev = (kz >= 0 && zb >= 0 && kz < zb) || (zb > segs.size * 0.6)
        val a = parseWith(text, false); val b = parseWith(text, true)
        fun q(v: VehicleData) = count(v) + (if (v.make.trim().contains(" ")) 1 else 0)
        return when { q(b) > q(a) -> b; q(a) > q(b) -> a; prefRev -> b; else -> a }
    }

    private fun parseWith(text: String, rev: Boolean): VehicleData {
        // Zeilen in Abschnitte teilen (zwei Leerzeichen trennen Felder einer Zeile); manche Erkennungen liefern die Seite von unten nach oben
        var lines = text.lines().flatMap { it.split(Regex("""\s{2,}""")) }.map { it.trim() }.filter { it.isNotEmpty() }
        if (rev) lines = lines.reversed()
        val up = lines.map { it.uppercase() }

        // FIN: 17 Zeichen ohne I, O, Q; bevorzugt in Zeile mit "Identifizierungsnummer"/"E"
        var fin = ""
        fun finOk(t: String) = FIN.matches(t) && t.count { it.isDigit() } >= 4 && t.count { it.isLetter() } >= 4 && !t.contains("ZULASSUNG")
        loop@ for (l in up) {
            val toks = l.split(Regex("""\s+""")).filter { it.isNotEmpty() }
            for (t in toks) if (finOk(t)) { fin = t; break@loop }
            for (i in 0 until toks.size - 1) { val t = toks[i] + toks[i + 1]; if (finOk(t)) { fin = t; break@loop } }
        }

        // Notfalls ein um ein Zeichen verlesenes Token (16 Zeichen) nehmen, der Nutzer prüft das Ergebnis ohnehin
        if (fin.isBlank()) loop2@ for (l in up) for (t in l.split(Regex("""\s+"""))) {
            if (t.length == 16 && Regex("""[A-HJ-NPR-Z0-9]{16}""").matches(t) && t.count { it.isDigit() } >= 4 && t.count { it.isLetter() } >= 4 && t.startsWith("W")) { fin = t; break@loop2 }
        }

        // Erstzulassung: Datum an der Beschriftung, sonst das älteste plausible Datum (die Erstzulassung ist meist das früheste)
        var ez = ""
        for (i in lines.indices) {
            if (lines[i].contains("erstzulassung", true)) {
                val m = DATE.find(lines[i]) ?: lines.getOrNull(i + 1)?.let { DATE.find(it) }
                if (m != null) { ez = "${m.groupValues[1]}.${m.groupValues[2]}.${m.groupValues[3]}"; break }
            }
        }
        var ezIdx = -1
        if (ez.isBlank()) {
            val fiIdx = up.indexOfFirst { fin.isNotBlank() && it.replace(" ", "").contains(fin) }
            data class Cand(val idx: Int, val y: Int, val mo: Int, val d: Int)
            val cs = ArrayList<Cand>()
            for (i in lines.indices) {
                val l = lines[i]
                if (l.contains('*') || Regex("""(?i)zul.{1,2}ssig|emission|\btag\b|ausgewiesen|datum|richtlinie|ausn\b|\bart\b""").containsMatchIn(l)) continue
                for (m in DATE2.findAll(l)) {
                    val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt(); val y = m.groupValues[3].toInt()
                    if (d in 1..31 && mo in 1..12 && y in 1950..2100) cs.add(Cand(i, y, mo, d))
                }
            }
            val pick = if (fiIdx >= 0) cs.minWithOrNull(compareBy({ kotlin.math.abs(it.idx - fiIdx) }, { it.y }, { it.mo }, { it.d }))
                       else cs.minWithOrNull(compareBy({ it.y }, { it.mo }, { it.d }))
            if (pick != null) { ez = "%02d.%02d.%04d".format(pick.d, pick.mo, pick.y); ezIdx = pick.idx }
        }
        // HSN neben dem Datum der Erstzulassung (Feld B steht in einer Zeile mit 2.1 und 2.2)
        var hsn = ""; var tsn = ""
        if (ezIdx >= 0) {
            for (dlt in listOf(1, -1, 2, -2, 3, -3)) {
                val l = up.getOrNull(ezIdx + dlt) ?: continue
                if (DATE.containsMatchIn(l)) continue
                val m = Regex("""(?<![A-Z0-9.,/])(\d{4})(?!\d)(?![.,/]\d)\s?([A-Z]{3})?""").find(l.replace(Regex("""\b[A-Z]\b"""), " ")) ?: continue
                if (m.groupValues[1].startsWith("19") || m.groupValues[1].startsWith("20") && dlt < -2) continue
                hsn = m.groupValues[1]
                m.groupValues[2].takeIf { it.length == 3 && it.toSet().size > 1 }?.let { tsn = it }
                break
            }
        }

        // HSN (Feld 2.1, 4 Stellen) und TSN (Feld 2.2, 3 Zeichen, evtl. mit Prüfziffer)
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
        if (hsn.isBlank()) for (l in up) {
            val dm = DATE.find(l) ?: continue
            val toks = l.substring(dm.range.last + 1).split(Regex("""[\s*]+""")).filter { it.isNotEmpty() && it !in setOf("21", "2.1", "22", "2.2", "2,1", "2,2") }
            val h = toks.firstOrNull() ?: continue
            if (Regex("""\d{4}""").matches(h)) {
                hsn = h
                if (tsn.isBlank()) toks.getOrNull(1)?.let { t -> if (Regex("""[A-Z0-9]{3}""").matches(t) && t.any { c -> c.isLetter() } && !t.all { c -> c == '0' }) tsn = t }
                break
            }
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
        val HUX = Regex("""(?<![\d.])(0[1-9]|1[0-2])\s?[./]?\s?(20\d{2})(?!\d)""")
        for (i in lines.indices) {
            if (Regex("""(?i)n.{1,3}chste\s*hu|\bHU\b|monat\s*und\s*jahr|chste""").containsMatchIn(lines[i])) {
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
                    if (b1 in setOf("M", "N", "L", "O", "T") && n1.length == 1 && n1[0] in '1'..'3') continue
                    if (a1.length + b1.length + n1.length < 4 || a1 in BAD || b1 in BAD || n1.startsWith("0")) continue
                    if (lineHasDate && labelIdx.none { kotlin.math.abs(it - i) <= 3 }) continue
                    val rest = src.replace(m.value, " ").trim().length
                    var score = 1
                    val near = labelIdx.minOfOrNull { kotlin.math.abs(it - i) } ?: 99
                    if (near == 0) score += 8 else if (near <= 3) score += 10 - near
                    if (rest <= 3) score += 4 else if (rest <= 12) score += 1
                    if (m.range.first == 0) score += 1
                    score += minOf(n1.length, 3)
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
        // Kennzeichen ohne Leerzeichen/Bindestrich ("CLPCQ17"): Ortskürzel aus der Liste abtrennen
        run {
            val ns = Regex("""^([A-ZÄÖÜ]{2,6})(\d{1,4})([EH])?$""")
            for (i in lines.indices) {
                if (lines[i].contains('/')) continue
                for (tok in lines[i].uppercase().split(Regex("""[^A-ZÄÖÜ0-9]+"""))) {
                    val m = ns.find(tok) ?: continue
                    val letters = m.groupValues[1]; val n = m.groupValues[2]
                    if (n.startsWith("0") || tok == fin) continue
                    for (pl in 3 downTo 1) {
                        if (letters.length - pl !in 1..2) continue
                        val a = letters.substring(0, pl); val b = letters.substring(pl)
                        if (a in CODES && a !in BAD && b !in BAD) {
                            val near = labelIdx.minOfOrNull { kotlin.math.abs(it - i) } ?: 99
                            offer("$a-$b $n${m.groupValues[3]}", 14 + (if (near <= 3) 6 else 0) + (if (i < 3) -4 else 0))
                            break
                        }
                    }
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
        var make = ""; var model = ""
        run {
            val fi = up.indexOfFirst { fin.isNotBlank() && it.replace(" ", "").contains(fin) }
            if (fi < 0) return@run
            fun nm(sx: String): String {
                val toks = sx.split(" ").filter { it.isNotEmpty() }.dropWhile { it.length <= 2 }
                val t = clean(toks.joinToString(" "))
                return if (t.count { it.isLetter() } >= 4 && t.none { it.isDigit() } && !STOP.containsMatchIn(t) && !t.contains("identifizierung", true) && !t.contains("(")) t else ""
            }
            var mi = -1
            for (d in listOf(1, 2, 3, -1, -2)) { val c = lines.getOrNull(fi + d)?.let { nm(it) } ?: ""; if (c.isNotBlank()) { make = c.substringBefore(","); mi = fi + d; break } }
            if (mi < 0) return@run
            val key = make.uppercase().take(5)
            for (k in mi + 1 until minOf(mi + 40, lines.size)) {
                val sx = up[k]
                if ((sx.startsWith(key) && lines[k] != lines[mi]) || Regex("""\([A-Z]\)\s*$""").containsMatchIn(sx)) {
                    var j = k - 1
                    while (j > mi && lines[j].count { it.isLetter() } < 2) j--
                    if (j > mi && lines[j].none { it.isDigit() && false } ) {
                        val cand = clean(lines[j].split(" ").dropWhile { it.length <= 2 && it.first().isLowerCase() }.joinToString(" "))
                        if (cand.isNotBlank() && !cand.equals(make, true) && !(Regex("""^[A-Z0-9]{8,}$""").matches(cand.uppercase()) && cand.any { it.isDigit() })) model = cand
                    }
                    break
                }
            }
        }
        if (make.isBlank()) make = after(MAKE_LABEL)
        if (model.isBlank()) model = after(MODEL_LABEL)
        if (fin.isNotBlank() && make.isBlank()) {
            // Ohne lesbare Beschriftung: nach der FIN folgen D.1 Hersteller, D.2 Typ/Variante/Version, D.3 Handelsbezeichnung, dann Feld 2 (Kurzbezeichnung)
            val fi = up.indexOfFirst { it.replace(" ", "").contains(fin) }
            if (fi >= 0) {
                val seq = lines.drop(fi + 1).take(10).map { clean(it.replace(Regex("""^(?i)(D\s?[.,]?\s?[123]|E)\b\s*[:.\-]?"""), "").replace(Regex("""(\s+\d{1,4})+$"""), "")) }
                    .filter { it.count { c -> c.isLetter() } >= 2 }
                if (make.isBlank()) seq.firstOrNull { !STOP.containsMatchIn(it) && it.none { c -> c.isDigit() } }?.let { make = it }
                if (model.isBlank()) {
                    val mk = make.substringBefore(",").take(6).uppercase()
                    val stop = seq.indexOfFirst { it.uppercase().startsWith(mk) && it != make && make.isNotBlank() }.let { if (it < 0) seq.size else it }
                    seq.take(stop).drop(1).lastOrNull { w -> w.none { c -> c.isDigit() } && w.length in 2..24 && !STOP.containsMatchIn(w) && !w.contains("identifizierung", true) }?.let { model = it }
                }
            }
        }
        make = make.substringBefore(",").trim()
        var code = ""
        for (i in lines.indices) if (Regex("""(?i)\bD\s?[.,]?\s?1\b""").containsMatchIn(lines[i])) {
            val nxt = lines.drop(i + 1).take(2).map { clean(it.replace(Regex("""^(?i)D\s?[.,]?\s?2\b\s*[:.\-]?"""), "")) }
            code = nxt.firstOrNull { it.length in 2..4 && it.any { c -> c.isDigit() } && it.any { c -> c.isLetter() } && it.none { c -> c == ' ' } && !STOP.containsMatchIn(it) && it.any { c -> c.isLetterOrDigit() } && !it.equals(model, true) }.orEmpty()
            break
        }
        val full = (listOf(make, model).filter { it.isNotBlank() }.joinToString(" ") + (if (code.isNotBlank() && make.isNotBlank()) " ($code)" else "")).take(60)

        return VehicleData(plate = plate, fin = fin, ez = ez, make = full, plates = plates, hsn = hsn, tsn = tsn, holder = holder(lines) ?: holderLoose(lines, plate, full), hu = hu)
    }

    private val AUTH = Regex("""(?i)landkreis|landratsamt|stadt\b|gemeinde|zulassung|straßenverkehr|bürgerservice|behörde|amt\b|kfz-|kreis|regierung|polizei|tüv|dekra|prüf""")
    private val LABELC = Regex("""(?i)^\s*(?:C\.?\s?1\.?\s?[123]?|C\.?\s?2\.?\s?[123]?)\s*[:.\-]?\s*""")
    private val COMPANY = Regex("""(?i)gmbh|\bkg\b|\bug\b|\bag\b|e\.\s?k|gbr|\bohg\b|\bse\b|\bco\b|verein|stiftung|firma""")
    private val CLEANLABEL = Regex("""(?i)^(name|vornamen?(?:\s*\(n\))?|anschrift|halter|name oder firmenname|c\.?\s?1\.?\s?[123])\b[:.\- ]*""")

    /** Fahrzeughalter (Name, Anschrift) von Seite 1: Zeile mit PLZ + Ort, davor Straße, davor der Name. */
    fun holder(lines: List<String>): Party? {
        val zipRx = Regex("""^(?:D[- ]?)?(\d{5})\s*([A-Za-zÄÖÜäöüß][A-Za-zÄÖÜäöüß .\-/()]{1,40})$""")
        val labelish = Regex("""(?i)(name|firmen|vorn|ansch|c\.?\s?1\.?\s?[123]|c1:|ci\s|nr\.?$|halter)""")
        for (i in lines.indices) {
            val l = lines[i].replace(LABELC, "").trim()
            val m = zipRx.find(l) ?: continue
            if (i < 2) continue
            if ((maxOf(0, i - 4)..i).any { AUTH.containsMatchIn(lines[it]) }) continue
            // Straße: nächste Zeile darüber mit Buchstaben und Hausnummer (Beschriftungszeilen überspringen)
            var si = i - 1
            while (si >= 0 && labelish.containsMatchIn(lines[si]) && !Regex("""\d""").containsMatchIn(lines[si].replace(Regex("""(?i)c\.?\s?1[.:]?\s?\d"""), ""))) si--
            if (si < 1) continue
            var street = lines[si].replace(LABELC, "").replace(CLEANLABEL, "").trim()
            street = street.replace(Regex("""(\p{L}\.?)(\d)"""), "$1 $2")
            if (!Regex("""\p{L}.*\d""").containsMatchIn(street) || street.length < 4) continue
            val names = ArrayList<String>()
            var k = si - 1
            while (k >= 0 && names.size < 2 && si - k <= 10) {
                val raw = lines[k]
                if (labelish.containsMatchIn(raw) && raw.count { it.isLetter() } < 24 && !Regex("""^[A-ZÄÖÜa-zäöüß\- ]{3,30}$""").matches(raw)) { k--; continue }
                val t = raw.replace(LABELC, "").replace(CLEANLABEL, "").trim()
                if (t.count { it.isLetter() } < 3) { k--; continue }
                if (t.any { it.isDigit() } || AUTH.containsMatchIn(t) || t.contains("Zulassungsbescheinigung", true)) break
                if (labelish.containsMatchIn(t)) { k--; continue }
                names.add(0, t); k--
            }
            if (names.isEmpty()) continue
            fun tc(w: String) = if (w == w.uppercase()) w.lowercase().split(" ").joinToString(" ") { x -> x.split("-").joinToString("-") { y -> y.replaceFirstChar { c -> c.uppercase() } } } else w
            val name = if (names.size == 2 && !COMPANY.containsMatchIn(names.joinToString(" "))) tc(names[1]) + " " + tc(names[0]) else names.joinToString(" ") { tc(it) }
            return Party(name = name, street = tc(street.replace(Regex("""\s+"""), " ")), zip = m.groupValues[1], city = tc(m.groupValues[2].trim()))
        }
        return null
    }

    private fun tcase(w: String) = if (w == w.uppercase()) w.lowercase().split(" ").joinToString(" ") { x -> x.split("-").joinToString("-") { y -> y.replaceFirstChar { c -> c.uppercase() } } } else w

    /** Halter unabhängig von der Reihenfolge: PLZ+Ort, Straße mit Hausnummer und Namen anhand ihrer Form und der Nähe zu den Beschriftungen. */
    private fun holderLoose(lines: List<String>, plate: String, vehicle: String): Party? {
        val cityRx = Regex("""^\p{L}[\p{L} .\-]{2,30}$""")
        var zi = -1; var zip = ""; var city = ""
        for (i in lines.indices) {
            val l = lines[i].replace(LABELC, "").trim()
            if ((maxOf(0, i - 4)..i).any { AUTH.containsMatchIn(lines[it]) }) continue
            Regex("""^(?:D[- ]?)?(\d{5})\s+(\p{L}[\p{L} .\-]{2,30})$""").find(l)?.let { zip = it.groupValues[1]; city = it.groupValues[2]; zi = i }
            if (zi < 0 && Regex("""^\d{5}$""").matches(l)) {
                val c = listOf(i + 1, i - 1).firstOrNull { k -> lines.getOrNull(k)?.let { cityRx.matches(it.trim()) } == true }
                if (c != null) { zip = l; city = lines[c].trim(); zi = i }
            }
            if (zi >= 0) break
        }
        if (zi < 0) return null
        val pl = plate.filter { it.isLetterOrDigit() }.uppercase()
        val streetRx = Regex("""^\p{L}[\p{L} .\-]{2,}\s\d{1,4}\s?[a-zA-Z]?$""")
        val si = lines.indices.filter { i -> streetRx.matches(lines[i]) && lines[i].count { it.isLetter() } >= 4 && lines[i].filter { it.isLetterOrDigit() }.uppercase() != pl }
            .minByOrNull { kotlin.math.abs(it - zi) } ?: return null
        val street = lines[si].replace(Regex("""\s+"""), " ")
        val bad = setOf("limousine", "diesel", "benzin", "schwarz", "deutschland", "bundesrepublik", "gemeinschaft", "europäische", "europaische", "europäishe", "fahrzeugschein", "teil", "zulassungsbescheinigung", "datum", "kombi", "stufenheck", "gelb", "weiß", "weiss", "blau", "rot", "grau", "silber", "grün", "braun")
        val labelRx = Regex("""(?i)name|firmen|vorn|vama|vonam|ansch|oder|monat|jahr|nächste|nãdh|\bHU\b|datum|fahrz|kennz|\bOT\b""")
        val vehLow = vehicle.lowercase()
        val nameRx = Regex("""^\p{Lu}[\p{L}'\-]+(\s\p{Lu}[\p{L}'\-]+){0,2}$""")
        val cands = lines.indices.filter { i ->
            val t = lines[i].trim()
            nameRx.matches(t) && t != t.uppercase() && t.count { it.isLetter() } >= 3 && !labelRx.containsMatchIn(t) &&
                t.lowercase() !in bad && t.split(" ").none { it.lowercase() in bad } && !city.equals(t, true) && !vehLow.contains(t.lowercase()) &&
                !AUTH.containsMatchIn(t) && t.length <= 30
        }
        if (cands.isEmpty()) return null
        val labName = lines.indexOfFirst { Regex("""(?i)name\s*oder|firmenn""").containsMatchIn(it) }
        val labVor = lines.indexOfFirst { Regex("""(?i)vorn|vama|vonam""").containsMatchIn(it) }
        fun nearest(to: Int, not: Set<Int>) = cands.filter { it !in not }.minByOrNull { kotlin.math.abs(it - to) }
        val sur: Int?; val giv: Int?
        if (labName >= 0 && labVor >= 0) { sur = nearest(labName, emptySet()); giv = nearest(labVor, setOfNotNull(sur)) }
        else { sur = nearest(si, emptySet()); giv = nearest(si, setOfNotNull(sur)) }
        if (sur == null) return null
        val sn = lines[sur].trim(); val gn = giv?.let { lines[it].trim() }
        // Ein einzelnes Wort ist der Nachname, ein Name mit zwei Wörtern der Vorname
        val name = when {
            gn == null -> tcase(sn)
            COMPANY.containsMatchIn("$sn $gn") -> tcase(sn) + " " + tcase(gn)
            sn.contains(" ") && !gn.contains(" ") -> tcase(sn) + " " + tcase(gn)
            else -> tcase(gn) + " " + tcase(sn)
        }
        return Party(name = name, street = tcase(street), zip = zip, city = tcase(city.trim()))
    }

    fun count(v: VehicleData): Int = listOf(v.plate, v.fin, v.ez, v.make, v.hsn, v.tsn, v.hu).count { it.isNotBlank() } + (if (v.holder != null) 1 else 0)
}
