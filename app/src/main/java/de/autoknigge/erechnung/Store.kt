package de.autoknigge.erechnung

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Daten des Nutzers: Unternehmen, Kunden, Rechnungen. Liegen nur auf dem Handy (und im gewählten Sicherungsordner). */
class Data(
    var company: Party = Party(),
    var customers: MutableList<Party> = mutableListOf(),
    var invoices: MutableList<Invoice> = mutableListOf(),
    var prefix: String = "",
    var kleinunternehmer: Boolean = false,
    var payDays: Int = 14,
    var catalog: MutableList<CatItem> = mutableListOf(),
    var defaultVat: Double = 19.0,
    var autoCatalog: Boolean = true,
    /** Name des geladenen Katalogs (ein Unternehmen nutzt nur einen Katalog) */
    var catalogName: String = "",
    /** Feste Kennung des geladenen Katalogs (Dateiname) und gemerkte Preise früherer Kataloge, siehe Merker.kt */
    var catalogId: String = "",
    var catalogMerker: JSONObject = JSONObject(),
    /** eigene Unterschrift als PNG (Base64) */
    var signature: String = "",
    /** Standard-Skonto für neue Rechnungen (0 = keines) */
    var skontoPct: Double = 0.0,
    var skontoDays: Int = 14,
    /** Standard-Zahlart für neue Rechnungen */
    var payMethod: String = "transfer",
    /** Vom Unternehmen angebotene Zahlarten (leer = alle) */
    var payMethods: List<String> = emptyList(),
    /** Nummern gelöschter Entwürfe, die neu vergeben werden dürfen */
    var freeNumbers: MutableList<String> = mutableListOf(),
    /** Fahrzeugdaten (Kennzeichen, FIN, HSN/TSN …) auf Rechnungen erfassen: für Kfz, Karosserie, Lackierer */
    var vehicleMode: Boolean = false,
    /** Welche Bezugsobjekt-Arten dieses Unternehmen erfasst (Objekte.types ids) */
    var objTypes: MutableList<String> = mutableListOf(),
    var objTypesInit: Boolean = false,
    /** Abgleich mit dem PC: Änderungszeiten/Löschungen und die (nur in der Webversion gepflegten) Eingangsrechnungen bleiben erhalten */
    var sync: JSONObject = JSONObject(),
    /** Eigene Pakete (Pauschalen), siehe Pakete.kt */
    var pakete: JSONArray = JSONArray(),
    var expenses: JSONArray = JSONArray(),
    /** Papierkorb: gelöschte Belege/Kunden/Eingangsrechnungen, 30 Tage lang zurückholbar */
    var trash: JSONArray = JSONArray()
)

/** Eintrag im Positionskatalog (Vorlage für eine Rechnungsposition). */
data class CatItem(val cat: String, val text: String, val unit: String = "C62", val price: Double = 0.0, val vat: Double = 19.0, val nr: String = "")

/**
 * Vergibt fehlende Artikelnummern (immer dreistellig). Eigene Einträge werden vom Ende des Gruppenbereichs
 * rückwärts nummeriert (z. B. 449, 448 …), die Katalogeinträge zählen vorn aufwärts (401, 402 …).
 * So kommen sich eigene Einträge und spätere Katalog-Erweiterungen kaum in die Quere.
 */
