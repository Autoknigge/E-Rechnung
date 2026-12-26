package de.autoknigge.erechnung

import java.math.BigDecimal
import java.math.RoundingMode

/** Reiner Kotlin-Kern (ohne Android-Klassen): Datenmodell, Berechnung, XML-Erzeugung nach EN 16931 (CII). */

data class Party(
    val name: String = "",
    val contact: String = "",
    val street: String = "",
    val zip: String = "",
    val city: String = "",
    val country: String = "DE",
    val vatId: String = "",
    val taxNo: String = "",
    val email: String = "",
    val phone: String = "",
    val mobile: String = "",
    val iban: String = "",
    val bic: String = "",
    val bank: String = "",
    /** Nur beim Unternehmen: Zahlungslink, z. B. PayPal.Me (wird gedruckt, wenn PayPal als Zahlart erlaubt ist) */
    val payLink: String = "",
    /** Nur bei Kunden: Leitweg-ID bzw. Käuferreferenz (BT-10) */
    val leitweg: String = "",
    /** Nur bei Kunden: "business" = Unternehmer mit Vorsteuerabzug, "business_nodeduct" = Unternehmer ohne Vorsteuerabzug (z. B. Kleinunternehmer), "consumer" = Verbraucher, "" = nicht festgelegt */
    val kind: String = "",
    /** Nur bei Kunden: eigene Zahlarten (Codes aus PAY_METHODS); leer = Standard des Unternehmens */
    val payMethods: List<String> = emptyList(),
    /** Nur bei Kunden: gespeicherte Fahrzeuge (Kfz-Bereich) */
    val vehicles: List<Vehicle> = emptyList(),
    /** Nur bei Kunden: weitere Bezugsobjekte (Immobilie, Haustier, Pferd, Anlage …) */
    val objs: List<Obj> = emptyList(),
    /** Nur bei Kunden: fester Rabatt auf die Gesamtsumme in % (0 = keiner), wird in neue Belege übernommen */
    val discountPct: Double = 0.0,
    /** Nur bei Kunden: vereinbarter Stundensatz netto (0 = Katalogpreis), gilt für Katalogpositionen in Stunden */
    val hourlyRate: Double = 0.0
)

/** Fahrzeug eines Kunden: Kennzeichen, FIN, Hersteller/Typ, Erstzulassung, HSN/TSN, nächste HU (TÜV). */
data class Vehicle(
    val plate: String = "", val fin: String = "", val make: String = "", val ez: String = "",
    val hsn: String = "", val tsn: String = "", val hu: String = ""
) {
    val label: String get() = listOf(make, plate).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { fin.ifBlank { "Fahrzeug" } }
    fun same(o: Vehicle): Boolean =
        (plate.isNotBlank() && compact(plate) == compact(o.plate)) || (fin.isNotBlank() && fin.equals(o.fin, true))
    private fun compact(s: String) = s.filter { it.isLetterOrDigit() }.uppercase()
}

data class Position(
    val desc: String = "",
    val qty: Double = 1.0,
    /** UN/ECE-Code der Einheit, z. B. C62 = Stück */
    val unit: String = "C62",
    val price: Double = 0.0,
    val vat: Double = 19.0
)

/** Zahlungseingang: Betrag, der überwiesen wurde, und ggf. der Skonto-Abzug, der damit als erledigt gilt. */
data class Payment(val date: String = "", val amount: Double = 0.0, val discount: Double = 0.0)

data class Invoice(
    val id: String = java.util.UUID.randomUUID().toString(),
    val number: String = "",
    /** yyyy-MM-dd */
    val date: String = "",
    val serviceDate: String = "",
    val dueDate: String = "",
    val seller: Party = Party(),
    val buyer: Party = Party(),
    val positions: List<Position> = listOf(Position()),
    val note: String = "",
    /** Kleinunternehmer nach § 19 UStG: keine Umsatzsteuer */
    val kleinunternehmer: Boolean = false,
    val buyerRef: String = "",
    val orderRef: String = "",
    /** Bezug zum Auftrag: Kfz-Kennzeichen (bei Fahrzeugen) bzw. Adresse der Immobilie / des Objekts */
    val plate: String = "",
    /** Fahrzeug: Fahrzeug-Identifikationsnummer, Hersteller/Modell, Erstzulassung */
    val fin: String = "",
    val vehMake: String = "",
    val vehEz: String = "",
    /** Herstellerschlüsselnummer (2.1) und Typschlüsselnummer (2.2) laut Zulassungsbescheinigung */
    /** Nächste Hauptuntersuchung (TÜV), Monat/Jahr von der Rückseite, z. B. 03/2026 */
    val huDate: String = "",
    /** Gewählte Bezugsobjekte dieser Rechnung (Mehrfachauswahl) */
    val objs: List<Obj> = emptyList(),
    val hsn: String = "",
    val tsn: String = "",
    val propertyAddr: String = "",
    val paid: Boolean = false,
    /** Gutschrift (Typ 381) statt Rechnung (380) */
    val credit: Boolean = false,
    /** Bei Gutschrift: Nummer der ursprünglichen Rechnung */
    val refNumber: String = "",
    /** wurde schon als Datei erzeugt/verschickt */
    val exported: Boolean = false,
    /** Angebot statt Rechnung (nur als PDF, keine E-Rechnung). dueDate bedeutet dann „gültig bis“ */
    val offer: Boolean = false,
    /** Quittung (Zahlungsbestätigung, keine Rechnung im Sinne des § 14 UStG), nur als PDF */
    val receipt: Boolean = false,
    /** Rechnung aus einem Angebot: Nummer des Angebots */
    val offerRef: String = "",
    /** Angebot: Nummer der daraus erstellten Rechnung */
    val convertedTo: String = "",
    /** Rabatt auf die Gesamtsumme in Prozent */
    val discountPct: Double = 0.0,
    /** Skonto in Prozent bei Zahlung innerhalb von skontoDays Tagen nach Rechnungsdatum */
    val skontoPct: Double = 0.0,
    val skontoDays: Int = 0,
    val payments: List<Payment> = emptyList(),
    /** eigene Unterschrift aufs Dokument setzen */
    val sign: Boolean = false,
    /** Unterschrift des Kunden (Annahme des Angebots), PNG als Base64 */
    val custSig: String = "",
    val custSigDate: String = "",
    /** Zahlart: transfer = Überweisung, cash = Barzahlung bei Übergabe, card = Kartenzahlung vor Ort */
    val payMethod: String = "transfer",
    /** Weitere Zahlarten, die der Kunde zusätzlich nutzen darf (Codes aus PAY_METHODS). Die Hauptzahlart (payMethod) bestimmt Fälligkeit, QR-Code und E-Rechnung. */
    val payAlt: List<String> = emptyList(),
    /** Verschickte Zahlungserinnerungen/Mahnungen: "yyyy-MM-dd|Stufe" (1 = Zahlungserinnerung, 2 = Mahnung) */
    val reminders: List<String> = emptyList(),
    /** Barverkauf ohne Kundenangabe (Kleinbetragsrechnung bis 250 € brutto, § 33 UStDV): nur als PDF, ohne Käuferdaten */
    val cashSale: Boolean = false
)

