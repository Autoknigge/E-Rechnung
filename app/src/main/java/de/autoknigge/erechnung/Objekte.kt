package de.autoknigge.erechnung

/** Ein Feld in der Maske eines Bezugsobjekts (z. B. Name des Pferdes). */
/** intern = nur in der Maske sichtbar, nicht auf Rechnung/PDF (z. B. Angehörige, Religion). */
class ObjField(val key: String, val label: String, val caps: Boolean = false, val intern: Boolean = false)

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
            ObjField("anz", "Personenzahl"), ObjField("hin", "Hinweis"))),
        ObjType("trauerfall", "Trauerfall / Bestattung", "Trauerfälle und Bestattungen", listOf(
            ObjField("name", "Name der verstorbenen Person"),
            ObjField("geb", "Geburtsdatum (TT.MM.JJJJ)", intern = true),
            ObjField("sterbe", "Sterbedatum (TT.MM.JJJJ)"),
            ObjField("sterbeort", "Sterbeort", intern = true),
            ObjField("anschr", "Letzte Anschrift", intern = true),
            ObjField("rel", "Religion / Konfession", intern = true),
            ObjField("art", "Art der Bestattung (Erd-, Feuer-, See-, Naturbestattung)", intern = true),
            ObjField("a1", "Angehörige/r 1: Name und Verhältnis", intern = true),
            ObjField("a1t", "Angehörige/r 1: Telefon", intern = true),
            ObjField("a1z", "Angehörige/r 1: erreichbar (Tage, Zeiten)", intern = true),
            ObjField("a2", "Angehörige/r 2: Name und Verhältnis", intern = true),
            ObjField("a2t", "Angehörige/r 2: Telefon", intern = true),
            ObjField("a2z", "Angehörige/r 2: erreichbar (Tage, Zeiten)", intern = true),
            ObjField("a3", "Angehörige/r 3: Name und Verhältnis", intern = true),
            ObjField("a3t", "Angehörige/r 3: Telefon", intern = true),
            ObjField("a3z", "Angehörige/r 3: erreichbar (Tage, Zeiten)", intern = true),
            ObjField("aufb", "Aufbahrung: Ort und Zeit", intern = true),
            ObjField("tfdat", "Trauerfeier: Datum und Uhrzeit"),
            ObjField("tfort", "Trauerfeier: Kapelle / Ort", intern = true),
            ObjField("redner", "Trauerfeier: Redner / Pfarrer", intern = true),
            ObjField("musik", "Trauerfeier: Musik / Lieder", intern = true),
            ObjField("blumen", "Blumen / Schmuck", intern = true),
            ObjField("anzeige", "Traueranzeige / Trauerkarten", intern = true),
            ObjField("bdat", "Beisetzung: Datum und Uhrzeit"),
            ObjField("fried", "Friedhof", intern = true),
            ObjField("grab", "Grabstelle / Grabart (z. B. Wahlgrab, Urnengrab)", intern = true),
            ObjField("hin", "Wünsche der Familie / Hinweise", intern = true))),
        ObjType("schaden", "Schadensfall / Versicherung", "Schadensfälle und Versicherungsfälle", listOf(
            ObjField("snr", "Schadennummer / Vorgangsnummer"),
            ObjField("vers", "Versicherung"),
            ObjField("vnr", "Versicherungsnummer / Police", intern = true),
            ObjField("sdat", "Schadentag (TT.MM.JJJJ)"),
            ObjField("art", "Art des Schadens (z. B. Wasser, Sturm, Unfall, Brand)", intern = true),
            ObjField("ort", "Schadenort / Anschrift", intern = true),
            ObjField("sb", "Sachbearbeiter und Telefon", intern = true),
            ObjField("sbet", "Selbstbeteiligung (€)", intern = true),
            ObjField("gegner", "Unfallgegner / Verursacher", intern = true),
            ObjField("kz", "Kennzeichen / Objekt", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("mandat", "Mandat / Akte", "Mandate und Akten", listOf(
            ObjField("az", "Aktenzeichen / Mandatsnummer"),
            ObjField("art", "Mandatsart / Sache (z. B. Betreuung, Vertrag, Steuer)"),
            ObjField("gericht", "Gericht / Behörde / Amt", intern = true),
            ObjField("gaz", "Gerichtliches Aktenzeichen", intern = true),
            ObjField("gegner", "Gegenseite / Beteiligte", intern = true),
            ObjField("beginn", "Beginn (TT.MM.JJJJ)", intern = true),
            ObjField("frist", "Nächste Frist / Termin (TT.MM.JJJJ)", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("fahrt", "Fahrt / Transport / Umzug", "Fahrten, Transporte und Umzüge", listOf(
            ObjField("von", "Abholort / Beladestelle"),
            ObjField("nach", "Zielort / Entladestelle"),
            ObjField("datum", "Datum und Uhrzeit"),
            ObjField("km", "Strecke (km)", intern = true),
            ObjField("fracht", "Ladung / Personenzahl / Tiere", intern = true),
            ObjField("etage", "Etage / Zugang / Aufzug (Be- und Entladestelle)", intern = true),
            ObjField("fzg", "Fahrzeug / Fahrer", intern = true),
            ObjField("kont", "Ansprechpartner vor Ort und Telefon", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("reise", "Reise / Buchung", "Reisen und Buchungen", listOf(
            ObjField("ziel", "Reiseziel / Leistung"),
            ObjField("von", "Beginn (TT.MM.JJJJ)"),
            ObjField("bis", "Ende (TT.MM.JJJJ)"),
            ObjField("bnr", "Buchungsnummer"),
            ObjField("anz", "Teilnehmer (Anzahl)", intern = true),
            ObjField("namen", "Namen der Teilnehmer", intern = true),
            ObjField("veranst", "Veranstalter / Anbieter", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("foerderung", "Förderantrag", "Förderanträge", listOf(
            ObjField("prog", "Förderprogramm (z. B. BEG, BAFA, KfW)"),
            ObjField("antrag", "Antragsnummer / Vorhabennummer"),
            ObjField("stelle", "Bewilligungsstelle", intern = true),
            ObjField("summe", "Fördersumme / Zuschuss (€)", intern = true),
            ObjField("bdat", "Bewilligung vom (TT.MM.JJJJ)", intern = true),
            ObjField("objekt", "Vorhaben / Standort", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("patient", "Patient / Kasse / Verordnung", "Patienten mit Kasse oder Verordnung", listOf(
            ObjField("name", "Name"),
            ObjField("geb", "Geburtsdatum (TT.MM.JJJJ)", intern = true),
            ObjField("kasse", "Krankenkasse / Kostenträger", intern = true),
            ObjField("vnr", "Versichertennummer", intern = true),
            ObjField("pflege", "Pflegegrad", intern = true),
            ObjField("verord", "Verordnung vom (TT.MM.JJJJ)"),
            ObjField("arzt", "Verordnender Arzt / Praxis", intern = true),
            ObjField("diag", "Diagnose / Indikation (nur wenn nötig)", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("betreuung", "Betreute oder gepflegte Person / Ansprechpartner", "Betreute und gepflegte Personen", listOf(
            ObjField("name", "Name der betreuten Person"),
            ObjField("geb", "Geburtsdatum (TT.MM.JJJJ)", intern = true),
            ObjField("anschr", "Anschrift / Einrichtung", intern = true),
            ObjField("az", "Aktenzeichen (Betreuungsgericht)"),
            ObjField("gericht", "Betreuungsgericht", intern = true),
            ObjField("kreis", "Aufgabenkreise", intern = true),
            ObjField("a1", "Ansprechpartner 1: Name und Verhältnis", intern = true),
            ObjField("a1t", "Ansprechpartner 1: Telefon", intern = true),
            ObjField("a1z", "Ansprechpartner 1: erreichbar (Tage, Zeiten)", intern = true),
            ObjField("a2", "Ansprechpartner 2: Name und Verhältnis", intern = true),
            ObjField("a2t", "Ansprechpartner 2: Telefon", intern = true),
            ObjField("a2z", "Ansprechpartner 2: erreichbar (Tage, Zeiten)", intern = true),
            ObjField("a3", "Ansprechpartner 3: Name und Verhältnis", intern = true),
            ObjField("a3t", "Ansprechpartner 3: Telefon", intern = true),
            ObjField("a3z", "Ansprechpartner 3: erreichbar (Tage, Zeiten)", intern = true),
            ObjField("arzt", "Hausarzt / Facharzt und Telefon", intern = true),
            ObjField("pflege", "Pflegedienst / Einrichtung und Telefon", intern = true),
            ObjField("kasse", "Krankenkasse / Versichertennummer", intern = true),
            ObjField("pflegegrad", "Pflegegrad / Pflegekasse", intern = true),
            ObjField("leist", "Leistungen und Zeiten (z. B. Mo, Mi, Fr 8–10 Uhr)", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("messe", "Messe / Ausstellung", "Messen und Ausstellungen", listOf(
            ObjField("bez", "Messe / Veranstaltung (Name)"),
            ObjField("ort", "Ort / Messegelände"),
            ObjField("von", "Beginn (TT.MM.JJJJ)"),
            ObjField("bis", "Ende (TT.MM.JJJJ)"),
            ObjField("halle", "Stand (Halle / Nummer)"),
            ObjField("flaeche", "Standfläche (m²)", intern = true),
            ObjField("aufbau", "Aufbau (Datum und Zeit)", intern = true),
            ObjField("abbau", "Abbau (Datum und Zeit)", intern = true),
            ObjField("veranst", "Veranstalter / Messegesellschaft", intern = true),
            ObjField("kont", "Ansprechpartner am Stand und Telefon", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("kind", "Kind / Schüler", "Kinder und Schüler", listOf(
            ObjField("name", "Name des Kindes"),
            ObjField("geb", "Geburtsdatum (TT.MM.JJJJ)", intern = true),
            ObjField("gruppe", "Schule / Klasse / Gruppe", intern = true),
            ObjField("fach", "Fach / Anlass / Betreuungsart"),
            ObjField("zeit", "Zeiten (z. B. Mo und Mi 14–16 Uhr)", intern = true),
            ObjField("allerg", "Allergien / Besonderheiten", intern = true),
            ObjField("abhol", "Abholberechtigte Personen und Telefon", intern = true),
            ObjField("arzt", "Kinderarzt und Telefon", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("boot", "Boot / Schiff / Yacht", "Boote, Schiffe und Yachten", listOf(
            ObjField("name", "Name des Schiffs"),
            ObjField("art", "Art (z. B. Segelyacht, Motorboot, Binnenschiff)"),
            ObjField("typ", "Werft / Hersteller und Typ", intern = true),
            ObjField("bj", "Baujahr", intern = true),
            ObjField("laenge", "Länge / Breite / Tiefgang (m)", intern = true),
            ObjField("reg", "Kennzeichen oder Registriernummer"),
            ObjField("rufz", "Rufzeichen / MMSI", intern = true),
            ObjField("hafen", "Liegeplatz / Hafen", intern = true),
            ObjField("motor", "Motor / Antrieb (Typ, Seriennummer)", intern = true),
            ObjField("hin", "Hinweis", intern = true))),
        ObjType("umzug", "Umzug (von / nach)", "Umzüge", listOf(
            ObjField("von", "Auszug: Anschrift"),
            ObjField("vetage", "Auszug: Etage / Aufzug / Zugang", intern = true),
            ObjField("nach", "Einzug: Anschrift"),
            ObjField("netage", "Einzug: Etage / Aufzug / Zugang", intern = true),
            ObjField("datum", "Umzugstag (TT.MM.JJJJ) und Uhrzeit"),
            ObjField("zimmer", "Wohnfläche (m²) / Zimmer", intern = true),
            ObjField("halte", "Halteverbotszone (Datum, Genehmigung)", intern = true),
            ObjField("bes", "Besonderes (z. B. Klavier, Tresor, Aquarium)", intern = true),
            ObjField("kont", "Ansprechpartner vor Ort und Telefon", intern = true),
            ObjField("hin", "Hinweis", intern = true)))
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
        val parts = t.fields.filter { !it.intern }.mapNotNull { fd ->
            val v = o.f[fd.key]?.trim().orEmpty()
            if (v.isEmpty()) null else if (fd.key == "name" || fd.key == "bez") v else fd.label.substringBefore(" (").substringBefore(":").substringBefore(" /") + " " + v
        }
        return if (parts.isEmpty()) "" else t.label.substringBefore(" /").substringBefore(" (") + ": " + parts.joinToString(", ")
    }

    /** Text zum Durchsuchen. */
    fun haystack(o: Obj): String = o.f.values.joinToString(" ")
}
