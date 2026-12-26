package de.autoknigge.erechnung

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream
import java.math.BigDecimal

/** Lesbare Darstellung der Rechnung als PDF (A4). Die rechtlich maßgeblichen Daten stehen im eingebetteten XML. */
object PdfRender {
    private const val W = 595
    private const val H = 842
    private const val ML = 48f
    private const val MR = 547f

    private fun fmtDate(iso: String): String {
        val p = iso.split("-")
        return if (p.size == 3) "${p[2]}.${p[1]}.${p[0]}" else iso
    }

    private fun qtyText(v: Double): String =
        if (v == Math.floor(v)) v.toLong().toString() else String.format(java.util.Locale.GERMANY, "%.3f", v).trimEnd('0').trimEnd(',')

    fun decodeSig(b64: String): android.graphics.Bitmap? = try {
        val b = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)
    } catch (e: Exception) { null }

    fun docName(inv: Invoice) = if (inv.receipt) "Quittung" else if (inv.offer) "Angebot" else if (inv.credit) "Gutschrift" else "Rechnung"

    /** Text zum Skonto für das PDF (null = kein Skonto vereinbart). */
    fun skontoLine(inv: Invoice): String? {
        val sk = skontoAmount(inv)
        if (sk.signum() <= 0) return null
        val pct = qtyText(inv.skontoPct)
        val how = if (inv.payMethod == "cash") "in bar" else payVerb(inv.payMethod)
        return if (inv.offer) "Bei Zahlung der Rechnung $how innerhalb von ${inv.skontoDays} Tagen nach Rechnungsdatum gewähren wir $pct % Skonto."
        else "Bei Zahlung $how bis ${fmtDate(skontoUntil(inv))} gewähren wir $pct % Skonto (${money(sk)} €). Zu zahlen sind dann ${money(totals(inv).gross.subtract(sk))} €."
    }

    /** Zahlungserinnerung (level 1) oder Mahnung (level 2) zu einer überfälligen Rechnung, eine A4-Seite. */
    /** Anrede: Ansprechpartner namentlich, sonst bei erkennbarer Privatperson deren Name, sonst die allgemeine Anrede. */
    fun salutation(b: Party): String {
        val person = b.contact.trim()
        if (person.isNotBlank()) {
            val m = Regex("""^(Herr|Frau)\s+(.+)$""").find(person)
            return if (m != null) "Sehr geehrte${if (m.groupValues[1] == "Herr") "r" else ""} $person," else "Guten Tag $person,"
        }
        val n = b.name.trim(); val w = n.split(Regex("""\s+"""))
        val looksPerson = b.kind == "consumer" || (!b.kind.startsWith("business") && w.size in 2..4 && !n.contains(Regex("""[\d&@]""")) &&
            w.all { Regex("""^\p{Lu}[\p{L}.\-]*$""").matches(it) } &&
            !Regex("""(?i)\b(GmbH|UG|KG|AG|OHG|GbR|e\.K\.|eG|Co|Gesellschaft|Verein|Stadt|Gemeinde|Service|Handel|Bau|Technik)\b""").containsMatchIn(n))
        return if (looksPerson) "Guten Tag $n," else "Sehr geehrte Damen und Herren,"
    }

    fun renderReminder(inv: Invoice, logo: android.graphics.Bitmap?, sig: android.graphics.Bitmap?, level: Int, todayIso: String, deadlineIso: String, ratePct: Double, fee: Double): ByteArray {
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, 1).create())
        val cv = page.canvas
        val ink = Paint().apply { color = Color.BLACK; textSize = 10.5f; isAntiAlias = true }
        val bold = Paint(ink).apply { typeface = Typeface.DEFAULT_BOLD }
        val small = Paint(ink).apply { textSize = 8f; color = Color.DKGRAY }
        val title = Paint(bold).apply { textSize = 14f }
        val line = Paint().apply { color = Color.LTGRAY; strokeWidth = 0.7f }
        val right = Paint(ink).apply { textAlign = Paint.Align.RIGHT }
        val rightBold = Paint(bold).apply { textAlign = Paint.Align.RIGHT }
        val s = inv.seller
        val b = inv.buyer
        var y = 60f
        if (logo != null && logo.width > 0 && logo.height > 0) {
            val sc = minOf(190f / logo.width, 48f / logo.height)
            cv.drawBitmap(logo, null, android.graphics.RectF(ML, y - 12f, ML + logo.width * sc, y - 12f + logo.height * sc), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        cv.drawText(s.name, MR - bold.measureText(s.name), y, bold)
        val sl = "${s.street}, ${s.zip} ${s.city}"
        cv.drawText(sl, MR - ink.measureText(sl), y + 13, ink)
        cv.drawText(listOf(s.name, s.street, "${s.zip} ${s.city}".trim()).filter { it.isNotBlank() }.joinToString(" · "), ML, y + 50, small)
        var by = y + 68
        for (l in listOf(b.name, b.street, "${b.zip} ${b.city}").filter { it.isNotBlank() }) { cv.drawText(l, ML, by, ink); by += 13f }
        cv.drawText(fmtDate(todayIso), MR - ink.measureText(fmtDate(todayIso)), y + 68, ink)
        y = by + 34
        val calc = reminderCalc(inv, todayIso, ratePct, fee)
        val head = reminderName(level) + " zur Rechnung ${inv.number}"
        cv.drawText(head, ML, y, title); y += 24

        fun para(text: String) {
            var cur = ""
            for (w in text.split(" ")) {
                val test = if (cur.isEmpty()) w else "$cur $w"
                if (ink.measureText(test) > 500f && cur.isNotEmpty()) { cv.drawText(cur, ML, y, ink); y += 14f; cur = w } else cur = test
            }
            if (cur.isNotEmpty()) { cv.drawText(cur, ML, y, ink); y += 14f }
            y += 6
        }
        para(salutation(b))
        val gross = totals(inv).gross
        para("zu unserer Rechnung Nr. ${inv.number} vom ${fmtDate(inv.date)} über ${money(gross)} € (fällig am ${fmtDate(inv.dueDate.ifBlank { inv.date })}) konnten wir bis heute keinen vollständigen Zahlungseingang feststellen.")
        if (level == 2) para("Leider haben wir auf unsere Rechnung und unsere Zahlungserinnerung bisher keine Rückmeldung von Ihnen erhalten. Deshalb wenden wir uns nun mit diesem Schreiben noch einmal freundlich an Sie. Sicher handelt es sich nur um ein Versehen.")
        if (level >= 3) para("Leider haben wir auf unsere Rechnung, unsere Zahlungserinnerung und unsere Mahnung bisher keine Rückmeldung von Ihnen erhalten. Deshalb wenden wir uns nun mit diesem Schreiben ein letztes Mal an Sie. Wir würden die Angelegenheit gern in Ruhe mit Ihnen klären. Bitte melden Sie sich bei uns, falls es Rückfragen gibt.")
        if (level >= 3) para("Trotz unserer Zahlungserinnerung und Mahnung ist der Betrag weiterhin offen. Dies ist unsere letzte Mahnung. Wir fordern Sie auf, den unten genannten Gesamtbetrag bis zum ${fmtDate(deadlineIso)} zu begleichen. Nach fruchtlosem Ablauf der Frist werden wir die Forderung ohne weitere Ankündigung gerichtlich geltend machen oder einem Inkassounternehmen übergeben. Dadurch entstehen Ihnen weitere Kosten.")
        else if (level == 2) para("Trotz unserer Zahlungserinnerung ist der Betrag noch offen. Wir bitten Sie, den unten genannten Gesamtbetrag bis zum ${fmtDate(deadlineIso)} zu begleichen. Andernfalls behalten wir uns weitere Schritte vor.")
        else para("Möglicherweise haben Sie die Zahlung übersehen. Wir bitten Sie, den offenen Betrag bis zum ${fmtDate(deadlineIso)} zu begleichen. Falls sich Ihre Zahlung mit diesem Schreiben überschnitten hat, betrachten Sie es bitte als gegenstandslos.")
        if (skontoAmount(inv).signum() > 0) para("Ein vereinbarter Skonto ist abgelaufen und kann nicht mehr abgezogen werden.")
        y += 4
        cv.drawLine(ML, y, MR, y, line); y += 16
        fun row(label: String, v: BigDecimal, strong: Boolean = false) {
            val pl = if (strong) rightBold else right
            cv.drawText(label, 400f, y, pl); cv.drawText(money(v) + " €", MR, y, pl); y += 15f
        }
        row("Rechnungsbetrag", gross)
        val paid = paidSum(inv)
        if (paid.signum() > 0) row("bereits bezahlt", paid.negate())
        row("Offener Betrag", calc.open)
        if (calc.interest.signum() > 0) row("Verzugszinsen ${qtyText(ratePct)} % für ${calc.days} Tage", calc.interest)
        if (calc.fee.signum() > 0) row("Pauschale", calc.fee)
        y += 2
        cv.drawLine(400f, y - 8, MR, y - 8, line)
        row("Zu zahlen bis ${fmtDate(deadlineIso)}", calc.total, true)
        y += 6
        para(if (inv.seller.iban.isNotBlank()) "Bitte überweisen Sie den Betrag unter Angabe der Rechnungsnummer ${inv.number} auf das unten genannte Konto." else "Bitte zahlen Sie den Betrag unter Angabe der Rechnungsnummer ${inv.number}.")
        if (calc.fee.signum() > 0 || calc.interest.signum() > 0) para("Verzugszinsen und Pauschale beruhen auf § 288 BGB.")
        para("Mit freundlichen Grüßen")
        if (sig != null) {
            val sc = minOf(190f / sig.width, 46f / sig.height)
            cv.drawBitmap(sig, null, android.graphics.RectF(ML, y, ML + sig.width * sc, y + sig.height * sc), Paint(Paint.FILTER_BITMAP_FLAG))
            y += 50f
        } else y += 20f
        cv.drawText(s.contact.ifBlank { s.name }, ML, y, ink)
        epcPayload(inv, calc.total, true)?.let { payload ->
            try {
                val bits = com.google.zxing.qrcode.QRCodeWriter().encode(
                    payload, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
                    mapOf(com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8", com.google.zxing.EncodeHintType.MARGIN to 0,
                        com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M)
                )
                val size = 80f
                val top = 700f
                val cell = size / bits.width
                val black = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
                for (xx in 0 until bits.width) for (yy in 0 until bits.height) {
                    if (bits.get(xx, yy)) cv.drawRect(ML + xx * cell, top + yy * cell, ML + (xx + 1) * cell, top + (yy + 1) * cell, black)
                }
                cv.drawText("GiroCode: Mit der Banking-App scannen,", ML + size + 12, top + 34, ink)
                cv.drawText("dann sind IBAN, Betrag und Verwendungszweck ausgefüllt.", ML + size + 12, top + 47, ink)
            } catch (e: Exception) {}
        }
        val l1 = listOf(s.name, "${s.street}, ${s.zip} ${s.city}", s.email, s.phone, s.mobile).filter { it.isNotBlank() }.joinToString("  ·  ")
        val l2 = listOf(
            if (s.vatId.isNotBlank()) "USt-IdNr. ${s.vatId}" else "", if (s.taxNo.isNotBlank()) "Steuernr. ${s.taxNo}" else "",
            if (s.iban.isNotBlank()) "IBAN ${s.iban}" else "", if (s.bic.isNotBlank()) "BIC ${s.bic}" else "", s.bank
        ).filter { it.isNotBlank() }.joinToString("  ·  ")
        cv.drawLine(ML, 790f, MR, 790f, line)
        cv.drawText(l1, ML, 803f, small)
        cv.drawText(l2, ML, 814f, small)
        doc.finishPage(page)
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
    }

    fun render(inv: Invoice, logo: android.graphics.Bitmap? = null, sig: android.graphics.Bitmap? = null): ByteArray {
        val doc = PdfDocument()
        val t = totals(inv)
        val ink = Paint().apply { color = Color.BLACK; textSize = 10f; isAntiAlias = true }
        val bold = Paint(ink).apply { typeface = Typeface.DEFAULT_BOLD }
        val small = Paint(ink).apply { textSize = 8f; color = Color.DKGRAY }
        val title = Paint(bold).apply { textSize = 20f }
        val line = Paint().apply { color = Color.LTGRAY; strokeWidth = 0.7f }
        val right = Paint(ink).apply { textAlign = Paint.Align.RIGHT }
        val rightBold = Paint(bold).apply { textAlign = Paint.Align.RIGHT }

        var page = 0
        var pg: PdfDocument.Page? = null
        var c: Canvas? = null
        var y = 0f

        fun footer(cv: Canvas) {
            val s = inv.seller
            val l1 = listOf(s.name, "${s.street}, ${s.zip} ${s.city}", s.email, s.phone, s.mobile).filter { it.isNotBlank() }.joinToString("  ·  ")
            val l2 = listOf(
                if (s.vatId.isNotBlank()) "USt-IdNr. ${s.vatId}" else "", if (s.taxNo.isNotBlank()) "Steuernr. ${s.taxNo}" else "",
                if (s.iban.isNotBlank()) "IBAN ${s.iban}" else "", if (s.bic.isNotBlank()) "BIC ${s.bic}" else "", s.bank
            ).filter { it.isNotBlank() }.joinToString("  ·  ")
            cv.drawLine(ML, 790f, MR, 790f, line)
            cv.drawText(l1, ML, 803f, small)
            cv.drawText(l2, ML, 814f, small)
            cv.drawText("Seite $page", MR - small.measureText("Seite $page"), 828f, small)
        }

        fun newPage(): Canvas {
            pg?.let { footer(c!!); doc.finishPage(it) }
            page++
            pg = doc.startPage(PdfDocument.PageInfo.Builder(W, H, page).create())
            c = pg!!.canvas
            y = 60f
            return c!!
        }

        fun header(cv: Canvas) {
            val s = inv.seller
            val b = inv.buyer
            if (logo != null && logo.width > 0 && logo.height > 0) {
                val sc = minOf(190f / logo.width, 48f / logo.height)
                val lw = logo.width * sc
                val lh = logo.height * sc
                cv.drawBitmap(logo, null, android.graphics.RectF(ML, y - 12f, ML + lw, y - 12f + lh), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            cv.drawText(s.name, MR - bold.measureText(s.name), y, bold)
            cv.drawText("${s.street}, ${s.zip} ${s.city}", MR - ink.measureText("${s.street}, ${s.zip} ${s.city}"), y + 13, ink)
            cv.drawText("${s.street} · ${s.zip} ${s.city}", ML, y + 50, small)
            var by = y + 68
            for (l in listOf(b.name, b.street, "${b.zip} ${b.city}").filter { it.isNotBlank() }) { cv.drawText(l, ML, by, ink); by += 13f }
            if (b.country.isNotBlank() && b.country != "DE") { cv.drawText(b.country, ML, by, ink); by += 13f }
            // Kopfdaten rechts
            var ry = y + 68
            fun kv(k: String, v: String) {
                if (v.isBlank()) return
                cv.drawText(k, 330f, ry, small); cv.drawText(v, MR - ink.measureText(v), ry, ink); ry += 13f
            }
            kv(if (inv.receipt) "Quittungs-Nr." else if (inv.offer) "Angebots-Nr." else if (inv.credit) "Gutschrift-Nr." else "Rechnungs-Nr.", inv.number)
            kv("Datum", fmtDate(inv.date))
            if (!inv.offer) kv("Leistungsdatum", fmtDate(inv.serviceDate.ifBlank { inv.date }))
            if (inv.offer) kv("Gültig bis", fmtDate(inv.dueDate.ifBlank { inv.date }))
            else if (inv.credit) kv("zu Rechnung", inv.refNumber)
            else if (inv.payMethod == "transfer") kv("Zahlbar bis", fmtDate(inv.dueDate.ifBlank { inv.date }))
            else kv("Zahlart", payMethodName(inv.payMethod))
            if (inv.offerRef.isNotBlank()) kv("Angebot", inv.offerRef)
            kv("Referenz", inv.buyerRef.ifBlank { inv.buyer.leitweg })
            kv("Bestellnr.", inv.orderRef)
            y = maxOf(by, ry) + 24
            cv.drawText("${docName(inv)} ${inv.number}", ML, y, title)
            y += 26
        }

        // Bei allen Kunden je Position Netto, Steuersatz und Brutto ausweisen (nicht bei Quittungen und Kleinunternehmern ohne USt)
        val gross = !inv.receipt && !inv.kleinunternehmer
        // Privatperson: nur Brutto-Spalten, die Aufschlüsselung der USt steht unten bei den Summen
        val cons = gross && effKind(inv.buyer) == "consumer"
        fun tableHead(cv: Canvas) {
            cv.drawText("Pos", ML, y, bold); cv.drawText("Beschreibung", ML + 28, y, bold)
            if (cons) {
                cv.drawText("Menge", 372f, y, rightBold); cv.drawText("Einzelpreis", 466f, y, rightBold); cv.drawText("Betrag", MR, y, rightBold)
                y += 12f
                cv.drawText("brutto", 466f, y, rightBold); cv.drawText("brutto", MR, y, rightBold)
            } else if (gross) {
                cv.drawText("Menge", 340f, y, rightBold); cv.drawText("Einzelpreis", 407f, y, rightBold)
                cv.drawText("USt", 442f, y, rightBold); cv.drawText("Betrag", 493f, y, rightBold); cv.drawText("Betrag", MR, y, rightBold)
                y += 12f
                cv.drawText("netto", 407f, y, rightBold); cv.drawText("netto", 493f, y, rightBold); cv.drawText("brutto", MR, y, rightBold)
            } else {
            cv.drawText("Menge", 370f, y, rightBold); cv.drawText("Einzelpreis", 440f, y, rightBold)
            cv.drawText("USt", 480f, y, rightBold); cv.drawText("Gesamt", MR, y, rightBold)
            }
            y += 5; cv.drawLine(ML, y, MR, y, line); y += 14
        }

        var cv = newPage()
        header(cv)
        tableHead(cv)
        inv.positions.forEachIndexed { i, p ->
            if (y > 700) { cv = newPage(); tableHead(cv) }
            cv.drawText("${i + 1}", ML, y, ink)
            // Beschreibung umbrechen
            val words = p.desc.split(" ")
            var lineTxt = ""
            val lines = mutableListOf<String>()
            for (w in words) {
                val test = if (lineTxt.isEmpty()) w else "$lineTxt $w"
                if (ink.measureText(test) > (if (cons) 260f else if (gross) 205f else 250f) && lineTxt.isNotEmpty()) { lines += lineTxt; lineTxt = w } else lineTxt = test
            }
            if (lineTxt.isNotEmpty()) lines += lineTxt
            if (cons) {
                cv.drawText("${qtyText(p.qty)} ${unitName(p.unit)}", 372f, y, right)
                cv.drawText(money(unitGross(p)), 466f, y, right)
                cv.drawText(money(lineGross(p, false)), MR, y, right)
            } else if (gross) {
                cv.drawText("${qtyText(p.qty)} ${unitName(p.unit)}", 340f, y, right)
                cv.drawText(money(bd(p.price)), 407f, y, right)
                cv.drawText(if (inv.kleinunternehmer) "–" else "${qtyText(p.vat)} %", 442f, y, right)
                cv.drawText(money(lineTotal(p)), 493f, y, right)
                cv.drawText(money(lineGross(p, inv.kleinunternehmer)), MR, y, right)
            } else {
            cv.drawText("${qtyText(p.qty)} ${unitName(p.unit)}", 370f, y, right)
            cv.drawText(money(bd(p.price)), 440f, y, right)
            cv.drawText(if (inv.kleinunternehmer) "–" else "${qtyText(p.vat)} %", 480f, y, right)
            cv.drawText(money(lineTotal(p)), MR, y, right)
            }
            lines.forEachIndexed { k, l -> cv.drawText(l, ML + 28, y + k * 12f, ink) }
            y += maxOf(lines.size, 1) * 12f + 6
        }
        if (y > 650) cv = newPage()
        y += 4; cv.drawLine(ML, y, MR, y, line); y += 16
        fun sum(label: String, v: BigDecimal, strong: Boolean = false) {
            val pl = if (strong) rightBold else right
            cv.drawText(label, 440f, y, pl); cv.drawText(money(v) + " €", MR, y, pl); y += 14f
        }
        if (t.allowance.signum() > 0) {
            sum("Summe der Positionen", t.lineSum)
            sum("Rabatt ${qtyText(inv.discountPct)} %", t.allowance.negate())
        }
        sum("Nettobetrag", t.net)
        if (inv.kleinunternehmer) {
            // keine Steuerzeilen
        } else t.taxes.forEach { sum("USt ${qtyText(it.rate.toDouble())} % auf ${money(it.basis)}", it.tax) }
        y += 2; sum(if (inv.receipt) "Gesamtbetrag" else if (inv.offer) "Angebotssumme" else if (inv.credit) "Gutschriftbetrag" else "Rechnungsbetrag", t.gross, true)
        y += 14
        val notes = mutableListOf<String>()
        if (inv.kleinunternehmer) notes += "Gemäß § 19 UStG wird keine Umsatzsteuer berechnet."
        else if (cons) notes += "Alle Positionspreise enthalten die gesetzliche Umsatzsteuer. Maßgeblich sind die Summen oben."
        else if (gross) notes += "Die Bruttobeträge je Position enthalten die Umsatzsteuer und sind rechnerisch gerundet" + (if (t.allowance.signum() > 0) " (vor Rabatt)" else "") + ". Maßgeblich sind die Summen oben."
        vehicleLine(inv)?.let { notes += it }
        inv.objs.map { Objekte.line(it) }.filter { it.isNotBlank() }.forEach { notes += it }
        if (inv.propertyAddr.isNotBlank()) notes += "Objekt: " + inv.propertyAddr.trim()
        if (inv.note.isNotBlank()) notes += inv.note.trim()
        if (isSmallCashSale(inv)) notes += "Kleinbetragsrechnung gemäß § 33 UStDV (Gesamtbetrag bis $SMALL_AMOUNT € brutto)."
        if (inv.offer) notes += "Dieses Angebot ist gültig bis ${fmtDate(inv.dueDate.ifBlank { inv.date })}."
        skontoLine(inv)?.let { notes += it }
        if (inv.receipt) {
            val last = inv.payments.lastOrNull()?.date.orEmpty().ifBlank { inv.date }
            notes += "Betrag von ${money(t.gross)} € am ${fmtDate(last)} ${payVerb(inv.payMethod)} erhalten. Vielen Dank."
            notes += "Diese Quittung bestätigt die Zahlung und ist keine Rechnung im Sinne des § 14 UStG. Auf Wunsch stellen wir eine Rechnung mit Namen und Anschrift aus."
        } else if (!inv.credit && !inv.offer) {
            val paidNow = payState(inv) == 2 && inv.payments.isNotEmpty()
            val last = inv.payments.lastOrNull()?.date.orEmpty()
            if (inv.payMethod != "transfer") notes += if (paidNow) "Der Betrag wurde am ${fmtDate(last)} ${payVerb(inv.payMethod)} bezahlt. Vielen Dank." else "Zahlung ${payVerb(inv.payMethod)} bei Übergabe bzw. Fertigstellung."
            else notes += "Bitte überweisen Sie den Betrag bis ${fmtDate(inv.dueDate.ifBlank { inv.date })} unter Angabe der Rechnungsnummer auf das unten genannte Konto."
            if (!paidNow) payAltText(inv).let { if (it.isNotBlank()) notes += it }
            if (!paidNow) payLinkUrl(inv)?.let { notes += "Zahlung per PayPal: $it" }
        }
        huNotice(inv)?.let { notes += it }
        for (n in notes) {
            for (part in n.split("\n")) {
                var cur = ""
                for (w in part.split(" ")) {
                    val test = if (cur.isEmpty()) w else "$cur $w"
                    if (ink.measureText(test) > 500f && cur.isNotEmpty()) { if (y > 770) cv = newPage(); cv.drawText(cur, ML, y, ink); y += 12f; cur = w } else cur = test
                }
                if (cur.isNotEmpty()) { if (y > 770) cv = newPage(); cv.drawText(cur, ML, y, ink); y += 12f }
            }
            y += 4
        }
        val custBmp = if (inv.custSig.isNotBlank()) decodeSig(inv.custSig) else null
        val showIssuer = inv.sign && sig != null
        if (showIssuer || inv.offer) {
            if (y > (if (inv.offer) 630 else 690)) cv = newPage()
            y += 10
            if (inv.offer && inv.custSig.isBlank() && inv.custSigDate.isBlank()) {
                val s = inv.seller
                val until = fmtDate(inv.dueDate.ifBlank { inv.date })
                val hint = "Zur Annahme bitte dieses Angebot unterschreiben und bis zum $until zurücksenden" +
                    (if (s.email.isNotBlank()) " per E-Mail an ${s.email}" else "") +
                    (if (s.street.isNotBlank()) (if (s.email.isNotBlank()) " oder" else "") + " per Post an ${s.name}, ${s.street}, ${s.zip} ${s.city}" else "") + "."
                var cur = ""
                for (w in hint.split(" ")) {
                    val test = if (cur.isEmpty()) w else "$cur $w"
                    if (bold.measureText(test) > 500f && cur.isNotEmpty()) { cv.drawText(cur, ML, y, bold); y += 13f; cur = w } else cur = test
                }
                if (cur.isNotEmpty()) { cv.drawText(cur, ML, y, bold); y += 13f }
                y += 8
            }
            val top = y
            val boxH = 46f
            val dark = Paint(line).apply { color = Color.GRAY }
            fun put(b: android.graphics.Bitmap, x: Float) {
                val sc = minOf(190f / b.width, boxH / b.height)
                val w = b.width * sc; val h = b.height * sc
                cv.drawBitmap(b, null, android.graphics.RectF(x, top + boxH - h, x + w, top + boxH), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            if (showIssuer) put(sig!!, ML)
            cv.drawLine(ML, top + boxH + 2, ML + 200f, top + boxH + 2, dark)
            cv.drawText(if (inv.offer) "Unterschrift ${inv.seller.name}".take(48) else "Unterschrift", ML, top + boxH + 14, small)
            if (inv.offer) {
                if (custBmp != null) put(custBmp, 330f)
                cv.drawLine(330f, top + boxH + 2, 330f + 200f, top + boxH + 2, dark)
                cv.drawText(if (inv.custSigDate.isNotBlank()) "Angenommen am ${fmtDate(inv.custSigDate)}" else "Angenommen: Datum, Unterschrift Kunde", 330f, top + boxH + 14, small)
            }
            y = top + boxH + 24
        }
        val giro = epcPayload(inv)
        val pay = payLinkUrl(inv)
        if (giro != null || pay != null) {
            val size = 96f
            fun qr(payload: String, x0: Float, y0: Float, l1: String, l2: String) {
                try {
                    val bits = com.google.zxing.qrcode.QRCodeWriter().encode(
                        payload, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
                        mapOf(com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8", com.google.zxing.EncodeHintType.MARGIN to 0,
                            com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M)
                    )
                    val cell = size / bits.width
                    val black = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
                    for (xx in 0 until bits.width) for (yy in 0 until bits.height) {
                        if (bits.get(xx, yy)) cv.drawRect(x0 + xx * cell, y0 + yy * cell, x0 + (xx + 1) * cell, y0 + (yy + 1) * cell, black)
                    }
                    cv.drawText(l1, x0 + size + 10, y0 + 40, small)
                    cv.drawText(l2, x0 + size + 10, y0 + 52, small)
                } catch (e: Exception) {}
            }
            if (y > 772 - size - 8) cv = newPage()
            y = 772 - size
            if (giro != null) qr(giro, ML, y, "GiroCode für die Überweisung:", "mit der Banking-App scannen.")
            if (pay != null) qr(pay, if (giro != null) 310f else ML, y, "PayPal: Scannen und bezahlen.", "Betrag ist eingetragen.")
            y += size + 8
        }
        pg?.let { footer(c!!); doc.finishPage(it) }
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
    }
}