const val SMALL_AMOUNT = 250

/** Kleinbetragsrechnung: Barverkauf bis 250 € brutto, bei dem keine Käuferangaben nötig sind. */
fun isSmallCashSale(inv: Invoice): Boolean = inv.cashSale && !inv.credit && !inv.offer && !inv.receipt && totals(inv).gross <= BigDecimal(SMALL_AMOUNT)

val PAY_METHODS: List<Pair<String, String>> = listOf(
    "transfer" to "Überweisung", "cash" to "Barzahlung bei Übergabe", "card" to "EC-/Girocard vor Ort",
    "credit" to "Kreditkarte", "wallet" to "Google Pay / Apple Pay", "paypal" to "PayPal", "instant" to "Sofortüberweisung", "other" to "Andere Online-Zahlung"
)

/** Erlaubte Zahlarten: eigene des Kunden, sonst die des Unternehmens, sonst alle. */
fun allowedMethods(company: List<String>, customer: List<String>): List<String> {
    val all = PAY_METHODS.map { it.first }
    val l = (if (customer.isNotEmpty()) customer else company).filter { it in all }
    return if (l.isEmpty()) all else l
}

/** Zahlungslink (PayPal.Me o. Ä.) für den Beleg, mit Betrag bei PayPal.Me; null, wenn keiner nötig oder hinterlegt. */
fun payLinkUrl(inv: Invoice): String? {
    var l = inv.seller.payLink.trim()
    if (l.isBlank() || inv.credit || inv.offer || inv.receipt) return null
    if (inv.payMethod != "paypal" && "paypal" !in inv.payAlt) return null
    if (!l.startsWith("http://", true) && !l.startsWith("https://", true)) l = "https://$l"
    val total = totals(inv).gross
    if (total.signum() <= 0) return null
    if (l.contains("paypal.me", true) && l.trimEnd('/').substringAfter("paypal.me/", "").let { it.isNotBlank() && !it.contains("/") }) l = l.trimEnd('/') + "/" + total.setScale(2, RoundingMode.HALF_UP).toPlainString() + "EUR"
    return l
}

/** Satz mit den zusätzlich erlaubten Zahlarten, leer wenn keine. */
fun payAltText(inv: Invoice): String {
    val l = inv.payAlt.filter { it != inv.payMethod && PAY_METHODS.any { m -> m.first == it } }
    return if (l.isEmpty() || inv.credit || inv.offer || inv.receipt) "" else "Alternativ ist auch möglich: " + l.joinToString(", ") { payVerb(it) } + "."
}

/** Wie bezahlt wird, als Satzteil: „bar“, „per PayPal“ … */
fun payVerb(code: String): String = when (code) {
    "cash" -> "bar"; "card" -> "per EC-/Girocard"; "credit" -> "per Kreditkarte"; "wallet" -> "per Google Pay / Apple Pay"; "instant" -> "per Sofortüberweisung"; "paypal" -> "per PayPal"; "other" -> "online"; else -> "per Überweisung"
}

fun payMethodName(code: String): String = PAY_METHODS.firstOrNull { it.first == code }?.second ?: "Überweisung"

val UNITS: List<Pair<String, String>> = listOf(
    "C62" to "Stück", "HUR" to "Stunde", "DAY" to "Tag", "LS" to "Pauschale", "SET" to "Satz",
    "KMT" to "km", "KGM" to "kg", "MTR" to "m", "MTK" to "m²", "LTR" to "Liter"
)

fun unitName(code: String): String = UNITS.firstOrNull { it.first == code }?.second ?: code

fun bd(v: Double): BigDecimal = BigDecimal.valueOf(v)
fun r2(v: BigDecimal): BigDecimal = v.setScale(2, RoundingMode.HALF_UP)

/** raw = Summe der Positionen dieses Steuersatzes vor Rabatt, basis = nach Rabatt */
data class TaxLine(val rate: BigDecimal, val basis: BigDecimal, val tax: BigDecimal, val raw: BigDecimal = basis)

