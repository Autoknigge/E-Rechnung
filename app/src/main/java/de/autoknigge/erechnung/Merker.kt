package de.autoknigge.erechnung

import org.json.JSONObject

/**
 * Katalog-Merker: beim Wechsel oder Löschen eines Katalogs werden Preise, Einheiten, Steuersätze und eigene Einträge
 * unter dem Namen des Katalogs gemerkt (nur das Individuelle, nicht der ganze Katalog). Wählt der Nutzer den Katalog
 * später wieder, kann er sie einspielen. Gespeichert in Data.catalogMerker: { schlüssel: { name, id, saved, items: [...] } }.
 */
object Merker {
    fun key(name: String) = name.trim().lowercase().ifBlank { "eigener katalog" }
    private fun numOk(n: String) = n.isNotBlank() && n.all { it.isDigit() }

    const val OWN = "950 Eigene Positionen"
    fun isOwn(c: CatItem) = c.cat.trim() == OWN

    /** Individuelles: Positionen mit Preis und alles in der Gruppe „950 Eigene Positionen“ (andere Gruppen mit 950 gehören zum Katalog). */
    fun individual(items: List<CatItem>): List<CatItem> = items.filter { it.price != 0.0 || isOwn(it) }

    fun save(m: JSONObject, name: String, id: String, items: List<CatItem>) {
        val ind = individual(items)
        val k = key(name)
        if (ind.isEmpty()) m.remove(k)
        else m.put(k, JSONObject().put("name", name).put("id", id).put("saved", System.currentTimeMillis()).put("items", Store.catToJson(ind)))
    }

    /** Gemerkte Einträge für einen Katalog (nach Kennung oder Name) oder null. */
    fun find(m: JSONObject, name: String, id: String): List<CatItem>? {
        for (k in m.keys()) {
            val o = m.optJSONObject(k) ?: continue
            if ((id.isNotBlank() && o.optString("id") == id) || k == key(name)) {
                val l = Store.catFrom(o.optJSONArray("items"))
                if (l.isNotEmpty()) return l
            }
        }
        return null
    }

    /** Wie viele Preise nach Bezeichnung und nach Nummer zugeordnet würden (für die Vorschau im Dialog). */
    fun preview(keep: List<CatItem>, items: List<CatItem>): Pair<Int, Int> {
        val oldNr = keep.filter { numOk(it.nr) }.groupingBy { it.nr }.eachCount()
        val newNr = items.filter { numOk(it.nr) }.groupingBy { it.nr }.eachCount()
        val texts = items.map { it.text }.toHashSet()
        val priced = keep.filter { it.price != 0.0 }
        return priced.count { it.text in texts } to priced.count { it.text !in texts && numOk(it.nr) && oldNr[it.nr] == 1 && newNr[it.nr] == 1 }
    }

    /**
     * Überträgt Individuelles auf den (neuen) Katalog cat: erst nach Bezeichnung, dann nach Artikelnummer (nur wenn die Nummer
     * auf beiden Seiten einmal vorkommt). Nicht zuordenbare eigene Einträge und Positionen mit Preis kommen in „950 Eigene Positionen“.
     * onlyEmpty: vorhandene Preise im neuen Katalog nicht überschreiben. Rückgabe: (Preise, eigene Einträge).
     */
    fun carry(cat: MutableList<CatItem>, keep: List<CatItem>, onlyEmpty: Boolean): Pair<Int, Int> {
        val oldNr = keep.filter { numOk(it.nr) }.groupingBy { it.nr }.eachCount()
        val newNr = cat.filter { numOk(it.nr) }.groupingBy { it.nr }.eachCount()
        val byText = HashMap<String, Int>()
        val byNr = HashMap<String, Int>()
        cat.forEachIndexed { i, c -> byText.putIfAbsent(c.text, i); if (numOk(c.nr) && newNr[c.nr] == 1) byNr.putIfAbsent(c.nr, i) }
        var prices = 0; var own = 0
        val add = ArrayList<CatItem>()
        for (o in keep) {
            val hit = byText[o.text] ?: (if (numOk(o.nr) && oldNr[o.nr] == 1) byNr[o.nr] else null)
            if (hit != null) {
                if (o.price != 0.0 && (!onlyEmpty || cat[hit].price == 0.0)) { cat[hit] = cat[hit].copy(price = o.price, unit = o.unit, vat = o.vat); prices++ }
            } else if ((o.price != 0.0 || isOwn(o)) && add.none { it.text == o.text }) {
                add.add(o.copy(cat = "950 Eigene Positionen", nr = "")); own++
            }
        }
        cat.addAll(add)
        return prices to own
    }
}