fun assignNumbers(list: MutableList<CatItem>) {
    fun code(c: CatItem): Int = c.cat.trim().takeWhile { it.isDigit() }.take(3).toIntOrNull() ?: 900
    val codes = list.map { code(it) }.distinct().sorted()
    /** Letzte Nummer des Bereichs: bis zur nächsten Rubrik (volle 25er-Stelle), sonst bis zum Hunderter. */
    fun end(c: Int): Int {
        val next = codes.firstOrNull { it > c && it % 25 == 0 }
        return minOf((next ?: ((c / 100 + 1) * 100)) - 1, 999)
    }
    fun fmt(n: Int) = n.toString().padStart(3, '0')
    val used = list.map { it.nr }.filter { it.isNotBlank() && it.all { ch -> ch.isDigit() } }.toHashSet()
    val need = list.indices.filter { list[it].nr.isBlank() || !list[it].nr.all { ch -> ch.isDigit() } }
        .sortedWith(compareBy({ list[it].cat }, { list[it].nr }, { it }))
    for (i in need) {
        val c = code(list[i])
        var n = end(c)
        while (n > c && fmt(n) in used) n--
        if (n <= c) { n = c + 1; while (n <= 999 && fmt(n) in used) n++ }
        if (n > 999) { n = 1000; while (n.toString() in used) n++ }
        val s = if (n < 1000) fmt(n) else n.toString()
        used += s; list[i] = list[i].copy(nr = s)
    }
}

object Store {
    private fun file(ctx: Context, i: Int = Profiles.active(ctx)) = Profiles.dataFile(ctx, i)