/** net = Steuerbemessungsgrundlage nach Rabatt, lineSum = Summe der Positionen, allowance = Rabatt in Euro */
data class Totals(
    val net: BigDecimal, val taxes: List<TaxLine>, val taxTotal: BigDecimal, val gross: BigDecimal,
    val lineSum: BigDecimal = net, val allowance: BigDecimal = BigDecimal.ZERO
)

fun effRate(inv: Invoice, p: Position): BigDecimal = if (inv.kleinunternehmer) BigDecimal.ZERO else bd(p.vat)

fun lineTotal(p: Position): BigDecimal = r2(bd(p.qty).multiply(bd(p.price)))

/** Bruttobetrag einer Position (Netto plus USt, kaufmännisch gerundet). Beim Kleinunternehmer ohne USt. Nur zur Anzeige; die Summen auf dem Beleg bleiben maßgeblich. */
private val RECHTSFORM = Regex("""(?i)(\b(gmbh|ug|ag|kg|ohg|gbr|se|mbh|e\.?\s?k\.?|e\.?\s?v\.?|co\.?|inc|ltd|gmbh\s*&\s*co)\b|&)""")
private val FIRMENWORT = Regex("""(?i)\b(autohaus|werkstatt|service|handel|bau|technik|praxis|hotel|gasthof|büro|verein|stadt|gemeinde|kreis|firma|partner|gruppe|center|zentrum|studio|salon|apotheke|bank|versicherung|verwaltung|schule|kirche|stiftung|und)\b""")

/** Vorschlag für die Kundenart aus Name und USt-IdNr.: "business", "consumer" oder "" (unklar). */
fun guessKind(name: String, vatId: String): String {
    val n = name.trim()
    if (n.isBlank()) return ""
    if (vatId.isNotBlank() || RECHTSFORM.containsMatchIn(n) || FIRMENWORT.containsMatchIn(n)) return "business"
    val words = n.split(Regex("\\s+"))
    if (Regex("(?i)^(herr|frau|hr\\.|fr\\.)\\b").containsMatchIn(n)) return "consumer"
    if (words.size in 2..4 && n.none { it.isDigit() }) return "consumer"
    return ""
}

/** Kundenart des Kunden, bei "nicht festgelegt" der Vorschlag aus Name und USt-IdNr. */
fun effKind(p: Party): String = p.kind.ifBlank { guessKind(p.name, p.vatId) }

/** Einzelpreis brutto (für Privatkunden), auf Cent gerundet. */
fun unitGross(p: Position): BigDecimal = r2(bd(p.price).multiply(BigDecimal.ONE + bd(p.vat).divide(BigDecimal(100))))

fun lineGross(p: Position, kleinunternehmer: Boolean): BigDecimal =
    if (kleinunternehmer) lineTotal(p) else r2(lineTotal(p).multiply(BigDecimal.ONE + bd(p.vat).divide(BigDecimal(100))))

fun totals(inv: Invoice): Totals {
    val groups = linkedMapOf<BigDecimal, BigDecimal>()
    for (p in inv.positions) {
        val rate = effRate(inv, p).setScale(2, RoundingMode.HALF_UP)
        groups[rate] = (groups[rate] ?: BigDecimal.ZERO).add(lineTotal(p))
    }
    val pct = inv.discountPct.coerceIn(0.0, 100.0)
    val factor = BigDecimal.ONE.subtract(bd(pct).divide(BigDecimal(100)))
    val lines = groups.entries.sortedByDescending { it.key }.map { (rate, raw) ->
        val basis = if (pct > 0.0) r2(raw.multiply(factor)) else raw
        TaxLine(rate, basis, r2(basis.multiply(rate).divide(BigDecimal(100))), raw)
    }
    val net = lines.fold(BigDecimal.ZERO) { a, l -> a.add(l.basis) }
    val raw = lines.fold(BigDecimal.ZERO) { a, l -> a.add(l.raw) }
    val tax = lines.fold(BigDecimal.ZERO) { a, l -> a.add(l.tax) }
    return Totals(net, lines, tax, net.add(tax), raw, raw.subtract(net))
}

private fun isoDate(s: String): java.time.LocalDate? = try { java.time.LocalDate.parse(s) } catch (e: Exception) { null }

fun daysBetween(fromIso: String, toIso: String): Long {
    val a = isoDate(fromIso) ?: return 0
    val b = isoDate(toIso) ?: return 0
    return java.time.temporal.ChronoUnit.DAYS.between(a, b)
}

fun plusDaysIso(iso: String, days: Int): String = isoDate(iso)?.plusDays(days.toLong())?.toString() ?: iso

/** Skonto-Betrag in Euro (auf den Bruttobetrag), 0 wenn keines vereinbart ist. */
fun skontoAmount(inv: Invoice): BigDecimal =
    if (inv.skontoPct > 0.0 && inv.skontoDays > 0 && !inv.credit) r2(totals(inv).gross.multiply(bd(inv.skontoPct)).divide(BigDecimal(100))) else BigDecimal.ZERO

fun skontoUntil(inv: Invoice): String = plusDaysIso(inv.date, inv.skontoDays)

/** Bisher gezahlt (Zahlungen plus Skonto-Abzüge). Alte Rechnungen nur mit „bezahlt“-Haken gelten als voll bezahlt. */
fun paidSum(inv: Invoice): BigDecimal =
    if (inv.payments.isEmpty()) (if (inv.paid) totals(inv).gross else BigDecimal.ZERO)
    else inv.payments.fold(BigDecimal.ZERO) { a, p -> a.add(r2(bd(p.amount))).add(r2(bd(p.discount))) }

