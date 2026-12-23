package de.autoknigge.erechnung

import java.io.ByteArrayOutputStream

/**
 * Hängt eine XML-Datei (factur-x.xml) als Anhang an ein vorhandenes PDF an (ZUGFeRD / Factur-X).
 * Das Original-PDF bleibt unverändert; die Ergänzung folgt als "inkrementelles Update" am Ende.
 * Hinweis: Das Ergebnis ist ein lesbares ZUGFeRD-PDF, aber kein zertifiziertes PDF/A-3.
 */
object PdfEmbed {
    private val L = Charsets.ISO_8859_1

    /** Liefert das neue PDF oder null, wenn die Struktur des PDFs nicht passt. */
    fun embed(pdf: ByteArray, xml: ByteArray, conformance: String = "EN 16931", fileName: String = "factur-x.xml"): ByteArray? {
        try {
            val txt = String(pdf, L)
            val sx = txt.lastIndexOf("startxref")
            if (sx < 0) return null
            val prev = txt.substring(sx + 9).trim().lineSequence().first().trim().toLong()
            val tr = txt.lastIndexOf("trailer")
            if (tr < 0) return null // Querverweis-Stream wird nicht unterstützt
            val trailer = txt.substring(tr, sx)
            val size = Regex("/Size\\s+(\\d+)").find(trailer)?.groupValues?.get(1)?.toInt() ?: return null
            val root = Regex("/Root\\s+(\\d+)\\s+(\\d+)\\s+R").find(trailer)?.groupValues?.get(1)?.toInt() ?: return null
            val idEntry = Regex("/ID\\s*\\[[^\\]]*\\]").find(trailer)?.value ?: ""

            // Katalog-Objekt suchen
            val m = Regex("(?:^|[\\r\\n])$root\\s+0\\s+obj\\s*(<<.*?>>)\\s*endobj", RegexOption.DOT_MATCHES_ALL).find(txt) ?: return null
            var cat = m.groupValues[1]
            if (!cat.startsWith("<<") || !cat.endsWith(">>")) return null
            cat = cat.substring(2, cat.length - 2)
            cat = cat.replace(Regex("/AF\\s*\\[[^\\]]*\\]"), "")
                .replace(Regex("/Metadata\\s+\\d+\\s+\\d+\\s+R"), "")
            val hasNames = Regex("/Names\\s*<<").containsMatchIn(cat) || Regex("/Names\\s+\\d+\\s+\\d+\\s+R").containsMatchIn(cat)
            if (hasNames) return null

            val nEmb = size
            val nSpec = size + 1
            val nXmp = size + 2
            val out = ByteArrayOutputStream()
            out.write(pdf)
            if (pdf.isNotEmpty() && pdf.last() != '\n'.code.toByte()) out.write('\n'.code)
            val offsets = linkedMapOf<Int, Int>()

            fun obj(n: Int, body: ByteArray) {
                offsets[n] = out.size()
                out.write("$n 0 obj\n".toByteArray(L)); out.write(body); out.write("\nendobj\n".toByteArray(L))
            }
            fun stream(dict: String, data: ByteArray): ByteArray {
                val b = ByteArrayOutputStream()
                b.write("<< $dict /Length ${data.size} >>\nstream\n".toByteArray(L)); b.write(data); b.write("\nendstream".toByteArray(L))
                return b.toByteArray()
            }
            val modDate = "D:20000101000000Z"
            obj(nEmb, stream("/Type /EmbeddedFile /Subtype /text#2Fxml /Params << /Size ${xml.size} >>", xml))
            obj(nSpec, ("<< /Type /Filespec /F ($fileName) /UF ($fileName) /AFRelationship /Alternative " +
                "/Desc (Rechnungsdaten) /EF << /F $nEmb 0 R /UF $nEmb 0 R >> >>").toByteArray(L))
            val xmp = """<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
<rdf:Description rdf:about="" xmlns:fx="urn:factur-x:pdfa:CrossIndustryDocument:invoice:1p0#">
<fx:DocumentType>INVOICE</fx:DocumentType><fx:DocumentFileName>$fileName</fx:DocumentFileName><fx:Version>1.0</fx:Version><fx:ConformanceLevel>$conformance</fx:ConformanceLevel>
</rdf:Description></rdf:RDF></x:xmpmeta>
<?xpacket end="w"?>"""
            obj(nXmp, stream("/Type /Metadata /Subtype /XML", xmp.toByteArray(Charsets.UTF_8)))
            val newCat = "<<$cat /AF [$nSpec 0 R] /Names << /EmbeddedFiles << /Names [($fileName) $nSpec 0 R] >> >> /Metadata $nXmp 0 R >>"
            obj(root, newCat.toByteArray(L))

            val xrefPos = out.size()
            val nums = offsets.keys.sorted()
            val sb = StringBuilder("xref\n")
            var i = 0
            while (i < nums.size) {
                var j = i
                while (j + 1 < nums.size && nums[j + 1] == nums[j] + 1) j++
                sb.append("${nums[i]} ${j - i + 1}\n")
                for (k in i..j) sb.append(String.format("%010d 00000 n \n", offsets[nums[k]]))
                i = j + 1
            }
            sb.append("trailer\n<< /Size ${size + 3} /Root $root 0 R /Prev $prev $idEntry >>\nstartxref\n$xrefPos\n%%EOF\n")
            out.write(sb.toString().toByteArray(L))
            return out.toByteArray()
        } catch (e: Exception) {
            return null
        }
    }
}
