package de.autoknigge.erechnung

/**
 * Liest Firmendaten (Name, Anschrift, Steuer- und Bankdaten) aus dem erkannten Text eines Briefbogens, einer Rechnung
 * oder einer Visitenkarte. Reiner Kotlin-Code ohne Android-Klassen. Es werden nur Felder gefüllt, die sicher erkannt wurden.
 */
object LetterParser {

    private val LEGAL = Regex(
        """(?i)\b(GmbH(?:\s*&\s*Co\.?\s*KG)?|UG(?:\s*\(haftungsbeschränkt\))?|e\.\s?K\.|e\.\s?Kfm\.|e\.\s?Kfr\.|KG|OHG|GbR|AG|eG|SE|PartG(?:\s*mbB)?|mbB|Ltd\.?|GmbH\s*&\s*Co|a\.\s?G\.|VVaG)(?![\p{L}])"""
    )
    private val EMAIL = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val ZIP_CITY = Regex("""(?:(?:D|DE|A|AT|CH)\s?[-–]\s?)?\b(\d{4,5})\s+([A-ZÄÖÜ][\p{L}.\-]*(?:[ \-/][\p{L}.\-/()]+){0,4})""")
    private val STREET_WORD = Regex(
        """(?i)(?:str\.|straße|strasse|weg|platz|allee|gasse|ring|damm|ufer|chaussee|steig|pfad|hof|markt|berg|anger|zeile|park|stieg|kai|brücke|winkel|graben|tor)\s*\d{1,4}\s?[A-Za-z]?(?:\s?[-/]\s?\d{1,4}\s?[A-Za-z]?)?$"""
    )
    private val STREET_GENERIC = Regex("""^[A-ZÄÖÜ][\p{L}.\-]*(?:\s[\p{L}.\-]+){0,4}\s\d{1,4}\s?[A-Za-z]?(?:\s?[-/]\s?\d{1,4})?$""")
    private val PHONE_LABEL = Regex("""(?i)\b(?:Tel(?:efon)?|Fon|Phone|Mobil|Handy|Mob)\.?\s*(?:[:/])?\s*(\+?[\d(][\d\s()/.\-]{5,22}\d)""")
    private val PHONE_PLAIN = Regex("""(?<![\d.])(\+49[\d\s()/\-]{7,18}\d|0\d{2,5}[\s/\-]\d[\d\s/\-]{4,14}\d)""")
    private val TAXNO = Regex("""(?i)(?:Steuer\s?[-.]?\s?(?:Nr|nummer)\.?|St\.?\s?[-.]?\s?Nr\.?|StNr\.?)\s*[:.]?\s*(\d{2,3}\s?/\s?\d{3}\s?/\s?\d{4,5}|\d{10,13})""")
    private val USTID_DE = Regex("""(?<![A-Za-z0-9])DE\s?(\d{3})\s?(\d{3})\s?(\d{3})(?![0-9])""")
    private val USTID_AT = Regex("""(?<![A-Za-z0-9])ATU\s?(\d{8})(?![0-9])""")
    private val BIC = Regex("""(?i:BIC|SWIFT)[\s:./\-]*([A-Z]{6}[A-Z0-9]{2}(?:[A-Z0-9]{3})?)(?![A-Za-z0-9])""")
    private val BANKWORD = Regex("""(?i)\b(bank|sparkasse|volksbank|raiffeisen|postbank|commerzbank|sparda|targobank|n26|ing[- ]diba|santander|hypovereinsbank|kreissparkasse|genobank|kreditinstitut)\b""")
    private val CONTACT = Regex(
        """(?i)(?:Inhaber(?:in)?|Inh\.|Geschäftsführer(?:in)?|Geschäftsführung|GF|Ansprechpartner(?:in)?|Vertreten durch)[ \t]*[:\-]?[ \t]*((?:Dr\.|Prof\.|Dipl\.-[A-Za-z]+\.?)?\s*[A-ZÄÖÜ][\p{L}.\-]+(?:[ \t]+[A-ZÄÖÜ][\p{L}.\-]+){1,3})"""
    )