fun openAmount(inv: Invoice): BigDecimal = totals(inv).gross.subtract(paidSum(inv)).let { if (it.signum() < 0) BigDecimal.ZERO else it }

/** 0 = offen, 1 = teilweise bezahlt, 2 = bezahlt */
fun payState(inv: Invoice): Int {
    val gross = totals(inv).gross
    val paid = paidSum(inv)
    return if (paid.signum() <= 0) 0 else if (paid.compareTo(gross) >= 0) 2 else 1
}

fun money(v: BigDecimal): String = String.format(java.util.Locale.GERMANY, "%,.2f", v)

/** Meldungen für fehlende Pflichtangaben (leer = in Ordnung). */
fun problems(inv: Invoice): List<String> {
    val out = mutableListOf<String>()
    val s = inv.seller
    val b = inv.buyer
    if (inv.receipt) {
        if (inv.number.isBlank()) out += "Quittungsnummer fehlt"
        if (inv.date.isBlank()) out += "Datum fehlt"
        if (s.name.isBlank() || s.street.isBlank() || s.zip.isBlank() || s.city.isBlank()) out += "Absender: Name und Anschrift fehlen"
        if (inv.positions.isEmpty()) out += "Keine Position"
        if (inv.positions.any { it.desc.isBlank() }) out += "Eine Position hat keine Beschreibung"
        return out
    }
    if (inv.number.isBlank()) out += if (inv.offer) "Angebotsnummer fehlt" else "Rechnungsnummer fehlt"
    if (inv.credit && inv.refNumber.isBlank()) out += "Gutschrift: Nummer der ursprünglichen Rechnung fehlt"
    if (inv.date.isBlank()) out += if (inv.offer) "Angebotsdatum fehlt" else "Rechnungsdatum fehlt"
    if (s.name.isBlank() || s.street.isBlank() || s.zip.isBlank() || s.city.isBlank()) out += "Absender: Name und Anschrift fehlen"
    if (!inv.offer && !isSmallCashSale(inv)) {
        if (s.vatId.isBlank() && s.taxNo.isBlank()) out += "Absender: Steuernummer oder USt-IdNr. fehlt"
        if (s.email.isBlank()) out += "Absender: E-Mail fehlt"
        if (s.phone.isBlank() && s.mobile.isBlank()) out += "Absender: Telefon fehlt"
        if (s.iban.isBlank() && (inv.payMethod == "transfer" || inv.credit)) out += "Absender: IBAN fehlt"
    }
    if (!isSmallCashSale(inv) && (b.name.isBlank() || b.street.isBlank() || b.zip.isBlank() || b.city.isBlank())) out += "Kunde: Name und Anschrift fehlen" +
        (if (inv.cashSale) " (bei Barverkäufen über $SMALL_AMOUNT € brutto Pflicht)" else "")
    if (inv.positions.isEmpty()) out += "Keine Position"
    if (inv.positions.any { it.desc.isBlank() }) out += "Eine Position hat keine Beschreibung"
    return out
}

enum class Profile(val guideline: String, val label: String) {
    XRECHNUNG("urn:cen.eu:en16931:2017#compliant#urn:xeinkauf.de:kosit:xrechnung_3.0", "XRechnung"),
    ZUGFERD("urn:cen.eu:en16931:2017", "ZUGFeRD")
}

private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
private fun d8(iso: String): String = iso.replace("-", "")
private fun num(v: BigDecimal, scale: Int = 2): String = v.setScale(scale, RoundingMode.HALF_UP).toPlainString()
private fun qty(v: Double): String = bd(v).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().let {
    if (it.scale() < 0) it.setScale(0) else it
}.toPlainString()
private fun price(v: Double): String = bd(v).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().let {
    if (it.scale() < 2) it.setScale(2) else it
}.toPlainString()

private fun addr(p: Party, sb: StringBuilder) {
    sb.append("<ram:PostalTradeAddress>")
    sb.append("<ram:PostcodeCode>${esc(p.zip)}</ram:PostcodeCode>")
    sb.append("<ram:LineOne>${esc(p.street)}</ram:LineOne>")
    sb.append("<ram:CityName>${esc(p.city)}</ram:CityName>")
    sb.append("<ram:CountryID>${esc(p.country.ifBlank { "DE" })}</ram:CountryID>")
    sb.append("</ram:PostalTradeAddress>")
}