    fun objsToJson(l: List<Obj>) = JSONArray().apply { l.forEach { ob -> put(JSONObject().put("id", ob.id).put("type", ob.type).put("f", JSONObject().apply { ob.f.forEach { (k, v) -> put(k, v) } })) } }
    fun objsFrom(a: JSONArray?): List<Obj> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { k ->
        a.optJSONObject(k)?.let { j ->
            val fj = j.optJSONObject("f") ?: JSONObject()
            Obj(j.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }, j.optString("type"), fj.keys().asSequence().associateWith { key -> fj.optString(key) })
        }
    }

    fun partyToJson(p: Party) = JSONObject().apply {
        put("name", p.name); put("contact", p.contact); put("street", p.street); put("zip", p.zip); put("city", p.city)
        put("country", p.country); put("vatId", p.vatId); put("taxNo", p.taxNo); put("email", p.email); put("phone", p.phone); put("mobile", p.mobile)
        put("iban", p.iban); put("bic", p.bic); put("bank", p.bank); put("payLink", p.payLink); put("leitweg", p.leitweg); put("kind", p.kind); put("payMethods", JSONArray().apply { p.payMethods.forEach { m -> put(m) } })
        put("objs", objsToJson(p.objs))
        if (p.discountPct > 0.0) put("discountPct", p.discountPct)
        if (p.hourlyRate > 0.0) put("hourlyRate", p.hourlyRate)
        put("vehicles", JSONArray().apply { p.vehicles.forEach { v -> put(JSONObject().put("plate", v.plate).put("fin", v.fin).put("make", v.make).put("ez", v.ez).put("hsn", v.hsn).put("tsn", v.tsn).put("hu", v.hu)) } })
    }

    fun partyFrom(o: JSONObject) = Party(
        name = o.optString("name"), contact = o.optString("contact"), street = o.optString("street"), zip = o.optString("zip"),
        city = o.optString("city"), country = o.optString("country", "DE").ifBlank { "DE" }, vatId = o.optString("vatId"),
        taxNo = o.optString("taxNo"), email = o.optString("email"), phone = o.optString("phone"), mobile = o.optString("mobile"), iban = o.optString("iban"),
        bic = o.optString("bic"), bank = o.optString("bank"), payLink = o.optString("payLink"), leitweg = o.optString("leitweg"), kind = o.optString("kind"),
        payMethods = (o.optJSONArray("payMethods") ?: JSONArray()).let { a -> (0 until a.length()).map { k -> a.optString(k) } },
        objs = objsFrom(o.optJSONArray("objs")),
        discountPct = o.optDouble("discountPct", 0.0).let { if (it.isNaN()) 0.0 else it }, hourlyRate = o.optDouble("hourlyRate", 0.0).let { if (it.isNaN()) 0.0 else it },
        vehicles = (o.optJSONArray("vehicles") ?: JSONArray()).let { a -> (0 until a.length()).map { k -> a.optJSONObject(k)?.let { j -> Vehicle(j.optString("plate"), j.optString("fin"), j.optString("make"), j.optString("ez"), j.optString("hsn"), j.optString("tsn"), j.optString("hu")) } ?: Vehicle() } }
    )

    fun invToJson(i: Invoice) = JSONObject().apply {
        put("id", i.id); put("number", i.number); put("date", i.date); put("serviceDate", i.serviceDate); put("dueDate", i.dueDate)
        put("seller", partyToJson(i.seller)); put("buyer", partyToJson(i.buyer))
        put("positions", JSONArray().apply {
            i.positions.forEach { p ->
                put(JSONObject().put("desc", p.desc).put("qty", p.qty).put("unit", p.unit).put("price", p.price).put("vat", p.vat))
            }
        })
        put("note", i.note); put("kleinunternehmer", i.kleinunternehmer); put("buyerRef", i.buyerRef); put("orderRef", i.orderRef); put("plate", i.plate); put("fin", i.fin); put("vehMake", i.vehMake); put("vehEz", i.vehEz); put("huDate", i.huDate); put("objs", objsToJson(i.objs)); put("hsn", i.hsn); put("tsn", i.tsn); put("propertyAddr", i.propertyAddr)
        put("paid", i.paid); put("credit", i.credit); put("refNumber", i.refNumber); put("exported", i.exported)
        put("offer", i.offer); put("receipt", i.receipt); put("offerRef", i.offerRef); put("convertedTo", i.convertedTo)
        put("discountPct", i.discountPct); put("skontoPct", i.skontoPct); put("skontoDays", i.skontoDays)
        put("payments", JSONArray().apply { i.payments.forEach { p -> put(JSONObject().put("date", p.date).put("amount", p.amount).put("discount", p.discount)) } })
        put("payMethod", i.payMethod); put("payAlt", JSONArray().apply { i.payAlt.forEach { m -> put(m) } }); put("cashSale", i.cashSale); put("reminders", JSONArray().apply { i.reminders.forEach { r -> put(r) } }); put("sign", i.sign); put("custSig", i.custSig); put("custSigDate", i.custSigDate)
    }

    fun invFrom(o: JSONObject): Invoice {
        val arr = o.optJSONArray("positions") ?: JSONArray()
        val pos = (0 until arr.length()).map {
            val p = arr.getJSONObject(it)
            Position(p.optString("desc"), p.optDouble("qty", 1.0), p.optString("unit", "C62"), p.optDouble("price", 0.0), p.optDouble("vat", 19.0))
        }
        return Invoice(
            id = o.optString("id"), number = o.optString("number"), date = o.optString("date"), serviceDate = o.optString("serviceDate"),
            dueDate = o.optString("dueDate"), seller = partyFrom(o.optJSONObject("seller") ?: JSONObject()),
            buyer = partyFrom(o.optJSONObject("buyer") ?: JSONObject()), positions = pos, note = o.optString("note"),
            kleinunternehmer = o.optBoolean("kleinunternehmer"), buyerRef = o.optString("buyerRef"), orderRef = o.optString("orderRef"), plate = o.optString("plate"), fin = o.optString("fin"), vehMake = o.optString("vehMake"), vehEz = o.optString("vehEz"), huDate = o.optString("huDate"), objs = objsFrom(o.optJSONArray("objs")), hsn = o.optString("hsn"), tsn = o.optString("tsn"), propertyAddr = o.optString("propertyAddr"),
            paid = o.optBoolean("paid"), credit = o.optBoolean("credit"), refNumber = o.optString("refNumber"), exported = o.optBoolean("exported"),
            offer = o.optBoolean("offer"), receipt = o.optBoolean("receipt"), offerRef = o.optString("offerRef"), convertedTo = o.optString("convertedTo"),
            discountPct = o.optDouble("discountPct", 0.0), skontoPct = o.optDouble("skontoPct", 0.0), skontoDays = o.optInt("skontoDays", 0),
            payments = (o.optJSONArray("payments") ?: JSONArray()).let { a -> (0 until a.length()).map { k -> a.getJSONObject(k).let { p -> Payment(p.optString("date"), p.optDouble("amount", 0.0), p.optDouble("discount", 0.0)) } } },
            sign = o.optBoolean("sign"), custSig = o.optString("custSig"), custSigDate = o.optString("custSigDate"),
            payMethod = o.optString("payMethod", "transfer").ifBlank { "transfer" },
            payAlt = (o.optJSONArray("payAlt") ?: JSONArray()).let { a -> (0 until a.length()).map { k -> a.optString(k) } },
            cashSale = o.optBoolean("cashSale"),
            reminders = (o.optJSONArray("reminders") ?: JSONArray()).let { a -> (0 until a.length()).map { k -> a.optString(k) } }
        )
    }

    fun toJson(d: Data): String = toJsonObject(d).toString()

    fun toJsonObject(d: Data): JSONObject = JSONObject().apply {
        put("company", partyToJson(d.company))
        put("customers", JSONArray().apply { d.customers.forEach { put(partyToJson(it)) } })
        put("invoices", JSONArray().apply { d.invoices.forEach { put(invToJson(it)) } })
        put("vehicleMode", d.vehicleMode); put("objTypes", JSONArray().apply { d.objTypes.forEach { put(it) } }); put("objTypesInit", d.objTypesInit); put("prefix", d.prefix); put("prefixV2", true); put("kleinunternehmer", d.kleinunternehmer); put("payDays", d.payDays)
        put("catalog", catToJson(d.catalog)); put("defaultVat", d.defaultVat); put("autoCatalog", d.autoCatalog); put("catalogName", d.catalogName); put("catalogId", d.catalogId); put("catalogMerker", d.catalogMerker); put("signature", d.signature); put("skontoPct", d.skontoPct); put("skontoDays", d.skontoDays); put("payMethod", d.payMethod); put("payMethods", JSONArray().apply { d.payMethods.forEach { m -> put(m) } }); put("freeNumbers", JSONArray().apply { d.freeNumbers.forEach { put(it) } })
        put("pakete", d.pakete)
        if (d.expenses.length() > 0) put("expenses", d.expenses)
        if (d.trash.length() > 0) put("trash", d.trash)
        Sync.stamp(this, System.currentTimeMillis()) { d.sync }
        d.sync = optJSONObject("sync") ?: JSONObject()
    }

    private const val TRASH_DAYS = 30L

    /** Legt einen gelöschten Eintrag in den Papierkorb (kind: invoice, customer, expense). */
    fun trashAdd(d: Data, kind: String, label: String, item: JSONObject) {
        d.trash.put(JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("kind", kind).put("label", label).put("deletedAt", System.currentTimeMillis()).put("item", item))
    }

    /** Entfernt Einträge, die länger als 30 Tage im Papierkorb liegen. */
    fun trashPurge(d: Data) {
        val now = System.currentTimeMillis(); val keep = JSONArray()
        for (i in 0 until d.trash.length()) { val o = d.trash.optJSONObject(i) ?: continue; if (now - o.optLong("deletedAt") < TRASH_DAYS * 86400000L) keep.put(o) }
        if (keep.length() != d.trash.length()) d.trash = keep
    }

    /** Holt einen Eintrag aus dem Papierkorb zurück. Liefert false, wenn es ihn schon wieder gibt oder er unbekannt ist. */
    fun trashRestore(d: Data, id: String): Boolean {
        var found: JSONObject? = null; val keep = JSONArray()
        for (i in 0 until d.trash.length()) { val o = d.trash.optJSONObject(i) ?: continue; if (found == null && o.optString("id") == id) found = o else keep.put(o) }
        val e = found ?: return false; val item = e.optJSONObject("item") ?: return false
        when (e.optString("kind")) {
            "invoice" -> { val inv = invFrom(item); if (d.invoices.none { it.id == inv.id }) d.invoices.add(inv) }
            "customer" -> { val c = partyFrom(item); if (d.customers.none { it.name.equals(c.name, true) && it.zip == c.zip }) d.customers.add(c) }
            "expense" -> d.expenses.put(item)
        }
        d.trash = keep; return true
    }

    fun catToJson(l: List<CatItem>) = JSONArray().apply {
        l.forEach { put(JSONObject().put("kat", it.cat).put("text", it.text).put("einheit", it.unit).put("preis", it.price).put("ust", it.vat).put("nr", it.nr)) }
    }

    fun catFrom(a: JSONArray?): MutableList<CatItem> {
        val out = mutableListOf<CatItem>()
        if (a == null) return out
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val t = o.optString("text").trim()
            if (t.isBlank()) continue
            out += CatItem(o.optString("kat", "910 Sonstiges").ifBlank { "910 Sonstiges" }.trim(), t, o.optString("einheit", "C62").ifBlank { "C62" }, o.optDouble("preis", 0.0).let { if (it.isNaN()) 0.0 else it }, o.optDouble("ust", 19.0).let { if (it.isNaN()) 19.0 else it }, o.optString("nr").trim())
        }
        return out
    }

    /** Liest eine Katalogdatei (Format "e-rechnung-katalog"); null, wenn die Datei nicht passt. */
    /** Bezugsobjekt-Arten, die zum Gewerbe des Katalogs gehören (Schlüssel "objekte" in der Katalogdatei). */
    fun catalogTypes(text: String): List<String> = try {
        val a = JSONObject(text).optJSONArray("objekte")
        if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    } catch (e: Exception) { emptyList() }

    fun parseCatalog(text: String): Pair<String, List<CatItem>>? = try {
        val o = JSONObject(text)
        if (o.optString("format") != "e-rechnung-katalog") null
        else Pair(o.optString("name", "Katalog"), catFrom(o.optJSONArray("positionen")))
    } catch (e: Exception) { null }

    fun catalogFile(name: String, l: List<CatItem>): String = JSONObject().put("format", "e-rechnung-katalog").put("version", 1)
        .put("name", name).put("positionen", catToJson(l)).toString(1)

    fun fromJson(text: String): Data? = try {
        val o = JSONObject(text)
        val cs = o.optJSONArray("customers") ?: JSONArray()
        val iv = o.optJSONArray("invoices") ?: JSONArray()
        Data(
            company = partyFrom(o.optJSONObject("company") ?: JSONObject()),
            customers = (0 until cs.length()).map { partyFrom(cs.getJSONObject(it)) }.toMutableList(),
            invoices = (0 until iv.length()).map { invFrom(iv.getJSONObject(it)) }.toMutableList(),
            prefix = o.optString("prefix", "").let { if (!o.optBoolean("prefixV2") && it == "RE-") "" else it }, kleinunternehmer = o.optBoolean("kleinunternehmer"), payDays = o.optInt("payDays", 14),
            catalog = catFrom(o.optJSONArray("catalog")), defaultVat = o.optDouble("defaultVat", 19.0), autoCatalog = o.optBoolean("autoCatalog", true), catalogName = o.optString("catalogName", ""), catalogId = o.optString("catalogId", ""), catalogMerker = o.optJSONObject("catalogMerker") ?: JSONObject(),
            signature = o.optString("signature", ""), skontoPct = o.optDouble("skontoPct", 0.0), skontoDays = o.optInt("skontoDays", 14), payMethod = o.optString("payMethod", "transfer").ifBlank { "transfer" },
            payMethods = (o.optJSONArray("payMethods") ?: JSONArray()).let { a -> (0 until a.length()).map { k -> a.optString(k) } },
            vehicleMode = o.optBoolean("vehicleMode", false) || (!o.optBoolean("objTypesInit", false) && Regex("(?i)kfz|autolack|karosserie|fahrzeugbau|reifen").containsMatchIn(o.optString("catalogName", ""))),
            objTypes = (o.optJSONArray("objTypes") ?: JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) }.toMutableList() },
            objTypesInit = o.optBoolean("objTypesInit", false),
            freeNumbers = (o.optJSONArray("freeNumbers") ?: JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) }.toMutableList() },
            sync = o.optJSONObject("sync") ?: JSONObject(), pakete = o.optJSONArray("pakete") ?: JSONArray(), expenses = o.optJSONArray("expenses") ?: JSONArray(), trash = o.optJSONArray("trash") ?: JSONArray()
        )
    } catch (e: Exception) { null }

    fun load(ctx: Context, i: Int = Profiles.active(ctx)): Data {
        val f = file(ctx, i)
        if (!f.exists()) return Data()
        val text = f.readText()
        val d = fromJson(text)
        if (d == null && text.isNotBlank()) {
            // Datei nicht lesbar: Kopie sichern, damit sie nicht durch leere Daten überschrieben wird
            try { File(ctx.filesDir, "daten${Profiles.suffix(i)}-defekt.json").writeText(text) } catch (e: Exception) {}
        }
        return d ?: Data()
    }

    fun save(ctx: Context, d: Data, i: Int = Profiles.active(ctx)) {
        try {
            val json = toJson(d)
            if (d.catalogName.isNotBlank()) ctx.getSharedPreferences("katalog", Context.MODE_PRIVATE).edit().putString("name" + Profiles.suffix(i), d.catalogName).apply()
            val tmp = File(ctx.filesDir, "daten${Profiles.suffix(i)}.json.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(file(ctx, i))) { file(ctx, i).writeText(json); tmp.delete() }
            if (i == Profiles.active(ctx) && Backup.write(ctx, "E-Rechnung-Daten.json", "application/json", json.toByteArray()))
                ctx.getSharedPreferences("sicherung", Context.MODE_PRIVATE).edit().putLong("folder_last", System.currentTimeMillis()).apply()
        } catch (e: Exception) {}
    }

    /** Archiv: erzeugte Dateien bleiben unverändert in der App liegen. */
    fun archiveDir(ctx: Context, i: Int = Profiles.active(ctx)): File = File(ctx.filesDir, "archiv${Profiles.suffix(i)}").also { it.mkdirs() }
}