    private val IBAN_LEN = mapOf(
        "DE" to 22, "AT" to 20, "CH" to 21, "LI" to 21, "NL" to 18, "BE" to 16, "LU" to 20, "FR" to 27, "IT" to 27,
        "ES" to 24, "PT" to 25, "PL" to 28, "CZ" to 24, "DK" to 18, "SE" to 24, "FI" to 18, "IE" to 22, "GB" to 22, "HU" to 28
    )

    private fun ibanOk(s: String): Boolean {
        if (s.length < 15) return false
        val r = s.substring(4) + s.substring(0, 4)
        var rem = 0
        for (c in r) {
            val v = if (c.isDigit()) c - '0' else if (c in 'A'..'Z') c - 'A' + 10 else return false
            rem = if (v < 10) (rem * 10 + v) % 97 else (rem * 100 + v) % 97
        }
        return rem == 1
    }

    private fun scanIban(seg: String, base: Int): Pair<String, IntRange>? {
        val chars = StringBuilder(); val pos = ArrayList<Int>()
        seg.forEachIndexed { i, ch -> val u = ch.uppercaseChar(); if (u.code < 128 && u.isLetterOrDigit()) { chars.append(u); pos.add(base + i) } }
        val s = chars.toString()
        for (i in 0 until s.length - 14) {
            if (!(s[i] in 'A'..'Z' && s[i + 1] in 'A'..'Z' && s[i + 2].isDigit() && s[i + 3].isDigit())) continue
            val len = IBAN_LEN[s.substring(i, i + 2)] ?: continue
            if (i + len > s.length) continue
            val cand = s.substring(i, i + len)
            if (ibanOk(cand)) return cand to (pos[i]..pos[i + len - 1])
        }
        return null
    }

    /** Findet die erste gültige IBAN (Länge und Prüfsumme müssen stimmen) und den Textbereich, den sie belegt. */
    fun findIban(text: String): Pair<String, IntRange>? {
        var off = 0
        val segs = text.split("\n").map { val o = off; off += it.length + 1; o to it }
        // zuerst Zeilen mit dem Wort IBAN (nur der Teil dahinter), dann alle Zeilen
        for ((o, l) in segs) {
            val k = l.indexOf("iban", ignoreCase = true)
            if (k >= 0) scanIban(l.substring(k + 4), o + k + 4)?.let { return it }
        }
        for ((o, l) in segs) scanIban(l, o)?.let { return it }
        return null
    }

    private fun cleanLine(s: String) = s.replace('\u00A0', ' ').replace(Regex("""\s+"""), " ").trim()

    private fun isStreet(s: String): Boolean {
        val t = s.trim().trimEnd(',', ';', '.').trim()
        if (t.length < 4 || t.length > 45) return false
        if (t.contains('@') || t.contains("www", true)) return false
        return STREET_WORD.containsMatchIn(t) || STREET_GENERIC.matches(t)
    }

    private val TITLE = Regex("""(?i)(leiter(in)?|beauftragte[rn]?|geschäftsführ\w*|inhaber(in)?|berater(in)?|manager(in)?|sachbearbeit\w*|vertrieb\w*|verkäufer(in)?|verkauf\w*|direktor(in)?|meister(in)?|techniker(in)?|assistent(in)?|referent(in)?|vorstand|prokurist(in)?|außendienst\w*|disponent(in)?|einkäufer(in)?|ingenieur(in)?|architekt(in)?|projekt\w*|mitarbeiter(in)?|kundenbetreu\w*|abteilung\w*|produktion\w*|bereichs\w*|regulier\w*|gebietsleit\w*|fachberater\w*|werkstatt\w*)""")
    private val SLOGAN = Regex("""(?i)^(ihr|ihre|ihr\s+partner|wir\s|seit\s\d{4}|partner$)""")
    private val LABELS_CUT = Regex("""(?i)\s+(tel\.?|telefon|fon|fax|telefax|direkt|mobil|handy|e-?mail|www\.?)(?![\p{L}]).*$""")

