# E-Rechnung

Android-App (Autoknigge): Rechnungen und Gutschriften als **XRechnung** (XML, CII) und **ZUGFeRD** (PDF mit eingebetteter XML) schreiben, nach EN 16931.
Eingehende E-Rechnungen (XML oder ZUGFeRD-PDF) lassen sich lesbar anzeigen. Alle Daten bleiben auf dem Handy; Sicherung in einen selbst gewählten Ordner.

- Paketname: `de.autoknigge.erechnung`
- Kern (ohne Android): `Core.kt` (Modell, Rechnen, XML), `PdfEmbed.kt` (XML ins PDF), `Reader.kt` (Einlesen)
- Die erzeugten XML-Dateien wurden mit dem Mustang-Validator (EN 16931 + XRechnung 3.0 Schematron) geprüft.