/** Sicherungsordner (vom Nutzer gewählt, bleibt bei Neuinstallation erhalten). */
object Backup {
    private const val PREFS = "backup"
    private const val KEY = "tree"

    fun tree(ctx: Context): Uri? {
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        val u = Uri.parse(s)
        return if (ctx.contentResolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission }) u else null
    }

    fun setTree(ctx: Context, u: Uri) {
        try {
            ctx.contentResolver.takePersistableUriPermission(
                u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {}
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, u.toString()).apply()
    }

    private fun find(ctx: Context, tree: Uri, name: String): Uri? {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        ctx.contentResolver.query(
            kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
        )?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
        }
        return null
    }

    /** Dateiname im Sicherungsordner: Profil 2 und 3 bekommen einen Vorsatz (P2-, P3-); die Gesamtsicherung (.erbackup) gehört zu keinem Profil. */
    private fun bn(ctx: Context, name: String) = if (name.endsWith(".erbackup")) name else Profiles.tag(Profiles.active(ctx)) + name

    fun write(ctx: Context, nameIn: String, mime: String, bytes: ByteArray): Boolean {
        val name = bn(ctx, nameIn)
        val tree = tree(ctx) ?: return false
        return try {
            val f = find(ctx, tree, name) ?: DocumentsContract.createDocument(
                ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)), mime, name
            ) ?: return false
            ctx.contentResolver.openOutputStream(f, "wt")?.use { it.write(bytes) } != null
        } catch (e: Exception) { false }
    }

    fun read(ctx: Context, tree: Uri, nameIn: String): ByteArray? = try {
        find(ctx, tree, bn(ctx, nameIn))?.let { f -> ctx.contentResolver.openInputStream(f)?.use { it.readBytes() } }
    } catch (e: Exception) { null }

    fun delete(ctx: Context, nameIn: String): Boolean {
        val name = bn(ctx, nameIn)
        val tree = tree(ctx) ?: return false
        return try { find(ctx, tree, name)?.let { DocumentsContract.deleteDocument(ctx.contentResolver, it) } ?: false } catch (e: Exception) { false }
    }
}