    /** Alles-Großbuchstaben-Zeilen (Visitenkarten) hübscher schreiben: "JOH. MEYER" -> "Joh. Meyer". */
    private fun nice(s: String): String {
        if (s.any { it.isLowerCase() } || s.count { it.isLetter() } < 4) return s
        val special = mapOf("GMBH" to "GmbH", "MBH" to "mbH", "KG" to "KG", "AG" to "AG", "OHG" to "OHG", "UG" to "UG", "GBR" to "GbR", "SE" to "SE", "EG" to "eG")
        return s.split(" ").joinToString(" ") { w ->
            val key = w.trim(',', '.', '(', ')')
            special[key] ?: w.lowercase().replaceFirstChar { it.uppercase() }.let { x -> x.replace(Regex("""(?<=[-])\p{Ll}""")) { m -> m.value.uppercase() } }
        }
    }

    private fun looksLikePerson(l: String): Boolean {
        val t = l.trim().replace(Regex("""^(Dr\.|Prof\.|Dipl\.-\w+\.?|Herr|Frau)\s+"""), "")
        val w = t.split(" ").filter { it.isNotBlank() }
        if (w.size !in 2..4 || l.any { it.isDigit() } || l.contains('@')) return false
        if (!w.all { it.length >= 2 && it[0].isUpperCase() && it.all { c -> c.isLetter() || c == '-' || c == '.' } }) return false
        return !LEGAL.containsMatchIn(l) && !TITLE.containsMatchIn(l)
    }

    private fun domainTokens(text: String): List<String> {
        val doms = ArrayList<String>()
        EMAIL.findAll(text).forEach { doms += it.value.substringAfter('@') }
        Regex("""(?i)(?:www\.)([a-z0-9.\-]+)""").findAll(text).forEach { doms += it.groupValues[1] }
        val generic = setOf("www", "mail", "info", "net", "com", "de", "org", "eu", "gmbh", "web", "email", "gmx", "web", "t-online", "online", "gmail", "yahoo", "outlook", "hotmail")
        val out = LinkedHashSet<String>()
        for (d in doms) d.lowercase().split('.', '-').forEach { if (it.length >= 4 && it !in generic && it.all { c -> c.isLetter() }) out += it }
        return out.toList()
    }

    /** "Holzgroßhandel Görlitzer Str. 8-10" -> "Görlitzer Str. 8-10" (Spalten einer Visitenkarte werden oft zu einer Zeile gelesen). */
    private fun streetOf(line: String): String? {
        val m = STREET_WORD.find(line) ?: return null
        var i = m.range.first
        val start = i
        while (i > 0 && (line[i - 1].isLetter() || line[i - 1] == '-')) i--
        if (i == start && i > 0 && line[i - 1] == ' ') {
            var j = i - 1
            while (j > 0 && (line[j - 1].isLetter() || line[j - 1] == '-' || line[j - 1] == '.')) j--
            i = j
        }
        val st = line.substring(i, m.range.last + 1).trim()
        return if (st.length in 4..45) st else null
    }

    /** Telefonnummern ohne Klammern, Schrägstriche und Bindestriche, dafür Leerzeichen. */
    fun phoneClean(s: String): String = s.replace(Regex("""[()/\-–]"""), " ").replace(Regex("""\s+"""), " ").trim()

