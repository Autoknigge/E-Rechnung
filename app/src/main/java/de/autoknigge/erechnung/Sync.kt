package de.autoknigge.erechnung

import org.json.JSONArray
import org.json.JSONObject

/**
 * Abgleich zwischen Handy und PC (Browser-Version): jeder Beleg/Kunde merkt sich seine Änderungszeit, Löschungen werden vermerkt.
 * Arbeitet auf dem JSON der Datei E-Rechnung-Daten.json. Dieselbe Logik steckt in js/sync.js der Webversion.
 * Zustand im JSON unter "sync": { meta: { schlüssel: {h, t} }, deleted: { schlüssel: zeit } }
 */
object Sync {
    class Stats(var added: Int = 0, var updated: Int = 0, var removed: Int = 0, var conflicts: Int = 0) { fun changes() = added + updated + removed }

    private val SECTIONS = mapOf(
        "s:company" to listOf("company"),
        "s:catalog" to listOf("catalog", "catalogName", "catalogId", "catalogMerker"),
        "s:pakete" to listOf("pakete"),
        "s:signature" to listOf("signature"),
        "s:settings" to listOf("prefix", "kleinunternehmer", "payDays", "defaultVat", "autoCatalog", "skontoPct", "skontoDays", "payMethod", "payMethods", "vehicleMode", "objTypes", "objTypesInit", "freeNumbers")
    )
    private val LISTS = listOf(Triple("invoices", "i:", ::idKey), Triple("customers", "c:", ::custKey), Triple("expenses", "e:", ::idKey), Triple("trash", "t:", ::idKey))
    private const val KEEP_DELETED = 400L * 86400000L

    private fun idKey(o: JSONObject) = o.optString("id")
    private fun custKey(o: JSONObject) = o.optString("name").trim().lowercase() + "|" + o.optString("zip").trim()

