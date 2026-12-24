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

    fun docName(inv: Invoice) = if (inv.offer) "Angebot" else if (inv.credit) "Gutschrift" else "Rechnung"

    /** Text zum Skonto für das PDF (null = kein Skonto vereinbart). */
    fun skontoLine(inv: Invoice): String? {
        val sk = skontoAmount(inv)
        if (sk.signum() <= 0) return null
        val pct = qtyText(inv.skontoPct)
        return if (inv.offer) "Bei Zahlung der Rechnung per Überweisung innerhalb von ${inv.skontoDays} Tagen nach Rechnungsdatum gewähren wir $pct % Skonto."
        else "Bei Zahlung per Überweisung bis ${fmtDate(skontoUntil(inv))} gewähren wir $pct % Skonto (${money(sk)} €). Zu zahlen sind dann ${money(totals(inv).gross.subtract(sk))} €."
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
            val l1 = listOf(s.name, "${s.street}, ${s.zip} ${s.city}", s.email, s.phone).filter { it.isNotBlank() }.joinToString("  ·  ")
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
            kv(if (inv.offer) "Angebots-Nr." else if (inv.credit) "Gutschrift-Nr." else "Rechnungs-Nr.", inv.number)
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

        fun tableHead(cv: Canvas) {
            cv.drawText("Pos", ML, y, bold); cv.drawText("Beschreibung", ML + 28, y, bold)
            cv.drawText("Menge", 370f, y, rightBold); cv.drawText("Einzelpreis", 440f, y, rightBold)
            cv.drawText("USt", 480f, y, rightBold); cv.drawText("Gesamt", MR, y, rightBold)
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
                if (ink.measureText(test) > 250f && lineTxt.isNotEmpty()) { lines += lineTxt; lineTxt = w } else lineTxt = test
            }
            if (lineTxt.isNotEmpty()) lines += lineTxt
            cv.drawText("${qtyText(p.qty)} ${unitName(p.unit)}", 370f, y, right)
            cv.drawText(money(bd(p.price)), 440f, y, right)
            cv.drawText(if (inv.kleinunternehmer) "–" else "${qtyText(p.vat)} %", 480f, y, right)
            cv.drawText(money(lineTotal(p)), MR, y, right)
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
        y += 2; sum(if (inv.offer) "Angebotssumme" else if (inv.credit) "Gutschriftbetrag" else "Rechnungsbetrag", t.gross, true)
        y += 14
        val notes = mutableListOf<String>()
        if (inv.kleinunternehmer) notes += "Gemäß § 19 UStG wird keine Umsatzsteuer berechnet."
        if (inv.note.isNotBlank()) notes += inv.note.trim()
        if (inv.offer) notes += "Dieses Angebot ist gültig bis ${fmtDate(inv.dueDate.ifBlank { inv.date })}."
        skontoLine(inv)?.let { notes += it }
        if (!inv.credit && !inv.offer) {
            val paidNow = payState(inv) == 2 && inv.payments.isNotEmpty()
            val last = inv.payments.lastOrNull()?.date.orEmpty()
            when (inv.payMethod) {
                "cash" -> notes += if (paidNow) "Der Betrag wurde am ${fmtDate(last)} bar bezahlt. Vielen Dank." else "Zahlung bar bei Übergabe bzw. Fertigstellung."
                "card" -> notes += if (paidNow) "Der Betrag wurde am ${fmtDate(last)} per Karte bezahlt. Vielen Dank." else "Zahlung per Karte vor Ort bei Übergabe bzw. Fertigstellung."
                else -> notes += "Bitte überweisen Sie den Betrag bis ${fmtDate(inv.dueDate.ifBlank { inv.date })} unter Angabe der Rechnungsnummer auf das unten genannte Konto."
            }
        }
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
            if (y > 690) cv = newPage()
            y += 10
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
        epcPayload(inv)?.let { payload ->
            try {
                val bits = com.google.zxing.qrcode.QRCodeWriter().encode(
                    payload, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
                    mapOf(com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8", com.google.zxing.EncodeHintType.MARGIN to 0,
                        com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M)
                )
                val size = 96f
                if (y > 772 - size - 8) cv = newPage()
                y = 772 - size
                val cell = size / bits.width
                val black = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
                for (xx in 0 until bits.width) for (yy in 0 until bits.height) {
                    if (bits.get(xx, yy)) cv.drawRect(ML + xx * cell, y + yy * cell, ML + (xx + 1) * cell, y + (yy + 1) * cell, black)
                }
                cv.drawText("GiroCode: Mit der Banking-App scannen,", ML + size + 14, y + 40, ink)
                cv.drawText("dann sind IBAN, Betrag und Verwendungszweck ausgefüllt.", ML + size + 14, y + 53, ink)
                y += size + 8
            } catch (e: Exception) {}
        }
        pg?.let { footer(c!!); doc.finishPage(it) }
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray()
    }
}
