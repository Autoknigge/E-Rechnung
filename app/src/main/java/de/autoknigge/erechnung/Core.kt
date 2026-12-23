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
    val iban: String = "",
    val bic: String = "",
    val bank: String = "",
    /** Nur bei Kunden: Leitweg-ID bzw. Käuferreferenz (BT-10) */
    val leitweg: String = ""
)

data class Position(
    val desc: String = "",
    val qty: Double = 1.0,
    /** UN/ECE-Code der Einheit, z. B. C62 = Stück */
    val unit: String = "C62",
    val price: Double = 0.0,
    val vat: Double = 19.0
)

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
    val paid: Boolean = false,
    /** Gutschrift (Typ 381) statt Rechnung (380) */
    val credit: Boolean = false,
    /** Bei Gutschrift: Nummer der ursprünglichen Rechnung */
    val refNumber: String = "",
    /** wurde schon als Datei erzeugt/verschickt */
    val exported: Boolean = false
)

val UNITS: List<Pair<String, String>> = listOf(
    "C62" to "Stück", "HUR" to "Stunde", "DAY" to "Tag", "LS" to "Pauschale", "SET" to "Satz",
    "KMT" to "km", "KGM" to "kg", "MTR" to "m", "MTK" to "m²", "LTR" to "Liter"
)

fun unitName(code: String): String = UNITS.firstOrNull { it.first == code }?.second ?: code

fun bd(v: Double): BigDecimal = BigDecimal.valueOf(v)
fun r2(v: BigDecimal): BigDecimal = v.setScale(2, RoundingMode.HALF_UP)

data class TaxLine(val rate: BigDecimal, val basis: BigDecimal, val tax: BigDecimal)

data class Totals(val net: BigDecimal, val taxes: List<TaxLine>, val taxTotal: BigDecimal, val gross: BigDecimal)

fun effRate(inv: Invoice, p: Position): BigDecimal = if (inv.kleinunternehmer) BigDecimal.ZERO else bd(p.vat)

fun lineTotal(p: Position): BigDecimal = r2(bd(p.qty).multiply(bd(p.price)))

fun totals(inv: Invoice): Totals {
    val groups = linkedMapOf<BigDecimal, BigDecimal>()
    for (p in inv.positions) {
        val rate = effRate(inv, p).setScale(2, RoundingMode.HALF_UP)
        groups[rate] = (groups[rate] ?: BigDecimal.ZERO).add(lineTotal(p))
    }
    val lines = groups.entries.sortedByDescending { it.key }.map { (rate, basis) ->
        TaxLine(rate, basis, r2(basis.multiply(rate).divide(BigDecimal(100))))
    }
    val net = lines.fold(BigDecimal.ZERO) { a, l -> a.add(l.basis) }
    val tax = lines.fold(BigDecimal.ZERO) { a, l -> a.add(l.tax) }
    return Totals(net, lines, tax, net.add(tax))
}

fun money(v: BigDecimal): String = String.format(java.util.Locale.GERMANY, "%,.2f", v)

/** Meldungen für fehlende Pflichtangaben (leer = in Ordnung). */
fun problems(inv: Invoice): List<String> {
    val out = mutableListOf<String>()
    val s = inv.seller
    val b = inv.buyer
    if (inv.number.isBlank()) out += "Rechnungsnummer fehlt"
    if (inv.credit && inv.refNumber.isBlank()) out += "Gutschrift: Nummer der ursprünglichen Rechnung fehlt"
    if (inv.date.isBlank()) out += "Rechnungsdatum fehlt"
    if (s.name.isBlank() || s.street.isBlank() || s.zip.isBlank() || s.city.isBlank()) out += "Absender: Name und Anschrift fehlen"
    if (s.vatId.isBlank() && s.taxNo.isBlank()) out += "Absender: Steuernummer oder USt-IdNr. fehlt"
    if (s.email.isBlank()) out += "Absender: E-Mail fehlt"
    if (s.phone.isBlank()) out += "Absender: Telefon fehlt"
    if (s.iban.isBlank()) out += "Absender: IBAN fehlt"
    if (b.name.isBlank() || b.street.isBlank() || b.zip.isBlank() || b.city.isBlank()) out += "Kunde: Name und Anschrift fehlen"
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
    sb.append("<ram:TelephoneUniversalCommunication><ram:CompleteNumber>${esc(s.phone)}</ram:CompleteNumber></ram:TelephoneUniversalCommunication>")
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
    sb.append("<ram:SpecifiedTradeSettlementPaymentMeans><ram:TypeCode>58</ram:TypeCode>")
    sb.append("<ram:PayeePartyCreditorFinancialAccount><ram:IBANID>${esc(s.iban.replace(" ", ""))}</ram:IBANID>")
    sb.append("</ram:PayeePartyCreditorFinancialAccount>")
    if (s.bic.isNotBlank()) sb.append("<ram:PayeeSpecifiedCreditorFinancialInstitution><ram:BICID>${esc(s.bic.replace(" ", ""))}</ram:BICID></ram:PayeeSpecifiedCreditorFinancialInstitution>")
    sb.append("</ram:SpecifiedTradeSettlementPaymentMeans>")
    for (l in t.taxes) {
        val cat = if (inv.kleinunternehmer) "E" else if (l.rate.signum() == 0) "Z" else "S"
        sb.append("<ram:ApplicableTradeTax><ram:CalculatedAmount>${num(l.tax)}</ram:CalculatedAmount><ram:TypeCode>VAT</ram:TypeCode>")
        if (cat == "E") sb.append("<ram:ExemptionReason>Kein Ausweis von Umsatzsteuer, da Kleinunternehmer gemäß § 19 UStG</ram:ExemptionReason>")
        sb.append("<ram:BasisAmount>${num(l.basis)}</ram:BasisAmount><ram:CategoryCode>$cat</ram:CategoryCode>")
        sb.append("<ram:RateApplicablePercent>${num(l.rate)}</ram:RateApplicablePercent></ram:ApplicableTradeTax>")
    }
    val due = inv.dueDate.ifBlank { inv.date }
    sb.append("<ram:SpecifiedTradePaymentTerms><ram:Description>Zahlbar bis ${esc(due.split("-").reversed().joinToString("."))} ohne Abzug.</ram:Description>")
    sb.append("<ram:DueDateDateTime><udt:DateTimeString format=\"102\">${d8(due)}</udt:DateTimeString></ram:DueDateDateTime></ram:SpecifiedTradePaymentTerms>")
    sb.append("<ram:SpecifiedTradeSettlementHeaderMonetarySummation>")
    sb.append("<ram:LineTotalAmount>${num(t.net)}</ram:LineTotalAmount>")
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
fun epcPayload(inv: Invoice): String? {
    val iban = inv.seller.iban.replace(" ", "").uppercase()
    val total = totals(inv).gross
    if (inv.credit || iban.isBlank() || total.signum() <= 0 || inv.seller.name.isBlank()) return null
    val name = inv.seller.name.take(70)
    val purpose = ("Rechnung " + inv.number).take(140)
    return listOf(
        "BCD", "002", "1", "SCT", inv.seller.bic.replace(" ", "").uppercase(), name, iban,
        "EUR" + total.setScale(2, RoundingMode.HALF_UP).toPlainString(), "", "", purpose, ""
    ).joinToString("\n")
}
