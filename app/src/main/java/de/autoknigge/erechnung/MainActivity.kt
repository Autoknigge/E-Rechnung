package de.autoknigge.erechnung

import android.app.DatePickerDialog
import android.content.Intent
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
            val parsed = try { contentResolver.openInputStream(uri)?.use { Store.parseCatalog(String(it.readBytes(), Charsets.UTF_8)) } } catch (e: Exception) { null }
            if (parsed == null || parsed.second.isEmpty()) Toast.makeText(this, "Das ist keine gültige Katalogdatei.", Toast.LENGTH_LONG).show()
            else useCatalog(parsed.second, parsed.first) { current() }
        }
        current()
    }

    /** Ein Unternehmen nutzt nur einen Katalog: ist schon ein anderer geladen, wird gefragt, ob er ersetzt werden soll. */
    private fun useCatalog(items: List<CatItem>, name: String, after: () -> Unit) {
        val old = data.catalogName
        if (data.catalog.isEmpty() || old == name) {
            data.catalogName = name
            mergeCatalog(items, name); after(); return
        }
        val oldName = if (old.isBlank()) "ein anderer Katalog" else "„$old“"
        AlertDialog.Builder(this).setTitle("Nur ein Katalog")
            .setMessage("Geladen ist schon $oldName mit ${data.catalog.size} Einträgen. Ein Unternehmen sollte nur einen Katalog nutzen, damit alle Positionen auf der Rechnung im selben Nummernsystem stehen.\n\n" +
                "Soll der bisherige Katalog durch „$name“ ersetzt werden? Deine Rechnungen bleiben unverändert. Preise und eigene Einträge im bisherigen Katalog gehen verloren.\n\n" +
                "Tipp: Wähle den Katalog, der den größten Teil deiner Arbeit abdeckt. Fehlende Positionen legst du einfach selbst an.")
            .setPositiveButton("Ersetzen") { _, _ ->
                data.catalog.clear(); data.catalogName = name
                mergeCatalog(items, name); after()
            }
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
        for (it in items) {
            val nr = if (it.nr.isNotBlank() && it.nr.all { ch -> ch.isDigit() }) it.nr else ""
            val i = byKey[it.cat + "|" + it.text] ?: byText[it.text]?.firstOrNull { j -> j !in taken && data.catalog[j].cat != it.cat }
            if (i != null && taken.add(i)) {
                val old = data.catalog[i]
                if (old.cat != it.cat || (nr.isNotBlank() && old.nr != nr)) { data.catalog[i] = old.copy(cat = it.cat, nr = nr); updated++ } else same++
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

    private fun runScan(uri: Uri) {
        Toast.makeText(this, "Lese Briefbogen …", Toast.LENGTH_SHORT).show()
        Scan.readText(this, uri) { text ->
            if (text.isNullOrBlank()) {
                Toast.makeText(this, "Es konnte kein Text erkannt werden. Bitte ein schärferes, gut beleuchtetes Foto versuchen.", Toast.LENGTH_LONG).show()
            } else {
                val p = LetterParser.parse(text)
                val n = LetterParser.count(p)
                if (n == 0) Toast.makeText(this, "Keine Firmendaten gefunden. Bitte die Felder von Hand ausfüllen.", Toast.LENGTH_LONG).show()
                else { scanApply?.invoke(p); Toast.makeText(this, "$n Angaben eingetragen. Bitte kurz prüfen.", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun persist() = Store.save(this, data)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        data = Store.load(this)
        assignNumbers(data.catalog)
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
        adManager = AdManager(this, adBox, adLink, true)
        adBox.post { adManager.start() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (backStack.isNotEmpty()) backStack.removeAt(backStack.lastIndex).invoke() else finish()
            }
        })
        home()
        if (Backup.tree(this) == null && data.invoices.isEmpty() && data.customers.isEmpty() && data.company.name.isBlank()) askFolder()
    }

    override fun onPause() { if (::adManager.isInitialized) adManager.pause(); super.onPause() }
    override fun onResume() { super.onResume(); if (::adManager.isInitialized) adManager.resume() }
    override fun onDestroy() { if (::adManager.isInitialized) adManager.destroy(); super.onDestroy() }

    private fun askFolder() {
        AlertDialog.Builder(this)
            .setTitle("Sicherungsordner wählen")
            .setMessage("Damit deine Rechnungen auch nach einer Neuinstallation nicht verloren gehen, sichert die App sie in einen Ordner deiner Wahl (z. B. Dokumente → E-Rechnung). Nach einer Neuinstallation wählst du denselben Ordner wieder aus.")
            .setPositiveButton("Ordner wählen") { _, _ -> try { folderPicker.launch(null) } catch (e: Exception) {} }
            .setNegativeButton("Jetzt nicht", null)
            .show()
    }

    // ------------------------------------------------------------------ Hilfen für die Oberfläche

    private fun show(title: String, back: (() -> Unit)?, build: (LinearLayout) -> Unit) {
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(24))
        }
        scroll.addView(col, MATCH, WRAP)
        if (title.isNotEmpty()) {
            val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            if (back != null) bar.addView(tv("‹", 30f, GOLD, true).apply {
                setPadding(dp(4), 0, dp(14), dp(4)); setOnClickListener { back() }
            })
            bar.addView(tv(title, 22f, GOLD, true))
            col.addView(bar, lp(0, 8))
        }
        build(col)
        content.removeAllViews()
        content.addView(scroll, MATCH, MATCH)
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

    private fun button(label: String, primary: Boolean = false, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 16f; gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(14), dp(13), dp(14), dp(13))
        if (primary) { setBackgroundResource(R.drawable.bg_btn_gold); setTextColor(Color.BLACK) }
        else {
            background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(dp(2), GOLD); cornerRadius = dp(14).toFloat() }
            setTextColor(GOLD)
        }
        setOnClickListener { click() }
    }

    private fun dec(v: Double): String = v.toString().removeSuffix(".0").replace('.', ',')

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
            if (data.company.name.isBlank()) {
                val c = card(col)
                c.addView(tv("Zuerst: Dein Unternehmen eintragen (Name, Anschrift, Steuernummer, IBAN).", 14f, BAD))
                c.addView(button("Mein Unternehmen", true) { company() }, lp(10))
            }
            col.addView(button("＋ Neue Rechnung", true) { editInvoice(newInvoice(false), true) }, lp(10))
            col.addView(button("＋ Neue Gutschrift") { editInvoice(newInvoice(true), true) }, lp(8))
            col.addView(tv("Deine Rechnungen", 17f, GOLD, true), lp(18, 4))
            if (data.invoices.isEmpty()) col.addView(tv("Noch keine Rechnung.", 14f, DIM), lp(4))
            for (inv in data.invoices.sortedByDescending { it.date + it.number }) {
                val c = card(col, 8)
                val state = (if (inv.paid) "bezahlt" else "offen") + (if (inv.exported) " · erzeugt" else " · Entwurf")
                c.addView(tv((if (inv.credit) "Gutschrift " else "Rechnung ") + inv.number, 16f, INK, true))
                c.addView(tv("${inv.buyer.name} · ${isoToDe(inv.date)}", 13f, DIM), lp(2))
                c.addView(tv("${gross(inv)} · $state", 14f, if (inv.paid) GOOD else GOLD), lp(2))
                c.setOnClickListener { viewInvoice(inv) }
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(row, lp(18))
            row.addView(button("Kunden") { customers() })
            row.addView(button("Mein Unternehmen") { company() }, lp(8))
            row.addView(button("Positionskatalog") { catalog() }, lp(8))
            row.addView(button("Archiv und Sicherung") { archive() }, lp(8))
            row.addView(button("E-Rechnung lesen (XML oder PDF)") { try { xmlPicker.launch(arrayOf("*/*")) } catch (e: Exception) {} }, lp(8))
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

    private fun loadCatalogFile(file: String) {
        Toast.makeText(this, "Katalog wird geladen …", Toast.LENGTH_SHORT).show()
        Thread {
            val parsed = fetch(KATALOG_URL + file)?.let { Store.parseCatalog(it) }
            runOnUiThread {
                if (parsed == null || parsed.second.isEmpty()) Toast.makeText(this, "Download fehlgeschlagen.", Toast.LENGTH_LONG).show()
                else useCatalog(parsed.second, parsed.first) { catalog() }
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
        show("Positionskatalog", { backStack.clear(); home() }) { col ->
            col.addView(tv("Vorlagen für Rechnungspositionen. Beim Schreiben einer Rechnung wählst du sie mit „＋ Aus Katalog“. Tippe auf einen Eintrag, um Preis, Einheit oder Steuersatz einzutragen.", 13f, DIM), lp(2, 8))
            col.addView(button("Katalog für mein Gewerbe herunterladen", true) { downloadCatalog() }, lp(4))
            col.addView(button("Katalogdatei importieren") { try { catPicker.launch(arrayOf("*/*")) } catch (e: Exception) {} }, lp(8))
            col.addView(button("Katalog als Datei teilen") {
                if (data.catalog.isEmpty()) { Toast.makeText(this, "Der Katalog ist leer.", Toast.LENGTH_SHORT).show(); return@button }
                try {
                    val f = File(File(cacheDir, "teilen").also { it.mkdirs() }, "Katalog.json")
                    f.writeText(Store.catalogFile(data.catalogName.ifBlank { "Katalog" }, data.catalog))
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"; putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Katalog teilen"))
                } catch (e: Exception) {}
            }, lp(8))
            col.addView(button("Steuersatz im ganzen Katalog ändern") { changeCatalogVat() }, lp(8))
            col.addView(button("＋ Eigener Eintrag") {
                editCatItem(CatItem("950 Eigene Positionen", "")) { n -> if (n != null && n.text.isNotBlank()) { data.catalog.add(n); assignNumbers(data.catalog); persist(); catalog() } }
            }, lp(8))
            if (data.catalog.isNotEmpty()) col.addView(button("Ganzen Katalog löschen") {
                AlertDialog.Builder(this).setMessage("Alle ${data.catalog.size} Katalogeinträge löschen? Deine Rechnungen bleiben unverändert.")
                    .setPositiveButton("Löschen") { _, _ -> data.catalog.clear(); data.catalogName = ""; persist(); catalog() }.setNegativeButton("Abbrechen", null).show()
            }, lp(8))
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
            AlertDialog.Builder(this).setMessage("Der Katalog ist noch leer. Unter „Positionskatalog“ kannst du einen Katalog für dein Gewerbe herunterladen oder eine Katalogdatei importieren.")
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

    private fun nextNumber(credit: Boolean): String {
        val year = today().substring(0, 4)
        val pre = if (credit) "GS-" else data.prefix
        val base = "$pre$year-"
        val max = data.invoices.filter { it.credit == credit && it.number.startsWith(base) }
            .mapNotNull { it.number.removePrefix(base).toIntOrNull() }.maxOrNull() ?: 0
        val used = data.invoices.map { it.number }.toHashSet()
        val free = data.freeNumbers.filter { it.startsWith(base) && it !in used && it.removePrefix(base).toIntOrNull() != null && it.removePrefix(base).toInt() < max }
            .minByOrNull { it.removePrefix(base).toInt() }
        return free ?: (base + (max + 1).toString().padStart(3, '0'))
    }

    private fun newInvoice(credit: Boolean): Invoice {
        val d = today()
        return Invoice(
            number = nextNumber(credit), date = d, serviceDate = d, dueDate = plusDays(d, data.payDays),
            seller = data.company, kleinunternehmer = data.kleinunternehmer, credit = credit
        )
    }

    // ------------------------------------------------------------------ Unternehmen und Kunden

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
        var tax: EditText? = null
        var phone: EditText? = null
        var iban: EditText? = null
        var bic: EditText? = null
        var bank: EditText? = null
        var leit: EditText? = null
        if (isCompany) {
            tax = field(col, "Steuernummer (wenn keine USt-IdNr.)", p.taxNo)
            phone = field(col, "Telefon", p.phone, InputType.TYPE_CLASS_PHONE)
        }
        val mail = field(col, "E-Mail", p.email, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        if (isCompany) {
            iban = field(col, "IBAN", p.iban, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
            bic = field(col, "BIC (optional)", p.bic, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
            bank = field(col, "Bank (optional)", p.bank)
        } else {
            leit = field(col, "Leitweg-ID / Käuferreferenz (bei Behörden Pflicht)", p.leitweg)
        }
        // Briefbogen / Visitenkarte / Rechnung einlesen und die Felder selbstständig füllen
        fun put(e: EditText?, v: String) { if (e != null && v.isNotBlank()) e.setText(v) }
        val applyScan: (Party) -> Unit = { q ->
            put(name, q.name); put(contact, q.contact); put(street, q.street); put(zip, q.zip); put(city, q.city)
            if (q.country.isNotBlank() && (q.country != "DE" || country.text.isNullOrBlank())) country.setText(q.country)
            put(vat, q.vatId); put(tax, q.taxNo); put(phone, q.phone); put(mail, q.email)
            put(iban, q.iban); put(bic, q.bic); put(bank, q.bank)
        }
        scanBox.addView(tv(if (isCompany) "Aus Briefbogen einlesen" else "Aus Briefbogen oder Visitenkarte einlesen", 15f, GOLD, true), lp(4))
        scanBox.addView(tv("Foto oder PDF genügt. Die Daten werden direkt auf dem Handy erkannt und nicht hochgeladen.", 12f, DIM), lp(2))
        scanBox.addView(button("📷  Briefbogen fotografieren") {
            scanApply = applyScan
            try {
                val dir = File(cacheDir, "teilen").apply { mkdirs() }
                val f = File(dir, "scan.jpg")
                val photoUri = FileProvider.getUriForFile(this, "$packageName.files", f)
                scanPhoto = photoUri
                scanCamera.launch(photoUri)
            } catch (e: Exception) { Toast.makeText(this, "Die Kamera konnte nicht geöffnet werden.", Toast.LENGTH_LONG).show() }
        }, lp(8))
        scanBox.addView(button("📄  Foto oder PDF wählen") {
            scanApply = applyScan
            try { scanFilePicker.launch(arrayOf("image/*", "application/pdf")) } catch (e: Exception) {}
        }, lp(8, 6))
        return {
            Party(
                name = name.text.toString().trim(), contact = contact.text.toString().trim(), street = street.text.toString().trim(),
                zip = zip.text.toString().trim(), city = city.text.toString().trim(), country = country.text.toString().trim().ifBlank { "DE" },
                vatId = vat.text.toString().replace(" ", "").trim(), taxNo = tax?.text?.toString()?.trim() ?: "",
                email = mail.text.toString().trim(), phone = phone?.text?.toString()?.trim() ?: "",
                iban = iban?.text?.toString()?.replace(" ", "")?.trim() ?: "", bic = bic?.text?.toString()?.trim() ?: "",
                bank = bank?.text?.toString()?.trim() ?: "", leitweg = leit?.text?.toString()?.trim() ?: ""
            )
        }
    }

    private fun company() {
        current = { company() }
        backStack.add { home() }
        show("Mein Unternehmen", { backStack.removeLastOrNull(); home() }) { col ->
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
            val prefix = field(col, "Vorsatz der Rechnungsnummer (z. B. RE-)", data.prefix)
            val days = field(col, "Zahlungsziel in Tagen", data.payDays.toString(), InputType.TYPE_CLASS_NUMBER)
            val klein = CheckBox(this).apply {
                text = "Kleinunternehmer (§ 19 UStG): keine Umsatzsteuer ausweisen"; setTextColor(INK); isChecked = data.kleinunternehmer
            }
            col.addView(klein, lp(12))
            val vatF = field(col, "Standard-Steuersatz für neue Positionen in % (z. B. 19)", dec(data.defaultVat), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            val auto = CheckBox(this).apply {
                text = "Neue Positionen automatisch im Katalog merken"; setTextColor(INK); isChecked = data.autoCatalog
            }
            col.addView(auto, lp(8))
            col.addView(button("Speichern", true) {
                data.defaultVat = vatF.text.toString().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..30.0 } ?: 19.0
                data.autoCatalog = auto.isChecked
                data.company = read()
                data.prefix = prefix.text.toString().trim().ifBlank { "RE-" }
                data.payDays = days.text.toString().toIntOrNull() ?: 14
                data.kleinunternehmer = klein.isChecked
                persist(); backStack.clear(); home()
            }, lp(18))
        }
    }

    private fun customers() {
        current = { customers() }
        backStack.add { home() }
        show("Kunden", { backStack.removeLastOrNull(); home() }) { col ->
            col.addView(button("＋ Neuer Kunde", true) { editCustomer(null) }, lp(8))
            if (data.customers.isEmpty()) col.addView(tv("Noch kein Kunde.", 14f, DIM), lp(10))
            for (cu in data.customers.sortedBy { it.name.lowercase() }) {
                val c = card(col, 8)
                c.addView(tv(cu.name, 16f, INK, true))
                c.addView(tv("${cu.street}, ${cu.zip} ${cu.city}", 13f, DIM), lp(2))
                c.setOnClickListener { editCustomer(cu) }
            }
        }
    }

    private fun editCustomer(cu: Party?, after: ((Party) -> Unit)? = null) {
        current = { editCustomer(cu, after) }
        backStack.add { if (after == null) customers() else home() }
        show(if (cu == null) "Neuer Kunde" else "Kunde bearbeiten", { backStack.removeLastOrNull(); if (after == null) customers() else home() }) { col ->
            val read = partyForm(col, cu ?: Party(), false)
            col.addView(button("Speichern", true) {
                val np = read()
                if (np.name.isBlank()) { Toast.makeText(this, "Bitte einen Namen eintragen.", Toast.LENGTH_SHORT).show(); return@button }
                if (cu != null) { val i = data.customers.indexOf(cu); if (i >= 0) data.customers[i] = np } else data.customers.add(np)
                persist(); backStack.clear()
                if (after != null) after(np) else customers()
            }, lp(18))
            if (cu != null) col.addView(button("Löschen") {
                AlertDialog.Builder(this).setMessage("Kunden „${cu.name}“ löschen? Bestehende Rechnungen bleiben unverändert.")
                    .setPositiveButton("Löschen") { _, _ -> data.customers.remove(cu); persist(); backStack.clear(); customers() }
                    .setNegativeButton("Abbrechen", null).show()
            }, lp(10))
        }
    }

    // ------------------------------------------------------------------ Rechnung bearbeiten

    private fun editInvoice(start: Invoice, isNew: Boolean) {
        var inv = start
        current = { editInvoice(inv, isNew) }
        backStack.add { home() }
        show((if (inv.credit) "Gutschrift" else "Rechnung") + (if (isNew) " neu" else " bearbeiten"), {
            AlertDialog.Builder(this).setMessage("Ohne Speichern verlassen?")
                .setPositiveButton("Verlassen") { _, _ -> backStack.clear(); home() }.setNegativeButton("Bleiben", null).show()
        }) { col ->
            val cc = card(col)
            cc.addView(tv("Kunde", 12f, DIM))
            val cl = tv(if (inv.buyer.name.isBlank()) "Kunde wählen …" else inv.buyer.name + "\n" + inv.buyer.street + ", " + inv.buyer.zip + " " + inv.buyer.city, 16f, if (inv.buyer.name.isBlank()) GOLD else INK, true)
            cc.addView(cl, lp(4))
            val numberE = field(col, if (inv.credit) "Gutschrift-Nr." else "Rechnungsnummer", inv.number)
            val refE = if (inv.credit) field(col, "Nummer der ursprünglichen Rechnung", inv.refNumber) else null
            val dateE = dateField(col, "Rechnungsdatum", inv.date)
            val svcE = dateField(col, "Leistungsdatum", inv.serviceDate.ifBlank { inv.date })
            val dueE = if (!inv.credit) dateField(col, "Zahlbar bis", inv.dueDate.ifBlank { plusDays(inv.date, data.payDays) }) else null
            val buyerRefE = field(col, "Leitweg-ID / Referenz des Kunden (optional)", inv.buyerRef.ifBlank { inv.buyer.leitweg })
            val orderE = field(col, "Bestellnummer des Kunden (optional)", inv.orderRef)
            val klein = CheckBox(this).apply {
                text = "Kleinunternehmer (§ 19 UStG): ohne Umsatzsteuer"; setTextColor(INK); isChecked = inv.kleinunternehmer
            }
            col.addView(klein, lp(10))
            col.addView(tv("Positionen", 17f, GOLD, true), lp(14, 2))
            val posBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(posBox, lp(0))
            val sumT = tv("", 16f, GOLD, true)
            val noteE = field(col, "Hinweistext auf der Rechnung (optional)", inv.note, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)

            fun collect(): Invoice = inv.copy(
                number = numberE.text.toString().trim(), refNumber = refE?.text?.toString()?.trim() ?: "",
                date = deToIso(dateE.text.toString()), serviceDate = deToIso(svcE.text.toString()),
                dueDate = dueE?.let { deToIso(it.text.toString()) } ?: inv.dueDate,
                buyerRef = buyerRefE.text.toString().trim(), orderRef = orderE.text.toString().trim(),
                kleinunternehmer = klein.isChecked, note = noteE.text.toString().trim(), seller = data.company
            )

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
                sumT.text = "Summe: " + money(totals(tmp.copy(positions = inv.positions)).gross) + " €"
            }
            klein.setOnCheckedChangeListener { _, _ -> inv = collect(); redraw() }
            col.addView(button("＋ Position") {
                editPosition(Position(vat = if (klein.isChecked) 0.0 else data.defaultVat)) { np ->
                    inv = collect()
                    if (np != null) inv = inv.copy(positions = inv.positions + np)
                    redraw()
                }
            }, lp(8), )
            col.addView(button("＋ Aus Katalog") {
                chooseFromCatalog { base ->
                    editPosition(if (klein.isChecked) base.copy(vat = 0.0) else base) { np ->
                        inv = collect()
                        if (np != null) inv = inv.copy(positions = inv.positions + np)
                        redraw()
                    }
                }
            }, lp(8))
            col.addView(sumT, lp(10))
            if (inv.positions.size == 1 && inv.positions[0].desc.isBlank() && inv.positions[0].price == 0.0) inv = inv.copy(positions = emptyList())
            redraw()
            cl.setOnClickListener {
                chooseCustomer { cu ->
                    inv = collect().copy(buyer = cu, buyerRef = collect().buyerRef.ifBlank { cu.leitweg })
                    editInvoiceKeep(inv, isNew)
                }
            }
            col.addView(button("Weiter: Prüfen und senden", true) {
                val c = collect()
                if (c.date.isBlank()) { Toast.makeText(this, "Bitte ein gültiges Datum wählen.", Toast.LENGTH_SHORT).show(); return@button }
                val withDue = if (c.dueDate.isBlank() || c.credit) c.copy(dueDate = plusDays(c.date, data.payDays)) else c
                val i = data.invoices.indexOfFirst { it.id == withDue.id }
                if (i >= 0) data.invoices[i] = withDue else data.invoices.add(withDue)
                data.freeNumbers.remove(withDue.number)
                persist(); backStack.clear(); viewInvoice(withDue)
            }, lp(18))
        }
    }

    private fun editInvoiceKeep(inv: Invoice, isNew: Boolean) { backStack.removeLastOrNull(); editInvoice(inv, isNew) }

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
        show((if (inv.credit) "Gutschrift " else "Rechnung ") + inv.number, { backStack.clear(); home() }) { col ->
            val t = totals(inv)
            val c = card(col, 6)
            c.addView(tv(inv.buyer.name, 17f, INK, true))
            c.addView(tv("${inv.buyer.street}, ${inv.buyer.zip} ${inv.buyer.city}", 13f, DIM), lp(2))
            c.addView(tv("Datum ${isoToDe(inv.date)}" + (if (inv.credit) "" else " · zahlbar bis ${isoToDe(inv.dueDate)}"), 13f, DIM), lp(4))
            inv.positions.forEach { p -> c.addView(tv("• ${p.desc}: ${money(lineTotal(p))} €", 13f, INK), lp(4)) }
            c.addView(tv("Netto ${money(t.net)} € · USt ${money(t.taxTotal)} €", 13f, DIM), lp(8))
            c.addView(tv("Gesamt ${money(t.gross)} €", 18f, GOLD, true), lp(2))
            val probs = problems(inv)
            if (probs.isNotEmpty()) {
                val pc = card(col)
                pc.addView(tv("Das fehlt noch für eine gültige E-Rechnung:", 14f, BAD, true))
                probs.forEach { pc.addView(tv("• $it", 14f, BAD), lp(3)) }
                pc.addView(button("Rechnung bearbeiten", true) { backStack.clear(); editInvoice(inv, false) }, lp(10))
                pc.addView(button("Mein Unternehmen ergänzen") { company() }, lp(8))
            } else {
                col.addView(tv("Alle Pflichtangaben sind vorhanden.", 14f, GOOD), lp(10))
                col.addView(button("XRechnung (XML) senden", true) { export(inv, Profile.XRECHNUNG) }, lp(10))
                col.addView(button("ZUGFeRD (PDF mit XML) senden", true) { export(inv, Profile.ZUGFERD) }, lp(10))
                col.addView(button("Nur lesbares PDF senden") { export(inv, null) }, lp(8))
            }
            if (inv.exported) col.addView(tv("Diese Datei wurde schon erzeugt oder verschickt.", 13f, DIM), lp(14))
            col.addView(button("Bearbeiten") {
                if (!inv.exported) { backStack.clear(); editInvoice(inv, false) }
                else AlertDialog.Builder(this).setTitle("Schon erzeugte Rechnung").setMessage("Von dieser Rechnung gibt es schon eine Datei. Wenn du sie änderst, weicht sie von der Datei im Archiv und beim Kunden ab. Richtig wäre eine Gutschrift (Storno) und eine neue Rechnung. Trotzdem ändern?")
                    .setPositiveButton("Trotzdem ändern") { _, _ -> backStack.clear(); editInvoice(inv, false) }.setNegativeButton("Abbrechen", null).show()
            }, lp(if (inv.exported) 6 else 14))
            if (!inv.credit) col.addView(button("Gutschrift dazu erstellen") {
                val g = newInvoice(true).copy(buyer = inv.buyer, refNumber = inv.number, positions = inv.positions, kleinunternehmer = inv.kleinunternehmer, buyerRef = inv.buyerRef)
                backStack.clear(); editInvoice(g, true)
            }, lp(8))
            col.addView(button(if (inv.paid) "Als offen markieren" else "Als bezahlt markieren") {
                val i = data.invoices.indexOfFirst { it.id == inv.id }
                if (i >= 0) { data.invoices[i] = inv.copy(paid = !inv.paid); persist(); viewInvoice(data.invoices[i]) }
            }, lp(8))
            col.addView(button("Löschen") {
                fun remove(withFiles: Boolean) {
                    data.invoices.removeAll { it.id == inv.id }
                    if ((!inv.exported || withFiles) && inv.number.isNotBlank() && inv.number !in data.freeNumbers) data.freeNumbers.add(inv.number)
                    if (withFiles) Store.archiveDir(this).listFiles()?.filter { it.name.startsWith(safe(inv.number) + "_") || it.name == safe(inv.number) + ".pdf" }?.forEach { f ->
                        f.delete(); Backup.delete(this, f.name)
                    }
                    persist(); backStack.clear(); home()
                }
                val hasFiles = Store.archiveDir(this).listFiles()?.any { it.name.startsWith(safe(inv.number) + "_") || it.name == safe(inv.number) + ".pdf" } == true
                if (!hasFiles) AlertDialog.Builder(this).setMessage("Diese Rechnung wirklich löschen?")
                    .setPositiveButton("Löschen") { _, _ -> remove(false) }.setNegativeButton("Abbrechen", null).show()
                else AlertDialog.Builder(this).setTitle("Rechnung löschen").setMessage("Zu dieser Rechnung gibt es Dateien im Archiv, die vielleicht beim Kunden sind. Löschst du die Dateien mit, wird die Nummer ${inv.number} wieder frei und neu vergeben. Das ist nur in Ordnung, wenn die Rechnung nie beim Kunden war. Sonst ist eine Gutschrift (Storno) richtig.")
                    .setPositiveButton("Rechnung und Dateien löschen") { _, _ -> remove(true) }
                    .setNeutralButton("Nur Rechnung löschen") { _, _ -> remove(false) }
                    .setNegativeButton("Abbrechen", null).show()
            }, lp(8))
        }
    }

    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9_.-]"), "_")

    private fun export(inv: Invoice, profile: Profile?) {
        try {
            val pdf = PdfRender.render(inv, Logo.load(this))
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
                    val emb = PdfEmbed.embed(pdf, xml, icc, (if (inv.credit) "Gutschrift " else "Rechnung ") + inv.number)
                    if (emb == null) { Toast.makeText(this, "Das ZUGFeRD-PDF konnte nicht erzeugt werden. Bitte XRechnung (XML) nutzen.", Toast.LENGTH_LONG).show(); return }
                    name = "${safe(inv.number)}_zugferd.pdf"; mime = "application/pdf"; bytes = emb
                }
                null -> { name = "${safe(inv.number)}.pdf"; mime = "application/pdf"; bytes = pdf }
            }
            File(Store.archiveDir(this), name).writeBytes(bytes)
            data.invoices.indexOfFirst { it.id == inv.id }.let { i -> if (i >= 0 && !data.invoices[i].exported) { data.invoices[i] = data.invoices[i].copy(exported = true); persist() } }
            Backup.write(this, name, mime, bytes)
            val share = File(cacheDir, "teilen").also { it.mkdirs() }
            val f = File(share, name); f.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = mime; putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, (if (inv.credit) "Gutschrift " else "Rechnung ") + inv.number)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Senden"))
        } catch (e: Exception) {
            Toast.makeText(this, "Fehler beim Erzeugen: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------------ Archiv, Info, Lesen

    private fun archive() {
        current = { archive() }
        backStack.add { home() }
        show("Archiv und Sicherung", { backStack.removeLastOrNull(); home() }) { col ->
            val c = card(col, 6)
            val tree = Backup.tree(this)
            c.addView(tv(if (tree != null) "Sicherungsordner ist eingerichtet. Alle Daten und erzeugten Dateien werden dort mitgesichert." else "Noch kein Sicherungsordner gewählt.", 14f, if (tree != null) GOOD else BAD))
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
                        .setPositiveButton("Löschen") { _, _ -> f.delete(); Backup.delete(this, f.name); archive() }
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
            (adLink.parent as? ViewGroup)?.removeView(adLink)
            col.addView(adLink, lp(14))
            col.addView(button("Datenschutz") { Ui.openUrl(this, URL_PRIVACY) }, lp(8))
            col.addView(button("Impressum") { Ui.openUrl(this, URL_IMPRINT) }, lp(8))
            col.addView(button("Weitere Apps") { Ui.openUrl(this, URL_APPS) }, lp(8))
            col.addView(tv("Eine Idee von autoknigge.de", 13f, DIM).apply { gravity = Gravity.CENTER }, lp(16))
        }
    }
}