/** Erzeugt die CII-XML-Datei (XRechnung 3.0 bzw. EN 16931 für ZUGFeRD). */
fun buildXml(inv: Invoice, profile: Profile): String {
    val t = totals(inv)
    val s = inv.seller
    val b = inv.buyer
    val sb = StringBuilder()
    sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    sb.append("<rsm:CrossIndustryInvoice xmlns:rsm=\"urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100\" ")
    sb.append("xmlns:ram=\"urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100\" ")
    sb.append("xmlns:udt=\"urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100\" ")
    sb.append("xmlns:qdt=\"urn:un:unece:uncefact:data:standard:QualifiedDataType:100\" ")
    sb.append("xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">\n")
    sb.append("<rsm:ExchangedDocumentContext><ram:BusinessProcessSpecifiedDocumentContextParameter><ram:ID>urn:fdc:peppol.eu:2017:poid:billing:01:1.0</ram:ID></ram:BusinessProcessSpecifiedDocumentContextParameter><ram:GuidelineSpecifiedDocumentContextParameter><ram:ID>${profile.guideline}</ram:ID></ram:GuidelineSpecifiedDocumentContextParameter></rsm:ExchangedDocumentContext>\n")
    sb.append("<rsm:ExchangedDocument><ram:ID>${esc(inv.number)}</ram:ID><ram:TypeCode>${if (inv.credit) 381 else 380}</ram:TypeCode>")
    sb.append("<ram:IssueDateTime><udt:DateTimeString format=\"102\">${d8(inv.date)}</udt:DateTimeString></ram:IssueDateTime>")
    val notes = mutableListOf<String>()
    vehicleLine(inv)?.let { notes += it }
    inv.objs.map { Objekte.line(it) }.filter { it.isNotBlank() }.forEach { notes += it }
    if (inv.propertyAddr.isNotBlank()) notes += "Objekt: " + inv.propertyAddr.trim()
    if (inv.note.isNotBlank()) notes += inv.note.trim()
    if (inv.kleinunternehmer) notes += "Gemäß § 19 UStG wird keine Umsatzsteuer berechnet."
    for (n in notes) sb.append("<ram:IncludedNote><ram:Content>${esc(n)}</ram:Content></ram:IncludedNote>")
    sb.append("</rsm:ExchangedDocument>\n")
    sb.append("<rsm:SupplyChainTradeTransaction>\n")

    inv.positions.forEachIndexed { i, p ->
        val rate = effRate(inv, p)
        val cat = if (inv.kleinunternehmer) "E" else if (rate.signum() == 0) "Z" else "S"
        sb.append("<ram:IncludedSupplyChainTradeLineItem>")
        sb.append("<ram:AssociatedDocumentLineDocument><ram:LineID>${i + 1}</ram:LineID></ram:AssociatedDocumentLineDocument>")
        sb.append("<ram:SpecifiedTradeProduct><ram:Name>${esc(p.desc)}</ram:Name></ram:SpecifiedTradeProduct>")
        sb.append("<ram:SpecifiedLineTradeAgreement><ram:NetPriceProductTradePrice><ram:ChargeAmount>${price(p.price)}</ram:ChargeAmount></ram:NetPriceProductTradePrice></ram:SpecifiedLineTradeAgreement>")
        sb.append("<ram:SpecifiedLineTradeDelivery><ram:BilledQuantity unitCode=\"${esc(p.unit)}\">${qty(p.qty)}</ram:BilledQuantity></ram:SpecifiedLineTradeDelivery>")
        sb.append("<ram:SpecifiedLineTradeSettlement>")
        sb.append("<ram:ApplicableTradeTax><ram:TypeCode>VAT</ram:TypeCode><ram:CategoryCode>$cat</ram:CategoryCode><ram:RateApplicablePercent>${num(rate)}</ram:RateApplicablePercent></ram:ApplicableTradeTax>")
        sb.append("<ram:SpecifiedTradeSettlementLineMonetarySummation><ram:LineTotalAmount>${num(lineTotal(p))}</ram:LineTotalAmount></ram:SpecifiedTradeSettlementLineMonetarySummation>")
        sb.append("</ram:SpecifiedLineTradeSettlement>")
        sb.append("</ram:IncludedSupplyChainTradeLineItem>\n")
    }

    sb.append("<ram:ApplicableHeaderTradeAgreement>")
    sb.append("<ram:BuyerReference>${esc(inv.buyerRef.ifBlank { b.leitweg.ifBlank { inv.number } })}</ram:BuyerReference>")
    sb.append("<ram:SellerTradeParty>")
    if (s.vatId.isBlank() && s.taxNo.isNotBlank()) sb.append("<ram:ID>${esc(s.taxNo)}</ram:ID>")
    sb.append("<ram:Name>${esc(s.name)}</ram:Name>")
    sb.append("<ram:DefinedTradeContact><ram:PersonName>${esc(s.contact.ifBlank { s.name })}</ram:PersonName>")
    sb.append("<ram:TelephoneUniversalCommunication><ram:CompleteNumber>${esc(s.phone.ifBlank { s.mobile })}</ram:CompleteNumber></ram:TelephoneUniversalCommunication>")
    sb.append("<ram:EmailURIUniversalCommunication><ram:URIID>${esc(s.email)}</ram:URIID></ram:EmailURIUniversalCommunication></ram:DefinedTradeContact>")
    addr(s, sb)
    sb.append("<ram:URIUniversalCommunication><ram:URIID schemeID=\"EM\">${esc(s.email)}</ram:URIID></ram:URIUniversalCommunication>")
    if (s.vatId.isNotBlank()) sb.append("<ram:SpecifiedTaxRegistration><ram:ID schemeID=\"VA\">${esc(s.vatId)}</ram:ID></ram:SpecifiedTaxRegistration>")
    if (s.taxNo.isNotBlank()) sb.append("<ram:SpecifiedTaxRegistration><ram:ID schemeID=\"FC\">${esc(s.taxNo)}</ram:ID></ram:SpecifiedTaxRegistration>")
    sb.append("</ram:SellerTradeParty>")
    sb.append("<ram:BuyerTradeParty><ram:Name>${esc(b.name)}</ram:Name>")
    addr(b, sb)
    sb.append("<ram:URIUniversalCommunication><ram:URIID schemeID=\"EM\">${esc(b.email.ifBlank { "keine@angabe.invalid" })}</ram:URIID></ram:URIUniversalCommunication>")
    if (b.vatId.isNotBlank()) sb.append("<ram:SpecifiedTaxRegistration><ram:ID schemeID=\"VA\">${esc(b.vatId)}</ram:ID></ram:SpecifiedTaxRegistration>")
    sb.append("</ram:BuyerTradeParty>")
    if (inv.orderRef.isNotBlank()) sb.append("<ram:BuyerOrderReferencedDocument><ram:IssuerAssignedID>${esc(inv.orderRef)}</ram:IssuerAssignedID></ram:BuyerOrderReferencedDocument>")
    sb.append("</ram:ApplicableHeaderTradeAgreement>\n")

    val sd = inv.serviceDate.ifBlank { inv.date }
    sb.append("<ram:ApplicableHeaderTradeDelivery><ram:ActualDeliverySupplyChainEvent><ram:OccurrenceDateTime><udt:DateTimeString format=\"102\">${d8(sd)}</udt:DateTimeString></ram:OccurrenceDateTime></ram:ActualDeliverySupplyChainEvent></ram:ApplicableHeaderTradeDelivery>\n")

    sb.append("<ram:ApplicableHeaderTradeSettlement>")
    sb.append("<ram:PaymentReference>${esc(inv.number)}</ram:PaymentReference>")
    sb.append("<ram:InvoiceCurrencyCode>EUR</ram:InvoiceCurrencyCode>")
    val method = if (inv.credit) "transfer" else inv.payMethod
    if (method == "transfer") {
        sb.append("<ram:SpecifiedTradeSettlementPaymentMeans><ram:TypeCode>58</ram:TypeCode>")
        sb.append("<ram:PayeePartyCreditorFinancialAccount><ram:IBANID>${esc(s.iban.replace(" ", ""))}</ram:IBANID>")
        sb.append("</ram:PayeePartyCreditorFinancialAccount>")
        if (s.bic.isNotBlank()) sb.append("<ram:PayeeSpecifiedCreditorFinancialInstitution><ram:BICID>${esc(s.bic.replace(" ", ""))}</ram:BICID></ram:PayeeSpecifiedCreditorFinancialInstitution>")
        sb.append("</ram:SpecifiedTradeSettlementPaymentMeans>")
    } else {
        // 10 = Barzahlung, 48 = Bankkarte, 54 = Kreditkarte, 68 = Online-Zahlungsdienst (PayPal, Sofortüberweisung …); ohne Kontoangabe (XRechnung erlaubt Konto nur bei Überweisung/Lastschrift)
        // Karte (48/54) verlangt in XRechnung zwingend Kartendaten (BR-DE-24) – die haben wir nicht, daher 1 = „nicht definiert“ mit Klartext
        val code = when (method) { "cash" -> 10; "card", "credit" -> 1; else -> 68 }
        val info = if (code == 1) "<ram:Information>${esc(payMethodName(method))}</ram:Information>" else ""
        sb.append("<ram:SpecifiedTradeSettlementPaymentMeans><ram:TypeCode>$code</ram:TypeCode>$info</ram:SpecifiedTradeSettlementPaymentMeans>")
    }
    for (l in t.taxes) {
        val cat = if (inv.kleinunternehmer) "E" else if (l.rate.signum() == 0) "Z" else "S"
        sb.append("<ram:ApplicableTradeTax><ram:CalculatedAmount>${num(l.tax)}</ram:CalculatedAmount><ram:TypeCode>VAT</ram:TypeCode>")
        if (cat == "E") sb.append("<ram:ExemptionReason>Kein Ausweis von Umsatzsteuer, da Kleinunternehmer gemäß § 19 UStG</ram:ExemptionReason>")
        sb.append("<ram:BasisAmount>${num(l.basis)}</ram:BasisAmount><ram:CategoryCode>$cat</ram:CategoryCode>")
        sb.append("<ram:RateApplicablePercent>${num(l.rate)}</ram:RateApplicablePercent></ram:ApplicableTradeTax>")
    }
    for (l in t.taxes) {
        val allow = l.raw.subtract(l.basis)
        if (allow.signum() <= 0) continue
        val cat = if (inv.kleinunternehmer) "E" else if (l.rate.signum() == 0) "Z" else "S"
        sb.append("<ram:SpecifiedTradeAllowanceCharge><ram:ChargeIndicator><udt:Indicator>false</udt:Indicator></ram:ChargeIndicator>")
        sb.append("<ram:CalculationPercent>${num(bd(inv.discountPct))}</ram:CalculationPercent>")
        sb.append("<ram:BasisAmount>${num(l.raw)}</ram:BasisAmount><ram:ActualAmount>${num(allow)}</ram:ActualAmount>")
        sb.append("<ram:ReasonCode>95</ram:ReasonCode><ram:Reason>Rabatt</ram:Reason>")
        sb.append("<ram:CategoryTradeTax><ram:TypeCode>VAT</ram:TypeCode><ram:CategoryCode>$cat</ram:CategoryCode><ram:RateApplicablePercent>${num(l.rate)}</ram:RateApplicablePercent></ram:CategoryTradeTax>")
        sb.append("</ram:SpecifiedTradeAllowanceCharge>")
    }
    val due = inv.dueDate.ifBlank { inv.date }
    val skonto = if (skontoAmount(inv).signum() > 0) "\n#SKONTO#TAGE=${inv.skontoDays}#PROZENT=${num(bd(inv.skontoPct))}#\n" else ""
    val terms = when {
        method != "transfer" -> "Zahlbar ${payVerb(method)} bei Übergabe bzw. Fertigstellung."
        else -> "Zahlbar bis ${due.split("-").reversed().joinToString(".")} ohne Abzug."
    } + payAltText(inv).let { if (it.isBlank()) "" else " $it" }
    sb.append("<ram:SpecifiedTradePaymentTerms><ram:Description>${esc(terms)}$skonto</ram:Description>")
    sb.append("<ram:DueDateDateTime><udt:DateTimeString format=\"102\">${d8(due)}</udt:DateTimeString></ram:DueDateDateTime></ram:SpecifiedTradePaymentTerms>")
    sb.append("<ram:SpecifiedTradeSettlementHeaderMonetarySummation>")
    sb.append("<ram:LineTotalAmount>${num(t.lineSum)}</ram:LineTotalAmount>")
    if (t.allowance.signum() > 0) sb.append("<ram:AllowanceTotalAmount>${num(t.allowance)}</ram:AllowanceTotalAmount>")
    sb.append("<ram:TaxBasisTotalAmount>${num(t.net)}</ram:TaxBasisTotalAmount>")
    sb.append("<ram:TaxTotalAmount currencyID=\"EUR\">${num(t.taxTotal)}</ram:TaxTotalAmount>")
    sb.append("<ram:GrandTotalAmount>${num(t.gross)}</ram:GrandTotalAmount>")
    sb.append("<ram:DuePayableAmount>${num(t.gross)}</ram:DuePayableAmount>")
    sb.append("</ram:SpecifiedTradeSettlementHeaderMonetarySummation>")
    if (inv.credit && inv.refNumber.isNotBlank()) sb.append("<ram:InvoiceReferencedDocument><ram:IssuerAssignedID>${esc(inv.refNumber)}</ram:IssuerAssignedID></ram:InvoiceReferencedDocument>")
    sb.append("</ram:ApplicableHeaderTradeSettlement>\n")
    sb.append("</rsm:SupplyChainTradeTransaction>\n</rsm:CrossIndustryInvoice>\n")
    return sb.toString()
}

/** Inhalt des GiroCodes (EPC-QR-Code, Version 002) für die Überweisung; null, wenn keine Zahlung nötig oder Angaben fehlen. */
fun epcPayload(inv: Invoice, amount: BigDecimal? = null, force: Boolean = false): String? {
    val iban = inv.seller.iban.replace(" ", "").uppercase()
    val total = amount ?: totals(inv).gross
    if (inv.credit || inv.offer || ((inv.payMethod != "transfer" && "transfer" !in inv.payAlt && "instant" !in inv.payAlt) && !force) || iban.isBlank() || total.signum() <= 0 || inv.seller.name.isBlank()) return null
    val name = inv.seller.name.take(70)
    val purpose = ("Rechnung " + inv.number).take(140)
    return listOf(
        "BCD", "002", "1", "SCT", inv.seller.bic.replace(" ", "").uppercase(), name, iban,
        "EUR" + total.setScale(2, RoundingMode.HALF_UP).toPlainString(), "", "", purpose, ""
    ).joinToString("\n")
}

/** Basiszinssatz nach § 247 BGB (Bundesbank), gültig ab dem jeweiligen Stichtag. Ändert sich zum 1.1. und 1.7. */
private val BASISZINS = listOf("2026-01-01" to 1.27, "2026-07-01" to 1.52, "2027-01-01" to 2.02)

fun basisZins(todayIso: String): Double = BASISZINS.lastOrNull { it.first <= todayIso }?.second ?: BASISZINS.first().second

class ReminderCalc(val open: BigDecimal, val days: Long, val interest: BigDecimal, val fee: BigDecimal, val total: BigDecimal)

/** Verzugszinsen (auf den offenen Bruttobetrag, ab Fälligkeit) plus Pauschale. */
fun reminderCalc(inv: Invoice, todayIso: String, ratePct: Double, fee: Double): ReminderCalc {
    val open = openAmount(inv)
    val days = maxOf(0L, daysBetween(inv.dueDate, todayIso))
    val interest = if (ratePct > 0.0) r2(open.multiply(bd(ratePct)).multiply(BigDecimal(days)).divide(BigDecimal(36500), 6, RoundingMode.HALF_UP)) else BigDecimal.ZERO
    val f = r2(bd(maxOf(0.0, fee)))
    return ReminderCalc(open, days, interest, f, open.add(interest).add(f))
}

/** Hinweis zu Grenzen bei Barzahlung (null = keiner nötig). Keine Rechtsberatung. */
fun cashWarning(inv: Invoice, edelmetall: Boolean = false): String? {
    if (inv.payMethod != "cash" || inv.credit || inv.offer) return null
    val g = totals(inv).gross
    return when {
        edelmetall && g >= BigDecimal(2000) && g < BigDecimal(10000) -> "Achtung: Beim Barkauf von Edelmetallen (Gold, Silber …) gilt die Identifizierungspflicht nach dem Geldwäschegesetz schon ab 2.000 €. Bitte den Ausweis prüfen, Name, Anschrift und Geburtsdatum festhalten und die Unterlagen aufbewahren. Das ist keine Rechtsberatung, im Zweifel mit der Steuerberatung klären."
        g >= BigDecimal(10000) -> "Achtung, Grenze erreicht: Barzahlungen ab 10.000 € sind kritisch. Für Gewerbetreibende gilt ab dem 10. Juli 2027 EU-weit eine Obergrenze von 10.000 € für Barzahlungen, schon heute können dafür Geldwäsche-Sorgfaltspflichten gelten (Kunden identifizieren, je nach Branche). Das Aufteilen in kleinere Barzahlungen hilft nicht. Bitte Überweisung vereinbaren. Das ist keine Rechtsberatung."
        g >= BigDecimal(3000) -> "Hinweis: Bei Barzahlungen ab 3.000 € gelten nach dem Geldwäscherecht ab Juli 2027 (je nach Branche, z. B. beim Handel mit hochwertigen Gütern) Identifizierungspflichten. Notiere Name und Ausweisdaten des Kunden, im Zweifel vereinbare Überweisung. Das ist keine Rechtsberatung."
        else -> null
    }
}

/** Angebot verschickt, aber seit mindestens 3 Tagen weder angenommen noch unterschrieben zurück (und noch gültig). */
fun offerWaiting(inv: Invoice, todayIso: String): Boolean = inv.offer && inv.exported && inv.custSig.isBlank() && inv.custSigDate.isBlank() &&
    inv.convertedTo.isBlank() && inv.dueDate >= todayIso && daysBetween(inv.date, todayIso) >= 3

fun reminderName(level: Int): String = when (level) { 1 -> "Zahlungserinnerung"; 2 -> "Mahnung"; else -> "Letzte Mahnung" }

/** Letzte erstellte Mahnstufe (0 = noch keine). Einträge: "datum|stufe|frist". */
fun lastReminderLevel(inv: Invoice): Int = inv.reminders.maxOfOrNull { it.split("|").getOrNull(1)?.toIntOrNull() ?: 1 } ?: 0

/** Frist der zuletzt erstellten Erinnerung/Mahnung (leer, wenn keine oder unbekannt). */
fun lastReminderDeadline(inv: Invoice): String = inv.reminders.lastOrNull()?.split("|")?.getOrNull(2) ?: ""

fun nextReminderLevel(inv: Invoice): Int = (lastReminderLevel(inv) + 1).coerceAtMost(3)

/** Rechnung ist überfällig und die nächste Mahnstufe ist fällig (Frist der letzten Stufe abgelaufen, noch nicht "letzte Mahnung"). */
fun reminderDue(inv: Invoice, todayIso: String): Boolean {
    if (inv.offer || inv.credit || !inv.exported || inv.dueDate.isBlank() || inv.dueDate >= todayIso || payState(inv) >= 2) return false
    val last = lastReminderLevel(inv)
    if (last >= 3) return false
    if (last == 0) return true
    val dl = lastReminderDeadline(inv)
    return dl.isBlank() || dl < todayIso
}


/** Fahrzeugangaben für Rechnung/Angebot in einer Zeile: Hersteller, Kennzeichen, FIN, Erstzulassung. */
fun vehicleLine(inv: Invoice): String? {
    val parts = listOfNotNull(
        inv.vehMake.trim().ifBlank { null },
        inv.plate.trim().ifBlank { null }?.let { "Kennzeichen $it" },
        inv.fin.trim().ifBlank { null }?.let { "FIN $it" },
        inv.vehEz.trim().ifBlank { null }?.let { "EZ $it" },
        huEnd(inv.huDate)?.let { "HU (TÜV) bis ${inv.huDate.trim()}" },
        listOf(inv.hsn.trim(), inv.tsn.trim()).filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { "HSN/TSN " + it.joinToString("/") }
    )
    return if (parts.isEmpty()) null else "Fahrzeug: " + parts.joinToString(", ")
}


/** Letzter Tag des Monats, bis zu dem die HU (TÜV) gilt. Erkennt "03/2026", "3.26", "03.2026" und "15.03.2026". */
/** Hinweis zur nächsten Hauptuntersuchung für Rechnungen (null, wenn kein HU-Termin bekannt oder bei Gutschrift). */
fun huNotice(inv: Invoice, today: java.util.Calendar = java.util.Calendar.getInstance()): String? {
    if (inv.credit) return null
    val end = huEnd(inv.huDate) ?: return null
    val months = listOf("Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember")
    val m = "${months[end.get(java.util.Calendar.MONTH)]} ${end.get(java.util.Calendar.YEAR)}"
    return if (end.before(today)) "Die Hauptuntersuchung (HU/TÜV) Ihres Fahrzeugs war im $m fällig. Gern kümmern wir uns darum. Melden Sie sich einfach bei uns."
    else "Ihr Fahrzeug muss im $m zur Hauptuntersuchung (HU/TÜV). Wenn Sie möchten, schauen wir gern vorher einmal danach. Melden Sie sich dazu gern frühzeitig bei uns."
}

fun huEnd(s: String): java.util.Calendar? {
    val t = s.trim()
    val m = Regex("""^(?:\d{1,2}[./\-])?(\d{1,2})[./\- ]\s?(\d{2}|\d{4})$""").find(t) ?: return null
    val mo = m.groupValues[1].toInt(); var y = m.groupValues[2].toInt()
    if (mo !in 1..12) return null
    if (y < 100) y += 2000
    val c = java.util.Calendar.getInstance()
    c.clear(); c.set(y, mo - 1, 1); c.set(java.util.Calendar.DAY_OF_MONTH, c.getActualMaximum(java.util.Calendar.DAY_OF_MONTH))
    return c
}

/** Stufe 0 = in Ordnung oder unbekannt, 1 = in den nächsten 8 Wochen fällig, 2 = überzogen; dazu der Hinweistext. */
fun huStatus(s: String, now: java.util.Calendar = java.util.Calendar.getInstance()): Pair<Int, String> {
    val end = huEnd(s) ?: return 0 to ""
    val day = 24L * 3600 * 1000
    val a = java.util.Calendar.getInstance().apply { clear(); set(now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH), now.get(java.util.Calendar.DAY_OF_MONTH)) }
    val days = Math.floorDiv(end.timeInMillis - a.timeInMillis, day)
    return when {
        days < 0 -> 2 to "Achtung: Die Hauptuntersuchung (TÜV) war bis ${s.trim()} fällig und ist seit ${-days} Tagen überzogen. Bitte den Kunden darauf hinweisen."
        days <= 56 -> 1 to "Hinweis: Die Hauptuntersuchung (TÜV) ist bald fällig (bis ${s.trim()}, noch $days Tage). Bitte den Kunden darauf hinweisen."
        else -> 0 to ""
    }
}
