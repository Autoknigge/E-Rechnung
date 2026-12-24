package de.autoknigge.erechnung

/** Ein Feld in der Maske eines Bezugsobjekts (z. B. Name des Pferdes). */
class ObjField(val key: String, val label: String, val caps: Boolean = false)

/** Art eines Bezugsobjekts: was die Rechnung betrifft (Immobilie, Haustier, Pferd, Anlage …). */
class ObjType(val id: String, val label: String, val plural: String, val fields: List<ObjField>)

/** Gespeichertes Bezugsobjekt eines Kunden bzw. einer Rechnung. */
data class Obj(val id: String = java.util.UUID.randomUUID().toString(), val type: String = "", val f: Map<String, String> = emptyMap())

object Objekte {
    val types: List<ObjType> = listOf(
        ObjType("immobilie", "Immobilie / Mietobjekt", "Immobilien und Mietobjekte", listOf(
            ObjField("bez", "Lage / Bezeichnung (z. B. Whg. 3, 2. OG links)"), ObjField("str", "Straße und Hausnummer"),
            ObjField("plz", "PLZ"), ObjField("ort", "Ort"), ObjField("nr", "Objekt- oder Wohnungsnummer"),
            ObjField("fl", "Fläche in m²"), ObjField("hin", "Hinweis"))),
        ObjType("einsatzort", "Einsatzort / Baustelle", "Einsatzorte und Baustellen", listOf(
            ObjField("bez", "Bezeichnung (Baustelle, Projekt)"), ObjField("str", "Straße und Hausnummer"),
            ObjField("plz", "PLZ"), ObjField("ort", "Ort"), ObjField("nr", "Auftrags- oder Bauvorhaben-Nr."), ObjField("hin", "Hinweis"))),
        ObjType("anlage", "Anlage / Technik", "Anlagen und Technik", listOf(
            ObjField("art", "Art (z. B. Solaranlage, Heizung, Aufzug)"), ObjField("bez", "Bezeichnung"), ObjField("ort", "Standort / Anschrift"),
            ObjField("typ", "Hersteller und Typ"), ObjField("sn", "Seriennummer", true), ObjField("bj", "Baujahr / Inbetriebnahme"),
            ObjField("lei", "Leistung (z. B. 9,8 kWp)"), ObjField("zn", "Zählernummer"))),
        ObjType("geraet", "Gerät / Maschine", "Geräte und Maschinen", listOf(
            ObjField("art", "Art (z. B. Waschmaschine, Fahrrad, Boot)"), ObjField("typ", "Hersteller und Typ"), ObjField("sn", "Seriennummer", true),
            ObjField("bj", "Baujahr"), ObjField("hin", "Hinweis"))),
        ObjType("gebaeude", "Stall / Gebäude / Hof", "Ställe, Gebäude und Höfe", listOf(
            ObjField("bez", "Bezeichnung (z. B. Stall 2, Bienenstand)"), ObjField("art", "Art des Gebäudes"), ObjField("ort", "Standort / Anschrift"),
            ObjField("fs", "Flurstück / Betriebsnummer"), ObjField("hin", "Hinweis"))),
        ObjType("haustier", "Haustier (Hund, Katze …)", "Haustiere", listOf(
            ObjField("art", "Tierart (Hund, Katze …)"), ObjField("name", "Name"), ObjField("rasse", "Rasse"), ObjField("geb", "Geburtsdatum (TT.MM.JJJJ)"),
            ObjField("chip", "Chipnummer"), ObjField("farbe", "Farbe / Merkmale"), ObjField("hin", "Besonderheiten (z. B. Allergien)"))),
        ObjType("pferd", "Pferd", "Pferde", listOf(
            ObjField("name", "Name"), ObjField("geb", "Geburtsdatum (TT.MM.JJJJ)"), ObjField("sex", "Geschlecht (Stute, Hengst, Wallach)"),
            ObjField("rasse", "Rasse"), ObjField("farbe", "Farbe"), ObjField("vater", "Abstammung: Vater"), ObjField("mutter", "Abstammung: Mutter (Muttervater)"),
            ObjField("ueln", "Lebensnummer (UELN)", true), ObjField("chip", "Chipnummer"), ObjField("box", "Stall / Box"), ObjField("hin", "Besonderheiten"))),
        ObjType("nutztier", "Nutztier / Herde", "Nutztiere und Herden", listOf(
            ObjField("art", "Tierart"), ObjField("kz", "Ohrmarke / Kennzeichen"), ObjField("anz", "Anzahl"),
            ObjField("ort", "Standort / Betriebsnummer"), ObjField("hin", "Hinweis"))),
        ObjType("person", "Teilnehmer / Schüler / Patient", "Teilnehmer, Schüler und Patienten", listOf(
            ObjField("name", "Name"), ObjField("geb", "Geburtsdatum (TT.MM.JJJJ)"), ObjField("kurs", "Kurs / Klasse / Anlass"),
            ObjField("vnr", "Versichertennummer o. Ä."), ObjField("hin", "Hinweis"))),
        ObjType("veranstaltung", "Veranstaltung / Anlass", "Veranstaltungen und Anlässe", listOf(
            ObjField("bez", "Anlass (z. B. Hochzeit, Firmenfeier)"), ObjField("datum", "Datum (TT.MM.JJJJ)"), ObjField("ort", "Ort / Location"),
            ObjField("anz", "Personenzahl"), ObjField("hin", "Hinweis")))
    )

    fun type(id: String): ObjType? = types.firstOrNull { it.id == id }

    /** Kurzname für Listen: erster ausgefüllter Wert (Name, Bezeichnung …) plus Ort. */
    fun title(o: Obj): String {
        val t = type(o.type) ?: return "Objekt"
        val first = t.fields.firstNotNullOfOrNull { fd -> o.f[fd.key]?.trim()?.takeIf { it.isNotEmpty() } }
        val place = listOf("str", "plz", "ort").mapNotNull { o.f[it]?.trim()?.takeIf { v -> v.isNotEmpty() } }.joinToString(" ")
        return listOfNotNull(first, place.takeIf { it.isNotEmpty() && it != first }).joinToString(", ").ifBlank { t.label }
    }

    /** Zeile für Rechnung und PDF: "Pferd: Name Blitz, Geburtsdatum …, Lebensnummer …". */
    fun line(o: Obj): String {
        val t = type(o.type) ?: return ""
        val parts = t.fields.mapNotNull { fd ->
            val v = o.f[fd.key]?.trim().orEmpty()
            if (v.isEmpty()) null else if (fd.key == "name" || fd.key == "bez") v else fd.label.substringBefore(" (").substringBefore(":") + " " + v
        }
        return if (parts.isEmpty()) "" else t.label.substringBefore(" /").substringBefore(" (") + ": " + parts.joinToString(", ")
    }

    /** Text zum Durchsuchen. */
    fun haystack(o: Obj): String = o.f.values.joinToString(" ")
}
