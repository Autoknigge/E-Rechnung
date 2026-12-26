package de.autoknigge.erechnung

import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import java.io.File
import java.math.BigDecimal
import java.util.Calendar

/** E-Rechnung – Rechnungen und Gutschriften als XRechnung (XML) und ZUGFeRD (PDF mit XML) schreiben. */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val URL_HOME = "https://autoknigge.de"
        private const val URL_APPS = "https://autoknigge.de/apps/"
        private const val URL_IMPRINT = "https://autoknigge.de/impressum"
        private const val URL_PRIVACY = "https://autoknigge.de/e-rechnung/datenschutz.html"
        private val GOLD = Color.parseColor("#D4AF37")
        private val INK = Color.parseColor("#F3EBCB")
        private val DIM = Color.parseColor("#A9B8AE")
        private val BAD = Color.parseColor("#FF8A7A")
        private val GOOD = Color.parseColor("#8FE3A5")
        private val PANEL = Color.parseColor("#1A2C20")
        private val FIELD = Color.parseColor("#0F1B14")
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val KATALOG_URL = "https://autoknigge.de/e-rechnung/kataloge/"
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private lateinit var data: Data
    private lateinit var content: FrameLayout
    private lateinit var adBox: FrameLayout
    private lateinit var adManager: AdManager
    private val adLink: TextView by lazy { TextView(this).apply {
        text = "Werbe-Einstellungen"; textSize = 16f; gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(14), dp(13), dp(14), dp(13)); setTextColor(GOLD)
        background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(dp(2), GOLD); cornerRadius = dp(14).toFloat() }
    } }
    private val backStack = ArrayList<() -> Unit>()
    private var current: () -> Unit = {}

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private val restorePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) askRestore(uri) }
    private var signedFor: String? = null
    private val signedPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = signedFor; signedFor = null
        val inv = data.invoices.firstOrNull { it.id == id }
        if (uri != null && inv != null) try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null) {
                val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                val ext = if (mime.contains("pdf") || (bytes.size > 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "%PDF")) "pdf" else if (mime.contains("png")) "png" else "jpg"
                val name = "${safe(inv.number)}_unterschrieben.$ext"
                File(Store.archiveDir(this), name).writeBytes(bytes)
                Backup.write(this, name, mime, bytes)
                val i = data.invoices.indexOf(inv)
                data.invoices[i] = inv.copy(custSigDate = inv.custSigDate.ifBlank { today() }); persist()
                Toast.makeText(this, "Im Archiv abgelegt: $name", Toast.LENGTH_LONG).show()
                viewInvoice(data.invoices[i])
            }
        } catch (e: Exception) { Toast.makeText(this, "Datei konnte nicht gelesen werden.", Toast.LENGTH_LONG).show() }
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            Backup.setTree(this, uri)
            val bytes = Backup.read(this, uri, "E-Rechnung-Daten.json")
            val restored = bytes?.let { Store.fromJson(String(it)) }
            if (restored != null && (data.invoices.isEmpty() && data.customers.isEmpty())) {
                data = restored
                Toast.makeText(this, "Daten aus dem Sicherungsordner wiederhergestellt", Toast.LENGTH_LONG).show()
            }
            if (!Logo.exists(this)) Backup.read(this, uri, Logo.BACKUP_NAME)?.let { Logo.putBytes(this, it) }
            persist()
            current()
        }
    }

    private val catPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val rawCat = try { contentResolver.openInputStream(uri)?.use { String(it.readBytes(), Charsets.UTF_8) } } catch (e: Exception) { null }
            val parsed = rawCat?.let { Store.parseCatalog(it) }
            pendingTypes = rawCat?.let { Store.catalogTypes(it) }
            if (parsed == null || parsed.second.isEmpty()) Toast.makeText(this, "Das ist keine gültige Katalogdatei.", Toast.LENGTH_LONG).show()
            else useCatalog(parsed.second, parsed.first) { current() }
        }
        current()
    }

    private var pendingTypes: List<String>? = null

    /** Übernimmt die zum Gewerbe des Katalogs passenden Bezugsobjekt-Arten (Fahrzeug, Immobilie, Tier, Pferd …). */
    private fun applyCatalogTypes() {
        val t = pendingTypes; pendingTypes = null
        if (t == null) return
        data.vehicleMode = "fahrzeug" in t
        data.objTypes = t.filter { it != "fahrzeug" && Objekte.type(it) != null }.toMutableList()
        data.objTypesInit = true
    }

    /** Ältere Daten: Arten der Bezugsobjekte einmal aus der Katalogliste der Webseite holen. */
    private fun ensureObjTypes() {
        if (data.objTypesInit || data.catalogName.isBlank()) return
        val name = data.catalogName
        Thread {
            val t = try {
                val a = org.json.JSONObject(fetch(KATALOG_URL + "index.json") ?: "").getJSONArray("kataloge")
                val e = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("name").equals(name, true) }
                e?.optJSONArray("objekte")?.let { ar -> (0 until ar.length()).map { ar.getString(it) } }
            } catch (e: Exception) { null }
            runOnUiThread {
                if (t != null && !data.objTypesInit) {
                    pendingTypes = t; applyCatalogTypes(); persist()
                    if (t.isNotEmpty()) Toast.makeText(this, "Für dein Gewerbe sind jetzt Zusatzangaben aktiv (bei Kunden und Rechnung).", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** Sind eigene Preise, Einträge oder Pakete vorhanden, vorher eine Datensicherung vorschlagen. */
    private fun suggestBackup(go: () -> Unit) {
        val ind = Merker.individual(data.catalog).size
        val pk = paketList().size
        if (ind == 0 && pk == 0) { go(); return }
        AlertDialog.Builder(this).setTitle("Erst eine Datensicherung machen?")
            .setMessage("Du hast schon Eigenes eingetragen: " + listOf(if (ind > 0) "$ind eigene Preise oder Einträge im Katalog" else "", if (pk > 0) "$pk Pakete" else "").filter { it.isNotBlank() }.joinToString(" und ") + ". Eine Datensicherung ist der sicherste Weg, nichts zu verlieren. Sie dauert nur einen Moment.")
            .setPositiveButton("Sicherung jetzt senden") { _, _ -> sendBackup(); Toast.makeText(this, "Starte die Aktion danach noch einmal.", Toast.LENGTH_LONG).show() }
            .setNeutralButton("Weiter ohne Sicherung") { _, _ -> go() }
            .setNegativeButton("Abbrechen", null).show()
    }

    /** Preise zurück auf „offen“ und eigene Einträge löschen. Der Katalog bleibt. Pakete bleiben. */
    private fun resetMyChanges() = suggestBackup {
        AlertDialog.Builder(this).setTitle("Meine Änderungen entfernen?")
            .setMessage("Alle von dir eingetragenen Preise werden wieder leer, und deine eigenen Einträge in „950 Eigene Positionen“ werden gelöscht. Der Katalog bleibt. Deine Rechnungen und Pakete bleiben unverändert. Die Änderungen werden nicht gemerkt.\n\nHinweis: Hast du bei einem Eintrag nur die Einheit oder den Steuersatz geändert, bleibt das stehen. Für den vollen Auslieferungszustand lade den Katalog über „Katalogauswahl online“ neu, mit „Ohne Übernahme“.")
            .setPositiveButton("Entfernen") { _, _ ->
                val n = data.catalog.count { it.price != 0.0 || Merker.isOwn(it) }
                data.catalog.removeAll { Merker.isOwn(it) }
                for (i in data.catalog.indices) if (data.catalog[i].price != 0.0) data.catalog[i] = data.catalog[i].copy(price = 0.0)
                data.catalogMerker.remove(Merker.key(data.catalogName))
                assignNumbers(data.catalog); persist()
                Toast.makeText(this, "$n Änderungen entfernt", Toast.LENGTH_LONG).show(); catalog()
            }.setNegativeButton("Abbrechen", null).show()
    }

    /** Katalog entfernen, damit der Nutzer einen eigenen aufbauen kann. Der Standardkatalog lässt sich jederzeit wieder laden. */
    private fun startOwnCatalog() = suggestBackup {
        AlertDialog.Builder(this).setTitle("Eigenen Katalog neu beginnen?")
            .setMessage("Der geladene Katalog (${data.catalog.size} Einträge) wird entfernt, und du baust danach deinen eigenen auf. Deine Preise und eigenen Einträge werden gemerkt. Deine Rechnungen und Pakete bleiben unverändert.\n\n" +
                "Einen Standardkatalog kannst du jederzeit wieder über „Katalogauswahl online“ laden, die Auswahl bleibt bestehen. Ein eigener Katalog kann nicht mit Standardkatalogen vermischt werden: Lädst du später einen, ersetzt er deinen, nach einer Rückfrage.")
            .setPositiveButton("Neu beginnen") { _, _ ->
                rememberCatalog(); data.catalog.clear(); data.catalogName = ""; data.catalogId = ""
                getSharedPreferences("katalog", MODE_PRIVATE).edit().remove("name" + Profiles.suffix(Profiles.active(this))).apply(); persist()
                Toast.makeText(this, "Katalog entfernt. Lege jetzt eigene Einträge an.", Toast.LENGTH_LONG).show(); catalog()
            }.setNegativeButton("Abbrechen", null).show()
    }

    /** Eigenen Katalog benennen (Standardkataloge behalten ihren Namen). */
    private fun renameCatalog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        val f = field(box, "Name des Katalogs (z. B. Mein Katalog Werkstatt)", data.catalogName)
        AlertDialog.Builder(this).setTitle("Katalog umbenennen").setView(box)
            .setPositiveButton("Speichern") { _, _ ->
                val n = f.text.toString().trim()
                if (n.isNotBlank()) { data.catalogMerker.remove(Merker.key(data.catalogName)); data.catalogName = n; persist(); catalog() }
            }.setNegativeButton("Abbrechen", null).show()
    }

    /** Gemerkte Preise und eigene Einträge für diesen Katalog anbieten (früher benutzt, dann gewechselt oder gelöscht). */
    private fun offerMerker(name: String, id: String, after: () -> Unit) {
        val saved = Merker.find(data.catalogMerker, name, id)
        if (saved == null) { after(); return }
        AlertDialog.Builder(this).setTitle("Frühere Änderungen und Preise einspielen?")
            .setMessage("Für „$name“ hast du schon einmal Preise und eigene Einträge gespeichert (${saved.size} Positionen). Sollen sie wieder eingespielt werden? Schon eingetragene Preise im Katalog bleiben dabei unverändert.")
            .setPositiveButton("Ja, einspielen") { _, _ ->
                val (p, o) = Merker.carry(data.catalog, saved, true)
                assignNumbers(data.catalog); persist()
                Toast.makeText(this, "Eingespielt: $p Preise, $o eigene Einträge", Toast.LENGTH_LONG).show()
                after()
            }
            .setNegativeButton("Nein") { _, _ -> after() }
            .setOnCancelListener { after() }
            .show()
    }

    /** Merkt Individuelles des aktuellen Katalogs, bevor er ersetzt oder gelöscht wird. */
    private fun rememberCatalog() {
        if (data.catalog.isEmpty()) return
        Merker.save(data.catalogMerker, data.catalogName, data.catalogId, data.catalog)
    }

    /** Ein Unternehmen nutzt nur einen Katalog: ist schon ein anderer geladen, wird gefragt. Preise und eigene Einträge werden gemerkt. */
    private fun useCatalog(items: List<CatItem>, name: String, id: String = "", after: () -> Unit) {
        val sameCat = data.catalog.isNotEmpty() && (data.catalogName.equals(name, true) || (id.isNotBlank() && data.catalogId == id))
        if (data.catalog.isEmpty() || sameCat) {
            data.catalogName = name; if (id.isNotBlank()) data.catalogId = id; applyCatalogTypes()
            mergeCatalog(items, name)
            if (sameCat) after() else offerMerker(name, id, after)
            return
        }
        val old = data.catalogName
        val oldName = if (old.isBlank()) "ein anderer Katalog" else "„$old“"
        val keep = data.catalog.toList()
        val (prevText, prevNr) = Merker.preview(keep, items)
        val ind = Merker.individual(keep).size
        val pk = paketList().size
        fun replace(carry: Boolean) {
            rememberCatalog()
            data.catalog.clear(); data.catalogName = name; data.catalogId = id; applyCatalogTypes()
            mergeCatalog(items, name)
            if (carry) {
                val (prices, own) = Merker.carry(data.catalog, keep, false)
                assignNumbers(data.catalog); persist()
                Toast.makeText(this, "Übernommen: $prices Preise, $own eigene Einträge", Toast.LENGTH_LONG).show()
            }
            offerMerker(name, id, after)
        }
        fun switchDialog() {
        AlertDialog.Builder(this).setTitle("Katalog wechseln")
                .setMessage("Geladen ist schon $oldName mit ${data.catalog.size} Einträgen. Ein Unternehmen sollte nur einen Katalog nutzen, damit alle Positionen auf der Rechnung im selben Nummernsystem stehen.\n\n" +
                    "Soll er durch „$name“ ersetzt werden? Deine Rechnungen und Pakete bleiben unverändert. Deine Preise und eigenen Einträge im bisherigen Katalog werden gemerkt. Wählst du ihn später wieder, kannst du sie einspielen.\n\n" +
                    "„Mit meinen Preisen“: Eingetragene Preise, Einheiten und Steuersätze kommen in den neuen Katalog, wenn die Bezeichnung oder die Artikelnummer gleich ist. Bei dir wären das $prevText Preise nach Bezeichnung und $prevNr nach Nummer. Die Nummer gilt nur dann als gleiche Leistung, wenn der neue Katalog dieselbe Nummerierung nutzt (z. B. eine neue Fassung desselben Katalogs). Bei einem Katalog für ein anderes Gewerbe lieber „Ohne Übernahme“ wählen. Eigene Einträge und Positionen mit Preis, die es dort nicht gibt, kommen in „950 Eigene Positionen“.\n\n" +
                    "„Ohne Übernahme“: Der neue Katalog kommt unverändert.")
                .setPositiveButton("Mit meinen Preisen") { _, _ -> replace(true) }
                .setNeutralButton("Ohne Übernahme") { _, _ -> replace(false) }
                .setNegativeButton("Abbrechen", null).show()
        }
        if (ind == 0 && pk == 0) switchDialog()
        else AlertDialog.Builder(this).setTitle("Erst eine Datensicherung machen?")
            .setMessage("Du hast schon Eigenes eingetragen: " + listOf(if (ind > 0) "$ind eigene Preise oder Einträge im Katalog" else "", if (pk > 0) "$pk Pakete" else "").filter { it.isNotBlank() }.joinToString(" und ") + ". Preise und Einträge werden beim Wechsel gemerkt, Pakete bleiben erhalten. Eine Datensicherung ist trotzdem der sicherste Weg, nichts zu verlieren. Sie dauert nur einen Moment.")
            .setPositiveButton("Sicherung jetzt senden") { _, _ -> sendBackup(); Toast.makeText(this, "Wähle den Katalog danach noch einmal.", Toast.LENGTH_LONG).show() }
            .setNeutralButton("Trotzdem wechseln") { _, _ -> switchDialog() }
            .setNegativeButton("Abbrechen", null).show()
    }

    /**
     * Übernimmt einen Katalog. Die Artikelnummern bleiben so, wie sie im Katalog stehen (jeder Katalog zählt ab 001).
     * Schon vorhandene Einträge werden an Gruppe und Nummer des Katalogs angepasst, Preis, Einheit und Steuersatz bleiben.
     * Gleiche Nummern aus verschiedenen Katalogen sind erlaubt, sie unterscheiden sich durch die Gruppe.
     */
    private fun mergeCatalog(items: List<CatItem>, name: String) {
        val byKey = HashMap<String, Int>()
        val byText = HashMap<String, MutableList<Int>>()
        data.catalog.forEachIndexed { i, c -> byKey.putIfAbsent(c.cat + "|" + c.text, i); byText.getOrPut(c.text) { mutableListOf() }.add(i) }
        val taken = HashSet<Int>()
        val fresh = ArrayList<CatItem>()
        var updated = 0; var same = 0
        // Umformulierte Einträge: gleiche Artikelnummer (im alten wie im neuen Katalog nur einmal) = gleiche Leistung, der Preis bleibt
        val newTexts = items.map { it.text }.toHashSet()
        val isNum = { n: String -> n.isNotBlank() && n.all { ch -> ch.isDigit() } }
        val newNrCount = items.filter { isNum(it.nr) }.groupingBy { it.nr }.eachCount()
        val oldNrCount = data.catalog.filter { isNum(it.nr) }.groupingBy { it.nr }.eachCount()
        val byNr = HashMap<String, Int>()
        data.catalog.forEachIndexed { j, c -> if (isNum(c.nr) && oldNrCount[c.nr] == 1 && newNrCount[c.nr] == 1 && c.text !in newTexts) byNr[c.nr] = j }
        for (it in items) {
            val nr = if (isNum(it.nr)) it.nr else ""
            val i0 = byKey[it.cat + "|" + it.text] ?: byText[it.text]?.firstOrNull { j -> j !in taken && data.catalog[j].cat != it.cat }
            val i = i0 ?: byNr[nr]?.takeIf { j -> j !in taken }
            if (i != null && taken.add(i)) {
                val old = data.catalog[i]
                if (i0 == null) { data.catalog[i] = old.copy(cat = it.cat, text = it.text, nr = nr); updated++ }
                else if (old.cat != it.cat || (nr.isNotBlank() && old.nr != nr)) { data.catalog[i] = old.copy(cat = it.cat, nr = nr); updated++ } else same++
            } else if (i != null) same++ else fresh.add(it.copy(nr = nr))
        }
        val firstNew = data.catalog.size
        data.catalog.addAll(fresh)
        // Die Nummern des Katalogs gelten. Hat ein eigener Eintrag des Nutzers dieselbe Nummer, bekommt er die nächste freie.
        val catNrs = items.map { it.nr }.filter { it.isNotBlank() && it.all { ch -> ch.isDigit() } }.toHashSet()
        var renumbered = 0
        for (i in 0 until firstNew) {
            if (i in taken) continue
            if (data.catalog[i].nr in catNrs) { data.catalog[i] = data.catalog[i].copy(nr = ""); renumbered++ }
        }
        assignNumbers(data.catalog)
        persist()
        Toast.makeText(this, "$name: ${fresh.size} neue Einträge, $updated aktualisiert, $same schon vorhanden" +
            (if (renumbered > 0) ", $renumbered eigene Einträge neu nummeriert" else ""), Toast.LENGTH_LONG).show()
    }

    private val xmlPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPick(uri)
    }

    private val logoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            if (Logo.save(this, uri)) {
                Logo.bytes(this)?.let { Backup.write(this, Logo.BACKUP_NAME, "image/jpeg", it) }
                Toast.makeText(this, "Logo gespeichert", Toast.LENGTH_SHORT).show()
            } else Toast.makeText(this, "Das Bild konnte nicht gelesen werden.", Toast.LENGTH_LONG).show()
        }
        current()
    }

    // Firmendaten aus Briefbogen / Foto / PDF einlesen (Texterkennung auf dem Gerät)
    private var scanApply: ((Party) -> Unit)? = null
    private var scanPhoto: Uri? = null
    private val scanFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) runScan(uri) }
    private val scanCamera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) scanPhoto?.let { runScan(it) } }

    private var vehApply: ((VehicleData) -> Unit)? = null
    private var holderCb: ((Party) -> Unit)? = null
    private var formApply: ((Party) -> Unit)? = null
    private fun launchCamera() {
        try {
            val dir = File(cacheDir, "teilen").apply { mkdirs() }
            val f = File(dir, "scan.jpg")
            val photoUri = FileProvider.getUriForFile(this, "$packageName.files", f)
            scanPhoto = photoUri
            scanCamera.launch(photoUri)
        } catch (e: Exception) { Toast.makeText(this, "Die Kamera konnte nicht geöffnet werden.", Toast.LENGTH_LONG).show() }
    }

    private fun runScan(uri: Uri) {
        val veh = vehApply; vehApply = null
        Toast.makeText(this, if (veh != null) "Lese Fahrzeugschein …" else "Lese Brief/Visitenkarte …", Toast.LENGTH_SHORT).show()
        val handler: (String?) -> Unit = handler@{ text ->
            if (veh != null) {
                val v = if (text.isNullOrBlank()) VehicleData() else VehicleParser.parse(text)
                val n = VehicleParser.count(v)
                val raw = text ?: ""
                fun showRaw(after: (() -> Unit)? = null) {
                    val sv = ScrollView(this).apply { addView(TextView(this@MainActivity).apply { this.text = raw.ifBlank { "(kein Text erkannt)" }; textSize = 12f; setTextColor(INK); setPadding(dp(18), dp(10), dp(18), dp(10)); setTextIsSelectable(true) }) }
                    AlertDialog.Builder(this).setTitle("Erkannter Text").setView(sv).setPositiveButton("OK") { _, _ -> after?.invoke() }.show()
                }
                if (n == 0) {
                    AlertDialog.Builder(this).setTitle("Nichts erkannt")
                        .setMessage("Aus dem Foto konnten keine Fahrzeugdaten gelesen werden. Bitte ein schärferes Foto der aufgeklappten Zulassungsbescheinigung versuchen oder von Hand eintragen.")
                        .setPositiveButton("OK", null).setNeutralButton("Erkannten Text zeigen") { _, _ -> showRaw() }.show()
                } else {
                    fun showSummary() {
                    val sum = listOf("Kennzeichen" to v.plate, "FIN" to v.fin, "Erstzulassung" to v.ez, "Hersteller / Typ" to v.make, "HSN" to v.hsn, "TSN" to v.tsn, "Nächste HU (TÜV)" to v.hu,
                        "Halter" to (v.holder?.let { it.name + ", " + it.street + ", " + it.zip + " " + it.city } ?: "")).joinToString("\n") { (k, x) -> "$k: " + x.ifBlank { "nicht gefunden" } }
                    val b = AlertDialog.Builder(this).setTitle("Gelesen, bitte prüfen").setMessage(sum + "\n\nFehlendes oder Falsches trägst du von Hand ein.")
                        .setPositiveButton("Übernehmen") { _, _ -> veh(v); v.holder?.let { h -> holderCb?.invoke(h) } }
                        .setNeutralButton("Erkannten Text zeigen") { _, _ -> showRaw { showSummary() } }
                    if (v.plates.size > 1) b.setNegativeButton("Anderes Kennzeichen") { _, _ ->
                        val opts = (v.plates + "Keins davon").toTypedArray()
                        AlertDialog.Builder(this).setTitle("Welches ist das Kennzeichen?").setItems(opts) { _, w -> if (w < v.plates.size) veh(VehicleData(plate = v.plates[w])) }.show()
                    } else b.setNegativeButton("Abbrechen", null)
                    b.show()
                    }
                    showSummary()
                }
                return@handler
            }
            if (text.isNullOrBlank()) {
                Toast.makeText(this, "Es konnte kein Text erkannt werden. Bitte ein schärferes, gut beleuchtetes Foto versuchen.", Toast.LENGTH_LONG).show()
            } else {
                val p = LetterParser.parse(text)
                val n = LetterParser.count(p)
                if (n == 0) Toast.makeText(this, "Keine Firmendaten gefunden. Bitte die Felder von Hand ausfüllen.", Toast.LENGTH_LONG).show()
                else { scanApply?.invoke(p); Toast.makeText(this, "$n Angaben eingetragen. Bitte kurz prüfen.", Toast.LENGTH_LONG).show() }
            }
        }
        if (veh != null) Scan.readLayoutText(this, uri, handler) else Scan.readText(this, uri, handler)
    }

    private fun persist() = Store.save(this, data)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        data = Store.load(this)
        Store.trashPurge(data)
        assignNumbers(data.catalog)
        folderSync()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_screen)
        }
        Ui.insets(root)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        adBox = FrameLayout(this).apply { setBackgroundResource(R.drawable.bg_ad) }
        root.addView(adBox, LinearLayout.LayoutParams(MATCH, dp(56)))
        setContentView(root)
        adManager = AdManager(this, adBox, adLink)
        applyPro()
        Pro.onChange = { runOnUiThread { applyPro(); Toast.makeText(this, if (Pro.isPro(this)) "Vielen Dank! Die Vollversion ist freigeschaltet." else "Die Vollversion ist nicht mehr aktiv.", Toast.LENGTH_LONG).show() } }
        Pro.connect(this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex).invoke() else finish()
            }
        })
        if (intent?.getBooleanExtra("sicherung", false) == true) { intent.removeExtra("sicherung"); pendingBackup = true }
        getSharedPreferences("sicherung", MODE_PRIVATE).let { if (it.getBoolean("remind", false) || it.getBoolean("offer_remind", true) || it.getBoolean("overdue_remind", true)) BackupReminder.schedule(this, true) }
        val start: () -> Unit = {
            home()
            ensureObjTypes()
            if (data.catalog.isEmpty()) {
                val known = data.catalogName.ifBlank { getSharedPreferences("katalog", MODE_PRIVATE).getString("name" + Profiles.suffix(Profiles.active(this)), "") ?: "" }
                if (known.isNotBlank()) reloadCatalogByName(known)
            }
            if (pendingBackup) { pendingBackup = false; sendBackup() }
            else if (Backup.tree(this) == null && data.invoices.isEmpty() && data.customers.isEmpty() && data.company.name.isBlank()) askFolder()
            Unit
        }
        if (AppLock.mode(this) != "none") showLock(start) else start()
    }

    private var pendingBackup = false
    private var locked = false
    private var lastPause = 0L
    private val syncHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val syncTick = object : Runnable {
        override fun run() {
            // nur auf dem Startbildschirm, nie mitten in einer Eingabe
            if (!locked && backStack.isEmpty() && Backup.tree(this@MainActivity) != null && folderSync() > 0) current()
            syncHandler.postDelayed(this, 30_000)
        }
    }

    /** Sperrbildschirm: Fingerabdruck/Gerätesperre oder eigenes App-Passwort. */
    private fun showLock(then: () -> Unit) {
        locked = true
        val mode = AppLock.mode(this)
        fun unlock() { locked = false; then() }
        show("", null) { col ->
            col.addView(tv("E-Rechnung ist gesperrt", 22f, GOLD, true).apply { gravity = Gravity.CENTER }, lp(80))
            if (mode == "device") {
                fun ask() = AppLock.authenticate(this, "E-Rechnung entsperren", "Fingerabdruck oder Gerätesperre", { unlock() })
                col.addView(button("Entsperren", true) { ask() }, lp(30))
                col.post { ask() }
            } else {
                val pw = passwordField("App-Passwort")
                col.addView(pw, lp(30))
                fun check() { if (AppLock.checkPassword(this, pw.text.toString())) unlock() else Toast.makeText(this, "Falsches Passwort.", Toast.LENGTH_SHORT).show() }
                pw.setOnEditorActionListener { _, _, _ -> check(); true }
                col.addView(button("Entsperren", true) { check() }, lp(14))
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("sicherung", false)) { intent.removeExtra("sicherung"); if (locked) pendingBackup = true else sendBackup() }
    }

    override fun onPause() { syncHandler.removeCallbacks(syncTick); if (!locked) lastPause = System.currentTimeMillis(); if (::adManager.isInitialized) adManager.pause(); super.onPause() }
    /**
     * Gleicht die Daten mit E-Rechnung-Daten.json im Sicherungsordner ab (z. B. vom PC über Syncthing oder eine Cloud):
     * pro Beleg/Kunde gewinnt die neuere Änderung, Löschungen werden übernommen. Liefert die Zahl der übernommenen Änderungen (-1 = kein Ordner).
     */
    private fun folderSync(): Int {
        val tree = Backup.tree(this) ?: return -1
        return try {
            val bytes = Backup.read(this, tree, "E-Rechnung-Daten.json") ?: return 0
            val inc = org.json.JSONObject(String(bytes, Charsets.UTF_8))
            val (merged, st) = Sync.merge(Store.toJsonObject(data), inc)
            if (st.changes() == 0) return 0
            val nd = Store.fromJson(merged.toString()) ?: return 0
            data = nd; assignNumbers(data.catalog); persist()
            Toast.makeText(this, "Abgleich: ${st.added} neu, ${st.updated} aktualisiert, ${st.removed} gelöscht", Toast.LENGTH_LONG).show()
            st.changes()
        } catch (e: Exception) { 0 }
    }

    override fun onResume() {
        super.onResume()
        if (!locked && backStack.isEmpty() && Backup.tree(this) != null && folderSync() > 0) current()
        syncHandler.removeCallbacks(syncTick); syncHandler.postDelayed(syncTick, 30_000)
        if (::adManager.isInitialized) adManager.resume()
        if (!locked && lastPause > 0 && System.currentTimeMillis() - lastPause > 120_000 && AppLock.mode(this) != "none") {
            val back = current
            showLock { back(); if (pendingBackup) { pendingBackup = false; sendBackup() } }
        }
    }
    override fun onDestroy() { if (::adManager.isInitialized) adManager.destroy(); super.onDestroy() }

    // ---- Vollversion ----
    private var adsOn = false
    /** Banner nur in der kostenlosen Version; mit Vollversion verschwindet er samt Platzhalter. */
    private fun applyPro() {
        if (!::adManager.isInitialized) return
        if (Pro.isPro(this)) { adManager.destroy(); adBox.visibility = View.GONE }
        else { adBox.visibility = View.VISIBLE; if (!adsOn) { adsOn = true; adBox.post { adManager.start() } } }
    }

    /** Kostenlos: höchstens 5 Belege pro Monat. Gibt true zurück, wenn ein neuer Beleg erlaubt ist. */
    private fun belegOk(): Boolean {
        if (Pro.isPro(this)) return true
        val month = today().take(7)
        val n = data.invoices.count { it.date.startsWith(month) }
        if (n < Pro.FREE_PER_MONTH) return true
        paywall("In der kostenlosen Version sind ${Pro.FREE_PER_MONTH} Belege pro Monat möglich (diesen Monat: $n).")
        return false
    }

    private fun proOk(grund: String): Boolean {
        if (Pro.isPro(this)) return true
        paywall(grund); return false
    }

    private fun paywall(grund: String) {
        Pro.connect(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), dp(4)) }
        box.addView(tv(grund, 14f, INK))
        box.addView(tv("Die Vollversion bietet:\n• beliebig viele Belege\n• bis zu 3 Unternehmen\n• Zahlungserinnerungen und Mahnungen\n• keine Werbung\n• Zugang zur Web-Version am Computer\n\nEinmalkauf: Wir garantieren Updates und Verfügbarkeit für mindestens 3 Jahre ab Kauf, der Web-Zugang gilt 3 Jahre.\n\nKein Zwang: Die kostenlose Version bleibt nutzbar. Das Jahresabo kannst du jederzeit in Google Play kündigen.", 13f, DIM), lp(8))
        lateinit var dlg: AlertDialog
        fun buy(sub: Boolean) {
            dlg.dismiss()
            if (!Pro.buy(this, sub)) Toast.makeText(this, "Google Play ist gerade nicht erreichbar. Bitte später noch einmal versuchen.", Toast.LENGTH_LONG).show()
        }
        box.addView(button("Jahresabo: ${Pro.subPrice()}", true) { buy(true) }, lp(12))
        box.addView(button("Einmalkauf: ${Pro.oncePrice()}") { buy(false) }, lp(8))
        box.addView(button("Käufe wiederherstellen") { Pro.restore(this); Toast.makeText(this, "Prüfe Käufe bei Google Play …", Toast.LENGTH_SHORT).show() }, lp(8))
        dlg = AlertDialog.Builder(this).setTitle("Vollversion").setView(ScrollView(this).apply { addView(box) }).setNegativeButton("Später", null).create()
        dlg.show()
    }

    private fun askFolder() {
        AlertDialog.Builder(this)
            .setTitle("Sicherungsordner wählen")
            .setMessage("Damit deine Rechnungen auch nach einer Neuinstallation nicht verloren gehen, sichert die App sie in einen Ordner deiner Wahl (z. B. Dokumente → E-Rechnung). Nach einer Neuinstallation wählst du denselben Ordner wieder aus.")
            .setPositiveButton("Ordner wählen") { _, _ -> try { folderPicker.launch(null) } catch (e: Exception) {} }
            .setNegativeButton("Jetzt nicht", null)
            .show()
    }

    // ------------------------------------------------------------------ Hilfen für die Oberfläche

    /** Feste Taste am unteren Rand (z. B. „Speichern“), damit man bei langen Formularen nicht bis ganz nach unten scrollen muss. */
    private var stickyAction: Pair<String, () -> Unit>? = null
    private fun sticky(col: LinearLayout) {
        val b = col.getChildAt(col.childCount - 1) as? TextView ?: return
        stickyAction = b.text.toString() to { b.performClick(); Unit }
    }

    private fun show(title: String, back: (() -> Unit)?, build: (LinearLayout) -> Unit) {
        btnCount = 1
        stickyAction = null
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(24))
        }
        scroll.addView(col, MATCH, WRAP)
        if (title.isNotEmpty()) {
            val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            if (back != null) bar.addView(tv("‹", 28f, Color.parseColor("#2A1B08"), true).apply {
                gravity = Gravity.CENTER; setBackgroundResource(R.drawable.bg_tile_ocker); setPadding(0, 0, dp(3), dp(8)); setOnClickListener { back() }
            }, LinearLayout.LayoutParams(dp(56), dp(52)).apply { rightMargin = dp(10) })
            bar.addView(tv(title, 22f, GOLD, true))
            col.addView(bar, lp(0, 8))
        }
        build(col)
        content.removeAllViews()
        val sa = stickyAction
        if (sa == null) content.addView(scroll, MATCH, MATCH)
        else {
            val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            wrap.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
            val bar = LinearLayout(this).apply { setPadding(dp(16), dp(6), dp(16), dp(8)); setBackgroundColor(Color.parseColor("#E6141414")) }
            bar.addView(button(sa.first, true) { sa.second() }, LinearLayout.LayoutParams(MATCH, WRAP))
            wrap.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
            content.addView(wrap, MATCH, MATCH)
        }
    }

    private fun tv(s: String, size: Float = 15f, color: Int = INK, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun lp(top: Int = 8, bottom: Int = 0) = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(top); bottomMargin = dp(bottom) }

    private fun card(parent: LinearLayout, top: Int = 10): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply { setColor(PANEL); cornerRadius = dp(12).toFloat() }
        }
        parent.addView(c, lp(top))
        return c
    }

    private var btnCount = 0
    private fun button(label: String, primary: Boolean = false, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 16f; gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(14), dp(13), dp(14), dp(13))
        if (primary) { setBackgroundResource(R.drawable.bg_tile_yellow); setTextColor(Color.parseColor("#2A1B08")); setPadding(dp(16), dp(15), dp(18), dp(24)) }
        else {
            // Farbige 3D-Kacheln wie in der PDF Profi Werkstatt, reihum
            val tiles = intArrayOf(R.drawable.bg_tile_yellow, R.drawable.bg_tile_ocker, R.drawable.bg_tile_red, R.drawable.bg_tile_brown, R.drawable.bg_tile_olive, R.drawable.bg_tile_gruen)
            val dark = booleanArrayOf(true, true, false, false, false, false)
            val k = btnCount++ % tiles.size
            setBackgroundResource(tiles[k]); setTextColor(if (dark[k]) Color.parseColor("#2A1B08") else Color.parseColor("#F8E7A4"))
            setPadding(dp(16), dp(15), dp(18), dp(24))
        }
        setOnClickListener { click() }
    }

    private fun dec(v: Double): String = v.toString().removeSuffix(".0").replace('.', ',')


    // ---- Eingabehilfen für Fahrzeugdaten ----
    /** „märz12“, „3/12“, „03.2012“, „0312“ → „03/2012“. null, wenn nicht lesbar. kind: "ez" oder "hu". */
    private fun normMonthYear(raw: String, kind: String): String? {
        val t = raw.trim().lowercase()
        if (t.isEmpty()) return ""
        var mo: Int? = null; var yr: String? = null
        val named = Regex("""^([a-zäöü]+)\.?[\s/.\-]*(\d{2}|\d{4})$""").find(t)
        if (named != null) {
            mo = when (named.groupValues[1].take(3)) { "jan" -> 1; "feb" -> 2; "mär", "mar", "mae" -> 3; "apr" -> 4; "mai" -> 5; "jun" -> 6; "jul" -> 7; "aug" -> 8; "sep" -> 9; "okt" -> 10; "nov" -> 11; "dez" -> 12; else -> return null }
            yr = named.groupValues[2]
        } else {
            val m = Regex("""^(\d{1,2})[\s/.\-]*(\d{2}|\d{4})$""").find(t) ?: return null
            mo = m.groupValues[1].toInt(); yr = m.groupValues[2]
        }
        if (mo == null || mo !in 1..12) return null
        val now = java.util.Calendar.getInstance(); val cy = now.get(java.util.Calendar.YEAR); val cm = now.get(java.util.Calendar.MONTH) + 1
        var y = yr!!.toInt()
        if (yr.length == 2) y = if (kind == "ez") (if (2000 + y > cy) 1900 + y else 2000 + y) else 2000 + y
        if (kind == "ez" && (y < 1900 || y > cy || (y == cy && mo > cm))) return null
        if (kind == "hu" && (y < 2000 || y > cy + 10)) return null
        return "%02d/%04d".format(mo, y)
    }

    /** Kennzeichen/FIN: alles groß; Monat/Jahr-Felder: nach dem Monat gleich „/“, beim Verlassen Schreibweise vereinheitlichen und bei Unplausiblem melden. */
    private fun plateInput(e: EditText) {
        e.filters = e.filters + android.text.InputFilter.AllCaps()
    }
    private fun finInput(e: EditText) {
        e.filters = e.filters + android.text.InputFilter.AllCaps() + android.text.InputFilter { src, _, _, _, _, _ -> src.filter { it.isLetterOrDigit() } }
        e.setOnFocusChangeListener { _, f ->
            if (!f) {
                val t = e.text.toString()
                if (t.isNotBlank()) {
                    if (t.length != 17) e.error = "Eine FIN hat 17 Zeichen, hier sind es ${t.length}."
                    else if (t.any { it == 'I' || it == 'O' || it == 'Q' }) e.error = "In einer FIN gibt es kein I, O und Q. Bitte prüfen."
                    else e.error = null
                } else e.error = null
            }
        }
    }
    private fun monthYearInput(e: EditText, kind: String) {
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        var busy = false; var prevLen = 0
        e.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) { prevLen = s?.length ?: 0 }
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (busy || s == null) return
                // zwei Ziffern getippt (Monat) → „/“ automatisch anhängen
                if (s.length > prevLen && Regex("""^\d{2}$""").matches(s) && s.toString().toInt() in 1..12) {
                    busy = true; s.append("/"); busy = false
                }
            }
        })
        e.setOnFocusChangeListener { _, f ->
            if (!f) {
                val t = e.text.toString()
                val n = normMonthYear(t, kind)
                if (n == null) e.error = if (kind == "ez") "Bitte Monat/Jahr der Erstzulassung eintragen, z. B. 03/2012 (nicht in der Zukunft)." else "Bitte Monat/Jahr der nächsten HU eintragen, z. B. 07/2026."
                else { e.error = null; if (n != t) e.setText(n) }
            }
        }
    }

    /** Hersteller-Feld: Vorschläge ab 2 Buchstaben, Schreibweise wird beim Verlassen korrigiert (tesla → Tesla, merßedes → Mercedes). */
    private fun makeField(parent: LinearLayout, label: String, value: String): EditText {
        parent.addView(tv(label, 12f, DIM), lp(8))
        val e = android.widget.AutoCompleteTextView(this).apply {
            setText(value); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(INK); textSize = 16f; threshold = 2
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = GradientDrawable().apply { setColor(FIELD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), Color.parseColor("#34503C")) }
            setDropDownBackgroundDrawable(GradientDrawable().apply { setColor(PANEL); setStroke(dp(1), Color.parseColor("#34503C")) })
            setAdapter(object : android.widget.ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_dropdown_item_1line, Makes.list) {
                override fun getView(position: Int, convertView: View?, p: android.view.ViewGroup): View =
                    (super.getView(position, convertView, p) as TextView).apply { setTextColor(INK); setBackgroundColor(PANEL) }
            })
            setOnFocusChangeListener { _, f -> if (!f) { val t = text.toString(); val n = Makes.fix(t); if (n != t) setText(n) } }
        }
        parent.addView(e, lp(2))
        return e
    }

    private fun field(parent: LinearLayout, label: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES): EditText {
        parent.addView(tv(label, 12f, DIM), lp(8))
        val e = EditText(this).apply {
            setText(value); inputType = type; setTextColor(INK); textSize = 16f
            if (type and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0) {
                keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789,.")
                setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            }
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = GradientDrawable().apply { setColor(FIELD); cornerRadius = dp(8).toFloat(); setStroke(dp(1), Color.parseColor("#34503C")) }
        }
        parent.addView(e, lp(2))
        return e
    }

    private fun isoToDe(iso: String): String { val p = iso.split("-"); return if (p.size == 3) "${p[2]}.${p[1]}.${p[0]}" else iso }
    private fun deToIso(de: String): String {
        val p = de.trim().split(".")
        return if (p.size == 3 && p[2].length == 4) "${p[2]}-${p[1].padStart(2, '0')}-${p[0].padStart(2, '0')}" else ""
    }
    private fun today(): String {
        val c = Calendar.getInstance()
        return String.format("%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }
    private fun plusDays(iso: String, days: Int): String {
        val p = iso.split("-")
        val c = Calendar.getInstance().apply { set(p[0].toInt(), p[1].toInt() - 1, p[2].toInt()); add(Calendar.DAY_OF_MONTH, days) }
        return String.format("%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }
    private fun dateField(parent: LinearLayout, label: String, iso: String): EditText {
        val e = field(parent, label, isoToDe(iso), InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
        e.isFocusable = false
        e.setOnClickListener {
            val cur = deToIso(e.text.toString()).ifBlank { today() }.split("-")
            DatePickerDialog(this, { _, y, m, d -> e.setText(String.format("%02d.%02d.%04d", d, m + 1, y)) }, cur[0].toInt(), cur[1].toInt() - 1, cur[2].toInt()).show()
        }
        return e
    }

    private fun gross(inv: Invoice) = money(totals(inv).gross) + " €"

    // ------------------------------------------------------------------ Start

    /** Umschalten zwischen bis zu drei Unternehmen. Jedes hat eigene Kunden, Belege, Katalog, Logo und Einstellungen. */
    private fun profileMenu() {
        val n = Profiles.count(this); val act = Profiles.active(this)
        val items = ArrayList<String>()
        items += "✎ Angaben zu meinem Unternehmen bearbeiten"
        for (i in 0 until n) items += (if (i == act) "✓ " else "") + Profiles.name(this, i)
        if (n < Profiles.MAX) items += "＋ Weiteres Unternehmen anlegen"
        if (n > 1) items += "Zuletzt angelegtes Unternehmen entfernen …"
        AlertDialog.Builder(this).setTitle("Unternehmen")
            .setItems(items.toTypedArray()) { _, w ->
                when {
                    w == 0 -> company()
                    w <= n -> if (w - 1 != act) switchProfile(w - 1)
                    items[w].startsWith("＋") -> newProfile()
                    else -> removeProfile()
                }
            }.setNegativeButton("Abbrechen", null).show()
    }

    private fun switchProfile(i: Int) {
        persist(); Profiles.setActive(this, i)
        data = Store.load(this); Store.trashPurge(data); assignNumbers(data.catalog)
        folderSync()
        backStack.clear(); home()
        Toast.makeText(this, "Aktiv: " + Profiles.name(this, i), Toast.LENGTH_SHORT).show()
    }

    private fun newProfile() {
        if (!proOk("Mehrere Unternehmen gehören zur Vollversion (bis zu 3).")) return
        val n = Profiles.count(this); if (n >= Profiles.MAX) return
        persist(); Profiles.setCount(this, n + 1); Profiles.setActive(this, n)
        data = Data(); Store.save(this, data); backStack.clear()
        Toast.makeText(this, "Neues Unternehmen angelegt. Bitte Firmendaten eintragen und einen Katalog laden.", Toast.LENGTH_LONG).show()
        company()
    }

    private fun removeProfile() {
        val n = Profiles.count(this); if (n <= 1) return
        val name = Profiles.name(this, n - 1)
        val inp = EditText(this).apply { hint = "ENTFERNEN"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS; setTextColor(INK); setHintTextColor(DIM) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(6), dp(20), 0); addView(inp) }
        AlertDialog.Builder(this).setTitle("„$name“ entfernen?")
            .setMessage("Das zuletzt angelegte Unternehmen verschwindet aus der App, mit allen Kunden, Rechnungen, dem Katalog und dem Archiv. Eine Kopie bleibt nur im App-Speicher, ist aber nicht mehr sichtbar. Rechnungen musst du 8 Jahre aufbewahren: Erstelle vorher eine Sicherung.\n\nZur Bestätigung tippe das Wort ENTFERNEN:")
            .setView(box)
            .setPositiveButton("Endgültig entfernen") { _, _ ->
                if (inp.text.toString().trim().uppercase() != "ENTFERNEN") { Toast.makeText(this, "Nicht entfernt: Das Wort wurde nicht richtig eingegeben.", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                persist()
                if (Profiles.removeLast(this)) {
                    data = Store.load(this); assignNumbers(data.catalog); backStack.clear(); home()
                    Toast.makeText(this, "Entfernt.", Toast.LENGTH_SHORT).show()
                }
            }.setNegativeButton("Abbrechen", null).show()
    }

    private fun home() {
        current = { home() }
        backStack.clear()
        show("", null) { col ->
            val fl = android.widget.FrameLayout(this)
            fl.addView(android.widget.ImageView(this).apply {
                setImageResource(R.drawable.querlogo); adjustViewBounds = true; scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                contentDescription = "E-Rechnung"
            }, android.widget.FrameLayout.LayoutParams(MATCH, WRAP))
            fl.addView(tv(BuildConfig.VERSION_NAME.substringAfterLast('.').takeLast(3), 12f, GOLD, true).apply { setShadowLayer(4f, 0f, 0f, Color.BLACK) },
                android.widget.FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { topMargin = dp(10); rightMargin = dp(14) })
            col.addView(fl, lp(0, 6))
            val firm = Profiles.name(this, Profiles.active(this))
            val catPart = if (data.catalogName.isNotBlank()) " (Katalog ${data.catalogName})" else if (data.catalog.isNotEmpty()) " (eigener Katalog)" else " (kein Katalog gewählt)"
            col.addView(TextView(this).apply {
                text = firm + catPart + "  ▾"; textSize = 14f; gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
                setBackgroundResource(R.drawable.bg_tile_gruen); setTextColor(Color.parseColor("#F8E7A4"))
                setPadding(dp(14), dp(8), dp(16), dp(17)); setOnClickListener { profileMenu() }
            }, lp(2, 4))
            if (data.company.name.isBlank()) {
                val c = card(col)
                c.addView(tv("Zuerst: Dein Unternehmen eintragen (Name, Anschrift, Steuernummer, IBAN).", 14f, BAD))
                c.addView(button("Mein Unternehmen", true) { company() }, lp(10))
            }
            col.addView(button("＋ Neue Rechnung", true) { if (belegOk()) editInvoice(newInvoice(false), true) }, lp(10))
            col.addView(button("＋ Sofortverkauf (Quittung/Rechnung)") {
                AlertDialog.Builder(this).setTitle("Wer kauft?")
                    .setItems(arrayOf("Privatperson: Quittung (keine Kundendaten nötig)", "Unternehmer: Rechnung (mit Name und Anschrift)")) { _, w ->
                        if (!belegOk()) return@setItems
                        if (w == 0) editInvoice(newInvoice(false, false, true, true), true) else editInvoice(newInvoice(false, false, true), true)
                    }.show()
            }.apply { maxLines = 1; setAutoSizeTextTypeUniformWithConfiguration(11, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP) }, lp(8))
            col.addView(button("＋ Neues Angebot") { if (belegOk()) editInvoice(newInvoice(false, true), true) }, lp(8))
            col.addView(button("＋ Neue Gutschrift") { if (belegOk()) editInvoice(newInvoice(true), true) }, lp(8))
            val td = today()
            val receivable = data.invoices.filter { !it.credit && !it.offer && !it.receipt && (it.exported || it.payments.isNotEmpty()) && payState(it) < 2 }
            if (receivable.isNotEmpty()) {
                val over = receivable.filter { it.dueDate.isNotBlank() && it.dueDate < td }
                val sumOpen = receivable.fold(BigDecimal.ZERO) { a, i -> a.add(openAmount(i)) }
                val sumOver = over.fold(BigDecimal.ZERO) { a, i -> a.add(openAmount(i)) }
                val c = card(col, 14)
                c.addView(tv("Offene Forderungen", 13f, DIM))
                c.addView(tv("${money(sumOpen)} € · ${receivable.size} Rechnung${if (receivable.size == 1) "" else "en"}", 18f, GOLD, true), lp(2))
                if (over.isNotEmpty()) c.addView(tv("davon überfällig: ${money(sumOver)} € (${over.size})", 14f, BAD, true), lp(2))
                c.addView(tv("Tippen zeigt die offenen Rechnungen.", 12f, DIM), lp(2))
                c.setOnClickListener { homeFilter = 1; home() }
            }
            val dueRem = data.invoices.filter { reminderDue(it, td) }
            if (dueRem.isNotEmpty()) {
                val c = card(col, 10)
                c.addView(tv("Mahnung fällig", 13f, DIM))
                c.addView(tv("${dueRem.size} überfällige Rechnung${if (dueRem.size == 1) "" else "en"}", 16f, BAD, true), lp(2))
                c.addView(tv("Tippen zeigt die offenen Rechnungen. Dort kannst du die nächste Stufe erstellen.", 12f, DIM), lp(2))
                c.setOnClickListener { homeFilter = 1; home() }
            }
            val waitingOffers = data.invoices.filter { offerWaiting(it, td) }
            if (waitingOffers.isNotEmpty()) {
                val c = card(col, 10)
                c.addView(tv("Angebote warten auf Unterschrift", 13f, DIM))
                c.addView(tv("${waitingOffers.size} Angebot${if (waitingOffers.size == 1) "" else "e"} ohne Rückantwort", 16f, GOLD, true), lp(2))
                c.addView(tv("Tippen zeigt die Angebote. Beim Kunden nachfragen, ob das Angebot unterschrieben zurückkommt.", 12f, DIM), lp(2))
                c.setOnClickListener { homeFilter = 3; home() }
            }
            col.addView(tv("Deine Belege", 17f, GOLD, true), lp(18, 4))
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("Alle", "Offen", "Bezahlt", "Angebote").forEachIndexed { k, label ->
                chips.addView(TextView(this).apply {
                    text = label; textSize = 14f; gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(4), dp(9), dp(4), dp(9))
                    val on = homeFilter == k
                    setTextColor(if (on) Color.BLACK else GOLD)
                    background = GradientDrawable().apply { setColor(if (on) GOLD else Color.TRANSPARENT); setStroke(dp(1), GOLD); cornerRadius = dp(10).toFloat() }
                    setOnClickListener { homeFilter = k; home() }
                }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(if (k < 3) 6 else 0) })
            }
            col.addView(chips, lp(6))
            val searchE = field(col, "Suchen: Name, Kennzeichen, Nummer, Ort, Telefon …", homeQuery, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(listBox, lp(0))
            fun renderList() {
                listBox.removeAllViews()
                val q = homeQuery
                val shown = data.invoices.filter {
                    (when (homeFilter) {
                        1 -> it in receivable
                        2 -> !it.credit && !it.offer && payState(it) == 2
                        3 -> it.offer
                        else -> true
                    }) && (q.isBlank() || matchesInvoice(it, q))
                }
                if (shown.isEmpty()) listBox.addView(tv(if (data.invoices.isEmpty()) "Noch keine Rechnung." else "Nichts in dieser Auswahl.", 14f, DIM), lp(8))
                for (inv in shown.sortedByDescending { it.date + it.number }) {
                    val c = card(listBox, 8)
                    val (state, stateColor) = stateOf(inv)
                    c.addView(tv(docName(inv) + " " + inv.number, 16f, INK, true))
                    c.addView(tv("${inv.buyer.name} · ${isoToDe(inv.date)}", 13f, DIM), lp(2))
                    val veh = listOf(inv.vehMake, inv.plate).filter { it.isNotBlank() }.joinToString(" · ")
                    if (veh.isNotBlank()) c.addView(tv("🚗 $veh", 13f, DIM), lp(2))
                    c.addView(tv("${gross(inv)} · $state", 14f, stateColor), lp(2))
                    c.setOnClickListener { viewInvoice(inv) }
                }
            }
            renderList()
            searchE.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { homeQuery = s?.toString().orEmpty(); renderList() }
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(row, lp(18))
            row.addView(button("Kunden") { customers() })
            row.addView(button("Archiv und Sicherung") { archive() }, lp(8))
            row.addView(button("E-Rechnung lesen (XML oder PDF)") { try { xmlPicker.launch(arrayOf("*/*")) } catch (e: Exception) {} }, lp(8))
            row.addView(button("Mein Unternehmen") { company() }, lp(8))
            row.addView(button("Mein Katalog") { catalog() }, lp(8))
            row.addView(button(if (Pro.isPro(this)) "Vollversion ✓" else "Vollversion freischalten") { if (Pro.isPro(this)) info() else paywall("Mehr Belege, mehrere Unternehmen, Mahnungen, keine Werbung.") }, lp(8))
            row.addView(button("Info") { info() }, lp(8))
            col.addView(tv("Eine Idee von autoknigge.de", 13f, DIM).apply {
                setOnClickListener { Ui.openUrl(this@MainActivity, URL_HOME) }; gravity = Gravity.CENTER
            }, lp(18))
        }
    }

    private fun fetch(url: String): String? = try {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 20000
        if (c.responseCode == 200) c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) } else null
    } catch (e: Exception) { null }

    private fun downloadCatalog() {
        Toast.makeText(this, "Liste wird geladen …", Toast.LENGTH_SHORT).show()
        Thread {
            val idx = fetch(KATALOG_URL + "index.json")
            val list = try {
                val a = org.json.JSONObject(idx ?: "").getJSONArray("kataloge")
                (0 until a.length()).map { a.getJSONObject(it) }
            } catch (e: Exception) { null }
            runOnUiThread {
                if (list == null || list.isEmpty()) {
                    Toast.makeText(this, "Keine Verbindung oder keine Kataloge gefunden. Du kannst auch eine Katalogdatei importieren.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                showCatalogSearch(list)
            }
        }.start()
    }

    /** Übersicht aller Katalog-Vorlagen von der Webseite: Suchen, antippen, Rubriken und Positionen ansehen, dann laden. */
    private fun catalogOverview(list: List<org.json.JSONObject>? = null) {
        current = { catalogOverview(list) }
        backStack.clear(); backStack.add { home() }
        show("Katalog-Vorlagen", { backStack.clear(); home() }) { col ->
            if (data.catalog.isNotEmpty()) col.addView(tv("Für dieses Unternehmen ist „${data.catalogName.ifBlank { "ein eigener Katalog" }}“ geladen (${data.catalog.size} Einträge). Wählst du einen anderen, fragt die App, ob deine Preise und eigenen Einträge übernommen werden sollen. Sie werden außerdem gemerkt, falls du später zurückwechselst.", 13f, GOLD), lp(4, 6))
            col.addView(tv("Die Kataloge enthalten keine Preise. Preise, Einheiten und Steuersätze trägst und prüfst du selbst.", 12f, DIM), lp(2, 6))
            if (list == null) {
                col.addView(tv("Liste wird geladen …", 14f, DIM), lp(8))
                Thread {
                    val l = try {
                        val a = org.json.JSONObject(fetch(KATALOG_URL + "index.json") ?: "").getJSONArray("kataloge")
                        (0 until a.length()).map { a.getJSONObject(it) }
                    } catch (e: Exception) { null }
                    runOnUiThread {
                        if (l == null || l.isEmpty()) {
                            Toast.makeText(this, "Keine Verbindung oder keine Kataloge gefunden.", Toast.LENGTH_LONG).show()
                            backStack.clear(); home()
                        } else catalogOverview(l)
                    }
                }.start()
                return@show
            }
            col.addView(tv("${list.size} Vorlagen für verschiedene Gewerbe. Tippe eine an, um die enthaltenen Rubriken und Positionen zu sehen. Ein Unternehmen nutzt einen Katalog.", 13f, DIM), lp(2))
            val search = CatalogSearch(list.map {
                CatalogSearch.Entry(it.optString("name"), it.optString("datei"), it.optString("beschreibung"), it.optString("stichworte"), it.optString("synonyme"))
            })
            val input = field(col, "Suchen (Gewerbe, Stichwort)", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(results, lp(6))
            fun fill() {
                results.removeAllViews()
                val q = input.text.toString().trim()
                val shown = if (q.isEmpty()) list else {
                    val byFile = list.associateBy { it.optString("datei") }
                    search.search(q, 12).mapNotNull { byFile[it.entry.file] }
                }
                if (shown.isEmpty()) results.addView(tv("Kein passender Katalog. Versuche ein anderes Wort.", 13f, DIM), lp(6))
                for (e in shown) {
                    val c = card(results, 8)
                    c.addView(tv(e.optString("name"), 16f, INK, true))
                    c.addView(tv(e.optString("beschreibung"), 12f, DIM), lp(2))
                    c.setOnClickListener { catalogDetail(list, e) }
                }
            }
            input.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { fill() }
            })
            fill()
        }
    }

    private fun catalogDetail(list: List<org.json.JSONObject>, e: org.json.JSONObject) {
        current = { catalogDetail(list, e) }
        backStack.clear(); backStack.add { catalogOverview(list) }
        show(e.optString("name"), { backStack.clear(); catalogOverview(list) }) { col ->
            col.addView(tv(e.optString("beschreibung"), 13f, DIM), lp(2))
            val info = tv("Wird geladen …", 14f, DIM)
            col.addView(info, lp(10))
            Thread {
                val parsed = fetch(KATALOG_URL + e.optString("datei"))?.let { Store.parseCatalog(it) }
                runOnUiThread {
                    if (parsed == null || parsed.second.isEmpty()) { info.text = "Download fehlgeschlagen. Bitte Verbindung prüfen."; return@runOnUiThread }
                    val groups = parsed.second.groupBy { it.cat }
                    info.text = "${parsed.second.size} Positionen in ${groups.size} Rubriken. Tippe eine Rubrik an, um ihre Positionen zu sehen."
                    col.addView(button("Diesen Katalog verwenden", true) {
                        useCatalog(parsed.second, parsed.first, e.optString("datei").removeSuffix(".json")) { backStack.clear(); catalog() }
                    }, lp(10))
                    for ((cat, items) in groups) {
                        val c = card(col, 8)
                        c.addView(tv("$cat  (${items.size})", 15f, GOLD, true))
                        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
                        items.forEach { body.addView(tv("${it.nr}  ${it.text}", 13f, INK), lp(4)) }
                        c.addView(body, lp(6))
                        c.setOnClickListener { body.visibility = if (body.visibility == View.GONE) View.VISIBLE else View.GONE }
                    }
                    col.addView(button("Diesen Katalog verwenden", true) {
                        useCatalog(parsed.second, parsed.first, e.optString("datei").removeSuffix(".json")) { backStack.clear(); catalog() }
                    }, lp(14))
                }
            }.start()
        }
    }

    /** Ist der Katalog leer, aber sein Name noch bekannt (z. B. nach Neuinstallation und Wiederherstellung), wird er selbstständig neu geladen. */
    private fun reloadCatalogByName(name: String) {
        Thread {
            val parsed = try {
                val a = org.json.JSONObject(fetch(KATALOG_URL + "index.json") ?: "").getJSONArray("kataloge")
                val e = (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("name").equals(name, true) }
                e?.let { fetch(KATALOG_URL + it.optString("datei")) }?.let { Store.parseCatalog(it) }
            } catch (e: Exception) { null }
            runOnUiThread {
                if (parsed != null && parsed.second.isNotEmpty() && data.catalog.isEmpty()) {
                    data.catalogName = parsed.first
                    mergeCatalog(parsed.second, parsed.first)
                    Toast.makeText(this, "Katalog „${parsed.first}“ wieder geladen.", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun loadCatalogFile(file: String) {
        Toast.makeText(this, "Katalog wird geladen …", Toast.LENGTH_SHORT).show()
        Thread {
            val txt = fetch(KATALOG_URL + file)
            val parsed = txt?.let { Store.parseCatalog(it) }
            val types = txt?.let { Store.catalogTypes(it) }
            runOnUiThread {
                if (parsed == null || parsed.second.isEmpty()) Toast.makeText(this, "Download fehlgeschlagen.", Toast.LENGTH_LONG).show()
                else { pendingTypes = types; useCatalog(parsed.second, parsed.first, file.removeSuffix(".json")) { catalog() } }
            }
        }.start()
    }

    /** Suchfeld: Gewerbe, Abkürzung oder Stichwort eintippen, die App schlägt bis zu 5 passende Kataloge vor. */
    private fun showCatalogSearch(list: List<org.json.JSONObject>) {
        val search = CatalogSearch(list.map {
            CatalogSearch.Entry(it.optString("name"), it.optString("datei"), it.optString("beschreibung"), it.optString("stichworte"), it.optString("synonyme"))
        })
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        val input = EditText(this).apply {
            hint = "z. B. Schreiner, KFZ, PV, Frisör …"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setSingleLine(true)
        }
        box.addView(input)
        box.addView(tv("Tippe dein Gewerbe oder mehrere Stichwörter ein. Abkürzungen, andere Bezeichnungen und kleine Tippfehler sind kein Problem.", 12f, DIM), lp(4, 6))
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(results)
        var dlg: AlertDialog? = null
        fun pick(file: String) { dlg?.dismiss(); loadCatalogFile(file) }
        fun fill() {
            results.removeAllViews()
            val q = input.text.toString().trim()
            if (q.isEmpty()) return
            val hits = search.search(q, 5)
            if (hits.isEmpty()) {
                results.addView(tv("Kein passender Katalog gefunden. Versuche ein anderes Wort oder zeige alle Kataloge.", 13f, DIM), lp(6, 6))
            } else {
                for (h in hits) {
                    results.addView(button(h.entry.name + (if (h.entry.description.isNotBlank()) "\n" + h.entry.description else "")) { pick(h.entry.file) }, lp(6))
                }
            }
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { fill() }
        })
        input.setOnEditorActionListener { _, _, _ -> fill(); true }
        val scroll = ScrollView(this).apply { addView(box) }
        dlg = AlertDialog.Builder(this).setTitle("Katalog suchen").setView(scroll)
            .setNeutralButton("Alle Kataloge") { _, _ ->
                val names = list.map { it.optString("name") + "\n" + it.optString("beschreibung") }.toTypedArray()
                AlertDialog.Builder(this).setTitle("Katalog wählen").setItems(names) { _, w -> loadCatalogFile(list[w].optString("datei")) }
                    .setNegativeButton("Abbrechen", null).show()
            }
            .setNegativeButton("Abbrechen", null).create()
        dlg?.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg?.show()
        input.requestFocus()
    }

    private fun pickVat(done: (Double) -> Unit) {
        val opts = arrayOf("19 %", "7 %", "0 %", "Anderer Satz …")
        AlertDialog.Builder(this).setTitle("Steuersatz").setItems(opts) { _, w ->
            if (w < 3) done(doubleArrayOf(19.0, 7.0, 0.0)[w])
            else {
                val e = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; hint = "z. B. 20" }
                AlertDialog.Builder(this).setTitle("Steuersatz in %").setView(e)
                    .setPositiveButton("OK") { _, _ -> e.text.toString().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..30.0 }?.let(done) }
                    .setNegativeButton("Abbrechen", null).show()
            }
        }.show()
    }

    private fun changeCatalogVat() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        val from = field(box, "Alter Satz in % (z. B. 19)", "19", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val to = field(box, "Neuer Satz in % (z. B. 20)", "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        AlertDialog.Builder(this).setTitle("Steuersatz im Katalog ändern").setView(box)
            .setPositiveButton("Ändern") { _, _ ->
                val f = from.text.toString().replace(',', '.').toDoubleOrNull()
                val t = to.text.toString().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..30.0 }
                if (f == null || t == null) { Toast.makeText(this, "Bitte beide Sätze eintragen.", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                var n = 0
                data.catalog.replaceAll { c -> if (c.vat == f) { n++; c.copy(vat = t) } else c }
                if (data.defaultVat == f) data.defaultVat = t
                persist()
                Toast.makeText(this, "$n Katalogeinträge geändert", Toast.LENGTH_LONG).show()
                catalog()
            }.setNegativeButton("Abbrechen", null).show()
    }

    private fun catalog() {
        current = { catalog() }
        backStack.clear(); backStack.add { home() }
        show("Mein Katalog", { backStack.clear(); home() }) { col ->
            col.addView(tv("Vorlagen für Rechnungspositionen. Beim Schreiben einer Rechnung wählst du sie mit „＋ Aus Katalog“. Tippe auf einen Eintrag, um Preis, Einheit oder Steuersatz einzutragen.", 13f, DIM), lp(2, 8))
            val have = data.catalog.isNotEmpty()
            col.addView(button("📦 Meine Pakete (${paketList().size})", true) { paketeSeite() }, lp(6))
            col.addView(button("＋ Eigener Eintrag") {
                editCatItem(CatItem("950 Eigene Positionen", "")) { n -> if (n != null && n.text.isNotBlank()) { data.catalog.add(n); assignNumbers(data.catalog); persist(); catalog() } }
            }, lp(8))
            run {
                val sp = getSharedPreferences("sicherung", MODE_PRIVATE)
                val fmt = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.GERMANY)
                fun at(k: String) = sp.getLong(k, 0L).let { if (it > 0) fmt.format(java.util.Date(it)) else "noch nie" }
                val txt = (if (Backup.tree(this) != null) "Zuletzt im Sicherungsordner gespeichert: ${at("folder_last")}\n" else "Kein Sicherungsordner eingerichtet.\n") +
                    "Zuletzt als Sicherungsdatei gesendet: ${at("last")}"
                col.addView(tv(txt, 12f, DIM), lp(10, 2))
            }
            val mg = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (have) View.GONE else View.VISIBLE }
            val mgB = button(if (have) "Katalog verwalten  ▾" else "Katalog verwalten  ▴") {}
            mgB.setOnClickListener { val on = mg.visibility == View.GONE; mg.visibility = if (on) View.VISIBLE else View.GONE; mgB.text = if (on) "Katalog verwalten  ▴" else "Katalog verwalten  ▾" }
            col.addView(mgB, lp(8))
            col.addView(mg, lp(0))
            if (!have) mg.addView(tv("Du hast noch keinen Katalog. Lade einen fertigen Katalog für dein Gewerbe oder baue deinen eigenen auf: Mit „＋ Eigener Eintrag“ legst du Gruppen, Nummern, Preise und Einheiten selbst an. Ein eigener Katalog kann nicht mit Standardkatalogen vermischt werden.", 13f, DIM), lp(8, 2))
            else mg.addView(tv("Aktueller Katalog: ${data.catalogName.ifBlank { "eigener Katalog" }} mit ${data.catalog.size} Einträgen.", 13f, DIM), lp(8, 2))
            mg.addView(button("Katalogauswahl online", !have) { catalogOverview() }, lp(8))
            mg.addView(tv("Fertige Kataloge für dein Gewerbe suchen, ansehen und laden.", 12f, DIM), lp(2))
            mg.addView(button("Eigenen Katalog aus Datei laden") { try { catPicker.launch(arrayOf("*/*")) } catch (e: Exception) {} }, lp(8))
            mg.addView(tv("Für einen Katalog, den du selbst erstellt, gespeichert oder von einem Kollegen bekommen hast.", 12f, DIM), lp(2))
            if (have) mg.addView(button("Meinen Katalog als Datei speichern oder weitergeben") {
                try {
                    val f = File(File(cacheDir, "teilen").also { it.mkdirs() }, "Katalog.json")
                    f.writeText(Store.catalogFile(data.catalogName.ifBlank { "Katalog" }, data.catalog))
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"; putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Katalog speichern oder teilen"))
                } catch (e: Exception) {}
            }, lp(8))
            if (have) mg.addView(button("Steuersatz im ganzen Katalog ändern") { changeCatalogVat() }, lp(8))
            if (have) mg.addView(button("Meine Änderungen aus dem Katalog entfernen") { resetMyChanges() }, lp(8))
            if (have && data.catalogId.isBlank()) mg.addView(button("Katalog umbenennen") { renameCatalog() }, lp(8))
            if (have) mg.addView(button("Eigenen Katalog neu beginnen") { startOwnCatalog() }, lp(8))
            if (have && data.catalogId.isBlank()) mg.addView(tv("Dein eigener Katalog kann nicht mit Standardkatalogen vermischt werden. Lädst du später einen Standardkatalog, ersetzt er deinen. Du wirst vorher gefragt, und deine Einträge werden gemerkt.", 12f, DIM), lp(4))
            col.addView(tv("${data.catalog.size} Einträge", 15f, GOLD, true), lp(16, 4))
            val q = field(col, "Suchen: Artikelnummer (z. B. 610) oder Anfang (z. B. kup)", "")
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(box, lp(6))
            fun fill() {
                box.removeAllViews()
                val f = q.text.toString().trim().lowercase()
                val list = if (f.isBlank()) data.catalog else catSearch(f, 500)
                var lastMain = ""
                for ((cat, its) in list.groupBy { it.cat }.toSortedMap()) {
                    val main = mainGroup(cat)
                    if (main != lastMain) { lastMain = main; box.addView(tv(main, 17f, GOLD, true), lp(18, 2)) }
                    box.addView(tv(cat, 14f, INK, true), lp(8, 2))
                    for (it in its.take(300)) {
                        val c = card(box, 4)
                        c.addView(tv((if (it.nr.isNotBlank()) it.nr + "   " else "") + it.text, 14f, INK))
                        c.addView(tv((if (it.price == 0.0) "Preis offen" else money(bd(it.price)) + " €") + " · ${unitName(it.unit)} · ${dec(it.vat)} %", 12f, DIM), lp(2))
                        c.setOnClickListener { _ ->
                            editCatItem(it) { n ->
                                val i = data.catalog.indexOf(it)
                                if (i >= 0) { if (n == null) data.catalog.removeAt(i) else data.catalog[i] = n }
                                assignNumbers(data.catalog); persist(); fill()
                            }
                        }
                    }
                }
                if (list.isEmpty()) box.addView(tv("Nichts gefunden.", 14f, DIM), lp(6))
            }
            q.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { fill() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            fill()
        }
    }

    // ---- Eigene Pakete (Pauschalen) ----
    private fun paketList(): List<Paket> = Pakete.list(data.pakete)
    private fun savePakete(l: List<Paket>) { data.pakete = Pakete.toArray(l); persist() }

    /** Paket anlegen oder ändern. p0.id leer = neu. Positionen werden wie im Beleg bearbeitet. */
    private fun editPaket(p0: Paket, done: () -> Unit) {
        val others = paketList().filter { it.id != p0.id }
        var pos = p0.pos.toMutableList()
        var zus = p0.zus
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        box.addView(tv("Ein Paket fasst Positionen zusammen, die oft zusammen vorkommen. Im Beleg fügst du es mit einem Tipp ein und kannst danach jede Zeile ändern.", 13f, DIM), lp(2, 4))
        val nrF = field(box, "Nummer oder Kürzel (frei wählbar, z. B. A, B, P1)", p0.nr.ifBlank { Pakete.nextNr(others) })
        val nameF = field(box, "Name des Pakets (z. B. Ölwechsel-Service)", p0.name)
        val zusB = button("") {}
        fun zusLabel() { zusB.text = if (zus) "Auf der Rechnung: zusammengefasst (eine Zeile)  ▾" else "Auf der Rechnung: aufgelistet (jede Zeile)  ▾" }
        zusLabel()
        zusB.setOnClickListener { zus = !zus; zusLabel() }
        box.addView(zusB, lp(10))
        val posBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sumT = tv("", 14f, GOLD, true)
        fun redraw() {
            posBox.removeAllViews()
            pos.forEachIndexed { i, x ->
                val t = tv("${x.desc}\n${dec(x.qty)} ${unitName(x.unit)} × ${money(bd(x.price))} € · ${dec(x.vat)} % USt = ${money(lineTotal(x))} €", 14f, INK).apply { setPadding(0, dp(8), 0, dp(8)) }
                t.setOnClickListener { editPosition(x) { np -> if (np == null) pos.removeAt(i) else pos[i] = np; redraw() } }
                posBox.addView(t, lp(4))
            }
            sumT.text = "Summe netto: " + money(pos.fold(java.math.BigDecimal.ZERO) { a, x -> a + lineTotal(x) }) + " €"
        }
        redraw()
        box.addView(tv("Positionen", 15f, GOLD, true), lp(14))
        box.addView(posBox, lp(2))
        box.addView(button("＋ Position") { editPosition(Position(vat = data.defaultVat)) { np -> if (np != null) { pos.add(np); redraw() } } }, lp(8))
        box.addView(sumT, lp(8, 8))
        val b = AlertDialog.Builder(this).setTitle(if (p0.id.isBlank()) "Neues Paket" else "Paket bearbeiten").setView(ScrollView(this).also { it.addView(box) })
            .setPositiveButton("Speichern", null).setNegativeButton("Abbrechen", null)
        if (p0.id.isNotBlank()) b.setNeutralButton("Löschen") { _, _ ->
            AlertDialog.Builder(this).setMessage("Paket „${p0.name}“ löschen? Bestehende Belege bleiben unverändert.")
                .setPositiveButton("Löschen") { _, _ -> savePakete(paketList().filter { it.id != p0.id }); done() }.setNegativeButton("Abbrechen", null).show()
        }
        val dlg = b.create(); dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = nameF.text.toString().trim(); val nr = nrF.text.toString().trim()
            val ps = pos.filter { it.desc.isNotBlank() }
            when {
                name.isBlank() -> Toast.makeText(this, "Bitte einen Namen eintragen.", Toast.LENGTH_SHORT).show()
                ps.isEmpty() -> Toast.makeText(this, "Bitte mindestens eine Position eintragen.", Toast.LENGTH_SHORT).show()
                nr.isNotBlank() && others.any { it.nr.equals(nr, true) } -> Toast.makeText(this, "Die Nummer „$nr“ gibt es schon. Bitte eine andere wählen.", Toast.LENGTH_LONG).show()
                else -> {
                    val np = Paket(p0.id.ifBlank { Pakete.newId() }, nr, name, zus, ps)
                    val all = paketList().toMutableList(); val i = all.indexOfFirst { it.id == np.id }
                    if (i >= 0) all[i] = np else all.add(np)
                    savePakete(all); dlg.dismiss(); Toast.makeText(this, "Paket gespeichert", Toast.LENGTH_SHORT).show(); done()
                }
            }
        }
    }

    /** Auswahl eines Pakets mit Suche nach Nummer oder Name. */
    private fun choosePaket(done: (Paket) -> Unit) {
        val all = paketList()
        if (all.isEmpty()) {
            AlertDialog.Builder(this).setMessage("Du hast noch keine Pakete. Lege welche unter „Mein Katalog“ an, oder speichere die Positionen einer Rechnung mit „📦 Als Paket speichern“.")
                .setPositiveButton("Zum Katalog") { _, _ -> catalog() }.setNegativeButton("Schließen", null).show()
            return
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), 0) }
        val q = field(box, "Suchen: Nummer oder Name", "")
        val lv = android.widget.ListView(this)
        box.addView(lv, LinearLayout.LayoutParams(MATCH, dp(320)))
        var shown: List<Paket> = emptyList()
        val dlg = AlertDialog.Builder(this).setTitle("Paket einfügen").setView(box).setNegativeButton("Abbrechen", null).create()
        fun fill() {
            val words = q.text.toString().trim().lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
            shown = all.filter { p -> val hay = (p.nr + " " + p.name + " " + p.pos.joinToString(" ") { it.desc }).lowercase(); words.all { it in hay } }
            lv.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, shown.map { (if (it.nr.isNotBlank()) it.nr + "  " else "") + it.name + "  –  " + money(Pakete.sum(it)) + " € netto" })
        }
        q.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { fill() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        lv.setOnItemClickListener { _, _, i, _ -> val p = shown[i]; dlg.dismiss(); done(p) }
        fill(); dlg.show()
    }

    /** Eigene Seite für die Pakete (Pauschalen). */
    private fun paketeSeite() {
        current = { paketeSeite() }
        backStack.clear(); backStack.add { home() }
        show("Meine Pakete", { backStack.clear(); catalog() }) { col ->
            col.addView(tv("Eigene Pauschalen aus mehreren Positionen, z. B. Ölwechsel mit Öl, Filter, Arbeitszeit und Entsorgung. Im Beleg fügst du sie mit „＋ Paket einfügen“ ein. Die Nummer ist frei wählbar (z. B. A, B, P1). Die Preise im Paket sind deine eigenen und ändern sich nicht, wenn du den Katalog wechselst.", 13f, DIM), lp(2, 8))
            col.addView(button("＋ Neues Paket", true) { editPaket(Paket("", "", "", false, emptyList())) { paketeSeite() } }, lp(4))
            val l = paketList()
            if (l.isEmpty()) col.addView(tv("Noch keine Pakete.", 14f, DIM), lp(10))
            l.forEach { p ->
                val c = card(col, 8)
                c.addView(tv((if (p.nr.isNotBlank()) p.nr + "  " else "") + p.name, 15f, INK, true))
                c.addView(tv("${p.pos.size} Positionen · ${money(Pakete.sum(p))} € netto · " + (if (p.zus) "zusammengefasst" else "aufgelistet"), 12f, DIM), lp(2))
                c.setOnClickListener { editPaket(p) { paketeSeite() } }
            }
        }
    }

    /** Hauptgruppe aus der ersten Ziffer der Gruppennummer: 0 = 000 bis 099, 1 = 100 bis 199 usw., benannt nach den eigenen Gruppen des Katalogs. */
    private fun mainGroup(cat: String): String {
        val d = cat.trim().firstOrNull()
        if (d == null || !d.isDigit()) return "Weitere Gruppen"
        val own = data.catalog.map { it.cat.trim() }.filter { it.startsWith(d) }.distinct().sorted()
            .map { it.dropWhile { c -> c.isDigit() }.trim() }.filter { it.isNotBlank() }
        val label = if (own.isEmpty()) "" else ": " + own.take(2).joinToString(", ") + if (own.size > 2) " …" else ""
        return "${d}00 bis ${d}99$label"
    }

    private fun editCatItem(it0: CatItem, done: (CatItem?) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        val cat = field(box, "Gruppe (Nummer und Name, z. B. 150 Prüfungen)", it0.cat)
        val groups = data.catalog.map { g -> g.cat }.distinct().sorted()
        if (groups.isNotEmpty()) box.addView(button("Vorhandene Gruppe wählen") {
            AlertDialog.Builder(this).setItems(groups.toTypedArray()) { _, w -> cat.setText(groups[w]) }.show()
        }, lp(4))
        val nrF = field(box, "Artikelnummer (leer = nächste freie)", it0.nr)
        val d = field(box, "Beschreibung", it0.text)
        val price = field(box, "Einzelpreis netto in €", if (it0.price == 0.0) "" else dec(it0.price), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        var unit = it0.unit
        var vat = it0.vat
        val unitB = button("Einheit: ${unitName(unit)}") {}
        unitB.setOnClickListener {
            AlertDialog.Builder(this).setItems(UNITS.map { u -> u.second }.toTypedArray()) { _, w -> unit = UNITS[w].first; unitB.text = "Einheit: ${unitName(unit)}" }.show()
        }
        box.addView(unitB, lp(10))
        val vatB = button("USt-Satz: ${dec(vat)} %") {}
        vatB.setOnClickListener {
            pickVat { v -> vat = v; vatB.text = "USt-Satz: ${dec(v)} %" }
        }
        box.addView(vatB, lp(8))
        val b = AlertDialog.Builder(this).setTitle("Katalogeintrag").setView(ScrollView(this).also { it.addView(box) })
            .setPositiveButton("OK") { _, _ ->
                done(CatItem(cat.text.toString().trim().ifBlank { "950 Eigene Positionen" }, d.text.toString().trim(), unit, price.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0, vat, nrF.text.toString().trim()))
            }.setNegativeButton("Abbrechen", null)
        if (it0.text.isNotBlank()) b.setNeutralButton("Löschen") { _, _ -> done(null) }
        b.show()
    }

    /** Auswahl aus dem Katalog: erst Suchfeld mit Treffern, bei leerem Feld Gruppen. */
    private fun chooseFromCatalog(done: (Position) -> Unit) {
        if (data.catalog.isEmpty()) {
            AlertDialog.Builder(this).setMessage("Der Katalog ist noch leer. Unter „Mein Katalog“ kannst du einen Katalog für dein Gewerbe herunterladen oder eine Katalogdatei importieren.")
                .setPositiveButton("Zum Katalog") { _, _ -> catalog() }.setNegativeButton("Schließen", null).show()
            return
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), 0) }
        val q = field(box, "Suchen: Artikelnummer (z. B. 610) oder Anfang (z. B. kup)", "")
        val lv = android.widget.ListView(this)
        box.addView(lv, LinearLayout.LayoutParams(MATCH, dp(360)))
        var shown: List<CatItem> = emptyList()
        val dlg = AlertDialog.Builder(this).setTitle("Aus Katalog").setView(box).setNegativeButton("Abbrechen", null).create()
        fun fill() {
            val f = q.text.toString().trim().lowercase()
            shown = if (f.isBlank()) data.catalog.take(60) else catSearch(f, 100)
            lv.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, shown.map { (if (it.nr.isNotBlank()) it.nr + "  " else "") + it.text + (if (it.price != 0.0) "  –  " + money(bd(it.price)) + " €" else "") })
        }
        q.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { fill() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        lv.setOnItemClickListener { _, _, i, _ ->
            val it = shown[i]
            dlg.dismiss()
            done(Position(it.text, 1.0, it.unit, it.price, it.vat))
        }
        fill()
        dlg?.show()
    }

    private var homeFilter = 0

    private fun docName(inv: Invoice) = PdfRender.docName(inv)

    private fun eur(v: BigDecimal) = v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString().replace('.', ',')

    private fun numOf(e: EditText?): Double = e?.text?.toString()?.replace(',', '.')?.toDoubleOrNull() ?: 0.0

    /** Status-Text und Farbe für Listen und Detailansicht. */
    private fun stateOf(inv: Invoice): Pair<String, Int> {
        val td = today()
        if (inv.offer) {
            return when {
                inv.convertedTo.isNotBlank() -> "in Rechnung ${inv.convertedTo} umgewandelt" to GOOD
                inv.custSig.isNotBlank() || inv.custSigDate.isNotBlank() -> ("vom Kunden angenommen" + (if (inv.custSigDate.isNotBlank()) " am ${isoToDe(inv.custSigDate)}" else "")) to GOOD
                inv.dueDate.isNotBlank() && inv.dueDate < td -> "Gültigkeit abgelaufen" to DIM
                inv.exported -> "wartet auf Unterschrift seit ${daysBetween(inv.date, td)} Tagen" to GOLD
                else -> "Entwurf" to DIM
            }
        }
        if (inv.credit) return (if (inv.exported) "erzeugt" else "Entwurf") to DIM
        val st = payState(inv)
        val od = inv.dueDate.isNotBlank() && inv.dueDate < td
        return when {
            st == 2 -> "bezahlt" to GOOD
            st == 1 -> ("teilweise bezahlt, offen ${eur(openAmount(inv))} €" + (if (od) " · überfällig" else "")) to (if (od) BAD else GOLD)
            !inv.exported -> "Entwurf" to DIM
            od -> "überfällig seit ${daysBetween(inv.dueDate, td)} Tagen" to BAD
            else -> "offen" to GOLD
        }
    }

    private fun nextNumber(credit: Boolean, offer: Boolean = false, receipt: Boolean = false): String {
        val t = today(); val ym = t.substring(2, 4) + t.substring(5, 7) // JJMM, z. B. 2606 für Juni 2026
        val pre = if (receipt) "QU-" else if (offer) "AN-" else if (credit) "GS-" else data.prefix
        val base = "$pre$ym"
        val max = data.invoices.filter { it.credit == credit && it.offer == offer && it.receipt == receipt && it.number.startsWith(base) && it.number.removePrefix(base).let { r -> r.length >= 3 && r.all { c -> c.isDigit() } } }
            .mapNotNull { it.number.removePrefix(base).toIntOrNull() }.maxOrNull() ?: 0
        val used = data.invoices.map { it.number }.toHashSet()
        val free = data.freeNumbers.filter { it.startsWith(base) && it !in used && it.removePrefix(base).toIntOrNull() != null && it.removePrefix(base).toInt() < max }
            .minByOrNull { it.removePrefix(base).toInt() }
        return free ?: (base + (max + 1).toString().padStart(3, '0'))
    }

    private fun newInvoice(credit: Boolean, offer: Boolean = false, cashSale: Boolean = false, receipt: Boolean = false): Invoice {
        val d = today()
        return Invoice(
            cashSale = cashSale || receipt, buyer = if (cashSale || receipt) Party(name = "Barverkauf") else Party(),
            number = nextNumber(credit, offer, receipt), receipt = receipt, date = d, serviceDate = d, dueDate = plusDays(d, if (offer) 30 else data.payDays),
            seller = data.company, kleinunternehmer = data.kleinunternehmer, credit = credit, offer = offer,
            payMethod = if (cashSale || receipt) "cash" else data.payMethod,
            skontoPct = if (credit) 0.0 else data.skontoPct, skontoDays = if (credit || data.skontoPct <= 0.0) 0 else data.skontoDays,
            sign = offer && data.signature.isNotBlank()
        )
    }

    /** Fenster zum Unterschreiben mit dem Finger; liefert die Unterschrift als PNG (Base64). */
    private fun drawSignature(title: String, done: (String) -> Unit) {
        val v = SigView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), 0) }
        box.addView(tv("Mit dem Finger im weißen Feld unterschreiben.", 13f, DIM), lp(0, 6))
        box.addView(v, LinearLayout.LayoutParams(MATCH, dp(220)))
        val dlg = AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("Übernehmen", null).setNeutralButton("Neu", null).setNegativeButton("Abbrechen", null).create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { v.clear() }
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val s = v.toBase64()
            if (s == null) Toast.makeText(this, "Bitte zuerst unterschreiben.", Toast.LENGTH_SHORT).show() else { dlg.dismiss(); done(s) }
        }
    }

    private fun shareFile(name: String, mime: String, bytes: ByteArray, subject: String) {
        File(Store.archiveDir(this), name).writeBytes(bytes)
        Backup.write(this, name, mime, bytes)
        val share = File(cacheDir, "teilen").also { it.mkdirs() }
        val f = File(share, name); f.writeBytes(bytes)
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = mime; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Senden"))
    }

    /** Zahlungserinnerung oder Mahnung zu einer überfälligen Rechnung erstellen. */
    private fun reminderDialog(inv: Invoice) {
        if (!proOk("Zahlungserinnerungen und Mahnungen gehören zur Vollversion.")) return
        val td = today()
        val kind = inv.buyer.kind.ifBlank { data.customers.firstOrNull { it.name == inv.buyer.name && it.zip == inv.buyer.zip }?.kind ?: "" }
        val business = kind.startsWith("business")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        var level = nextReminderLevel(inv)
        val rg = android.widget.RadioGroup(this)
        val names = listOf("Zahlungserinnerung (freundlich)", "Mahnung (bestimmter)", "Letzte Mahnung (mit Hinweis auf Inkasso / gerichtliche Schritte)")
        names.forEachIndexed { k, n -> rg.addView(android.widget.RadioButton(this).apply { text = n; setTextColor(INK); id = 1001 + k }) }
        rg.check(1000 + level)
        rg.setOnCheckedChangeListener { _, id -> level = id - 1000 }
        box.addView(rg, lp(4))
        val daysE = field(box, "Frist in Tagen ab heute", "7", InputType.TYPE_CLASS_NUMBER)
        val calcT = tv("", 13f, GOLD, true)
        val intCb = CheckBox(this).apply { text = "Verzugszinsen berechnen"; setTextColor(INK) }
        box.addView(intCb, lp(10))
        val rateE = field(box, "Zinssatz in % pro Jahr", dec(Math.round((basisZins(td) + (if (business) 9.0 else 5.0)) * 100) / 100.0), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        box.addView(tv((if (business) "Vorbelegt: Basiszinssatz ${dec(basisZins(td))} % plus 9 Prozentpunkte (Geschäftskunde). "
            else if (kind == "consumer") "Vorbelegt: Basiszinssatz ${dec(basisZins(td))} % plus 5 Prozentpunkte (Privatkunde). "
            else "Kundenart ist nicht festgelegt, deshalb vorbelegt: Basiszinssatz ${dec(basisZins(td))} % plus 5 Prozentpunkte. Lege die Kundenart in der Kundenakte fest. ") + "Der Basiszinssatz ändert sich zum 1.1. und 1.7., prüfe ihn auf bundesbank.de.", 12f, DIM), lp(2))
        val feeCb = CheckBox(this).apply {
            text = if (business) "Pauschale 40 € berechnen (§ 288 Abs. 5 BGB)" else "Pauschale 40 € (nur bei Geschäftskunden; Kundenart in der Kundenakte auf „Geschäftskunde“ stellen)"
            setTextColor(if (business) INK else DIM); isEnabled = business
        }
        box.addView(feeCb, lp(10))
        box.addView(calcT, lp(10))
        fun upd() {
            val c = reminderCalc(inv, td, if (intCb.isChecked) numOf(rateE) else 0.0, if (feeCb.isChecked) 40.0 else 0.0)
            calcT.text = "Offen ${money(c.open)} €" + (if (c.interest.signum() > 0) " + Zinsen ${money(c.interest)} € (${c.days} Tage)" else "") +
                (if (c.fee.signum() > 0) " + Pauschale ${money(c.fee)} €" else "") + "\nZu zahlen ${money(c.total)} €"
        }
        val w = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { upd() }
        }
        rateE.addTextChangedListener(w)
        intCb.setOnCheckedChangeListener { _, _ -> upd() }
        feeCb.setOnCheckedChangeListener { _, _ -> upd() }
        upd()
        AlertDialog.Builder(this).setTitle("Zahlungserinnerung").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("PDF erstellen") { _, _ ->
                try {
                    val days = (daysE.text.toString().toIntOrNull() ?: 7).coerceIn(1, 60)
                    val rate = if (intCb.isChecked) numOf(rateE) else 0.0
                    val fee = if (feeCb.isChecked) 40.0 else 0.0
                    val pdf = PdfRender.renderReminder(inv, Logo.load(this), if (data.signature.isNotBlank()) PdfRender.decodeSig(data.signature) else null,
                        level, td, plusDays(td, days), rate, fee)
                    val i = data.invoices.indexOfFirst { it.id == inv.id }
                    if (i >= 0) { data.invoices[i] = inv.copy(reminders = inv.reminders + "$td|$level|${plusDays(td, days)}"); persist() }
                    val label = listOf("", "ZahlErinn", "Mahn1", "Mahn2")[level.coerceIn(1, 3)]
                    shareFile("${safe(inv.number)}_${label}_${nameKey(inv.buyer.name).ifBlank { "Kunde" }}_$td.pdf", "application/pdf", pdf, reminderName(level) + " zu Rechnung " + inv.number)
                    if (i >= 0) viewInvoice(data.invoices[i])
                } catch (e: Exception) {
                    Toast.makeText(this, "Fehler beim Erzeugen: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }.setNegativeButton("Abbrechen", null).show()
    }

    private fun savePayments(inv: Invoice, list: List<Payment>) {
        val i = data.invoices.indexOfFirst { it.id == inv.id }
        if (i < 0) return
        val upd = inv.copy(payments = list)
        data.invoices[i] = upd.copy(paid = list.isNotEmpty() && payState(upd) == 2)
        persist(); viewInvoice(data.invoices[i])
    }

    private fun addPayment(inv: Invoice) {
        val open = openAmount(inv)
        val sk = skontoAmount(inv)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        val amtE = field(box, "Eingegangener Betrag in €", eur(open), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val dateE = dateField(box, "Eingang am", today())
        cashWarning(inv, preciousMetals())?.let { w -> box.addView(tv(w, 12f, BAD, true), lp(8)) }
        var skCb: CheckBox? = null
        if (sk.signum() > 0 && payState(inv) == 0) {
            skCb = CheckBox(this).apply {
                text = "Mit Skonto bezahlt (${eur(sk)} € abgezogen)"; setTextColor(INK)
                setOnCheckedChangeListener { _, on -> amtE.setText(eur(if (on) open.subtract(sk) else open)) }
            }
            box.addView(skCb, lp(10))
            box.addView(tv("Skonto galt bis ${isoToDe(skontoUntil(inv))}.", 12f, DIM), lp(2))
        }
        AlertDialog.Builder(this).setTitle("Zahlungseingang").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Speichern") { _, _ ->
                val a = numOf(amtE)
                val d = deToIso(dateE.text.toString())
                if (a <= 0.0 || d.isBlank()) Toast.makeText(this, "Betrag oder Datum fehlt.", Toast.LENGTH_SHORT).show()
                else savePayments(inv, inv.payments + Payment(d, a, if (skCb?.isChecked == true) sk.toDouble() else 0.0))
            }.setNegativeButton("Abbrechen", null).show()
    }

    // ------------------------------------------------------------------ Unternehmen und Kunden

    /** Mehrfachauswahl der Zahlarten; leere Auswahl = Standard (emptyList). */
    private fun pickMethods(title: String, current: List<String>, resetLabel: String = "Alle anbieten", onDone: (List<String>) -> Unit) {
        val codes = PAY_METHODS.map { it.first }
        val checked = BooleanArray(codes.size) { current.isEmpty() || codes[it] in current }
        AlertDialog.Builder(this).setTitle(title)
            .setMultiChoiceItems(PAY_METHODS.map { it.second }.toTypedArray(), checked) { _, w, on -> checked[w] = on }
            .setPositiveButton("OK") { _, _ ->
                val sel = codes.filterIndexed { i, _ -> checked[i] }
                onDone(if (sel.isEmpty() || sel.size == codes.size) emptyList() else sel)
            }
            .setNeutralButton(resetLabel) { _, _ -> onDone(emptyList()) }
            .setNegativeButton("Abbrechen", null).show()
    }

    private fun partyForm(col: LinearLayout, p: Party, isCompany: Boolean): () -> Party {
        val scanBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(scanBox)
        val name = field(col, if (isCompany) "Firmenname oder Name" else "Name / Firma des Kunden", p.name)
        val contact = field(col, if (isCompany) "Ansprechpartner (Pflicht für XRechnung)" else "Ansprechpartner (optional)", p.contact)
        val street = field(col, "Straße und Hausnummer", p.street)
        val zip = field(col, "PLZ", p.zip, InputType.TYPE_CLASS_TEXT)
        val city = field(col, "Ort", p.city)
        val country = field(col, "Land (Kürzel, z. B. DE)", p.country, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        val vat = field(col, "USt-IdNr. (z. B. DE123456789)", p.vatId, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        var kind = p.kind
        if (!isCompany) {
            col.addView(tv("Kundenart", 12f, DIM), lp(8))
            val kindBtn = button("") { }
            fun kindText() { kindBtn.text = "Kundenart: " + (when (kind) { "business" -> "Geschäftskunde (mit Vorsteuerabzug)"; "business_nodeduct" -> "Geschäftskunde ohne Vorsteuerabzug"; "consumer" -> "Privatkunde (Verbraucher)"; else -> "nicht festgelegt" }) + "  ▾ ändern" }
            kindText()
            kindBtn.setOnClickListener {
                AlertDialog.Builder(this).setTitle("Kundenart")
                    .setItems(arrayOf("Geschäftskunde (mit Vorsteuerabzug)", "Geschäftskunde ohne Vorsteuerabzug (z. B. Kleinunternehmer)", "Privatkunde (Verbraucher)", "Nicht festgelegt")) { _, w -> kind = arrayOf("business", "business_nodeduct", "consumer", "")[w]; kindText() }
                    .setNegativeButton("Abbrechen", null).show()
            }
            col.addView(kindBtn, lp(2))
            col.addView(tv("Wichtig für Mahnungen: Die Verzugspauschale von 40 € und der höhere Zinssatz gelten nur gegenüber Unternehmern.", 12f, DIM), lp(2))
        }
        var pms = p.payMethods
        if (!isCompany) {
            val pmB = button("") { }
            fun pmT() { pmB.text = "Zahlarten für diesen Kunden: " + (if (pms.isEmpty()) "wie im Unternehmen" else "${pms.size} gewählt") + "  ▾ ändern" }
            pmT()
            pmB.setOnClickListener {
                pickMethods("Zahlarten für diesen Kunden", if (pms.isEmpty()) allowedMethods(data.payMethods, emptyList()) else pms, "Wie im Unternehmen") { pms = it; pmT() }
            }
            col.addView(pmB, lp(8))
        }
        var tax: EditText? = null
        var iban: EditText? = null
        var bic: EditText? = null
        var bank: EditText? = null
        var leit: EditText? = null
        var payl: EditText? = null
        if (isCompany) {
            tax = field(col, "Steuernummer (wenn keine USt-IdNr.)", p.taxNo)
        }
        val phone = field(col, "Telefon Festnetz", p.phone, InputType.TYPE_CLASS_PHONE)
        val mobile = field(col, "Mobil", p.mobile, InputType.TYPE_CLASS_PHONE)
        val mail = field(col, "E-Mail", p.email, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        if (isCompany) {
            iban = field(col, "IBAN", p.iban, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
            bic = field(col, "BIC (optional)", p.bic, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
            bank = field(col, "Bank (optional)", p.bank)
            payl = field(col, "PayPal-Link (optional, z. B. paypal.me/DeinName)", p.payLink, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
            col.addView(tv("Wird mit QR-Code auf die Rechnung gedruckt, wenn PayPal als Zahlart gewählt ist. Bei PayPal.Me trägt die App den Rechnungsbetrag automatisch ein.", 12f, DIM), lp(2))
        } else {
            leit = field(col, "Leitweg-ID / Käuferreferenz (bei Behörden Pflicht)", p.leitweg)
        }
        var discE: EditText? = null
        var rateE: EditText? = null
        if (!isCompany) {
            col.addView(tv("Vereinbarte Konditionen (werden in neue Angebote und Rechnungen übernommen, dort jederzeit änderbar)", 12f, DIM), lp(10))
            discE = field(col, "Rabatt auf die Gesamtsumme in % (leer = keiner)", if (p.discountPct > 0.0) dec(p.discountPct) else "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            rateE = field(col, "Stundensatz netto in € (leer = Katalogpreis)", if (p.hourlyRate > 0.0) dec(p.hourlyRate) else "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        }
        // Briefbogen / Visitenkarte / Rechnung einlesen und die Felder selbstständig füllen
        fun put(e: EditText?, v: String) { if (e != null && v.isNotBlank()) e.setText(v) }
        val applyScan: (Party) -> Unit = { q ->
            put(name, q.name); put(contact, q.contact); put(street, q.street); put(zip, q.zip); put(city, q.city)
            if (q.country.isNotBlank() && (q.country != "DE" || country.text.isNullOrBlank())) country.setText(q.country)
            put(vat, q.vatId); put(tax, q.taxNo); put(phone, q.phone); put(mobile, q.mobile); put(mail, q.email)
            put(iban, q.iban); put(bic, q.bic); put(bank, q.bank)
        }
        formApply = applyScan
        scanBox.addView(tv(if (isCompany) "Aus Briefbogen einlesen" else "Aus Briefbogen oder Visitenkarte einlesen", 15f, GOLD, true), lp(4))
        scanBox.addView(tv("Foto oder PDF genügt. Die Daten werden direkt auf dem Handy erkannt und nicht hochgeladen.", 12f, DIM), lp(2))
        scanBox.addView(button("📷  Brief/Visitenkarte fotografieren") {
            scanApply = applyScan; vehApply = null
            try {
                val dir = File(cacheDir, "teilen").apply { mkdirs() }
                val f = File(dir, "scan.jpg")
                val photoUri = FileProvider.getUriForFile(this, "$packageName.files", f)
                scanPhoto = photoUri
                scanCamera.launch(photoUri)
            } catch (e: Exception) { Toast.makeText(this, "Die Kamera konnte nicht geöffnet werden.", Toast.LENGTH_LONG).show() }
        }, lp(8))
        scanBox.addView(button("📄  Foto oder PDF wählen") {
            scanApply = applyScan; vehApply = null
            try { scanFilePicker.launch(arrayOf("*/*")) } catch (e: Exception) {}
        }, lp(8, 6))
        return {
            Party(
                name = name.text.toString().trim(), contact = contact.text.toString().trim(), street = street.text.toString().trim(),
                zip = zip.text.toString().trim(), city = city.text.toString().trim(), country = country.text.toString().trim().ifBlank { "DE" },
                vatId = vat.text.toString().replace(" ", "").trim(), taxNo = tax?.text?.toString()?.trim() ?: "",
                email = mail.text.toString().trim(), phone = phone.text.toString().trim(), mobile = mobile.text.toString().trim(),
                iban = iban?.text?.toString()?.replace(" ", "")?.trim() ?: "", bic = bic?.text?.toString()?.trim() ?: "",
                bank = bank?.text?.toString()?.trim() ?: "", payLink = payl?.text?.toString()?.trim() ?: "", leitweg = leit?.text?.toString()?.trim() ?: "", kind = kind, payMethods = pms,
                discountPct = (discE?.text?.toString()?.replace(',', '.')?.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 100.0), hourlyRate = (rateE?.text?.toString()?.replace(',', '.')?.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
            )
        }
    }

    private fun company(returnTo: (() -> Unit)? = null) {
        current = { company(returnTo) }
        backStack.add { (returnTo ?: { home() })() }
        show("Mein Unternehmen", { backStack.removeLastOrNull(); (returnTo ?: { home() })() }) { col ->
            val read = partyForm(col, data.company, true)
            col.addView(tv("Firmenlogo (erscheint oben links auf der Rechnung)", 15f, GOLD, true), lp(16))
            val lb = Logo.load(this)
            if (lb != null) col.addView(android.widget.ImageView(this).apply {
                setImageBitmap(lb); adjustViewBounds = true; maxHeight = dp(70)
                scaleType = android.widget.ImageView.ScaleType.FIT_START; setBackgroundColor(Color.WHITE); setPadding(dp(6), dp(6), dp(6), dp(6))
            }, LinearLayout.LayoutParams(WRAP, dp(80)).apply { topMargin = dp(6) })
            col.addView(button(if (lb != null) "Anderes Logo wählen" else "Logo wählen") {
                data.company = read(); persist()
                try { logoPicker.launch(arrayOf("image/*")) } catch (e: Exception) {}
            }, lp(8))
            if (lb != null) col.addView(button("Logo entfernen") {
                data.company = read(); persist(); Logo.delete(this); company()
            }, lp(8))
            col.addView(tv("Rechnungsnummern", 15f, GOLD, true), lp(16))
            val prefix = field(col, "Vorsatz der Rechnungsnummer (leer lassen oder z. B. RE-)", data.prefix)
            val days = field(col, "Zahlungsziel in Tagen", data.payDays.toString(), InputType.TYPE_CLASS_NUMBER)
            val klein = CheckBox(this).apply {
                text = "Kleinunternehmer (§ 19 UStG): keine Umsatzsteuer ausweisen"; setTextColor(INK); isChecked = data.kleinunternehmer
            }
            col.addView(klein, lp(12))
            col.addView(tv("Zusatzangaben zu Kunden und Rechnungen", 15f, GOLD, true), lp(16))
            val objB = button("") { }
            fun objText() { val n = data.objTypes.size + (if (data.vehicleMode) 1 else 0); objB.text = "Gewählt: " + (if (n == 0) "keine" else "$n gewählt") + "  ▾ ändern" }
            objText()
            objB.setOnClickListener {
                val names = (listOf("Fahrzeug (Kennzeichen, FIN, HSN/TSN, TÜV)") + Objekte.types.map { it.label }).toTypedArray()
                val on = BooleanArray(names.size) { k -> if (k == 0) data.vehicleMode else Objekte.types[k - 1].id in data.objTypes }
                AlertDialog.Builder(this).setTitle("Welche Zusatzangaben brauchst du?")
                    .setMultiChoiceItems(names, on) { _, k, c -> on[k] = c }
                    .setPositiveButton("OK") { _, _ ->
                        data.vehicleMode = on[0]
                        data.objTypes = Objekte.types.filterIndexed { k, _ -> on[k + 1] }.map { it.id }.toMutableList()
                        data.objTypesInit = true; persist(); objText()
                    }.setNegativeButton("Abbrechen", null).show()
            }
            col.addView(objB, lp(8))
            if (data.catalogName.isNotBlank()) col.addView(button("Empfehlung für meinen Katalog übernehmen") {
                val name = data.catalogName
                Toast.makeText(this, "Hole die Empfehlungen …", Toast.LENGTH_SHORT).show()
                Thread {
                    val t = try {
                        val arr = org.json.JSONObject(fetch(KATALOG_URL + "index.json") ?: "").getJSONArray("kataloge")
                        val e = (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { it.optString("name").equals(name, true) }
                        e?.optJSONArray("objekte")?.let { ar -> (0 until ar.length()).map { ar.getString(it) } }
                    } catch (e: Exception) { null }
                    runOnUiThread {
                        if (t == null) { Toast.makeText(this, "Keine Verbindung oder Katalog nicht gefunden.", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                        var added = 0
                        if ("fahrzeug" in t && !data.vehicleMode) { data.vehicleMode = true; added++ }
                        t.filter { it != "fahrzeug" && Objekte.type(it) != null && it !in data.objTypes }.forEach { data.objTypes.add(it); added++ }
                        data.objTypesInit = true; persist(); objText()
                        Toast.makeText(this, if (added == 0) "Alles schon aktiv." else "$added Angaben ergänzt.", Toast.LENGTH_LONG).show()
                    }
                }.start()
            }, lp(6))
            col.addView(tv("Hier legst du fest, was du zu Kunden und Rechnungen zusätzlich festhalten willst, z. B. Fahrzeug, Immobilie, Pferd, Trauerfall oder Schadensfall. Je Gewerbe schlägt die App passende Angaben vor. Du ergänzt sie beim Kunden und auf der Rechnung.", 12f, DIM), lp(2))
            col.addView(tv("Zahlart und Skonto (Standard für neue Rechnungen)", 15f, GOLD, true), lp(16))
            val pmBtn = button("") { }
            fun pmText() { pmBtn.text = "Standard-Zahlart: " + payMethodName(data.payMethod) + "  ▾ ändern" }
            pmText()
            pmBtn.setOnClickListener {
                AlertDialog.Builder(this).setTitle("Standard-Zahlart für neue Rechnungen")
                    .setItems(PAY_METHODS.map { it.second }.toTypedArray()) { _, w -> data.payMethod = PAY_METHODS[w].first; if (data.payMethods.isNotEmpty() && data.payMethod !in data.payMethods) data.payMethods = data.payMethods + data.payMethod; persist(); pmText() }
                    .setNegativeButton("Abbrechen", null).show()
            }
            col.addView(pmBtn, lp(12))
            val offBtn = button("") { }
            fun offText() { offBtn.text = "Angebotene Zahlarten: " + (if (data.payMethods.isEmpty()) "alle" else "${data.payMethods.size} gewählt") + "  ▾ ändern" }
            offText()
            offBtn.setOnClickListener {
                pickMethods("Welche Zahlarten bietest du an?", data.payMethods) { data.payMethods = it; persist(); offText() }
            }
            col.addView(offBtn, lp(2))
            col.addView(tv("Nur diese Zahlarten stehen in der Rechnung zur Wahl. Bei einzelnen Kunden kannst du das in der Kundenakte anpassen.", 12f, DIM), lp(2))
            val skP = field(col, "Skonto in % (leer = keines)", if (data.skontoPct > 0.0) dec(data.skontoPct) else "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            val skD = field(col, "bei Zahlung innerhalb von … Tagen", data.skontoDays.toString(), InputType.TYPE_CLASS_NUMBER)
            fun keep() {
                data.company = read()
                data.skontoPct = numOf(skP).coerceIn(0.0, 100.0)
                data.skontoDays = skD.text.toString().toIntOrNull()?.takeIf { it in 1..365 } ?: 14
                persist()
            }
            col.addView(tv("Unterschrift (erscheint auf Wunsch auf Angeboten und Rechnungen)", 15f, GOLD, true), lp(16))
            val sb = if (data.signature.isNotBlank()) PdfRender.decodeSig(data.signature) else null
            if (sb != null) col.addView(android.widget.ImageView(this).apply {
                setImageBitmap(sb); adjustViewBounds = true; maxHeight = dp(70)
                scaleType = android.widget.ImageView.ScaleType.FIT_START; setBackgroundColor(Color.WHITE); setPadding(dp(6), dp(6), dp(6), dp(6))
            }, LinearLayout.LayoutParams(WRAP, dp(80)).apply { topMargin = dp(6) })
            col.addView(button(if (sb != null) "Unterschrift neu zeichnen" else "Unterschrift zeichnen") {
                keep(); drawSignature("Deine Unterschrift") { s -> data.signature = s; persist(); company(returnTo) }
            }, lp(8))
            if (sb != null) col.addView(button("Unterschrift entfernen") { keep(); data.signature = ""; persist(); company(returnTo) }, lp(8))
            val vatF = field(col, "Standard-Steuersatz für neue Positionen in % (z. B. 19)", dec(data.defaultVat), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            val auto = CheckBox(this).apply {
                text = "Neue Positionen automatisch im Katalog merken"; setTextColor(INK); isChecked = data.autoCatalog
            }
            col.addView(auto, lp(8))
            col.addView(button("Speichern", true) {
                data.defaultVat = vatF.text.toString().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..30.0 } ?: 19.0
                data.autoCatalog = auto.isChecked
                data.company = read()
                data.prefix = prefix.text.toString().trim()
                data.payDays = days.text.toString().toIntOrNull() ?: 14
                data.kleinunternehmer = klein.isChecked
                data.skontoPct = numOf(skP).coerceIn(0.0, 100.0)
                data.skontoDays = skD.text.toString().toIntOrNull()?.takeIf { it in 1..365 } ?: 14
                persist(); backStack.clear(); (returnTo ?: { home() })()
            }, lp(18))
            sticky(col)
        }
    }

    private var homeQuery = ""
    private var custQuery = ""

    /** Alle Suchwörter müssen vorkommen; Kennzeichen auch ohne Bindestrich/Leerzeichen (B XY 123 = B-XY123). */
    private fun matchAll(hay: String, q: String): Boolean {
        val h = hay.lowercase(); val hc = h.filter { it.isLetterOrDigit() }
        val qc = q.lowercase().filter { it.isLetterOrDigit() }
        if (qc.length >= 4 && hc.contains(qc)) return true
        return q.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }.all { t ->
            h.contains(t) || (t.filter { it.isLetterOrDigit() }.let { c -> c.length >= 2 && hc.contains(c) })
        }
    }

    private fun matchesInvoice(i: Invoice, q: String): Boolean {
        val cu = customerOf(i.buyer)
        val vs = cu?.vehicles.orEmpty().joinToString(" ") { it.plate + " " + it.fin + " " + it.make }
        val b = i.buyer
        return matchAll(listOf(i.number, i.refNumber, b.name, b.contact, b.street, b.zip, b.city, b.phone, b.mobile, b.email, i.plate, i.fin, i.vehMake, i.propertyAddr, i.note, vs, i.objs.joinToString(" ") { Objekte.haystack(it) }, cu?.objs.orEmpty().joinToString(" ") { Objekte.haystack(it) }).joinToString(" "), q)
    }

    private fun customers() {
        current = { customers() }
        backStack.add { home() }
        show("Kunden", { backStack.removeLastOrNull(); home() }) { col ->
            col.addView(button("＋ Neuer Kunde", true) { editCustomer(null) }, lp(8))
            if (data.customers.isEmpty()) col.addView(tv("Noch kein Kunde.", 14f, DIM), lp(10))
            else {
                val sE = field(col, "Suchen: Name, Kennzeichen, Ort, Telefon …", custQuery, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
                val lb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(lb, lp(0))
                fun render() {
                    lb.removeAllViews()
                    val hits = data.customers.filter { cu -> custQuery.isBlank() || matchAll(listOf(cu.name, cu.contact, cu.street, cu.zip, cu.city, cu.phone, cu.mobile, cu.email, cu.vehicles.joinToString(" ") { it.plate + " " + it.fin + " " + it.make }, cu.objs.joinToString(" ") { Objekte.haystack(it) }).joinToString(" "), custQuery) }
                    if (hits.isEmpty()) lb.addView(tv("Kein Kunde gefunden.", 14f, DIM), lp(8))
                    for (cu in hits.sortedBy { it.name.lowercase() }) {
                        val c = card(lb, 8)
                        c.addView(tv(cu.name, 16f, INK, true))
                        c.addView(tv("${cu.street}, ${cu.zip} ${cu.city}", 13f, DIM), lp(2))
                        val ph = listOf(cu.phone, cu.mobile).filter { it.isNotBlank() }.joinToString(" · ")
                        if (ph.isNotBlank()) c.addView(tv(ph, 13f, DIM), lp(2))
                        if (cu.vehicles.isNotEmpty()) c.addView(tv("🚗 " + cu.vehicles.joinToString(", ") { it.label }, 13f, DIM), lp(2))
                        c.setOnClickListener { editCustomer(cu) }
                    }
                }
                render()
                sE.addTextChangedListener(object : android.text.TextWatcher {
                    override fun afterTextChanged(s: android.text.Editable?) { custQuery = s?.toString().orEmpty(); render() }
                    override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                    override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                })
            }
        }
    }

    private var prefillCustomer: Party? = null

    /** Führt zwei Kundeneinträge zusammen: a hat Vorrang, Lücken werden aus o gefüllt, Fahrzeuge und Zusatzangaben kommen dazu. */
    private fun mergeParties(a: Party, o: Party): Party {
        fun pick(x: String, y: String) = if (x.isNotBlank()) x else y
        val veh = a.vehicles.toMutableList().also { l -> o.vehicles.forEach { v -> if (l.none { it.same(v) }) l.add(v) } }
        val ob = a.objs.toMutableList().also { l -> o.objs.forEach { v -> if (l.none { it.id == v.id }) l.add(v) } }
        return a.copy(contact = pick(a.contact, o.contact), street = pick(a.street, o.street), zip = pick(a.zip, o.zip), city = pick(a.city, o.city),
            vatId = pick(a.vatId, o.vatId), taxNo = pick(a.taxNo, o.taxNo), email = pick(a.email, o.email), phone = pick(a.phone, o.phone), mobile = pick(a.mobile, o.mobile),
            iban = pick(a.iban, o.iban), bic = pick(a.bic, o.bic), bank = pick(a.bank, o.bank), leitweg = pick(a.leitweg, o.leitweg), kind = pick(a.kind, o.kind),
            discountPct = if (a.discountPct > 0.0) a.discountPct else o.discountPct, hourlyRate = if (a.hourlyRate > 0.0) a.hourlyRate else o.hourlyRate,
            vehicles = veh, objs = ob)
    }

    /** Gibt es schon einen ähnlichen Kunden (gleicher oder fast gleicher Name, gleiche E-Mail oder Telefonnummer)? */
    private fun similarCustomer(np: Party): Party? {
        fun norm(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
        fun tok(x: String) = x.lowercase().split(Regex("[^a-zäöüß0-9]+")).filter { it.length >= 3 }.toSet()
        fun dig(x: String) = x.filter { it.isDigit() }.takeLast(9)
        val nn = norm(np.name); val nt = tok(np.name)
        return data.customers.firstOrNull { c ->
            val cn = norm(c.name); val ct = tok(c.name)
            (nn.isNotBlank() && (nn == cn || (minOf(nn.length, cn.length) >= 6 && (nn.contains(cn) || cn.contains(nn))))) ||
                (nt.size >= 2 && ct.size >= 2 && (nt.containsAll(ct) || ct.containsAll(nt))) ||
                (np.email.isNotBlank() && np.email.equals(c.email, true)) ||
                listOf(np.phone, np.mobile).any { p -> dig(p).length >= 7 && listOf(c.phone, c.mobile).any { dig(it) == dig(p) } }
        }
    }
    private var dupAsked = false

    private fun sameName(a: String, b: String): Boolean {
        fun tok(x: String) = x.lowercase().split(Regex("[^a-zäöüß0-9]+")).filter { it.length >= 3 }.toSet()
        return tok(a).intersect(tok(b)).isNotEmpty()
    }

    /** Fragt, was mit einem neu gescannten Fahrzeug geschehen soll. existing = Bezeichnung eines schon vorhandenen gleichen Fahrzeugs (oder null). */
    private fun askVehicleTarget(nv: Vehicle, existing: String?, holder: Party?, curName: String, allowOther: Boolean,
                                 replace: () -> Unit, add: () -> Unit, other: (() -> Unit)?, noSave: (() -> Unit)? = null) {
        val labels = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        if (existing != null) { labels += "Vorhandenes Fahrzeug ersetzen ($existing)"; acts += replace }
        labels += "Zusätzlich als weiteres Fahrzeug anlegen"; acts += add
        if (allowOther && other != null) { labels += "Anderer Kunde: neu anlegen (aktuelle Eingaben gehen verloren)"; acts += other }
        if (noSave != null) { labels += "Nur in diesem Beleg verwenden"; acts += noSave }
        val why = (if (existing != null) "Dieses Fahrzeug (${nv.label}) gibt es beim Kunden schon." else "Neues Fahrzeug: ${nv.label}.") +
            (if (holder != null && holder.name.isNotBlank() && !sameName(holder.name, curName)) "\nHalter laut Schein: ${holder.name}, Kunde: ${curName.ifBlank { "(noch ohne Namen)" }}." else "")
        AlertDialog.Builder(this).setTitle("Was soll damit geschehen?").setMessage(why)
            .setItems(labels.toTypedArray()) { _, w -> acts[w]() }.setNegativeButton("Abbrechen", null).show()
    }

    private fun editCustomer(cu: Party?, after: ((Party) -> Unit)? = null) {
        current = { editCustomer(cu, after) }
        backStack.add { if (after == null) customers() else home() }
        show(if (cu == null) "Neuer Kunde" else "Kunde bearbeiten", { backStack.removeLastOrNull(); if (after == null) customers() else home() }) { col ->
            val pre = if (cu == null) prefillCustomer else null
            prefillCustomer = null
            val read = partyForm(col, cu ?: pre ?: Party(), false)
            val fillForm = formApply
            var vl = (cu ?: pre)?.vehicles.orEmpty()
            val vbox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            fun drawVeh() {
                vbox.removeAllViews()
                vbox.addView(tv("Fahrzeuge dieses Kunden", 15f, GOLD, true), lp(14, 2))
                if (vl.isEmpty()) vbox.addView(tv("Noch keins. Fahrzeuge werden automatisch gemerkt, sobald du eine Rechnung mit Fahrzeugdaten speicherst.", 12f, DIM), lp(2))
                vl.forEachIndexed { k, v ->
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    row.addView(tv(v.label + (if (v.fin.isNotBlank()) "\nFIN " + v.fin else "") + (if (v.hu.isNotBlank()) "\nHU (TÜV) bis " + v.hu else ""), 13f, INK), LinearLayout.LayoutParams(0, WRAP, 1f))
                    row.addView(tv("✕", 20f, BAD, true).apply { setPadding(dp(14), dp(6), dp(6), dp(6)); setOnClickListener { vl = vl.filterIndexed { x, _ -> x != k }; drawVeh() } })
                    vbox.addView(row, lp(6))
                }
                val applyCv: (VehicleData) -> Unit = applyCv@{ v ->
                    if (v.plate.isNotBlank() || v.fin.isNotBlank() || v.make.isNotBlank()) {
                        val nv = Vehicle(v.plate, v.fin, v.make, v.ez, v.hsn, v.tsn, v.hu)
                        val k = vl.indexOfFirst { it.same(nv) }
                        val curName = read().name
                        val h = v.holder
                        val dup = if (cu == null && curName.isBlank() && h != null) data.customers.firstOrNull { c -> (h.name.isNotBlank() && sameName(h.name, c.name) && (h.zip.isBlank() || c.zip.isBlank() || h.zip == c.zip)) || c.vehicles.any { it.same(nv) } } else null
                        if (dup != null) {
                            dupAsked = true
                            AlertDialog.Builder(this).setTitle("Kunde gibt es schon")
                                .setMessage("„${dup.name}“ (${dup.zip} ${dup.city}) ist schon als Kunde angelegt. Soll das Fahrzeug (${nv.label}) dort eingetragen werden?")
                                .setPositiveButton("Bei „${dup.name.take(24)}“ eintragen") { _, _ ->
                                    val ix = data.customers.indexOf(dup)
                                    val list = dup.vehicles.toMutableList(); val kk = list.indexOfFirst { it.same(nv) }
                                    if (kk >= 0) list[kk] = nv.copy(hu = nv.hu.ifBlank { list[kk].hu }) else list.add(nv)
                                    if (ix >= 0) { data.customers[ix] = dup.copy(vehicles = list); persist() }
                                    backStack.clear(); editCustomer(data.customers[ix], after)
                                }
                                .setNegativeButton("Neuer Kunde") { _, _ -> vl = vl + nv; drawVeh(); h?.let { hh -> fillForm?.invoke(hh) } }
                                .setNeutralButton("Abbrechen", null).show()
                            return@applyCv
                        }
                        val differs = h != null && h.name.isNotBlank() && curName.isNotBlank() && !sameName(h.name, curName)
                        if (k < 0 && !differs) { vl = vl + nv; drawVeh() }
                        else askVehicleTarget(nv, if (k >= 0) vl[k].label else null, h, curName, differs,
                            replace = { vl = vl.toMutableList().also { it[k] = nv.copy(hu = nv.hu.ifBlank { vl[k].hu }) }; drawVeh() },
                            add = { vl = vl + nv; drawVeh() },
                            other = { prefillCustomer = (h ?: Party()).copy(vehicles = listOf(nv)); editCustomer(null, after) })
                    }
                }
                vbox.addView(button("📷  Fahrzeugschein fotografieren (Fahrzeug und Halter)") {
                    scanApply = null; vehApply = applyCv; dupAsked = false; holderCb = { h -> if (!dupAsked && read().name.isBlank()) fillForm?.invoke(h) }; launchCamera()
                }, lp(6))
                vbox.addView(button("📄  Fahrzeugschein: Foto oder PDF wählen") {
                    scanApply = null; vehApply = applyCv; dupAsked = false; holderCb = { h -> if (!dupAsked && read().name.isBlank()) fillForm?.invoke(h) }
                    try { scanFilePicker.launch(arrayOf("*/*")) } catch (e: Exception) {}
                }, lp(6))
                vbox.addView(button("＋ Fahrzeug eintragen") {
                    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
                    val mk = makeField(box, "Hersteller und Modell", ""); val pl = field(box, "Kennzeichen", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
                    val fn = field(box, "FIN (optional)", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
                    plateInput(pl); finInput(fn)
                    AlertDialog.Builder(this).setTitle("Fahrzeug eintragen").setView(ScrollView(this).apply { addView(box) })
                        .setPositiveButton("Speichern") { _, _ ->
                            val nv = Vehicle(pl.text.toString().trim().uppercase(), fn.text.toString().replace(" ", "").trim().uppercase(), Makes.fix(mk.text.toString()))
                            if (nv.plate.isNotBlank() || nv.fin.isNotBlank() || nv.make.isNotBlank()) { vl = vl + nv; drawVeh() }
                        }.setNegativeButton("Abbrechen", null).show()
                }, lp(6))
            }
            drawVeh()
            col.addView(vbox, lp(0))
            var ol = cu?.objs.orEmpty()
            val obox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            fun drawObjs() {
                obox.removeAllViews()
                for (t in activeObjTypes(ol)) {
                    obox.addView(tv(t.plural + " dieses Kunden", 15f, GOLD, true), lp(14, 2))
                    ol.filter { it.type == t.id }.forEach { o ->
                        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                        row.addView(tv(Objekte.title(o), 14f, INK).apply { setOnClickListener { editObj(t, o) { n -> ol = ol.map { x -> if (x.id == o.id) n else x }; drawObjs() } } }, LinearLayout.LayoutParams(0, WRAP, 1f))
                        row.addView(tv("✕", 20f, BAD, true).apply { setPadding(dp(14), dp(6), dp(6), dp(6)); setOnClickListener { ol = ol.filter { x -> x.id != o.id }; drawObjs() } })
                        obox.addView(row, lp(6))
                    }
                    obox.addView(button("＋ ${t.label} eintragen") { editObj(t, null) { n -> ol = ol + n; drawObjs() } }, lp(6))
                }
            }
            drawObjs()
            col.addView(obox, lp(0))
            col.addView(button("Speichern", true) {
                val np = read().copy(vehicles = vl, objs = ol)
                if (np.name.isBlank()) { Toast.makeText(this, "Bitte einen Namen eintragen.", Toast.LENGTH_SHORT).show(); return@button }
                fun finish(saved: Party) { persist(); backStack.clear(); if (after != null) after(saved) else customers() }
                if (cu != null) { val i = data.customers.indexOf(cu); if (i >= 0) data.customers[i] = np; finish(np); return@button }
                val dup = similarCustomer(np)
                if (dup == null) { data.customers.add(np); finish(np); return@button }
                AlertDialog.Builder(this).setTitle("Kunde schon vorhanden?")
                    .setMessage("Ist das derselbe Kunde wie „${dup.name}“${if (dup.city.isNotBlank()) " (${dup.zip} ${dup.city})" else ""}?\n\nBei „Ja“ werden die neuen Angaben dort ergänzt (vorhandene Angaben bleiben, Lücken werden gefüllt, Fahrzeuge kommen dazu).")
                    .setPositiveButton("Ja, ergänzen") { _, _ ->
                        val merged = mergeParties(dup, np)
                        val ix = data.customers.indexOf(dup); if (ix >= 0) data.customers[ix] = merged else data.customers.add(merged)
                        finish(merged)
                    }
                    .setNegativeButton("Nein, neuer Kunde") { _, _ -> data.customers.add(np); finish(np) }
                    .setNeutralButton("Abbrechen", null).show()
            }, lp(18))
            sticky(col)
            col.addView(button("Im Telefonbuch speichern") {
                val pc = read()
                if (pc.name.isBlank()) { Toast.makeText(this, "Bitte einen Namen eintragen.", Toast.LENGTH_SHORT).show(); return@button }
                val ci = Intent(android.provider.ContactsContract.Intents.Insert.ACTION).apply {
                    type = android.provider.ContactsContract.RawContacts.CONTENT_TYPE
                    if (pc.contact.isNotBlank()) { putExtra(android.provider.ContactsContract.Intents.Insert.NAME, pc.contact); putExtra(android.provider.ContactsContract.Intents.Insert.COMPANY, pc.name) }
                    else putExtra(android.provider.ContactsContract.Intents.Insert.NAME, pc.name)
                    if (pc.phone.isNotBlank()) putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, pc.phone)
                    if (pc.mobile.isNotBlank()) { putExtra(android.provider.ContactsContract.Intents.Insert.SECONDARY_PHONE, pc.mobile); putExtra(android.provider.ContactsContract.Intents.Insert.SECONDARY_PHONE_TYPE, android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE) }
                    if (pc.email.isNotBlank()) putExtra(android.provider.ContactsContract.Intents.Insert.EMAIL, pc.email)
                    val addr = listOf(pc.street, listOf(pc.zip, pc.city).filter { x -> x.isNotBlank() }.joinToString(" ")).filter { x -> x.isNotBlank() }.joinToString(", ")
                    if (addr.isNotBlank()) putExtra(android.provider.ContactsContract.Intents.Insert.POSTAL, addr)
                }
                try { startActivity(ci) } catch (e: Exception) { Toast.makeText(this, "Keine Kontakte-App gefunden.", Toast.LENGTH_LONG).show() }
            }, lp(10))
            if (cu != null && data.customers.size > 1) col.addView(button("Mit einem anderen Kunden zusammenlegen") {
                val others = data.customers.filter { it !== cu }.sortedBy { it.name.lowercase() }
                AlertDialog.Builder(this).setTitle("Welcher Kunde soll hier hinein?")
                    .setItems(others.map { it.name + (if (it.city.isNotBlank()) " · " + it.city else "") }.toTypedArray()) { _, w ->
                        val o = others[w]
                        AlertDialog.Builder(this).setTitle("Zusammenlegen?")
                            .setMessage("„${o.name}“ wird in „${cu.name}“ übernommen: fehlende Angaben, Fahrzeuge und Zusatzangaben kommen dazu. „${o.name}“ verschwindet danach aus der Kundenliste (30 Tage im Papierkorb). Schon erstellte Rechnungen bleiben unverändert.")
                            .setPositiveButton("Zusammenlegen") { _, _ ->
                                val m = mergeParties(read().copy(vehicles = vl, objs = ol), o)
                                Store.trashAdd(data, "customer", o.name + " (zusammengelegt)", Store.partyToJson(o))
                                data.customers.remove(o)
                                val i = data.customers.indexOf(cu); if (i >= 0) data.customers[i] = m else data.customers.add(m)
                                persist(); backStack.clear(); Toast.makeText(this, "Zusammengelegt.", Toast.LENGTH_SHORT).show(); customers()
                            }.setNegativeButton("Abbrechen", null).show()
                    }.setNegativeButton("Abbrechen", null).show()
            }, lp(10))
            if (cu != null) col.addView(button("Löschen") {
                AlertDialog.Builder(this).setMessage("Kunden „${cu.name}“ löschen? Bestehende Rechnungen bleiben unverändert. Du kannst ihn 30 Tage lang aus dem Papierkorb zurückholen.")
                    .setPositiveButton("Löschen") { _, _ -> Store.trashAdd(data, "customer", cu.name, Store.partyToJson(cu)); data.customers.remove(cu); persist(); backStack.clear(); customers() }
                    .setNegativeButton("Abbrechen", null).show()
            }, lp(10))
        }
    }

    // ------------------------------------------------------------------ Rechnung bearbeiten

    private fun editInvoice(start: Invoice, isNew: Boolean) {
        var inv = start
        current = { editInvoice(inv, isNew) }
        backStack.add { home() }
        val decimal = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        var draftSaver: (() -> Unit)? = null
        show(docName(inv) + (if (isNew) " neu" else " bearbeiten"), {
            AlertDialog.Builder(this).setMessage("Den Entwurf speichern?")
                .setPositiveButton("Als Entwurf speichern") { _, _ -> draftSaver?.invoke() }
                .setNeutralButton("Verwerfen") { _, _ -> backStack.clear(); home() }
                .setNegativeButton("Bleiben", null).show()
        }) { col ->
            val cc = card(col)
            cc.addView(tv("Kunde", 12f, DIM))
            val noBuyer = inv.cashSale && inv.buyer.street.isBlank()
            val cl = tv(if (noBuyer) "Verkauf ohne Kundenangabe (tippen, um einen Kunden zu wählen)" else if (inv.buyer.name.isBlank()) "Kunde wählen …" else inv.buyer.name + "\n" + inv.buyer.street + ", " + inv.buyer.zip + " " + inv.buyer.city, if (noBuyer) 14f else 16f, if (inv.buyer.name.isBlank()) GOLD else INK, true)
            if (inv.cashSale) cc.addView(tv("Gilt für Barzahlung, Karte, PayPal, Sofortüberweisung und mehr (Zahlart unten wählen). Bis $SMALL_AMOUNT € brutto brauchst du keine Käuferangaben (Kleinbetragsrechnung), die Rechnung gibt es dann nur als PDF. Darüber sind Name und Anschrift des Kunden Pflicht.", 12f, DIM), lp(2))
            cc.addView(cl, lp(4))
            val numberE = field(col, if (inv.receipt) "Quittungsnummer" else if (inv.offer) "Angebotsnummer" else if (inv.credit) "Gutschrift-Nr." else "Rechnungsnummer", inv.number)
            val refE = if (inv.credit) field(col, "Nummer der ursprünglichen Rechnung", inv.refNumber) else null
            val dateE = dateField(col, if (inv.receipt) "Datum" else if (inv.offer) "Angebotsdatum" else "Rechnungsdatum", inv.date)
            val svcE = if (!inv.offer) dateField(col, "Leistungsdatum", inv.serviceDate.ifBlank { inv.date }) else null
            var method = inv.payMethod
            var alt = inv.payAlt.toMutableList()
            fun allowed() = allowedMethods(data.payMethods, inv.buyer.payMethods)
            val methodBtn = if (!inv.credit) button("") { } else null
            val multi = !inv.credit && !inv.offer && !inv.receipt
            if (methodBtn != null) {
                col.addView(tv("Zahlart", 12f, DIM), lp(10))
                col.addView(methodBtn, lp(2))
            }
            val cashT = tv("", 13f, BAD, true)
            col.addView(cashT, lp(6))
            val dueBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(dueBox, lp(0))
            val dueE = if (!inv.credit) dateField(dueBox, if (inv.offer) "Gültig bis" else "Zahlbar bis", inv.dueDate.ifBlank { plusDays(inv.date, if (inv.offer) 30 else data.payDays) }) else null
            val buyerRefE = field(col, "Leitweg-ID / Referenz des Kunden (optional)", inv.buyerRef.ifBlank { inv.buyer.leitweg })
            val orderE = field(col, "Bestellnummer des Kunden (optional)", inv.orderRef)
            val vehBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            vehBox.addView(tv("Fahrzeug (alles optional)", 14f, GOLD, true), lp(10, 2))
            val ownVeh = customerOf(inv.buyer)?.vehicles.orEmpty()
            val makeE = makeField(vehBox, "Hersteller und Modell", inv.vehMake)
            val plateE = field(vehBox, "Kfz-Kennzeichen", inv.plate, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
            val finE = field(vehBox, "Fahrzeug-Identifizierungsnummer (FIN)", inv.fin, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
            val ezE = field(vehBox, "Erstzulassung (z. B. 03/2019)", inv.vehEz)
            val hsnE = field(vehBox, "HSN, Herstellerschlüsselnummer (Feld 2.1, 4 Stellen)", inv.hsn, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
            val tsnE = field(vehBox, "TSN, Typschlüsselnummer (Feld 2.2, z. B. AUC)", inv.tsn, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
            val huE = field(vehBox, "Nächste HU (TÜV) bis (z. B. 07/2026)", inv.huDate)
            plateInput(plateE); finInput(finE); monthYearInput(ezE, "ez"); monthYearInput(huE, "hu")
            val huWarn = tv("", 13f, Color.parseColor("#B3261E"), true)
            vehBox.addView(huWarn, lp(2))
            fun huCheck(dialog: Boolean) {
                val (lvl, msg) = huStatus(huE.text.toString())
                huWarn.text = msg; huWarn.visibility = if (lvl > 0) View.VISIBLE else View.GONE
                if (dialog && lvl > 0) AlertDialog.Builder(this).setTitle(if (lvl == 2) "TÜV überzogen" else "TÜV bald fällig").setMessage(msg).setPositiveButton("OK", null).show()
            }
            huE.setOnFocusChangeListener { _, f -> if (!f) huCheck(true) }
            huE.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) = huCheck(false)
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            })
            huCheck(false)
            var holderHandler: ((Party) -> Unit)? = null
            val applyVeh: (VehicleData) -> Unit = { v ->
                if (v.make.isNotBlank()) makeE.setText(v.make)
                if (v.plate.isNotBlank()) plateE.setText(v.plate)
                if (v.fin.isNotBlank()) finE.setText(v.fin)
                if (v.ez.isNotBlank()) ezE.setText(v.ez)
                if (v.hsn.isNotBlank()) hsnE.setText(v.hsn)
                if (v.tsn.isNotBlank()) tsnE.setText(v.tsn)
                if (v.hu.isNotBlank()) huE.setText(v.hu)
                // Gescanntes Fahrzeug sofort beim Kunden merken (auch ein zweites, drittes …)
                val cu0 = customerOf(inv.buyer)
                if (cu0 != null && (v.plate.isNotBlank() || v.fin.isNotBlank())) {
                    val nv = Vehicle(v.plate.trim(), v.fin.trim(), v.make.trim(), v.ez.trim(), v.hsn.trim(), v.tsn.trim(), v.hu.trim())
                    val k = cu0.vehicles.indexOfFirst { it.same(nv) }
                    val h = v.holder
                    val differs = h != null && h.name.isNotBlank() && cu0.name.isNotBlank() && !sameName(h.name, cu0.name)
                    fun store(list: List<Vehicle>) {
                        val ix = data.customers.indexOf(cu0)
                        if (ix >= 0) { data.customers[ix] = cu0.copy(vehicles = list); persist(); Toast.makeText(this, "Beim Kunden gespeichert.", Toast.LENGTH_SHORT).show() }
                    }
                    if (k < 0 && !differs) store(cu0.vehicles + nv)
                    else if (k < 0 || differs || cu0.vehicles[k].label != nv.label)
                        askVehicleTarget(nv, if (k >= 0) cu0.vehicles[k].label else null, h, cu0.name, false,
                            replace = { store(cu0.vehicles.toMutableList().also { it[k] = nv.copy(hu = nv.hu.ifBlank { cu0.vehicles[k].hu }) }) },
                            add = { store(cu0.vehicles + nv) }, other = null, noSave = {})
                }
            }
            if (ownVeh.isNotEmpty()) vehBox.addView(button("Gespeichertes Fahrzeug des Kunden wählen (${ownVeh.size})  ▾") {
                AlertDialog.Builder(this).setTitle("Fahrzeug wählen").setItems(ownVeh.map { it.label }.toTypedArray()) { _, w ->
                    val v = ownVeh[w]
                    makeE.setText(v.make); plateE.setText(v.plate); finE.setText(v.fin); ezE.setText(v.ez); hsnE.setText(v.hsn); tsnE.setText(v.tsn); huE.setText(v.hu)
                }.show()
            }, lp(6))
            vehBox.addView(tv("Einfach: Zulassungsbescheinigung Teil I (Fahrzeugschein) fotografieren oder als Foto/PDF wählen. Die Daten werden direkt auf dem Handy erkannt und nicht hochgeladen.", 12f, DIM), lp(2))
            vehBox.addView(button("📷  Fahrzeugschein fotografieren") {
                AlertDialog.Builder(this).setTitle("So gelingt das Foto")
                    .setMessage("• Handy quer halten\n• Den Fahrzeugschein ganz aufgeklappt hinlegen und alle Seiten in einem Foto aufnehmen (Kennzeichen, Halter, Daten)\n• Gutes Licht, kein Schatten, scharf\n• Wenn etwas fehlt: noch ein Foto, zum Beispiel nur das mittlere Blatt, die vorhandenen Felder bleiben erhalten")
                    .setPositiveButton("Kamera öffnen") { _, _ -> scanApply = null; vehApply = applyVeh; launchCamera() }
                    .setNegativeButton("Abbrechen", null).show()
            }, lp(6))
            vehBox.addView(button("📄  Fahrzeugschein: Foto oder PDF wählen") {
                scanApply = null; vehApply = applyVeh
                try { scanFilePicker.launch(arrayOf("*/*")) } catch (e: Exception) {}
            }, lp(6, 6))
            if (data.vehicleMode || inv.plate.isNotBlank() || inv.fin.isNotBlank() || inv.vehMake.isNotBlank() || inv.hsn.isNotBlank()) col.addView(vehBox, lp(0))
            else {
                val showB = button("🚗  Fahrzeugdaten erfassen (Kfz, Fahrzeugschein einlesen)") { }
                showB.setOnClickListener { val ix = col.indexOfChild(showB); col.removeView(showB); col.addView(vehBox, ix, LinearLayout.LayoutParams(MATCH, WRAP)) }
                col.addView(showB, lp(8))
            }
            val selObjs = inv.objs.toMutableList()
            val objBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            fun drawInvObjs() {
                objBox.removeAllViews()
                for (t in activeObjTypes(selObjs)) {
                    objBox.addView(tv(t.plural, 14f, GOLD, true), lp(10, 2))
                    val mine = selObjs.filter { it.type == t.id }
                    if (mine.isEmpty()) objBox.addView(tv("Noch nichts gewählt.", 12f, DIM), lp(2))
                    mine.forEach { objBox.addView(tv("• " + Objekte.title(it), 14f, INK), lp(2)) }
                    objBox.addView(button((if (mine.isEmpty()) "Wählen" else "Ändern") + ": ${t.label} (auch mehrere)  ▾") {
                        val saved = customerOf(inv.buyer)?.objs.orEmpty().filter { it.type == t.id }
                        val cand = (saved + selObjs.filter { it.type == t.id && saved.none { s -> s.id == it.id } })
                        val checked = BooleanArray(cand.size) { k -> selObjs.any { it.id == cand[k].id } }
                        val b = AlertDialog.Builder(this).setTitle(t.plural)
                        if (cand.isNotEmpty()) b.setMultiChoiceItems(cand.map { Objekte.title(it) }.toTypedArray(), checked) { _, k, c -> checked[k] = c }
                        else b.setMessage("Noch keine gespeichert. Mit „＋ Neu“ eintragen.")
                        b.setPositiveButton("OK") { _, _ ->
                            selObjs.removeAll { it.type == t.id }
                            cand.forEachIndexed { k, o -> if (checked[k]) selObjs.add(o) }
                            drawInvObjs()
                        }.setNeutralButton("＋ Neu") { _, _ ->
                            editObj(t, null) { n -> selObjs.add(n); drawInvObjs() }
                        }.setNegativeButton("Abbrechen", null).show()
                    }, lp(4))
                }
            }
            drawInvObjs()
            if (activeObjTypes(selObjs).isNotEmpty()) col.addView(objBox, lp(0))
            val propE = field(col, "Adresse der Immobilie / des Objekts (wenn die Arbeit ein Objekt betrifft, optional)", inv.propertyAddr, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            val klein = CheckBox(this).apply {
                text = "Kleinunternehmer (§ 19 UStG): ohne Umsatzsteuer"; setTextColor(INK); isChecked = inv.kleinunternehmer
            }
            col.addView(klein, lp(10))
            col.addView(tv("Positionen", 17f, GOLD, true), lp(14, 2))
            val posBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(posBox, lp(0))
            val btnBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(btnBox, lp(0))
            val sumT = tv("", 16f, GOLD, true)
            col.addView(sumT, lp(10))
            col.addView(tv("Rabatt und Skonto", 17f, GOLD, true), lp(16, 2))
            val discE = field(col, "Rabatt auf die Gesamtsumme in % (leer = keiner)", if (inv.discountPct > 0.0) dec(inv.discountPct) else "", decimal)
            val skBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(skBox, lp(0))
            val skE = if (!inv.credit) field(skBox, "Skonto in % (leer = keines)", if (inv.skontoPct > 0.0) dec(inv.skontoPct) else "", decimal) else null
            val skDE = if (!inv.credit) field(skBox, "Skonto gilt bei Zahlung innerhalb von … Tagen nach Rechnungsdatum", if (inv.skontoDays > 0) inv.skontoDays.toString() else "", InputType.TYPE_CLASS_NUMBER) else null
            val noteE = field(col, if (inv.offer) "Hinweistext auf dem Angebot (optional)" else "Hinweistext auf der Rechnung (optional)", inv.note, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            val signCb = CheckBox(this).apply {
                text = "Meine Unterschrift auf das Dokument setzen"; setTextColor(INK); isChecked = inv.sign && data.signature.isNotBlank()
            }
            col.addView(signCb, lp(12))
            signCb.setOnCheckedChangeListener { _, on ->
                if (on && data.signature.isBlank()) {
                    signCb.isChecked = false
                    drawSignature("Deine Unterschrift") { s -> data.signature = s; persist(); signCb.isChecked = true }
                }
            }
            col.addView(tv("Die Unterschrift zeichnest du einmal. Sie bleibt auf dem Handy gespeichert und ist unter „Mein Unternehmen“ änderbar.", 12f, DIM), lp(2))

            val paidCb = if (inv.cashSale && isNew) CheckBox(this).apply {
                text = "Gleich als bezahlt buchen (Zahlung ist schon erfolgt)"; setTextColor(INK); isChecked = true
            } else null
            if (paidCb != null) col.addView(paidCb, lp(10))

            fun collect(): Invoice {
                val sp = numOf(skE).coerceIn(0.0, 100.0)
                var sd = skDE?.text?.toString()?.trim()?.toIntOrNull() ?: 0
                if (sp > 0.0 && sd <= 0) sd = if (data.skontoDays > 0) data.skontoDays else 14
                return inv.copy(
                    number = numberE.text.toString().trim(), refNumber = refE?.text?.toString()?.trim() ?: "",
                    date = deToIso(dateE.text.toString()), serviceDate = svcE?.let { deToIso(it.text.toString()) } ?: inv.serviceDate,
                    dueDate = dueE?.let { deToIso(it.text.toString()) } ?: inv.dueDate,
                    buyerRef = buyerRefE.text.toString().trim(), orderRef = orderE.text.toString().trim(), plate = plateE.text.toString().trim().uppercase(), fin = finE.text.toString().replace(" ", "").trim().uppercase(), vehMake = Makes.fix(makeE.text.toString()), vehEz = ezE.text.toString().trim().let { normMonthYear(it, "ez") ?: it }, huDate = huE.text.toString().trim().let { normMonthYear(it, "hu") ?: it }, hsn = hsnE.text.toString().replace(" ", "").trim().uppercase(), tsn = tsnE.text.toString().replace(" ", "").trim().uppercase(), propertyAddr = propE.text.toString().trim(),
                    kleinunternehmer = klein.isChecked, note = noteE.text.toString().trim(), seller = data.company,
                    discountPct = numOf(discE).coerceIn(0.0, 100.0), skontoPct = sp, skontoDays = if (sp > 0.0) sd else 0,
                    sign = signCb.isChecked, payMethod = method, payAlt = alt.filter { it != method }, objs = selObjs.toList()
                )
            }

            fun updSum() {
                val tmp = collect()
                val t = totals(tmp)
                var s = "Summe: " + money(t.gross) + " €"
                if (t.allowance.signum() > 0) s = "Summe der Positionen ${money(t.lineSum)} €\nRabatt −${money(t.allowance)} €\n$s"
                val sk = skontoAmount(tmp)
                if (sk.signum() > 0) s += "\nMit Skonto bis ${isoToDe(skontoUntil(tmp))}: ${money(t.gross.subtract(sk))} €"
                sumT.text = s
                cashT.text = cashWarning(tmp, preciousMetals()) ?: ""
                cashT.visibility = if (cashT.text.isEmpty()) View.GONE else View.VISIBLE
            }

            fun redraw() {
                posBox.removeAllViews()
                val tmp = collect()
                inv.positions.forEachIndexed { i, p ->
                    val c = card(posBox, 6)
                    c.addView(tv(p.desc.ifBlank { "(ohne Beschreibung)" }, 15f, INK, true))
                    c.addView(tv("${dec(p.qty)} ${unitName(p.unit)} × ${money(bd(p.price))} €" +
                        (if (tmp.kleinunternehmer) "" else " · ${dec(p.vat)} % USt") + " = ${money(lineTotal(p))} €", 13f, DIM), lp(2))
                    c.setOnClickListener { editPosition(p) { np ->
                        inv = collect()
                        inv = inv.copy(positions = inv.positions.toMutableList().also { l -> if (np == null) l.removeAt(i) else l[i] = np })
                        redraw()
                    } }
                }
                updSum()
            }
            fun applyMethod() {
                alt.remove(method)
                methodBtn?.text = if (multi) "Zahlarten: " + (listOf(method) + alt).joinToString(", ") { payMethodName(it) } + "  ▾" else "Zahlart: " + payMethodName(method) + "  ▾"
                val tr = method == "transfer"
                dueBox.visibility = if (tr || inv.offer) View.VISIBLE else View.GONE
                updSum()
            }
            methodBtn?.setOnClickListener {
                if (multi) {
                    val list = (allowed() + method).distinct()
                    val sel = linkedSetOf(method).apply { addAll(alt.filter { it in list }) }
                    var main = method
                    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), dp(4)) }
                    val icons = mapOf("transfer" to "🏦", "cash" to "💶", "card" to "💳", "credit" to "💳", "wallet" to "📱", "paypal" to "🅿️", "instant" to "⚡", "other" to "🌐")
                    fun redraw() {
                        box.removeAllViews()
                        for (code in list) {
                            val on = code in sel
                            val row = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                                setPadding(dp(14), dp(12), dp(12), dp(12))
                                setBackgroundResource(if (on) R.drawable.bg_zahlart_on else R.drawable.bg_zahlart)
                                setOnClickListener {
                                    if (on) sel.remove(code) else sel.add(code)
                                    if (sel.isEmpty()) sel.add(code)
                                    if (main !in sel) main = sel.first()
                                    redraw()
                                }
                            }
                            row.addView(tv(icons[code] ?: "•", 22f), LinearLayout.LayoutParams(dp(36), WRAP))
                            row.addView(tv(payMethodName(code), 16f, if (on) INK else DIM, on), LinearLayout.LayoutParams(0, WRAP, 1f))
                            if (on) {
                                val chip = tv(if (code == main) "★ Haupt" else "als Haupt", 12f, if (code == main) Color.parseColor("#2A1B08") else DIM, code == main).apply {
                                    setPadding(dp(10), dp(4), dp(10), dp(4))
                                    setBackgroundResource(if (code == main) R.drawable.bg_chip_gold else R.drawable.bg_chip_line)
                                    if (code != main) setOnClickListener { main = code; redraw() }
                                }
                                row.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(10) })
                                row.addView(tv("✓", 14f, Color.parseColor("#2A1B08"), true).apply {
                                    gravity = Gravity.CENTER; setBackgroundResource(R.drawable.bg_chip_gold)
                                }, LinearLayout.LayoutParams(dp(26), dp(26)))
                            } else {
                                row.addView(View(this).apply { setBackgroundResource(R.drawable.bg_chip_line) }, LinearLayout.LayoutParams(dp(26), dp(26)))
                            }
                            box.addView(row, lp(5))
                        }
                        box.addView(tv("★ Haupt bestimmt Fälligkeit, GiroCode und E-Rechnung. Alle angehakten Zahlarten stehen auf der Rechnung.", 12f, DIM), lp(10))
                    }
                    redraw()
                    AlertDialog.Builder(this).setTitle("Zahlarten").setView(ScrollView(this).apply { addView(box) })
                        .setPositiveButton("OK") { _, _ -> method = main; alt = sel.filter { it != main }.toMutableList(); applyMethod() }
                        .setNegativeButton("Abbrechen", null).show()
                    return@setOnClickListener
                }
                AlertDialog.Builder(this).setTitle("Zahlart")
                    .setItems(allowed().map { payMethodName(it) }.toTypedArray()) { _, w -> method = allowed()[w]; applyMethod() }
                    .setNegativeButton("Abbrechen", null).show()
            }
            for (e in listOf(discE, skE, skDE)) e?.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) { updSum() }
            })
            klein.setOnCheckedChangeListener { _, _ -> inv = collect(); redraw() }
            btnBox.addView(button("＋ Position") {
                editPosition(Position(vat = if (klein.isChecked) 0.0 else data.defaultVat)) { np ->
                    inv = collect()
                    if (np != null) inv = inv.copy(positions = inv.positions + np)
                    redraw()
                }
            }, lp(8))
            btnBox.addView(button("＋ Aus Katalog") {
                chooseFromCatalog { base0 ->
                    val rate = (customerOf(inv.buyer)?.hourlyRate ?: 0.0).takeIf { it > 0.0 } ?: inv.buyer.hourlyRate
                    val base = if (base0.unit == "HUR" && rate > 0.0) base0.copy(price = rate) else base0
                    editPosition(if (klein.isChecked) base.copy(vat = 0.0) else base) { np ->
                        inv = collect()
                        if (np != null) inv = inv.copy(positions = inv.positions + np)
                        redraw()
                    }
                }
            }, lp(8))
            btnBox.addView(button("＋ Paket einfügen") {
                choosePaket { pk ->
                    val rate = (customerOf(inv.buyer)?.hourlyRate ?: 0.0).takeIf { it > 0.0 } ?: inv.buyer.hourlyRate
                    inv = collect()
                    inv = inv.copy(positions = inv.positions + Pakete.positions(pk, rate, klein.isChecked))
                    redraw()
                }
            }, lp(8))
            btnBox.addView(button("📦 Als Paket speichern") {
                inv = collect()
                val ps = inv.positions.filter { it.desc.isNotBlank() }
                if (ps.isEmpty()) Toast.makeText(this, "Erst Positionen mit Beschreibung eintragen.", Toast.LENGTH_SHORT).show()
                else editPaket(Paket("", "", "", false, ps)) {}
            }, lp(8))
            if (inv.positions.size == 1 && inv.positions[0].desc.isBlank() && inv.positions[0].price == 0.0) inv = inv.copy(positions = emptyList())
            redraw()
            applyMethod()
            cl.setOnClickListener {
                chooseCustomer { cu ->
                    val ok = allowedMethods(data.payMethods, cu.payMethods)
                    val cur = collect()
                    inv = cur.copy(buyer = cu, discountPct = if (cur.discountPct == 0.0 && cu.discountPct > 0.0) cu.discountPct else cur.discountPct, buyerRef = cur.buyerRef.ifBlank { cu.leitweg }, payMethod = if (cur.payMethod in ok || cur.credit) cur.payMethod else ok.first())
                    editInvoiceKeep(inv, isNew)
                }
            }
            holderHandler = { h ->
                AlertDialog.Builder(this).setTitle("Halter als Kunden übernehmen?")
                    .setMessage("Vom Fahrzeugschein gelesen:\n\n${h.name}\n${h.street}\n${h.zip} ${h.city}\n\nBitte prüfen. Soll das der Kunde dieser Rechnung sein?")
                    .setPositiveButton("Ja, als Kunde") { _, _ ->
                        val ex = data.customers.firstOrNull { it.name.equals(h.name, true) && it.zip == h.zip }
                        val cu = ex ?: h.also { data.customers.add(it); persist() }
                        val ok = allowedMethods(data.payMethods, cu.payMethods)
                        val cur = collect()
                        inv = cur.copy(buyer = cu, discountPct = if (cur.discountPct == 0.0 && cu.discountPct > 0.0) cu.discountPct else cur.discountPct, buyerRef = cur.buyerRef.ifBlank { cu.leitweg }, payMethod = if (cur.payMethod in ok || cur.credit) cur.payMethod else ok.first())
                        editInvoiceKeep(inv, isNew)
                    }
                    .setNegativeButton("Nein", null).show()
            }
            holderCb = holderHandler
            fun save(c: Invoice) {
                val withDue = if (c.credit || (c.dueDate.isBlank() && c.payMethod == "transfer")) c.copy(dueDate = plusDays(c.date, if (c.offer) 30 else data.payDays))
                    else if (!c.offer && c.payMethod != "transfer") c.copy(dueDate = c.date) else c
                val i = data.invoices.indexOfFirst { it.id == withDue.id }
                if (i >= 0) data.invoices[i] = withDue else data.invoices.add(withDue)
                data.freeNumbers.remove(withDue.number)
                if ((paidCb?.isChecked == true || withDue.receipt) && withDue.payments.isEmpty()) {
                    val k = data.invoices.indexOfFirst { it.id == withDue.id }
                    if (k >= 0) data.invoices[k] = withDue.copy(payments = listOf(Payment(today(), totals(withDue).gross.toDouble())), paid = true)
                }
                if (withDue.offerRef.isNotBlank()) data.invoices.indexOfFirst { it.offer && it.number == withDue.offerRef }
                    .let { k -> if (k >= 0) data.invoices[k] = data.invoices[k].copy(convertedTo = withDue.number) }
                rememberVehicle(withDue); rememberObjs(withDue)
                persist(); backStack.clear(); viewInvoice(withDue)
            }
            draftSaver = {
                val c = collect()
                val i = data.invoices.indexOfFirst { it.id == c.id }
                if (i >= 0) data.invoices[i] = c else data.invoices.add(c)
                data.freeNumbers.remove(c.number)
                persist(); backStack.clear()
                Toast.makeText(this, "Entwurf gespeichert.", Toast.LENGTH_SHORT).show(); home()
            }
            col.addView(button("Weiter: Prüfen und senden", true) {
                val c = collect()
                if (c.date.isBlank()) { Toast.makeText(this, "Bitte ein gültiges Datum wählen.", Toast.LENGTH_SHORT).show(); return@button }
                if (c.payMethod == "cash" && totals(c).gross >= BigDecimal(if (preciousMetals()) 2000 else 10000))
                    AlertDialog.Builder(this).setTitle(if (preciousMetals()) "Barzahlung: Ausweis prüfen" else "Barzahlung ab 10.000 €").setMessage(cashWarning(c, preciousMetals()) ?: "")
                        .setPositiveButton("Trotzdem speichern") { _, _ -> save(c) }.setNegativeButton("Zurück", null).show()
                else save(c)
            }, lp(18))
            sticky(col)
            col.addView(button("Entwurf speichern und später weitermachen") { draftSaver?.invoke() }, lp(10))
            col.addView(button("Mein Unternehmen ergänzen (z. B. USt-Nr.)") {
                val cur = collect()
                backStack.removeLastOrNull()
                company { editInvoice(cur.copy(seller = data.company), isNew) }
            }, lp(10))
        }
    }

    private fun editInvoiceKeep(inv: Invoice, isNew: Boolean) { backStack.removeLastOrNull(); editInvoice(inv, isNew) }

    /** Maske für ein Bezugsobjekt (Immobilie, Haustier, Pferd, Anlage …) anlegen oder ändern. */
    /** Handel mit Edelmetallen (Gold-/Silberschmied, Juwelier): Geldwäsche-Identifizierung bei Barzahlung schon ab 2.000 €. */
    private fun preciousMetals(): Boolean = Regex("(?i)gold|silber|edelmetall|juwel").containsMatchIn(data.catalogName)

    private fun editObj(t: ObjType, existing: Obj?, done: (Obj) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        val ed = t.fields.map { fd ->
            fd to field(box, fd.label, existing?.f?.get(fd.key).orEmpty(),
                if (fd.caps) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        }
        AlertDialog.Builder(this).setTitle(t.label).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Speichern") { _, _ ->
                val m = ed.associate { (fd, e) -> fd.key to e.text.toString().trim() }.filterValues { it.isNotEmpty() }
                if (m.isNotEmpty()) done(Obj(existing?.id ?: java.util.UUID.randomUUID().toString(), t.id, m))
            }.setNegativeButton("Abbrechen", null).show()
    }

    /** Welche Arten von Bezugsobjekten für diesen Kunden/diese Rechnung angezeigt werden. */
    private fun activeObjTypes(existing: List<Obj>): List<ObjType> =
        Objekte.types.filter { it.id in data.objTypes || existing.any { o -> o.type == it.id } }

    /** Bezugsobjekte der Rechnung beim Kunden merken, damit sie beim nächsten Mal zur Auswahl stehen. */
    private fun rememberObjs(inv: Invoice) {
        if (inv.objs.isEmpty()) return
        val cu = customerOf(inv.buyer) ?: return
        val add = inv.objs.filter { o -> cu.objs.none { it.id == o.id } }
        if (add.isEmpty()) return
        val i = data.customers.indexOf(cu)
        if (i >= 0) data.customers[i] = cu.copy(objs = cu.objs + add)
    }

    /** Das gespeicherte Kundenkonto zu einer Rechnungsanschrift (Name und PLZ). */
    private fun customerOf(p: Party): Party? = data.customers.firstOrNull { it.name.equals(p.name, true) && it.zip == p.zip }

    /** Fahrzeug der Rechnung beim Kunden merken (neu anlegen oder ergänzen), damit es beim nächsten Mal zur Auswahl steht. */
    private fun rememberVehicle(inv: Invoice) {
        if (inv.plate.isBlank() && inv.fin.isBlank()) return
        val cu = customerOf(inv.buyer) ?: return
        val v = Vehicle(inv.plate.trim(), inv.fin.trim(), inv.vehMake.trim(), inv.vehEz.trim(), inv.hsn.trim(), inv.tsn.trim(), inv.huDate.trim())
        val list = cu.vehicles.toMutableList()
        val k = list.indexOfFirst { it.same(v) }
        if (k >= 0) { val o = list[k]; list[k] = Vehicle(v.plate.ifBlank { o.plate }, v.fin.ifBlank { o.fin }, v.make.ifBlank { o.make }, v.ez.ifBlank { o.ez }, v.hsn.ifBlank { o.hsn }, v.tsn.ifBlank { o.tsn }, v.hu.ifBlank { o.hu }) } else list.add(v)
        val i = data.customers.indexOf(cu)
        if (i >= 0) data.customers[i] = cu.copy(vehicles = list)
    }

    private fun chooseCustomer(done: (Party) -> Unit) {
        val items = data.customers.sortedBy { it.name.lowercase() }
        val names = (items.map { it.name } + "＋ Neuer Kunde").toTypedArray()
        AlertDialog.Builder(this).setTitle("Kunde wählen").setItems(names) { _, w ->
            if (w < items.size) done(items[w]) else editCustomer(null) { np -> done(np) }
        }.show()
    }

    /** Suche im Katalog: Ziffern = Gruppennummer (z. B. 61 oder 610), sonst alle Wörter als Wortanfang in Text oder Gruppe (z. B. "kup" = Kupplung). */
    private fun catSearch(q: String, max: Int): List<CatItem> {
        val f = q.trim().lowercase()
        if (f.isBlank()) return emptyList()
        val digits = f.replace("-", "").replace(" ", "")
        val res = if (digits.isNotEmpty() && digits.all { it.isDigit() }) {
            data.catalog.filter { it.nr.startsWith(digits) }.sortedBy { it.nr }
        } else {
            val parts = f.split(Regex("\\s+"))
            data.catalog.filter { c ->
                val words = (c.text + " " + c.cat).lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
                parts.all { p -> words.any { w -> w.startsWith(p) } }
            }
        }
        return res.sortedBy { if (it.nr.replace("-", "") == digits) 0 else if (it.text.lowercase().startsWith(f)) 1 else 2 }.take(max)
    }

    private fun editPosition(p: Position, done: (Position?) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        val d = field(box, "Beschreibung", p.desc)
        val sug = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(sug)
        val q = field(box, "Menge", dec(p.qty), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val price = field(box, "Einzelpreis netto in €", if (p.price == 0.0) "" else dec(p.price), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        var unit = p.unit
        var vat = p.vat
        val unitB = button("Einheit: ${unitName(unit)}") {}
        val hours = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        var touched = p.desc.isNotBlank()
        var byButton = false
        q.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { if (!byButton) touched = true }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        fun addHours(v: Double) {
            val cur = if (touched) (q.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0) else 0.0
            val t = dec(maxOf(0.0, cur + v))
            byButton = true; q.setText(t); q.setSelection(t.length); byButton = false
            touched = true
        }
        for ((label, v) in listOf("+¼" to 0.25, "+½" to 0.5, "+¾" to 0.75, "+1 Std" to 1.0)) {
            hours.addView(button(label) { addHours(v) }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(4) })
        }
        hours.addView(button("0") { byButton = true; q.setText("0"); byButton = false; touched = true }, LinearLayout.LayoutParams(0, WRAP, 0.6f))
        val minus = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((label, v) in listOf("−¼" to 0.25, "−½" to 0.5, "−¾" to 0.75, "−1 Std" to 1.0)) {
            minus.addView(button(label) { addHours(-v) }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(4) })
        }
        minus.addView(View(this), LinearLayout.LayoutParams(0, 1, 0.6f))
        val hoursBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hoursBox.addView(hours)
        hoursBox.addView(minus, lp(4))
        box.addView(hoursBox, box.indexOfChild(q) + 1, lp(6))
        fun refreshHours() { hoursBox.visibility = if (unit == "HUR") View.VISIBLE else View.GONE }
        unitB.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { refreshHours() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        refreshHours()
        unitB.setOnClickListener {
            AlertDialog.Builder(this).setItems(UNITS.map { it.second }.toTypedArray()) { _, w -> unit = UNITS[w].first; unitB.text = "Einheit: ${unitName(unit)}" }.show()
        }
        box.addView(unitB, lp(10))
        val vatB = button("USt-Satz: ${dec(vat)} %") {}
        vatB.setOnClickListener {
            pickVat { v -> vat = v; vatB.text = "USt-Satz: ${dec(v)} %" }
        }
        box.addView(vatB, lp(8))
        var picking = false
        d.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                if (picking) return
                sug.removeAllViews()
                val t = s?.toString()?.trim() ?: ""
                if (t.length < 3 && !(t.isNotEmpty() && t.all { it.isDigit() })) return
                val exact = if (t.length >= 3 && t.all { it.isDigit() }) data.catalog.filter { it.nr == t } else emptyList()
                if (exact.size == 1 && data.catalog.count { it.nr.startsWith(t) } == 1) {
                    val c = exact[0]
                    picking = true
                    d.setText(c.text); d.setSelection(c.text.length)
                    picking = false
                    unit = c.unit; vat = c.vat
                    unitB.text = "Einheit: ${unitName(unit)}"; vatB.text = "USt-Satz: ${dec(vat)} %"
                    if (c.price != 0.0) price.setText(dec(c.price))
                    return
                }
                for (c in catSearch(t, 6)) {
                    sug.addView(tv("${c.nr}   ${c.text}" + (if (c.price != 0.0) "   ·   " + money(bd(c.price)) + " €" else ""), 14f, GOLD).apply {
                        setPadding(dp(8), dp(9), dp(8), dp(9))
                        setOnClickListener {
                            picking = true
                            d.setText(c.text); d.setSelection(c.text.length)
                            picking = false
                            unit = c.unit; vat = c.vat
                            unitB.text = "Einheit: ${unitName(unit)}"; vatB.text = "USt-Satz: ${dec(vat)} %"
                            if (c.price != 0.0) price.setText(dec(c.price))
                            sug.removeAllViews()
                        }
                    })
                }
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val sv = ScrollView(this).also { it.addView(box) }
        val b = AlertDialog.Builder(this).setTitle("Position").setView(sv)
            .setPositiveButton("OK") { _, _ ->
                val np = Position(d.text.toString().trim(), q.text.toString().replace(',', '.').toDoubleOrNull() ?: 1.0, unit,
                    price.text.toString().replace(',', '.').toDoubleOrNull() ?: 0.0, vat)
                if (data.autoCatalog && np.desc.isNotBlank() && data.catalog.none { it.text.equals(np.desc, true) }) {
                    data.catalog.add(CatItem("950 Eigene Positionen", np.desc, np.unit, np.price, np.vat)); assignNumbers(data.catalog); persist()
                }
                done(np)
            }.setNegativeButton("Abbrechen", null)
        if (p.desc.isNotBlank() || p.price != 0.0) b.setNeutralButton("Löschen") { _, _ -> done(null) }
        b.show()
    }

    // ------------------------------------------------------------------ Prüfen und senden

    private fun viewInvoice(inv0: Invoice) {
        val inv = data.invoices.firstOrNull { it.id == inv0.id } ?: inv0
        current = { viewInvoice(inv) }
        backStack.clear(); backStack.add { home() }
        show(docName(inv) + " " + inv.number, { backStack.clear(); home() }) { col ->
            val t = totals(inv)
            val c = card(col, 6)
            c.addView(tv(inv.buyer.name, 17f, INK, true))
            c.addView(tv("${inv.buyer.street}, ${inv.buyer.zip} ${inv.buyer.city}", 13f, DIM), lp(2))
            c.addView(tv("Datum ${isoToDe(inv.date)}" + (if (inv.offer) " · gültig bis ${isoToDe(inv.dueDate)}" else if (inv.credit || inv.receipt) "" else " · zahlbar bis ${isoToDe(inv.dueDate)}"), 13f, DIM), lp(4))
            if (inv.offerRef.isNotBlank()) c.addView(tv("Aus Angebot ${inv.offerRef}", 13f, DIM), lp(2))
            if (!inv.credit) c.addView(tv("Zahlart: ${payMethodName(inv.payMethod)}", 13f, DIM), lp(2))
            inv.positions.forEach { p -> c.addView(tv("• ${p.desc}: ${money(lineTotal(p))} €", 13f, INK), lp(4)) }
            if (t.allowance.signum() > 0) c.addView(tv("Rabatt ${dec(inv.discountPct)} %: −${money(t.allowance)} €", 13f, DIM), lp(8))
            c.addView(tv("Netto ${money(t.net)} € · USt ${money(t.taxTotal)} €", 13f, DIM), lp(if (t.allowance.signum() > 0) 2 else 8))
            c.addView(tv("Gesamt ${money(t.gross)} €", 18f, GOLD, true), lp(2))
            PdfRender.skontoLine(inv)?.let { c.addView(tv(it, 12f, DIM), lp(6)) }
            if (inv.sign) c.addView(tv(if (data.signature.isNotBlank()) "Mit Unterschrift" else "Unterschrift gewünscht, aber noch keine gezeichnet (Mein Unternehmen)", 12f, DIM), lp(4))

            cashWarning(inv, preciousMetals())?.let { w -> col.addView(tv(w, 13f, BAD, true), lp(10)) }
            if (inv.offer || !inv.credit) {
                val sc = card(col, 10)
                val (stTxt, stCol) = stateOf(inv)
                sc.addView(tv(if (inv.offer) "Status" else "Zahlung", 12f, DIM))
                sc.addView(tv(stTxt.replaceFirstChar { it.uppercase() }, 16f, stCol, true), lp(2))
                if (!inv.offer) {
                    val paid = paidSum(inv)
                    if (paid.signum() > 0) sc.addView(tv("Bezahlt ${money(paid)} € von ${money(t.gross)} € · offen ${money(openAmount(inv))} €", 13f, INK), lp(4))
                    inv.payments.forEach { p ->
                        sc.addView(tv("• ${isoToDe(p.date)}: ${money(bd(p.amount))} €" + (if (p.discount > 0.0) " + Skonto ${money(bd(p.discount))} €" else "") + "  (tippen zum Löschen)", 13f, DIM).apply {
                            setOnClickListener {
                                AlertDialog.Builder(this@MainActivity).setMessage("Diesen Zahlungseingang löschen?")
                                    .setPositiveButton("Löschen") { _, _ -> savePayments(inv, inv.payments - p) }.setNegativeButton("Abbrechen", null).show()
                            }
                        }, lp(6))
                    }
                    inv.reminders.forEach { r ->
                        val p = r.split("|")
                        sc.addView(tv("• ${reminderName(p.getOrNull(1)?.toIntOrNull() ?: 1)} erstellt am ${isoToDe(p[0])}" + (p.getOrNull(2)?.let { " (Frist bis ${isoToDe(it)})" } ?: ""), 13f, DIM), lp(4))
                    }
                    if (payState(inv) < 2 && inv.exported && inv.dueDate.isNotBlank() && inv.dueDate < today()) {
                        val lastL = lastReminderLevel(inv); val dl = lastReminderDeadline(inv)
                        if (lastL >= 3) {
                            sc.addView(tv("Alle Mahnstufen sind erstellt. Weitere Schritte (Inkasso, gerichtliches Mahnverfahren) bitte mit Anwalt oder Inkassodienst klären.", 13f, BAD, true), lp(6))
                        } else if (lastL > 0 && dl.isNotBlank() && dl >= today()) {
                            sc.addView(tv("Frist der ${reminderName(lastL)} läuft bis ${isoToDe(dl)}. Erst danach ist die nächste Stufe fällig.", 13f, GOLD, true), lp(6))
                            sc.addView(button("${reminderName(nextReminderLevel(inv))} trotzdem jetzt erstellen") { reminderDialog(inv) }, lp(10))
                        } else {
                            if (lastL > 0 && dl.isNotBlank()) sc.addView(tv("Frist der ${reminderName(lastL)} ist am ${isoToDe(dl)} abgelaufen.", 13f, BAD, true), lp(6))
                            sc.addView(button(reminderName(nextReminderLevel(inv)) + " erstellen") { reminderDialog(inv) }, lp(10))
                        }
                    }
                    if (payState(inv) < 2) {
                        sc.addView(button("Zahlungseingang erfassen", true) { addPayment(inv) }, lp(10))
                        sc.addView(button("Voll bezahlt (heute)") { savePayments(inv, inv.payments + Payment(today(), openAmount(inv).toDouble(), 0.0)) }, lp(8))
                    } else if (inv.payments.isEmpty()) {
                        sc.addView(button("Als offen markieren") {
                            val i = data.invoices.indexOfFirst { it.id == inv.id }
                            if (i >= 0) { data.invoices[i] = inv.copy(paid = false); persist(); viewInvoice(data.invoices[i]) }
                        }, lp(10))
                    }
                }
            }

            val probs = problems(inv)
            if (probs.isNotEmpty()) {
                val pc = card(col)
                pc.addView(tv(if (inv.offer) "Das fehlt noch für das Angebot:" else if (inv.cashSale) "Das fehlt noch für die Rechnung:" else "Das fehlt noch für eine gültige E-Rechnung:", 14f, BAD, true))
                probs.forEach { pc.addView(tv("• $it", 14f, BAD), lp(3)) }
                pc.addView(button(docName(inv) + " bearbeiten", true) { backStack.clear(); editInvoice(inv, false) }, lp(10))
                pc.addView(button("Mein Unternehmen ergänzen") {
                    company {
                        val k = data.invoices.indexOfFirst { it.id == inv.id }
                        if (k >= 0 && !data.invoices[k].exported) { data.invoices[k] = data.invoices[k].copy(seller = data.company); persist() }
                        viewInvoice(data.invoices.getOrElse(k) { inv })
                    }
                }, lp(8))
            } else if (inv.receipt) {
                col.addView(tv("Quittung: bestätigt die Zahlung, keine Rechnung im Sinne des § 14 UStG. Nur als PDF.", 14f, GOOD), lp(10))
                col.addView(button("Quittung als PDF senden", true) { export(inv, null) }, lp(10))
            } else if (inv.offer) {
                col.addView(button("Angebot als PDF senden", true) { export(inv, null) }, lp(10))
            } else if (isSmallCashSale(inv)) {
                col.addView(tv("Kleinbetragsrechnung bis $SMALL_AMOUNT €: keine Käuferangaben nötig, nur als PDF.", 14f, GOOD), lp(10))
                col.addView(button("Rechnung als PDF senden", true) { export(inv, null) }, lp(10))
            } else {
                col.addView(tv("Alle Pflichtangaben sind vorhanden.", 14f, GOOD), lp(10))
                col.addView(button("XRechnung (XML) senden", true) { export(inv, Profile.XRECHNUNG) }, lp(10))
                col.addView(button("ZUGFeRD (PDF mit XML) senden", true) { export(inv, Profile.ZUGFERD) }, lp(10))
                col.addView(button("Nur lesbares PDF senden") { export(inv, null) }, lp(8))
            }
            if (inv.offer) {
                col.addView(button(if (inv.convertedTo.isBlank()) "In Rechnung umwandeln" else "Noch eine Rechnung daraus erstellen", inv.convertedTo.isBlank()) {
                    if (!belegOk()) return@button
                    val r = newInvoice(false).copy(
                        buyer = inv.buyer, positions = inv.positions, kleinunternehmer = inv.kleinunternehmer, buyerRef = inv.buyerRef,
                        orderRef = inv.orderRef, plate = inv.plate, fin = inv.fin, vehMake = inv.vehMake, vehEz = inv.vehEz, hsn = inv.hsn, tsn = inv.tsn, huDate = inv.huDate, objs = inv.objs, propertyAddr = inv.propertyAddr, discountPct = inv.discountPct, skontoPct = inv.skontoPct, skontoDays = inv.skontoDays,
                        offerRef = inv.number, sign = inv.sign, payMethod = inv.payMethod, payAlt = inv.payAlt
                    )
                    backStack.clear(); editInvoice(r, true)
                }, lp(10))
                if (inv.convertedTo.isNotBlank()) col.addView(tv("Daraus wurde Rechnung ${inv.convertedTo} erstellt.", 13f, GOOD), lp(6))
                col.addView(button(if (inv.custSig.isBlank()) "Kunde unterschreibt jetzt (Annahme)" else "Kunden-Unterschrift neu aufnehmen") {
                    drawSignature("Unterschrift des Kunden") { s ->
                        val i = data.invoices.indexOfFirst { it.id == inv.id }
                        if (i >= 0) { data.invoices[i] = inv.copy(custSig = s, custSigDate = today()); persist(); viewInvoice(data.invoices[i]) }
                    }
                }, lp(8))
                if (inv.custSigDate.isBlank() && inv.custSig.isBlank()) col.addView(button("Unterschriebenes Angebot zurückerhalten") {
                    val t = today().split("-")
                    DatePickerDialog(this, { _, y, m, d ->
                        val i = data.invoices.indexOfFirst { it.id == inv.id }
                        if (i >= 0) { data.invoices[i] = inv.copy(custSigDate = String.format("%04d-%02d-%02d", y, m + 1, d)); persist(); viewInvoice(data.invoices[i]) }
                    }, t[0].toInt(), t[1].toInt() - 1, t[2].toInt()).show()
                }, lp(8))
                col.addView(button("Scan oder Foto des unterschriebenen Angebots ablegen") {
                    signedFor = inv.id; try { signedPicker.launch(arrayOf("*/*")) } catch (e: Exception) {}
                }, lp(8))
                if (inv.custSig.isNotBlank() || inv.custSigDate.isNotBlank()) col.addView(button("Annahme zurücksetzen") {
                    val i = data.invoices.indexOfFirst { it.id == inv.id }
                    if (i >= 0) { data.invoices[i] = inv.copy(custSig = "", custSigDate = ""); persist(); viewInvoice(data.invoices[i]) }
                }, lp(8))
            }
            if (inv.exported && !inv.offer) col.addView(tv("Diese Datei wurde schon erzeugt oder verschickt.", 13f, DIM), lp(14))
            col.addView(button("Bearbeiten") {
                if (!inv.exported || inv.offer) { backStack.clear(); editInvoice(inv, false) }
                else AlertDialog.Builder(this).setTitle("Schon erzeugte Rechnung").setMessage("Von dieser Rechnung gibt es schon eine Datei. Wenn du sie änderst, weicht sie von der Datei im Archiv und beim Kunden ab. Richtig wäre eine Gutschrift (Storno) und eine neue Rechnung. Trotzdem ändern?")
                    .setPositiveButton("Trotzdem ändern") { _, _ -> backStack.clear(); editInvoice(inv, false) }.setNegativeButton("Abbrechen", null).show()
            }, lp(if (inv.exported && !inv.offer) 6 else 14))
            if (!inv.credit && !inv.offer && !inv.receipt) col.addView(button("Gutschrift dazu erstellen") {
                if (!belegOk()) return@button
                val g = newInvoice(true).copy(buyer = inv.buyer, refNumber = inv.number, positions = inv.positions, kleinunternehmer = inv.kleinunternehmer, buyerRef = inv.buyerRef, plate = inv.plate, fin = inv.fin, vehMake = inv.vehMake, vehEz = inv.vehEz, hsn = inv.hsn, tsn = inv.tsn, huDate = inv.huDate, objs = inv.objs, propertyAddr = inv.propertyAddr, discountPct = inv.discountPct)
                backStack.clear(); editInvoice(g, true)
            }, lp(8))
            col.addView(button("Löschen") {
                fun remove(withFiles: Boolean) {
                    Store.trashAdd(data, "invoice", "${inv.number.ifBlank { "Entwurf" }} · ${inv.buyer.name}", Store.invToJson(inv))
                    data.invoices.removeAll { it.id == inv.id }
                    if (inv.offerRef.isNotBlank()) data.invoices.indexOfFirst { it.offer && it.number == inv.offerRef && it.convertedTo == inv.number }
                        .let { k -> if (k >= 0) data.invoices[k] = data.invoices[k].copy(convertedTo = "") }
                    if ((!inv.exported || withFiles) && inv.number.isNotBlank() && inv.number !in data.freeNumbers) data.freeNumbers.add(inv.number)
                    if (withFiles) Store.archiveDir(this).listFiles()?.filter { it.name.startsWith(safe(inv.number) + "_") || it.name == safe(inv.number) + ".pdf" }?.forEach { f ->
                        f.delete(); Backup.delete(this, f.name)
                    }
                    persist(); backStack.clear(); home()
                }
                val hasFiles = Store.archiveDir(this).listFiles()?.any { it.name.startsWith(safe(inv.number) + "_") || it.name == safe(inv.number) + ".pdf" } == true
                fun guarded(w: Boolean) { if (inv.exported || hasFiles) verifyDelete { remove(w) } else remove(w) }
                if (!hasFiles || inv.offer) AlertDialog.Builder(this).setMessage(if (inv.offer) "Dieses Angebot wirklich löschen?" else "Diese Rechnung wirklich löschen?")
                    .setPositiveButton("Löschen") { _, _ -> guarded(false) }.setNegativeButton("Abbrechen", null).show()
                else AlertDialog.Builder(this).setTitle("Rechnung löschen").setMessage("Zu dieser Rechnung gibt es Dateien im Archiv, die vielleicht beim Kunden sind. Löschst du die Dateien mit, wird die Nummer ${inv.number} wieder frei und neu vergeben. Das ist nur in Ordnung, wenn die Rechnung nie beim Kunden war. Sonst ist eine Gutschrift (Storno) richtig.")
                    .setPositiveButton("Rechnung und Dateien löschen") { _, _ -> guarded(true) }
                    .setNeutralButton("Nur Rechnung löschen") { _, _ -> guarded(false) }
                    .setNegativeButton("Abbrechen", null).show()
            }, lp(8))
        }
    }

    /** Bis zu 6 Buchstaben des (Nach-)Namens für Dateinamen; Rechtsformen werden übersprungen. */
    private fun nameKey(name: String): String {
        val w = name.split(Regex("""\s+""")).map { x -> x.filter { it.isLetter() } }
            .filter { it.isNotEmpty() && !Regex("(?i)^(gmbh|ug|kg|ag|ohg|gbr|ek|eg|co|mbh|und|e|v)$").matches(it) }
        return (w.lastOrNull() ?: "").take(6)
    }
    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9_.-]"), "_")

    private fun export(inv: Invoice, profile: Profile?) {
        try {
            val pdf = PdfRender.render(inv, Logo.load(this), if (data.signature.isNotBlank()) PdfRender.decodeSig(data.signature) else null)
            val name: String
            val mime: String
            val bytes: ByteArray
            when (profile) {
                Profile.XRECHNUNG -> {
                    name = "${safe(inv.number)}_xrechnung.xml"; mime = "application/xml"
                    bytes = buildXml(inv, Profile.XRECHNUNG).toByteArray(Charsets.UTF_8)
                }
                Profile.ZUGFERD -> {
                    val xml = buildXml(inv, Profile.ZUGFERD).toByteArray(Charsets.UTF_8)
                    val icc = resources.openRawResource(R.raw.srgb).use { it.readBytes() }
                    val emb = PdfEmbed.embed(pdf, xml, icc, docName(inv) + " " + inv.number)
                    if (emb == null) { Toast.makeText(this, "Das ZUGFeRD-PDF konnte nicht erzeugt werden. Bitte XRechnung (XML) nutzen.", Toast.LENGTH_LONG).show(); return }
                    name = "${safe(inv.number)}${nameKey(inv.buyer.name).let { if (it.isBlank()) "" else "_$it" }}_zugferd.pdf"; mime = "application/pdf"; bytes = emb
                }
                null -> { name = "${safe(inv.number)}${nameKey(inv.buyer.name).let { if (it.isBlank()) "" else "_$it" }}.pdf"; mime = "application/pdf"; bytes = pdf }
            }
            File(Store.archiveDir(this), name).writeBytes(bytes)
            data.invoices.indexOfFirst { it.id == inv.id }.let { i -> if (i >= 0 && !data.invoices[i].exported) { data.invoices[i] = data.invoices[i].copy(exported = true); persist() } }
            askNotificationsOnce()
            Backup.write(this, name, mime, bytes)
            val share = File(cacheDir, "teilen").also { it.mkdirs() }
            val f = File(share, name); f.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = mime; putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, docName(inv) + " " + inv.number)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Senden"))
        } catch (e: Exception) {
            Toast.makeText(this, "Fehler beim Erzeugen: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------------ Archiv, Info, Lesen

    // ------------------------------------------------------------------ Verschlüsselte Sicherung

    /** Passwortfeld mit Auge rechts: Tippen zeigt oder verbirgt die Eingabe zur Kontrolle. */
    private fun passwordField(hint: String): EditText = EditText(this).apply {
        this.hint = hint
        val hidden = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val shown = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        inputType = hidden
        setTextColor(INK); setHintTextColor(DIM)
        fun eye(open: Boolean): android.graphics.drawable.Drawable {
            val sz = dp(28)
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (open) GOLD else DIM; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat() }
            val r = RectF(dp(2).toFloat(), sz * 0.28f, sz - dp(2).toFloat(), sz * 0.72f)
            cv.drawOval(r, p)
            p.style = Paint.Style.FILL; cv.drawCircle(sz / 2f, sz / 2f, sz * 0.12f, p)
            if (!open) { p.style = Paint.Style.STROKE; cv.drawLine(dp(4).toFloat(), sz - dp(5).toFloat(), sz - dp(4).toFloat(), dp(5).toFloat(), p) }
            return android.graphics.drawable.BitmapDrawable(resources, bmp).apply { setBounds(0, 0, sz, sz) }
        }
        var vis = false
        fun apply() {
            val sel = selectionEnd
            inputType = if (vis) shown else hidden
            setSelection(sel.coerceIn(0, text?.length ?: 0))
            setCompoundDrawables(null, null, eye(vis), null)
        }
        compoundDrawablePadding = dp(8)
        setCompoundDrawables(null, null, eye(false), null)
        setOnTouchListener { v, ev ->
            if (ev.action == android.view.MotionEvent.ACTION_UP && ev.x >= v.width - paddingRight - dp(44)) {
                vis = !vis; apply(); true
            } else false
        }
    }

    private fun setBackupPassword(done: () -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        box.addView(tv("WICHTIG: Schreib dir dieses Passwort auf Papier auf! Der Fingerabdruck ersetzt es nicht. Nach einer Neuinstallation oder auf einem neuen Handy brauchst du es, sonst ist die Sicherung für immer unlesbar. Mit diesem Passwort wird deine Sicherungsdatei verschlüsselt. Merke es dir gut: Es gibt keine Möglichkeit, es zurückzusetzen. Ohne Passwort ist die Sicherung nicht mehr lesbar, für niemanden. Schreibe es dir zum Beispiel auf und bewahre es getrennt vom Handy auf.", 13f, BAD), lp(0, 8))
        val p1 = passwordField("Passwort (mindestens 8 Zeichen)")
        val p2 = passwordField("Passwort wiederholen")
        box.addView(p1); box.addView(p2, lp(6))
        AlertDialog.Builder(this).setTitle("Sicherungs-Passwort").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Speichern") { _, _ ->
                val a = p1.text.toString()
                when {
                    a.length < 8 -> Toast.makeText(this, "Das Passwort braucht mindestens 8 Zeichen.", Toast.LENGTH_LONG).show()
                    a != p2.text.toString() -> Toast.makeText(this, "Die beiden Eingaben sind verschieden.", Toast.LENGTH_LONG).show()
                    else -> { Vault.put(this, a); done() }
                }
            }.setNegativeButton("Abbrechen", null).show()
    }

    /** Erzeugt die verschlüsselte Sicherung und öffnet das Senden-Menü (E-Mail, Cloud, Messenger …). */
    /** Beim ersten verschickten Angebot einmal um die Erlaubnis für die Erinnerung bitten. */
    private fun askNotificationsOnce() {
        val p = getSharedPreferences("sicherung", MODE_PRIVATE)
        if (p.getBoolean("notif_asked", false)) return
        p.edit().putBoolean("notif_asked", true).apply()
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            AlertDialog.Builder(this).setTitle("Erinnerungen")
                .setMessage("Soll die App dich erinnern, wenn eine Rechnung überfällig ist (Mahnung fällig) oder ein Angebot nach 3 Tagen noch nicht unterschrieben zurück ist? Dafür braucht sie die Erlaubnis für Benachrichtigungen. Du kannst das unter „Archiv und Sicherung“ ändern.")
                .setPositiveButton("Ja") { _, _ -> notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
                .setNegativeButton("Nein", null).show()
        }
    }

    private fun reminderCard(col: LinearLayout) {
        val bs = getSharedPreferences("sicherung", MODE_PRIVATE)
        val c = card(col, 14)
        c.addView(tv("Erinnerungen", 16f, GOLD, true))
        val of = CheckBox(this).apply {
            text = "Erinnern, wenn ein Angebot nach 3 Tagen nicht unterschrieben zurück ist"; setTextColor(INK); isChecked = bs.getBoolean("offer_remind", true)
            setOnCheckedChangeListener { _, on ->
                bs.edit().putBoolean("offer_remind", on).apply()
                BackupReminder.schedule(this@MainActivity, on || bs.getBoolean("remind", false) || bs.getBoolean("overdue_remind", true))
                if (on && android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        c.addView(of, lp(8))
        val od = CheckBox(this).apply {
            text = "Erinnern, wenn eine Rechnung überfällig ist und die nächste Mahnstufe fällig wird"; setTextColor(INK); isChecked = bs.getBoolean("overdue_remind", true)
            setOnCheckedChangeListener { _, on ->
                bs.edit().putBoolean("overdue_remind", on).apply()
                BackupReminder.schedule(this@MainActivity, on || bs.getBoolean("remind", false) || bs.getBoolean("offer_remind", true))
                if (on && android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        c.addView(od, lp(8))
        c.addView(button("Uhrzeit der Erinnerungen: " + String.format("%02d:%02d", BackupReminder.hour(this), BackupReminder.minute(this))) {
            android.app.TimePickerDialog(this, { _, h, mi ->
                BackupReminder.setTime(this, h, mi)
                BackupReminder.schedule(this, bs.getBoolean("offer_remind", true) || bs.getBoolean("remind", false) || bs.getBoolean("overdue_remind", true))
                archive()
            }, BackupReminder.hour(this), BackupReminder.minute(this), true).show()
        }, lp(8))
        c.addView(tv("Die Erinnerungen (auch die an die Sicherung) kommen einmal täglich zur gewählten Uhrzeit. Android kann sie um einige Minuten verschieben.", 12f, DIM), lp(4))
    }

    private fun sendBackup() {
        if (Vault.has(this) && getSharedPreferences("sicherung", MODE_PRIVATE).getBoolean("bio_gate", false) && AppLock.deviceAuthAvailable(this)) {
            AppLock.authenticate(this, "Sicherung senden", "Fingerabdruck oder Gerätesperre bestätigen", { doSendBackup() })
        } else doSendBackup()
    }

    private fun doSendBackup() {
        val pw = Vault.get(this)
        if (pw == null) { setBackupPassword { doSendBackup() }; return }
        try {
            val bytes = BackupFile.create(this, data, pw)
            val name = "E-Rechnung-Sicherung-${today()}${BackupFile.EXT}"
            Backup.write(this, "E-Rechnung-Sicherung${BackupFile.EXT}", "application/octet-stream", bytes)
            val share = File(cacheDir, "teilen").also { it.mkdirs() }
            val f = File(share, name); f.writeBytes(bytes)
            getSharedPreferences("sicherung", MODE_PRIVATE).edit().putLong("last", System.currentTimeMillis()).apply()
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f))
                putExtra(Intent.EXTRA_SUBJECT, "E-Rechnung Sicherung ${isoToDe(today())}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Sicherung senden"))
        } catch (e: Exception) {
            Toast.makeText(this, "Sicherung fehlgeschlagen: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun askRestore(uri: Uri) {
        val bytes = try { contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (e: Exception) { null }
        if (bytes == null || !BackupCrypto.isBackup(bytes)) { Toast.makeText(this, "Das ist keine Sicherungsdatei dieser App.", Toast.LENGTH_LONG).show(); return }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        box.addView(tv("Die Daten in der App werden durch die Sicherung ersetzt: Unternehmen, Kunden, Rechnungen, Katalog, Einstellungen, Logo, Unterschrift und erzeugte Dateien. Eine Kopie der bisherigen Daten bleibt im App-Speicher.", 13f, DIM), lp(0, 8))
        val pw = passwordField("Passwort der Sicherung")
        box.addView(pw)
        fun doRestore(password: String) {
            val err = BackupFile.restore(this, bytes, password)
            if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show()
            else {
                if (!Vault.has(this)) Vault.put(this, password)
                data = Store.load(this); assignNumbers(data.catalog)
                Toast.makeText(this, "Wiederhergestellt: ${data.invoices.size} Belege, ${data.customers.size} Kunden", Toast.LENGTH_LONG).show()
                backStack.clear(); home()
            }
        }
        val b = AlertDialog.Builder(this).setTitle("Aus Sicherung wiederherstellen").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Wiederherstellen") { _, _ -> doRestore(pw.text.toString()) }.setNegativeButton("Abbrechen", null)
        if (Vault.has(this) && AppLock.deviceAuthAvailable(this)) b.setNeutralButton("Mit Fingerabdruck") { _, _ ->
            AppLock.authenticate(this, "Sicherung öffnen", "Das gespeicherte Passwort wird freigegeben", {
                val saved = Vault.get(this)
                if (saved == null) Toast.makeText(this, "Kein Passwort gespeichert.", Toast.LENGTH_LONG).show() else doRestore(saved)
            })
        }
        b.show()
    }

    /** Löschen von erzeugten Belegen nur nach Bestätigung per Fingerabdruck/Gerätesperre oder App-Passwort (Nachvollziehbarkeit, Aufbewahrungsfrist). */
    private fun verifyDelete(then: () -> Unit) {
        when {
            AppLock.mode(this) != "none" -> verifyLock(then)
            AppLock.deviceAuthAvailable(this) -> AppLock.authenticate(this, "Löschen bestätigen", "Fingerabdruck oder Gerätesperre", { then() })
            else -> AlertDialog.Builder(this).setTitle("Löschen geschützt")
                .setMessage("Erzeugte Rechnungen und Dateien lassen sich nur mit Passwort löschen. Lege jetzt ein App-Passwort fest.")
                .setPositiveButton("Passwort festlegen") { _, _ -> setAppPassword { Toast.makeText(this, "Passwort gesetzt. Bitte jetzt erneut löschen.", Toast.LENGTH_LONG).show() } }
                .setNegativeButton("Abbrechen", null).show()
        }
    }

    private fun verifyLock(then: () -> Unit) {
        if (AppLock.mode(this) == "device") AppLock.authenticate(this, "Bestätigen", "Fingerabdruck oder Gerätesperre", { then() })
        else {
            val pw = passwordField("Aktuelles App-Passwort")
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0); addView(pw) }
            AlertDialog.Builder(this).setTitle("App-Passwort bestätigen").setView(box)
                .setPositiveButton("OK") { _, _ -> if (AppLock.checkPassword(this, pw.text.toString())) then() else Toast.makeText(this, "Falsches Passwort.", Toast.LENGTH_SHORT).show() }
                .setNegativeButton("Abbrechen", null).show()
        }
    }

    private fun setAppPassword(done: () -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), 0) }
        box.addView(tv("Ohne dieses Passwort lässt sich die App nicht öffnen. Es gibt keine Möglichkeit, es zurückzusetzen. Wenn du es vergisst, hilft nur das Löschen der App-Daten (dann brauchst du deine Sicherung).", 13f, BAD), lp(0, 8))
        val p1 = passwordField("App-Passwort (mindestens 4 Zeichen)")
        val p2 = passwordField("Wiederholen")
        box.addView(p1); box.addView(p2, lp(6))
        AlertDialog.Builder(this).setTitle("App-Passwort").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Speichern") { _, _ ->
                val a = p1.text.toString()
                when {
                    a.length < 4 -> Toast.makeText(this, "Mindestens 4 Zeichen.", Toast.LENGTH_LONG).show()
                    a != p2.text.toString() -> Toast.makeText(this, "Die beiden Eingaben sind verschieden.", Toast.LENGTH_LONG).show()
                    else -> { AppLock.setPassword(this, a); AppLock.setMode(this, "password"); done() }
                }
            }.setNegativeButton("Abbrechen", null).show()
    }

    private fun trashCard(col: LinearLayout) {
        val c = card(col, 14)
        c.addView(tv("Papierkorb", 16f, GOLD, true))
        c.addView(tv("Gelöschte Belege, Kunden und Eingangsrechnungen bleiben 30 Tage hier und lassen sich zurückholen. Der Papierkorb wird auch mit dem PC abgeglichen.", 13f, DIM), lp(4))
        Store.trashPurge(data)
        val n = data.trash.length()
        if (n == 0) { c.addView(tv("Leer", 13f, DIM), lp(8)); return }
        val kinds = mapOf("invoice" to "Beleg", "customer" to "Kunde", "expense" to "Eingangsrechnung")
        for (i in n - 1 downTo 0) {
            val e = data.trash.optJSONObject(i) ?: continue
            val days = ((System.currentTimeMillis() - e.optLong("deletedAt")) / 86400000L).toInt()
            c.addView(tv("${kinds[e.optString("kind")] ?: "Eintrag"}: ${e.optString("label")} (gelöscht vor $days Tagen)", 13f), lp(8))
            c.addView(button("Zurückholen") {
                if (Store.trashRestore(data, e.optString("id"))) { persist(); Toast.makeText(this, "Zurückgeholt", Toast.LENGTH_SHORT).show() } else Toast.makeText(this, "Gibt es schon wieder.", Toast.LENGTH_SHORT).show()
                current()
            }, lp(4))
        }
    }

    private fun securityCard(col: LinearLayout) {
        val c = card(col, 14)
        c.addView(tv("App-Sperre", 16f, GOLD, true))
        val mode = AppLock.mode(this)
        c.addView(tv("Schützt die App beim Öffnen und nach kurzer Pause. Deine Daten sind damit auch bei entsperrtem Handy nicht ohne Weiteres einsehbar.", 13f, DIM), lp(4))
        c.addView(tv(when (mode) { "device" -> "Aktiv: Fingerabdruck oder Gerätesperre"; "password" -> "Aktiv: eigenes App-Passwort"; else -> "Aus" }, 13f, if (mode == "none") BAD else GOOD), lp(6))
        if (AppLock.deviceAuthAvailable(this)) c.addView(button("Mit Fingerabdruck / Gerätesperre sperren", mode == "none") {
            AppLock.authenticate(this, "Sperre einrichten", "Einmal bestätigen", { AppLock.setMode(this, "device"); archive() })
        }, lp(10))
        else c.addView(tv("Auf diesem Handy ist kein Fingerabdruck und keine Bildschirmsperre eingerichtet. Du kannst stattdessen ein eigenes Passwort nutzen.", 12f, DIM), lp(8))
        c.addView(button(if (mode == "password") "App-Passwort ändern" else "Eigenes App-Passwort festlegen") {
            if (mode == "password") verifyLock { setAppPassword { archive() } } else setAppPassword { archive() }
        }, lp(8))
        if (mode != "none") c.addView(button("Sperre ausschalten") { verifyLock { AppLock.setMode(this, "none"); archive() } }, lp(8))
    }

    private fun backupCard(col: LinearLayout) {
        val bs = getSharedPreferences("sicherung", MODE_PRIVATE)
        val c = card(col, 6)
        c.addView(tv("Verschlüsselte Sicherung", 16f, GOLD, true))
        c.addView(tv("Alles in einer Datei: Unternehmen, Kunden, Rechnungen, Katalog, Einstellungen, Logo, Unterschrift und alle erzeugten Dateien. Verschlüsselt mit deinem Passwort (AES-256). Ohne das Passwort kann niemand die Datei lesen.", 13f, DIM), lp(4))
        val last = bs.getLong("last", 0L)
        c.addView(tv(if (last > 0) "Zuletzt gesendet: " + java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.GERMANY).format(java.util.Date(last)) else "Noch keine Sicherung gesendet.", 13f, if (last > 0) GOOD else BAD), lp(6))
        if (!Vault.has(this)) {
            c.addView(button("Passwort festlegen", true) { setBackupPassword { archive() } }, lp(10))
        } else {
            c.addView(button("Sicherung jetzt senden", true) { sendBackup() }, lp(10))
            val rem = CheckBox(this).apply {
                text = "Täglich erinnern, wenn sich etwas geändert hat"; setTextColor(INK); isChecked = bs.getBoolean("remind", false)
                setOnCheckedChangeListener { _, on ->
                    bs.edit().putBoolean("remind", on).apply()
                    BackupReminder.schedule(this@MainActivity, on)
                    if (on && android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                        notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            c.addView(rem, lp(10))
            c.addView(tv("Die Erinnerung ist eine Benachrichtigung auf dem Handy. Ein Tipp darauf öffnet das Senden-Menü mit der fertigen Datei. Sie kommt zur Uhrzeit unter „Erinnerungen“ und nur, wenn sich etwas geändert hat.", 12f, DIM), lp(2))
            if (AppLock.deviceAuthAvailable(this)) {
                val gate = CheckBox(this).apply {
                    text = "Vor dem Senden Fingerabdruck oder Gerätesperre verlangen"; setTextColor(INK); isChecked = bs.getBoolean("bio_gate", false)
                    setOnCheckedChangeListener { _, on -> bs.edit().putBoolean("bio_gate", on).apply() }
                }
                c.addView(gate, lp(8))
            }
            c.addView(button("Passwort ändern") { setBackupPassword { archive() } }, lp(10))
            c.addView(button("Sicherungs-Passwort anzeigen") {
                fun zeigen() {
                    val pw = Vault.get(this)
                    AlertDialog.Builder(this).setTitle("Sicherungs-Passwort")
                        .setMessage(if (pw == null) "Auf diesem Handy ist kein Passwort mehr gespeichert. Lege über „Passwort ändern“ ein neues fest." else "Dein Passwort:\n\n$pw\n\nSchreib es auf Papier und bewahre es sicher auf. Nach einer Neuinstallation oder auf einem neuen Handy brauchst du es. Der Fingerabdruck ersetzt es nicht.")
                        .setPositiveButton("OK", null).show()
                }
                if (AppLock.deviceAuthAvailable(this)) AppLock.authenticate(this, "Passwort anzeigen", "Fingerabdruck oder Gerätesperre bestätigen", { zeigen() }) else zeigen()
            }, lp(8))
        }
        c.addView(button("Aus Sicherung wiederherstellen") { try { restorePicker.launch(arrayOf("*/*")) } catch (e: Exception) {} }, lp(8))
    }

    private fun archive() {
        current = { archive() }
        backStack.add { home() }
        show("Archiv und Sicherung", { backStack.removeLastOrNull(); home() }) { col ->
            backupCard(col)
            reminderCard(col)
            trashCard(col)
            securityCard(col)
            val c = card(col, 14)
            val tree = Backup.tree(this)
            c.addView(tv(if (tree != null) "Sicherungsordner ist eingerichtet. Alle Daten und erzeugten Dateien werden dort mitgesichert." else "Noch kein Sicherungsordner gewählt.", 14f, if (tree != null) GOOD else BAD))
            if (tree != null) c.addView(button("Jetzt mit dem Ordner abgleichen", false) { val n = folderSync(); Toast.makeText(this, if (n == 0) "Alles schon auf dem gleichen Stand." else if (n < 0) "Kein Sicherungsordner." else "Abgeglichen.", Toast.LENGTH_SHORT).show(); if (n > 0) current() }, lp(8))
            c.addView(button(if (tree != null) "Ordner ändern oder wiederherstellen" else "Sicherungsordner wählen", true) { try { folderPicker.launch(null) } catch (e: Exception) {} }, lp(10))
            col.addView(tv("Erzeugte Dateien (unverändert aufbewahrt)", 16f, GOLD, true), lp(18, 4))
            val files = Store.archiveDir(this).listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
            if (files.isEmpty()) col.addView(tv("Noch nichts erzeugt.", 14f, DIM), lp(4))
            for (f in files) {
                val cc = card(col, 6)
                cc.addView(tv(f.name, 14f, INK, true))
                cc.addView(button("Erneut senden") {
                    val share = File(cacheDir, "teilen").also { it.mkdirs() }
                    val out = File(share, f.name); f.copyTo(out, true)
                    val mime = if (f.name.endsWith(".xml")) "application/xml" else "application/pdf"
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = mime; putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(this@MainActivity, "$packageName.files", out))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Senden"))
                }, lp(8))
                cc.addView(button("Löschen") {
                    AlertDialog.Builder(this).setMessage("Datei ${f.name} wirklich aus dem Archiv und dem Sicherungsordner löschen? Aufbewahrungsfrist für Rechnungen: 8 Jahre.")
                        .setPositiveButton("Löschen") { _, _ -> verifyDelete { f.delete(); Backup.delete(this, f.name); archive() } }
                        .setNegativeButton("Abbrechen", null).show()
                }, lp(6))
            }
            col.addView(tv("Aufbewahrung: Rechnungen müssen in Deutschland 8 Jahre aufbewahrt werden (Buchungsbelege). Gib deiner Steuerberatung den Sicherungsordner oder die XML-Dateien.", 12f, DIM), lp(16))
        }
    }

    private fun importPick(uri: Uri) {
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            var xml = bytes
            if (String(bytes, 0, minOf(4, bytes.size), Charsets.ISO_8859_1) == "%PDF") {
                xml = PdfExtract.xml(bytes) ?: run { Toast.makeText(this, "In diesem PDF ist keine E-Rechnung eingebettet.", Toast.LENGTH_LONG).show(); return }
            }
            val r = Reader.read(String(xml, Charsets.UTF_8))
            current = { home() }
            backStack.clear(); backStack.add { home() }
            show("E-Rechnung gelesen", { backStack.clear(); home() }) { col ->
                val c = card(col, 6)
                r.lines.forEach { (k, v) -> c.addView(tv(k, 12f, DIM), lp(8)); c.addView(tv(v, 15f, INK)) }
                col.addView(tv("Die Daten werden nur angezeigt und nicht gespeichert.", 12f, DIM), lp(10))
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Die Datei konnte nicht gelesen werden.", Toast.LENGTH_LONG).show()
        }
    }

    private fun info() {
        current = { info() }
        backStack.add { home() }
        show("Info", { backStack.removeLastOrNull(); home() }) { col ->
            col.addView(tv(
                "Mit E-Rechnung schreibst du Rechnungen und Gutschriften im Format XRechnung (XML) oder ZUGFeRD (PDF mit eingebetteter XML-Datei). " +
                    "Beide folgen der europäischen Norm EN 16931.\n\n" +
                    "Pflicht in Deutschland: Empfangen können müssen alle Unternehmen seit 1.1.2025. Ausstellen müssen Unternehmen mit über 800.000 € Vorjahresumsatz ab 1.1.2027, alle anderen inländischen B2B-Umsätze ab 1.1.2028. Kleinbetragsrechnungen bis 250 € und Kleinunternehmer sind beim Ausstellen ausgenommen.\n\n" +
                    "Das ZUGFeRD-PDF enthält die Rechnungsdaten als XML und ist im Format PDF/A-3b aufgebaut. Die App ersetzt keine Steuerberatung.", 14f, INK), lp(4))
            col.addView(tv("Vollversion: " + Pro.status(this), 14f, GOLD, true), lp(14))
            if (!Pro.isPro(this)) col.addView(button("Vollversion freischalten", true) { paywall("Mehr Belege, mehrere Unternehmen, Mahnungen, keine Werbung.") }, lp(8))
            col.addView(button("Käufe wiederherstellen") { Pro.restore(this); Toast.makeText(this, "Prüfe Käufe bei Google Play …", Toast.LENGTH_SHORT).show() }, lp(8))
            (adLink.parent as? ViewGroup)?.removeView(adLink)
            col.addView(adLink, lp(14))
            col.addView(button("Datenschutz") { Ui.openUrl(this, URL_PRIVACY) }, lp(8))
            col.addView(button("Impressum") { Ui.openUrl(this, URL_IMPRINT) }, lp(8))
            col.addView(button("Weitere Apps") { Ui.openUrl(this, URL_APPS) }, lp(8))
            col.addView(tv("Eine Idee von autoknigge.de", 13f, DIM).apply { gravity = Gravity.CENTER }, lp(16))
        }
    }
}

/** Zeichenfläche zum Unterschreiben mit dem Finger. */
private class SigView(ctx: android.content.Context) : View(ctx) {
    private val path = android.graphics.Path()
    private val paint = android.graphics.Paint().apply {
        color = Color.BLACK; style = android.graphics.Paint.Style.STROKE; strokeWidth = 6f; isAntiAlias = true
        strokeJoin = android.graphics.Paint.Join.ROUND; strokeCap = android.graphics.Paint.Cap.ROUND
    }
    private var any = false

    init { setBackgroundColor(Color.WHITE) }

    override fun onDraw(c: android.graphics.Canvas) { c.drawPath(path, paint) }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        when (e.action) {
            android.view.MotionEvent.ACTION_DOWN -> { path.moveTo(e.x, e.y); path.lineTo(e.x + 0.1f, e.y); any = true }
            android.view.MotionEvent.ACTION_MOVE -> path.lineTo(e.x, e.y)
        }
        invalidate()
        return true
    }

    fun clear() { path.reset(); any = false; invalidate() }

    /** Zugeschnittenes PNG mit transparentem Hintergrund (höchstens 500 Pixel breit) als Base64; null, wenn nichts gezeichnet wurde. */
    fun toBase64(): String? {
        if (!any || width <= 0 || height <= 0) return null
        val bmp = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bmp).drawPath(path, paint)
        val r = android.graphics.RectF()
        path.computeBounds(r, true)
        val l = maxOf(0, (r.left - 10f).toInt()); val t = maxOf(0, (r.top - 10f).toInt())
        val rr = minOf(width, (r.right + 10f).toInt()); val b = minOf(height, (r.bottom + 10f).toInt())
        if (rr - l < 8 || b - t < 8) return null
        var out = android.graphics.Bitmap.createBitmap(bmp, l, t, rr - l, b - t)
        if (out.width > 500) out = android.graphics.Bitmap.createScaledBitmap(out, 500, maxOf(1, (out.height * 500f / out.width).toInt()), true)
        val bo = java.io.ByteArrayOutputStream()
        out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bo)
        return android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP)
    }
}
