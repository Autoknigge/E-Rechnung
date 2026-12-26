package de.autoknigge.erechnung

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.util.UUID

/**
 * Eigene Pakete (Pauschalen): mehrere Positionen, die oft zusammen vorkommen, z. B. Ölwechsel mit Öl, Filter, Arbeitszeit, Entsorgung.
 * Gespeichert als JSON-Liste "pakete" (gleiches Format wie in der Webversion, js/core.js):
 * { id, nr, name, zus, pos: [ { desc, qty, unit, price, vat } ] }. zus = auf der Rechnung zusammengefasst (sonst aufgelistet).
 */
data class Paket(val id: String, val nr: String, val name: String, val zus: Boolean, val pos: List<Position>)

object Pakete {
    fun newId(): String = UUID.randomUUID().toString()

    fun list(a: JSONArray): List<Paket> = (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val ps = o.optJSONArray("pos") ?: JSONArray()
        val pos = (0 until ps.length()).mapNotNull { k ->
            val x = ps.optJSONObject(k) ?: return@mapNotNull null
            if (x.optString("desc").isBlank()) null
            else Position(x.optString("desc"), x.optDouble("qty", 1.0), x.optString("unit", "C62").ifBlank { "C62" }, x.optDouble("price", 0.0), x.optDouble("vat", 19.0))
        }
        val name = o.optString("name").trim()
        if (name.isBlank() || pos.isEmpty()) null else Paket(o.optString("id").ifBlank { newId() }, o.optString("nr").trim(), name, o.optBoolean("zus"), pos)
    }

    fun toArray(l: List<Paket>): JSONArray = JSONArray().apply {
        l.forEach { p ->
            put(JSONObject().put("id", p.id).put("nr", p.nr).put("name", p.name).put("zus", p.zus).put("pos", JSONArray().apply {
                p.pos.forEach { x -> put(JSONObject().put("desc", x.desc).put("qty", x.qty).put("unit", x.unit).put("price", x.price).put("vat", x.vat)) }
            }))
        }
    }

    fun sum(p: Paket): BigDecimal = p.pos.fold(BigDecimal.ZERO) { a, x -> a + lineTotal(x) }

    /** Nächste freie Nummer P1, P2 … (frei änderbar, z. B. A, B, C). */
    fun nextNr(l: List<Paket>): String {
        val used = l.map { it.nr.lowercase() }.toSet()
        var i = 1
        while ("p$i" in used) i++
        return "P$i"
    }

    /**
     * Positionen des Pakets für den Beleg. Stundensatz des Kunden gilt für Zeilen in Stunden; Kleinunternehmer ohne USt.
     * Zusammengefasst: eine Zeile je Steuersatz, bei gemischten Sätzen mit Hinweis im Text.
     */
    fun positions(p: Paket, hourly: Double, klein: Boolean): List<Position> {
        val pos = p.pos.map { x ->
            x.copy(price = if (hourly > 0.0 && x.unit == "HUR") hourly else x.price, vat = if (klein) 0.0 else x.vat)
        }
        if (!p.zus) return pos
        val byVat = LinkedHashMap<Double, BigDecimal>()
        pos.forEach { x -> byVat[x.vat] = (byVat[x.vat] ?: BigDecimal.ZERO) + lineTotal(x) }
        return byVat.map { (vat, s) ->
            val rate = if (vat == Math.rint(vat)) vat.toLong().toString() else vat.toString().replace('.', ',')
            Position(if (byVat.size > 1) "${p.name} (Anteil $rate % USt)" else p.name, 1.0, "LS", s.toDouble(), vat)
        }
    }
}