    fun canon(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { k -> JSONObject.quote(k) + ":" + canon(v.opt(k)) }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canon(v.opt(it)) }
        is Number -> { val d = v.toDouble(); if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString() }
        is Boolean -> v.toString()
        else -> JSONObject.quote(v.toString())
    }
    private fun hash(v: Any?): String { val s = canon(v); var h = -0x7ee3623b; for (ch in s) { h = h xor ch.code; h *= 0x01000193 }; return (h.toLong() and 0xFFFFFFFFL).toString(16) + ":" + s.length }

    private fun sectionValue(d: JSONObject, keys: List<String>): JSONObject = JSONObject().also { o -> keys.forEach { k -> if (d.has(k)) o.put(k, d.get(k)) } }
    private fun items(d: JSONObject): List<Triple<String, Any, Boolean>> {
        val out = mutableListOf<Triple<String, Any, Boolean>>()
        for ((name, pre, kf) in LISTS) { val a = d.optJSONArray(name) ?: continue; for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue; val k = kf(o); if (k.isNotBlank() && k != "|") out += Triple(pre + k, o, true) } }
        for ((k, keys) in SECTIONS) out += Triple(k, sectionValue(d, keys), false)
        return out
    }
    private fun syncOf(d: JSONObject): JSONObject = d.optJSONObject("sync") ?: JSONObject()
    private fun metaOf(d: JSONObject): JSONObject = syncOf(d).optJSONObject("meta") ?: JSONObject()
    private fun delOf(d: JSONObject): JSONObject = syncOf(d).optJSONObject("deleted") ?: JSONObject()

    /** Setzt/aktualisiert "sync" in d: neue/geänderte Einträge bekommen die Zeit now, verschwundene gelten als gelöscht. */
    fun stamp(d: JSONObject, now: Long = System.currentTimeMillis(), previous: (() -> JSONObject)? = null) {
        if (previous != null) d.put("sync", previous())
        val hadSync = syncOf(d).has("meta"); val pm = metaOf(d)
        val meta = JSONObject(); val deleted = JSONObject(); delOf(d).let { o -> o.keys().forEach { deleted.put(it, o.getLong(it)) } }
        for ((key, it, _) in items(d)) {
            val h = hash(it); val p = pm.optJSONObject(key)
            meta.put(key, JSONObject().put("h", h).put("t", if (p != null && (p.optString("h") == h || p.optString("h") == "")) p.optLong("t") else if (hadSync) now else 0L))
        }
        if (hadSync) pm.keys().forEach { key -> if (!meta.has(key) && Regex("^[icet]:").containsMatchIn(key)) deleted.put(key, now) }
        deleted.keys().asSequence().toList().forEach { k ->
            val t = deleted.getLong(k)
            if ((meta.has(k) && t <= meta.getJSONObject(k).getLong("t")) || now - t > KEEP_DELETED) deleted.remove(k)
        }
        d.put("sync", JSONObject().put("meta", meta).put("deleted", deleted))
    }

    private fun score(o: JSONObject) = (o.optJSONArray("payments")?.length() ?: 0) + (o.optJSONArray("reminders")?.length() ?: 0) + (if (o.optBoolean("exported")) 1 else 0) + (if (o.optBoolean("paid")) 1 else 0)
    private fun copy(o: JSONObject) = JSONObject(o.toString())

    /** Führt incoming (Datei) in local ein. local wird nicht verändert; Rückgabe: Ergebnis-JSON (mit sync) und Zähler. */
    fun merge(local: JSONObject, incoming: JSONObject, now: Long = System.currentTimeMillis()): Pair<JSONObject, Stats> {
        val loc = copy(local); stamp(loc, now)
        val inc = copy(incoming); if (!syncOf(inc).has("meta")) inc.put("sync", JSONObject().put("meta", JSONObject()).put("deleted", JSONObject()))
        val out = copy(loc); val st = Stats()
        val lm = metaOf(loc); val rm = metaOf(inc); val ld = delOf(loc); val rd = delOf(inc)
        val meta = JSONObject(); val deleted = JSONObject()
        ld.keys().forEach { deleted.put(it, ld.getLong(it)) }; rd.keys().forEach { deleted.put(it, maxOf(deleted.optLong(it, 0L), rd.getLong(it))) }
        fun tOf(m: JSONObject, k: String) = m.optJSONObject(k)?.optLong("t") ?: 0L
        for ((name, pre, kf) in LISTS) {
            fun map(d: JSONObject): LinkedHashMap<String, JSONObject> { val m = LinkedHashMap<String, JSONObject>(); val a = d.optJSONArray(name); if (a != null) for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue; val k = kf(o); if (k.isNotBlank() && k != "|") m[k] = o }; return m }
            val L = map(loc); val R = map(inc); val res = JSONArray()
            for (key in LinkedHashSet<String>().apply { addAll(L.keys); addAll(R.keys) }) {
                val k = pre + key; val l = L[key]; val r = R[key]; val tL = tOf(lm, k); val tR = tOf(rm, k)
                fun m(t: Long) = meta.put(k, JSONObject().put("h", "").put("t", t))
                if (l != null && r != null) {
                    if (canon(l) == canon(r)) { res.put(l); m(maxOf(tL, tR)) }
                    else if (tR > tL) { res.put(copy(r)); m(tR); st.updated++ }
                    else if (tL > tR) { res.put(l); m(tL) }
                    else { st.conflicts++; if (score(r) > score(l)) { res.put(copy(r)); st.updated++ } else res.put(l); m(tL) }
                } else if (l != null) { if (rd.optLong(k, 0L) > tL) { st.removed++; continue }; res.put(l); m(tL) }
                else if (r != null) { if (ld.optLong(k, 0L) > tR) continue; res.put(copy(r)); m(tR); st.added++ }
            }
            out.put(name, res)
        }
        for ((k, keys) in SECTIONS) {
            val tL = tOf(lm, k); val tR = tOf(rm, k)
            if (tR > tL && keys.any { inc.has(it) } && canon(sectionValue(inc, keys)) != canon(sectionValue(loc, keys))) {
                keys.forEach { key -> if (inc.has(key)) out.put(key, inc.get(key)) }; st.updated++; meta.put(k, JSONObject().put("h", "").put("t", tR))
            } else meta.put(k, JSONObject().put("h", "").put("t", tL))
        }
        deleted.keys().asSequence().toList().forEach { k -> if (meta.has(k) && deleted.getLong(k) <= meta.getJSONObject(k).getLong("t")) deleted.remove(k) }
        out.put("sync", JSONObject().put("meta", meta).put("deleted", deleted))
        return Pair(out, st)
    }
}