    fun parse(raw: String): Party {
        val lines = raw.lines().map { cleanLine(it) }.filter { it.isNotBlank() }
        var text = lines.joinToString("\n")

        // IBAN zuerst (und aus dem Text herausnehmen, damit sie nicht als USt-IdNr. o. Ä. gelesen wird)
        val iban = findIban(text)
        val noIban = if (iban != null) text.replaceRange(iban.second, " ".repeat(iban.second.count())) else text

        val bic = BIC.find(noIban)?.groupValues?.get(1) ?: ""
        val email = EMAIL.find(text)?.value?.trimEnd('.') ?: ""

        var vat = USTID_DE.find(noIban)?.let { "DE" + it.groupValues[1] + it.groupValues[2] + it.groupValues[3] }
            ?: USTID_AT.find(noIban)?.let { "ATU" + it.groupValues[1] } ?: ""
        val taxNo = if (vat.isNotBlank()) "" else TAXNO.find(noIban)?.groupValues?.get(1)?.replace(Regex("""\s+"""), "") ?: ""
        if (vat.isBlank() && taxNo.isBlank()) vat = ""

        // Telefon: mit Beschriftung, sonst frei erkannte Nummer (Fax-Zeilen auslassen)
        var phone = ""
        for (l in lines) {
            if (l.contains("fax", true) && !Regex("""(?i)tel|fon|phone""").containsMatchIn(l)) continue
            val m = PHONE_LABEL.find(l)
            if (m != null) { phone = cleanLine(m.groupValues[1]); break }
        }
        if (phone.isBlank()) for (l in lines) {
            if (l.contains("fax", true) || l.contains("iban", true) || iban != null && l.replace(" ", "").contains(iban.first)) continue
            if (l.contains('@') && !Regex("""(?i)tel|fon""").containsMatchIn(l)) continue
            val m = PHONE_PLAIN.find(l)
            if (m != null && m.groupValues[1].count { it.isDigit() } >= 7) { phone = cleanLine(m.groupValues[1]); break }
        }

        // Mobil und Festnetz trennen: Beschriftung (Mobil/Handy) oder Vorwahl 015x/016x/017x
        fun isMob(n: String): Boolean {
            var d = n.filter { it.isDigit() || it == '+' }
            if (d.startsWith("+49")) d = "0" + d.substring(3) else if (d.startsWith("0049")) d = "0" + d.substring(4)
            return d.startsWith("015") || d.startsWith("016") || d.startsWith("017")
        }
        var landline = ""; var mobile = ""
        for (l in lines) {
            if (l.contains("fax", true) && !Regex("""(?i)tel|fon|phone|mobil|handy""").containsMatchIn(l)) continue
            if (iban != null && l.replace(" ", "").contains(iban.first)) continue
            val found = ArrayList<Pair<String, Boolean>>()
            for (m in Regex("""(?i)\b(Tel(?:efon)?|Fon|Phone|Mobil|Handy|Mob)\.?\s*(?:[:/])?\s*(\+?[\d(][\d\s()/.\-]{5,22}\d)""").findAll(l)) {
                val num = cleanLine(m.groupValues[2]); if (num.count { it.isDigit() } >= 6) found.add(num to (m.groupValues[1].lowercase().let { it.startsWith("mob") || it == "handy" } || isMob(num)))
            }
            if (found.isEmpty() && !(l.contains('@') && !Regex("""(?i)tel|fon|mobil|handy""").containsMatchIn(l))) {
                for (m in PHONE_PLAIN.findAll(l)) { val num = cleanLine(m.groupValues[1]); if (num.count { it.isDigit() } >= 7) found.add(num to isMob(num)) }
            }
            for ((num, mob) in found) { if (mob) { if (mobile.isBlank()) mobile = num } else if (landline.isBlank()) landline = num }
        }
        if (landline.isNotBlank()) phone = landline
        else if (phone.isNotBlank() && isMob(phone)) { if (mobile.isBlank()) mobile = phone; phone = "" }

        // Anschrift: Zeile mit PLZ + Ort suchen (nicht in Bank-, Steuer- oder Telefonzeilen)
        var street = ""; var zip = ""; var city = ""; var country = "DE"
        var addrLine = -1
        var nameFromSender = ""
        val bad = Regex("""(?i)\b(iban|bic|swift|steuer\w*|ust|ust-?id\w*|konto\w*|blz|tel|tel\.|telefon|fax|fon|hrb|hra|amtsgericht|registergericht|bankleitzahl|seite|rechnung|datum|nr\.?)(?![\p{L}])""")
        for ((idx, l) in lines.withIndex()) {
            val segs = l.split(Regex("""\s*[·|•]\s*|\s+[–-]\s+|,\s*""")).map { it.replace(LABELS_CUT, "").trim() }.filter { it.isNotBlank() }
            val zi = segs.indexOfFirst { ZIP_CITY.containsMatchIn(it) && !bad.containsMatchIn(it) && it.length < 45 }
            if (zi < 0) {
                // PLZ und Ort evtl. in einem Segment mit der Straße ("Hauptstr. 1 12345 Ort")
                continue
            }
            val m = ZIP_CITY.find(segs[zi])!!
            // Straße im selben Segment (vor der PLZ), in einem Segment davor oder in der Zeile darüber
            val before = segs[zi].substring(0, m.range.first).trim().trimEnd(',')
            var st = when {
                isStreet(before) -> before
                zi > 0 && isStreet(segs[zi - 1]) -> segs[zi - 1]
                idx > 0 && isStreet(lines[idx - 1]) -> streetOf(lines[idx - 1])?.takeIf { it.length < lines[idx - 1].length } ?: lines[idx - 1]
                idx > 0 && streetOf(lines[idx - 1]) != null -> streetOf(lines[idx - 1])!!
                else -> ""
            }
            zip = m.groupValues[1]; city = nice(m.groupValues[2].trim().trimEnd('.', ','))
            street = nice(st.trim().trimEnd(',', ';'))
            addrLine = idx
            // Absenderzeile (Name · Straße · PLZ Ort): Name steht davor
            if (segs.size >= 3 && zi >= 2 && isStreet(segs[zi - 1])) nameFromSender = segs[0]
            else if (segs.size >= 2 && zi >= 1 && isStreet(before.ifBlank { segs[zi - 1] }) && zi >= 2) nameFromSender = segs[0]
            break
        }
        val whole = text.lowercase()
        if (Regex("""\b(österreich|austria)\b""").containsMatchIn(whole) || vat.startsWith("AT")) country = "AT"
        else if (Regex("""\b(schweiz|switzerland|suisse)\b""").containsMatchIn(whole)) country = "CH"
        else if (iban != null && iban.first.take(2) != "DE" && iban.first.take(2) in listOf("AT", "CH", "NL", "BE", "LU", "FR", "IT", "ES", "PL", "DK")) country = if (zip.isBlank()) iban.first.take(2) else country
        if (zip.length == 4 && country == "DE") country = "AT"

        // Name: Absenderzeile > Zeile mit Rechtsform (bevorzugt im oberen Bereich) > erste sinnvolle Zeile
        fun nameOk(l: String) =
            l.length in 3..70 && l.count { it.isLetter() } >= 3 && !l.contains('@') && !bad.containsMatchIn(l) && !ZIP_CITY.containsMatchIn(l) &&
                !isStreet(l) && !Regex("""(?i)^(www\.|http)""").containsMatchIn(l) && !Regex("""\d{5,}""").containsMatchIn(l)
        fun cutName(l: String): String {
            var n = l.split(Regex("""\s*[·|•]\s*|,\s*""")).first().trim()
            n = n.replace(Regex("""(?i)\s+(inh\.|inhaber(in)?)\b.*$"""), "").trim()
            return n.trimEnd('-', '–', ',', '.').trim().let { if (it.endsWith("e.K")) "$it." else it }
        }
        var name = ""
        // Visitenkarte: Ansprechpartner (Name über oder unter der Funktion) und Firma (Zeile, die zur Web-/Mail-Adresse passt)
        var cardPerson = ""
        val cardMode = lines.size <= 24 && iban == null && vat.isBlank() && taxNo.isBlank()
        val skipIdx = HashSet<Int>()
        if (cardMode) {
            val ti = lines.indexOfFirst { it.length <= 45 && TITLE.containsMatchIn(it) && !it.contains('@') && !it.any { c -> c.isDigit() } && !isStreet(it) }
            if (ti >= 0) {
                val cands = listOf(ti - 1, ti + 1).filter { it in lines.indices && looksLikePerson(lines[it]) }
                if (cands.isNotEmpty()) { cardPerson = nice(lines[cands.first()]); skipIdx += cands.first(); skipIdx += ti }
            }
            if (cardPerson.isBlank()) {
                val pi = lines.indexOfFirst { looksLikePerson(it) && !LEGAL.containsMatchIn(it) }
                if (pi >= 0 && lines.size <= 14) { cardPerson = nice(lines[pi]); skipIdx += pi }
            }
            val toks = domainTokens(text)
            if (toks.isNotEmpty()) {
                var best = -1; var bestScore = 0
                for ((i, l) in lines.withIndex()) {
                    if (i in skipIdx || !nameOk(l) || SLOGAN.containsMatchIn(l) || TITLE.containsMatchIn(l) || l.contains("www", true)) continue
                    val low = l.lowercase().replace(Regex("""[^\p{L}]"""), "")
                    val sc = toks.filter { low.contains(it) }.sumOf { it.length }
                    if (sc > bestScore) { bestScore = sc; best = i }
                }
                if (best >= 0) {
                    var n = nice(cutName(lines[best]))
                    val nx = lines.getOrNull(best + 1)
                    if (nx != null && (best + 1) !in skipIdx && nameOk(nx) && nx.length <= 40 && nx.none { it.isDigit() } &&
                        (LEGAL.containsMatchIn(nx) || Regex("""(?i)gesellschaft|versicherung""").containsMatchIn(nx))) n = n + " " + nice(nx)
                    else if (nx != null && nx.trim().matches(LEGAL) ) n = n + " " + nice(nx.trim())
                    name = n.trim()
                }
            }
        }
        if (name.isBlank() && nameFromSender.isNotBlank() && nameOk(nameFromSender)) name = cutName(nameFromSender)
        if (name.isBlank()) {
            val top = lines.take(14)
            val legalLine = top.firstOrNull { LEGAL.containsMatchIn(it) && nameOk(it.split(Regex("""\s*[·|•,]\s*""")).first()) }
                ?: lines.firstOrNull { LEGAL.containsMatchIn(it) && nameOk(it.split(Regex("""\s*[·|•,]\s*""")).first()) }
            if (legalLine != null) name = cutName(legalLine)
        }
        if (name.isBlank()) lines.take(6).firstOrNull { nameOk(it) && !SLOGAN.containsMatchIn(it) && !(cardMode && looksLikePerson(it)) }?.let { name = nice(cutName(it)) }
        // Straße/Ort nicht doppelt im Namen
        if (name.equals(street, true) || name.equals(city, true)) name = ""

        // Ansprechpartner / Inhaber
        var contact = CONTACT.find(text)?.groupValues?.get(1)?.trim() ?: ""
        if (contact.isBlank() && cardPerson.isNotBlank()) contact = cardPerson
        if (contact.isNotBlank() && contact.equals(name, true)) contact = ""
        if (contact.contains(Regex("""(?i)\b(GmbH|UG|KG|AG)\b"""))) contact = ""
        if (contact.isBlank()) {
            val inh = Regex("""(?i)\binh\.?[ \t]+((?:Dr\.[ \t]*)?[A-ZÄÖÜ][\p{L}.\-]+(?:[ \t]+[A-ZÄÖÜ][\p{L}.\-]+){1,3})""").find(text)
            if (inh != null) contact = inh.groupValues[1].trim()
        }

        // Bank
        var bank = ""
        for (l in lines) {
            val m = Regex("""(?i)\bbank(?:verbindung)?\s*[:\-]\s*(.+)""").find(l)
            var cand = (m?.groupValues?.get(1) ?: if (BANKWORD.containsMatchIn(l) && !Regex("""(?i)^(iban|bic)""").containsMatchIn(l)) l else "").trim()
            if (cand.isBlank()) continue
            cand = cand.replace(Regex("""(?i)(iban|bic|swift|konto(nr)?\.?|blz)\b.*$"""), "").replace(Regex("""\b[A-Z]{2}\d{2}[\dA-Z ]{10,}"""), "").trim().trimEnd(',', ';', '|', '·', '-').trim()
            cand = cand.replace(Regex("""(?i)^bank(verbindung)?\s*[:\-]\s*"""), "").trim()
            if (cand.length in 3..45 && cand.count { it.isLetter() } >= 3) { bank = cand; break }
        }

        return Party(
            name = name, contact = contact, street = street, zip = zip, city = city, country = country,
            vatId = vat, taxNo = taxNo, email = email, phone = phoneClean(phone), mobile = phoneClean(mobile),
            iban = iban?.first ?: "", bic = bic, bank = bank
        )
    }

    /** Anzahl der erkannten Felder (für die Rückmeldung an den Nutzer). */
    fun count(p: Party): Int = listOf(p.name, p.contact, p.street, p.zip, p.city, p.vatId, p.taxNo, p.email, p.phone, p.mobile, p.iban, p.bic, p.bank).count { it.isNotBlank() }
}
