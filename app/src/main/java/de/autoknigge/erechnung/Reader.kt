package de.autoknigge.erechnung

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.zip.Inflater
import javax.xml.parsers.DocumentBuilderFactory

/** Liest eingehende E-Rechnungen (XRechnung/ZUGFeRD im CII-Format, XRechnung im UBL-Format) und macht sie lesbar. */
object Reader {
    class Result(val lines: List<Pair<String, String>>)

    private fun kids(e: Element, name: String): List<Element> {
        val out = mutableListOf<Element>()
        var n: Node? = e.firstChild
        while (n != null) { if (n is Element && (n.localName ?: n.nodeName.substringAfter(':')) == name) out += n; n = n.nextSibling }
        return out
    }

    /** Folgt dem Pfad aus Elementnamen (jeweils erstes Vorkommen als direktes Kind). */
    private fun at(e: Element?, vararg path: String): Element? {
        var cur = e ?: return null
        for (p in path) cur = kids(cur, p).firstOrNull() ?: return null
        return cur
    }

    private fun txt(e: Element?, vararg path: String): String = at(e, *path)?.textContent?.trim() ?: ""

    /** Erstes Element mit dem Namen irgendwo unterhalb. */
    private fun deep(e: Element, name: String): Element? {
        if ((e.localName ?: e.nodeName.substringAfter(':')) == name) return e
        var n: Node? = e.firstChild
        while (n != null) { if (n is Element) deep(n, name)?.let { return it }; n = n.nextSibling }
        return null
    }

    private fun date(s: String): String =
        if (s.length == 8 && s.all { it.isDigit() }) "${s.substring(6)}.${s.substring(4, 6)}.${s.substring(0, 4)}"
        else if (s.length == 10 && s[4] == '-') "${s.substring(8)}.${s.substring(5, 7)}.${s.substring(0, 4)}" else s

    private fun typeName(code: String) = when (code) {
        "380" -> "Rechnung"; "381" -> "Gutschrift"; "384" -> "Korrekturrechnung"; "389" -> "Gutschrift (Selbstfakturierung)"
        "326" -> "Teilrechnung"; "875", "876", "877" -> "Rechnung (Bau)"; else -> code
    }

