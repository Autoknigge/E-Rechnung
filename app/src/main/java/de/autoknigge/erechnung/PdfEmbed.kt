package de.autoknigge.erechnung

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Macht aus einem vorhandenen PDF ein ZUGFeRD-/Factur-X-PDF im Format PDF/A-3b:
 * hängt die XML-Rechnung als Anhang an, ergänzt Farbprofil (Output Intent), XMP-Metadaten mit PDF/A-Kennung
 * und Factur-X-Erweiterung sowie die Datei-ID. Das Original-PDF bleibt unverändert; die Ergänzung folgt als
 * "inkrementelles Update" am Ende der Datei.
 */
object PdfEmbed {
    private val L = Charsets.ISO_8859_1

    private fun hex(b: ByteArray) = b.joinToString("") { String.format("%02X", it) }

    /** Liefert das neue PDF oder null, wenn die Struktur des PDFs nicht passt. */
    fun embed(
        pdf: ByteArray, xml: ByteArray, icc: ByteArray, title: String = "Rechnung",
        conformance: String = "EN 16931", fileName: String = "factur-x.xml"
    ): ByteArray? {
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
            val info = Regex("/Info\\s+(\\d+)\\s+(\\d+)\\s+R").find(trailer)?.value ?: ""
            val idOld = Regex("/ID\\s*\\[[^\\]]*\\]").find(trailer)?.value

            val m = Regex("(?:^|[\\r\\n])$root\\s+0\\s+obj\\s*(<<.*?>>)\\s*endobj", RegexOption.DOT_MATCHES_ALL).find(txt) ?: return null
            var cat = m.groupValues[1]
            if (!cat.startsWith("<<") || !cat.endsWith(">>")) return null
            cat = cat.substring(2, cat.length - 2)
            cat = cat.replace(Regex("/AF\\s*\\[[^\\]]*\\]"), "")
                .replace(Regex("/Metadata\\s+\\d+\\s+\\d+\\s+R"), "")
                .replace(Regex("/OutputIntents\\s*\\[[^\\]]*\\]"), "")
            if (Regex("/Names\\s*<<").containsMatchIn(cat) || Regex("/Names\\s+\\d+\\s+\\d+\\s+R").containsMatchIn(cat)) return null

            val now = Instant.now()
            val pdfDate = "D:" + DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC).format(now) + "Z"
            val xmpDate = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC).format(now)
            val nEmb = size
            val nSpec = size + 1
            val nXmp = size + 2
            val nIcc = size + 3
            val nOi = size + 4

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
            obj(nEmb, stream("/Type /EmbeddedFile /Subtype /text#2Fxml /Params << /Size ${xml.size} /ModDate ($pdfDate) >>", xml))
            obj(nSpec, ("<< /Type /Filespec /F ($fileName) /UF ($fileName) /AFRelationship /Alternative " +
                "/Desc (Rechnungsdaten) /EF << /F $nEmb 0 R /UF $nEmb 0 R >> >>").toByteArray(L))
            val esc = { s: String -> s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") }
            fun prop(name: String, desc: String) = "<rdf:li rdf:parseType=\"Resource\"><pdfaProperty:name>$name</pdfaProperty:name>" +
                "<pdfaProperty:valueType>Text</pdfaProperty:valueType><pdfaProperty:category>external</pdfaProperty:category>" +
                "<pdfaProperty:description>$desc</pdfaProperty:description></rdf:li>"
            val xmp = "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n" +
                "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n" +
                "<rdf:Description rdf:about=\"\" xmlns:pdfaid=\"http://www.aiim.org/pdfa/ns/id/\"><pdfaid:part>3</pdfaid:part><pdfaid:conformance>B</pdfaid:conformance></rdf:Description>\n" +
                "<rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title><rdf:Alt><rdf:li xml:lang=\"x-default\">${esc(title)}</rdf:li></rdf:Alt></dc:title>" +
                "<dc:creator><rdf:Seq><rdf:li>E-Rechnung</rdf:li></rdf:Seq></dc:creator></rdf:Description>\n" +
                "<rdf:Description rdf:about=\"\" xmlns:pdf=\"http://ns.adobe.com/pdf/1.3/\"><pdf:Producer>E-Rechnung</pdf:Producer></rdf:Description>\n" +
                "<rdf:Description rdf:about=\"\" xmlns:xmp=\"http://ns.adobe.com/xap/1.0/\"><xmp:CreatorTool>E-Rechnung</xmp:CreatorTool><xmp:CreateDate>$xmpDate</xmp:CreateDate><xmp:ModifyDate>$xmpDate</xmp:ModifyDate></rdf:Description>\n" +
                "<rdf:Description rdf:about=\"\" xmlns:fx=\"urn:factur-x:pdfa:CrossIndustryDocument:invoice:1p0#\"><fx:DocumentType>INVOICE</fx:DocumentType><fx:DocumentFileName>$fileName</fx:DocumentFileName><fx:Version>1.0</fx:Version><fx:ConformanceLevel>$conformance</fx:ConformanceLevel></rdf:Description>\n" +
                "<rdf:Description rdf:about=\"\" xmlns:pdfaExtension=\"http://www.aiim.org/pdfa/ns/extension/\" xmlns:pdfaSchema=\"http://www.aiim.org/pdfa/ns/schema#\" xmlns:pdfaProperty=\"http://www.aiim.org/pdfa/ns/property#\">" +
                "<pdfaExtension:schemas><rdf:Bag><rdf:li rdf:parseType=\"Resource\"><pdfaSchema:schema>Factur-X PDFA Extension Schema</pdfaSchema:schema>" +
                "<pdfaSchema:namespaceURI>urn:factur-x:pdfa:CrossIndustryDocument:invoice:1p0#</pdfaSchema:namespaceURI><pdfaSchema:prefix>fx</pdfaSchema:prefix>" +
                "<pdfaSchema:property><rdf:Seq>" + prop("DocumentFileName", "Name der eingebetteten XML-Datei") + prop("DocumentType", "INVOICE") +
                prop("Version", "Version der Factur-X-Rechnungsdaten") + prop("ConformanceLevel", "Konformitaetsstufe der Rechnungsdaten") +
                "</rdf:Seq></pdfaSchema:property></rdf:li></rdf:Bag></pdfaExtension:schemas></rdf:Description>\n" +
                "</rdf:RDF></x:xmpmeta>\n<?xpacket end=\"w\"?>"
            obj(nXmp, stream("/Type /Metadata /Subtype /XML", xmp.toByteArray(Charsets.UTF_8)))
            obj(nIcc, stream("/N 3", icc))
            obj(nOi, "<< /Type /OutputIntent /S /GTS_PDFA1 /OutputConditionIdentifier (sRGB) /Info (sRGB) /RegistryName (http://www.color.org) /DestOutputProfile $nIcc 0 R >>".toByteArray(L))
            val newCat = "<<$cat /AF [$nSpec 0 R] /Names << /EmbeddedFiles << /Names [($fileName) $nSpec 0 R] >> >> /Metadata $nXmp 0 R /OutputIntents [$nOi 0 R] >>"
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
            val id = idOld ?: run {
                val h = hex(MessageDigest.getInstance("MD5").digest(pdf.copyOf(minOf(pdf.size, 4096)) + xml.copyOf(minOf(xml.size, 512)) + now.toString().toByteArray()))
                "/ID [<$h> <$h>]"
            }
            sb.append("trailer\n<< /Size ${size + 5} /Root $root 0 R /Prev $prev $info $id >>\nstartxref\n$xrefPos\n%%EOF\n")
            out.write(sb.toString().toByteArray(L))
            return out.toByteArray()
        } catch (e: Exception) {
            return null
        }
    }
}