    fun read(xml: String): Result {
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            try { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (e: Exception) {}
        }
        val root = f.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8))).documentElement
        val out = mutableListOf<Pair<String, String>>()
        val rn = root.localName ?: root.nodeName.substringAfter(':')
        if (rn == "CrossIndustryInvoice") readCii(root, out) else if (rn == "Invoice" || rn == "CreditNote") readUbl(root, out, rn == "CreditNote")
        else throw IllegalArgumentException("Unbekanntes Format")
        return Result(out)
    }

    private fun party(e: Element?): String {
        if (e == null) return ""
        val a = at(e, "PostalTradeAddress")
        val addr = listOf(txt(a, "LineOne"), (txt(a, "PostcodeCode") + " " + txt(a, "CityName")).trim()).filter { it.isNotBlank() }.joinToString(", ")
        val ids = kids(e, "SpecifiedTaxRegistration").map { txt(it, "ID") }.filter { it.isNotBlank() }.joinToString(", ")
        return listOf(txt(e, "Name"), addr, if (ids.isNotBlank()) "Steuer-ID: $ids" else "").filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun readCii(root: Element, out: MutableList<Pair<String, String>>) {
        val doc = at(root, "ExchangedDocument")
        val tr = at(root, "SupplyChainTradeTransaction")
        val ag = at(tr, "ApplicableHeaderTradeAgreement")
        val st = at(tr, "ApplicableHeaderTradeSettlement")
        out += "Art" to typeName(txt(doc, "TypeCode"))
        out += "Nummer" to txt(doc, "ID")
        out += "Datum" to date(txt(doc, "IssueDateTime", "DateTimeString"))
        out += "Von (Rechnungssteller)" to party(at(ag, "SellerTradeParty"))
        out += "An (Rechnungsempfänger)" to party(at(ag, "BuyerTradeParty"))
        txt(ag, "BuyerReference").takeIf { it.isNotBlank() }?.let { out += "Referenz des Käufers" to it }
        for ((i, li) in kids(tr!!, "IncludedSupplyChainTradeLineItem").withIndex()) {
            val q = at(li, "SpecifiedLineTradeDelivery", "BilledQuantity")
            val line = "${txt(li, "SpecifiedTradeProduct", "Name")}\n${q?.textContent?.trim() ?: ""} ${q?.getAttribute("unitCode") ?: ""} × " +
                "${txt(li, "SpecifiedLineTradeAgreement", "NetPriceProductTradePrice", "ChargeAmount")} € = " +
                "${txt(li, "SpecifiedLineTradeSettlement", "SpecifiedTradeSettlementLineMonetarySummation", "LineTotalAmount")} €"
            out += "Position ${i + 1}" to line
        }
        val sum = at(st, "SpecifiedTradeSettlementHeaderMonetarySummation")
        out += "Netto" to txt(sum, "TaxBasisTotalAmount") + " €"
        out += "Umsatzsteuer" to txt(sum, "TaxTotalAmount") + " €"
        out += "Gesamtbetrag" to txt(sum, "GrandTotalAmount") + " €"
        out += "Zu zahlen" to txt(sum, "DuePayableAmount") + " €"
        txt(at(st, "SpecifiedTradePaymentTerms"), "DueDateDateTime", "DateTimeString").takeIf { it.isNotBlank() }?.let { out += "Zahlbar bis" to date(it) }
        txt(at(st, "SpecifiedTradeSettlementPaymentMeans", "PayeePartyCreditorFinancialAccount"), "IBANID").takeIf { it.isNotBlank() }?.let { out += "IBAN" to it }
        for (n in kids(doc!!, "IncludedNote")) txt(n, "Content").takeIf { it.isNotBlank() }?.let { out += "Hinweis" to it }
    }

    private fun readUbl(root: Element, out: MutableList<Pair<String, String>>, credit: Boolean) {
        out += "Art" to if (credit) "Gutschrift" else "Rechnung"
        out += "Nummer" to txt(root, "ID")
        out += "Datum" to date(txt(root, "IssueDate"))
        fun p(e: Element?): String {
            val pa = at(e, "Party")
            val addr = at(pa, "PostalAddress")
            val a = listOf(txt(addr, "StreetName"), (txt(addr, "PostalZone") + " " + txt(addr, "CityName")).trim()).filter { it.isNotBlank() }.joinToString(", ")
            val nm = txt(pa, "PartyName", "Name").ifBlank { txt(pa, "PartyLegalEntity", "RegistrationName") }
            val vat = txt(pa, "PartyTaxScheme", "CompanyID")
            return listOf(nm, a, if (vat.isNotBlank()) "Steuer-ID: $vat" else "").filter { it.isNotBlank() }.joinToString("\n")
        }
        out += "Von (Rechnungssteller)" to p(at(root, "AccountingSupplierParty"))
        out += "An (Rechnungsempfänger)" to p(at(root, "AccountingCustomerParty"))
        txt(root, "BuyerReference").takeIf { it.isNotBlank() }?.let { out += "Referenz des Käufers" to it }
        val lineName = if (credit) "CreditNoteLine" else "InvoiceLine"
        for ((i, li) in kids(root, lineName).withIndex()) {
            val q = at(li, if (credit) "CreditedQuantity" else "InvoicedQuantity")
            out += "Position ${i + 1}" to "${txt(li, "Item", "Name")}\n${q?.textContent?.trim() ?: ""} ${q?.getAttribute("unitCode") ?: ""} × ${txt(li, "Price", "PriceAmount")} € = ${txt(li, "LineExtensionAmount")} €"
        }
        val m = at(root, "LegalMonetaryTotal")
        out += "Netto" to txt(m, "TaxExclusiveAmount") + " €"
        out += "Umsatzsteuer" to txt(at(root, "TaxTotal"), "TaxAmount") + " €"
        out += "Gesamtbetrag" to txt(m, "TaxInclusiveAmount") + " €"
        out += "Zu zahlen" to txt(m, "PayableAmount") + " €"
        txt(root, "DueDate").takeIf { it.isNotBlank() }?.let { out += "Zahlbar bis" to date(it) }
        deep(root, "PayeeFinancialAccount")?.let { txt(it, "ID").takeIf { s -> s.isNotBlank() }?.let { s -> out += "IBAN" to s } }
    }
}

/** Holt die eingebettete XML-Datei (ZUGFeRD/Factur-X) aus einem PDF. */
object PdfExtract {
    fun xml(pdf: ByteArray): ByteArray? {
        val txt = String(pdf, Charsets.ISO_8859_1)
        var from = 0
        while (true) {
            val i = txt.indexOf("/EmbeddedFile", from)
            if (i < 0) return null
            from = i + 10
            val objStart = txt.lastIndexOf(" obj", i).let { if (it < 0) 0 else it }
            val sIdx = txt.indexOf("stream", i)
            if (sIdx < 0) return null
            val dict = txt.substring(objStart, sIdx)
            if (!dict.contains("/EmbeddedFile")) continue
            var ds = sIdx + 6
            if (txt.startsWith("\r\n", ds)) ds += 2 else if (txt.startsWith("\n", ds)) ds += 1
            val e = txt.indexOf("endstream", ds)
            if (e < 0) return null
            var de = e
            while (de > ds && (txt[de - 1] == '\n' || txt[de - 1] == '\r')) de--
            val raw = pdf.copyOfRange(ds, de)
            if (!dict.contains("FlateDecode")) return raw
            return try {
                val inf = Inflater()
                inf.setInput(raw)
                val buf = ByteArray(8192)
                val bo = java.io.ByteArrayOutputStream()
                while (!inf.finished()) { val n = inf.inflate(buf); if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break; bo.write(buf, 0, n) }
                bo.toByteArray()
            } catch (e2: Exception) { null }
        }
    }
}
