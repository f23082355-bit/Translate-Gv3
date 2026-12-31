package com.example.doctranslator

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import org.jsoup.Jsoup
import org.jsoup.nodes.*
import org.jsoup.parser.Parser
import java.io.*
import java.net.URI
import java.util.zip.*

private fun esc(s: String) = s.filter { it >= ' ' || it == '\t' || it == '\n' }
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun ZipOutputStream.put(name: String, data: ByteArray) {
    putNextEntry(ZipEntry(name)); write(data); closeEntry()
}
private fun ZipOutputStream.put(name: String, text: String) = put(name, text.toByteArray())

private const val PKG = "http://schemas.openxmlformats.org/package/2006"
private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val CT = "application/vnd.openxmlformats-officedocument.wordprocessingml"

/** HTML -> DOCX با حفظ تصاویر، تیترها، جدول، فهرست و قالب متن */
private class DocxWriter {
    val body = StringBuilder()
    private val runs = StringBuilder()
    private var pStyle = ""
    private var align = ""
    val media = LinkedHashMap<String, ByteArray>()
    private val links = ArrayList<String>()
    var load: (String) -> ByteArray? = { null }

    fun flush() {
        if (runs.isEmpty()) return
        val pr = (if (pStyle.isEmpty()) "" else "<w:pStyle w:val=\"$pStyle\"/>") +
                (if (align.isEmpty()) "" else "<w:jc w:val=\"$align\"/>")
        body.append("<w:p><w:pPr>$pr</w:pPr>$runs</w:p>")
        runs.clear()
    }

    private fun text(s: String, f: Set<String>) {
        val pr = listOf("b" to "<w:b/>", "i" to "<w:i/>", "s" to "<w:strike/>",
            "u" to "<w:u w:val=\"single\"/>", "sup" to "<w:vertAlign w:val=\"superscript\"/>",
            "sub" to "<w:vertAlign w:val=\"subscript\"/>")
            .filter { it.first in f }.joinToString("") { it.second }
        fun v(k: String) = f.firstOrNull { it.startsWith(k) }?.substring(2)
        val extra = (v("f:")?.let { "<w:rFonts w:ascii=\"${esc(it)}\" w:hAnsi=\"${esc(it)}\"/>" } ?: "")
        val color = v("c:")?.let { "<w:color w:val=\"$it\"/>" } ?: ""
        val size = v("z:")?.let { "<w:sz w:val=\"$it\"/><w:szCs w:val=\"$it\"/>" } ?: ""
        val run = "<w:r><w:rPr>$extra$pr$color$size</w:rPr><w:t xml:space=\"preserve\">${esc(s)}</w:t></w:r>"
        val link = v("h:")
        if (link == null) runs.append(run) else {
            links.add(link)
            runs.append("<w:hyperlink r:id=\"link${links.size}\">$run</w:hyperlink>")
        }
    }

    private fun css(e: Element, old: Set<String>): Set<String> {
        var f = old
        fun set(k: String, v: String) { f = f.filterNot { it.startsWith(k) }.toSet() + (k + v) }
        for (d in e.attr("style").split(';')) {
            val k = d.substringBefore(':').trim().lowercase()
            val v = d.substringAfter(':', "").replace("!important", "").trim()
            when (k) {
                "color" -> Regex("#([0-9a-fA-F]{6})").find(v)?.let { set("c:", it.groupValues[1]) }
                "font-family" -> set("f:", v.substringBefore(',').trim('"', '\'', ' '))
                "font-size" -> Regex("^([0-9.]+)(pt|px|em|%)").find(v)?.let {
                    val n = it.groupValues[1].toFloatOrNull() ?: return@let
                    val pt = when (it.groupValues[2]) { "pt" -> n; "px" -> n * 0.75f; "em" -> n * 11; else -> n * 0.11f }
                    set("z:", (pt * 2).toInt().toString()) }
                "font-weight" -> if (v == "bold" || (v.toIntOrNull() ?: 0) >= 600) f = f + "b"
                "font-style" -> if (v == "italic") f = f + "i"
                "text-decoration" -> if ("underline" in v) f = f + "u"
                "text-align" -> if (v in listOf("center", "right", "left")) align = v else if (v == "justify") align = "both"
            }
        }
        val href = e.attr("href")
        if (e.normalName() == "a" && href.startsWith("http")) set("h:", href)
        return f
    }

    /** قواعد CSS را روی style هر عنصر می‌نشاند تا در walk اعمال شوند */
    fun styled(doc: org.jsoup.nodes.Document): Element {
        val sheets = doc.select("style").map { it.data() } + doc.select("link[rel=stylesheet]")
            .mapNotNull { load(it.attr("href"))?.let { b -> String(b) } }
        val own = doc.select("[style]").associateWith { it.attr("style") }
        val added = HashMap<Element, String>()
        for (sheet in sheets)
            for (m in Regex("([^{}]+)\\{([^{}]*)\\}").findAll(sheet.replace(Regex("(?s)/\\*.*?\\*/"), "")))
                runCatching { doc.select(m.groupValues[1].trim()).forEach {
                    added[it] = (added[it] ?: "") + m.groupValues[2] + ";" } }
        added.forEach { (e, c) -> e.attr("style", c + (own[e] ?: "")) }
        return doc.body()
    }

    private fun image(src: String) {
        var data = load(src) ?: return
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        if (o.outWidth <= 0) return          // مثلاً SVG
        var ext = when (o.outMimeType) { "image/png" -> "png"; "image/jpeg" -> "jpg"
            "image/gif" -> "gif"; else -> "" }
        if (ext.isEmpty()) {
            val bmp = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return
            val alpha = bmp.hasAlpha()
            data = ByteArrayOutputStream().also {
                bmp.compress(if (alpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 100, it)
            }.toByteArray()
            ext = if (alpha) "png" else "jpg"
        }
        val n = media.size + 1
        media["image$n.$ext"] = data
        val cx = minOf(o.outWidth * 9525L, 5_200_000L)
        val cy = cx * o.outHeight / o.outWidth
        runs.append("<w:r><w:drawing><wp:inline><wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$n\" name=\"image$n\"/>" +
            "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>" +
            "<pic:nvPicPr><pic:cNvPr id=\"$n\" name=\"image$n\"/><pic:cNvPicPr/></pic:nvPicPr>" +
            "<pic:blipFill><a:blip r:embed=\"img$n\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
            "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"/></pic:spPr>" +
            "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>")
    }

    fun walk(node: Node, f: Set<String> = emptySet(), pre: Boolean = false) {
        if (node is TextNode) {
            if (pre) node.wholeText.split('\n').forEachIndexed { i, line ->
                if (i > 0) flush(); text(line, f) }
            else {
                val s = node.wholeText.replace(Regex("\\s+"), " ")
                if (s.isNotBlank() || runs.isNotEmpty()) text(s, f)
            }
            return
        }
        val e = node as? Element ?: return
        val tag = e.normalName()
        when (tag) {
            "script", "style", "head" -> return
            "br" -> { runs.append("<w:r><w:br/></w:r>"); return }
            "img" -> { image(e.attr("src")); return }
            "image" -> { image(e.attr("xlink:href").ifEmpty { e.attr("href") }); return }
            "table" -> { table(e, f); return }
        }
        val add = when (tag) { "b", "strong", "th" -> "b"; "i", "em", "cite" -> "i"
            "u", "ins" -> "u"; "s", "del" -> "s"; "sup", "sub" -> tag; else -> null }
        val heading = Regex("h([1-6])").matchEntire(tag)?.groupValues?.get(1)
        val block = heading != null || tag in setOf("p", "div", "li", "ul", "ol", "blockquote",
            "section", "article", "figure", "figcaption", "pre", "body", "center")
        val oldStyle = pStyle
        val oldAlign = align
        if (block) flush()
        val g = css(e, f)
        if (block) {
            if (heading != null) pStyle = "Heading$heading"
            if (tag == "center") align = "center"
            if (tag == "li") text(if (e.parent()?.normalName() == "ol")
                "${e.elementSiblingIndex() + 1}. " else "• ", g)
        }
        e.childNodes().forEach { walk(it, if (add == null) g else g + add, pre || tag == "pre") }
        if (block) { flush(); pStyle = oldStyle; align = oldAlign }
    }

    private fun table(t: Element, f: Set<String>) {
        flush()
        val rows = t.select("tr").filter { it.closest("table") === t }
        val cols = rows.maxOfOrNull { r -> r.children().sumOf { it.attr("colspan").toIntOrNull() ?: 1 } } ?: return
        if (cols == 0) return
        val line = listOf("top", "left", "bottom", "right", "insideH", "insideV")
            .joinToString("") { "<w:$it w:val=\"single\" w:sz=\"4\"/>" }
        body.append("<w:tbl><w:tblPr><w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblBorders>$line</w:tblBorders></w:tblPr><w:tblGrid>")
        repeat(cols) { body.append("<w:gridCol w:w=\"${9000 / cols}\"/>") }
        body.append("</w:tblGrid>")
        for (r in rows) {
            body.append("<w:tr>")
            for (c in r.children()) {
                val span = c.attr("colspan").toIntOrNull() ?: 1
                body.append("<w:tc><w:tcPr><w:gridSpan w:val=\"$span\"/></w:tcPr>")
                walk(c, f); flush()
                if (body.endsWith("</w:tcPr>") || body.endsWith("</w:tbl>")) body.append("<w:p/>")
                body.append("</w:tc>")
            }
            body.append("</w:tr>")
        }
        body.append("</w:tbl>")
    }

    fun save(out: File) = ZipOutputStream(out.outputStream()).use { z ->
        z.put("[Content_Types].xml", """<Types xmlns="$PKG/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/><Default Extension="jpg" ContentType="image/jpeg"/><Default Extension="gif" ContentType="image/gif"/><Override PartName="/word/document.xml" ContentType="$CT.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="$CT.styles+xml"/></Types>""")
        z.put("_rels/.rels", """<Relationships xmlns="$PKG/relationships"><Relationship Id="r1" Type="$REL/officeDocument" Target="word/document.xml"/></Relationships>""")
        val imgs = media.keys.mapIndexed { i, n -> "<Relationship Id=\"img${i + 1}\" Type=\"$REL/image\" Target=\"media/$n\"/>" }
        val hrefs = links.mapIndexed { i, u -> "<Relationship Id=\"link${i + 1}\" Type=\"$REL/hyperlink\" Target=\"${esc(u)}\" TargetMode=\"External\"/>" }
        z.put("word/_rels/document.xml.rels", "<Relationships xmlns=\"$PKG/relationships\"><Relationship Id=\"st\" Type=\"$REL/styles\" Target=\"styles.xml\"/>${(imgs + hrefs).joinToString("")}</Relationships>")
        val ns = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
        z.put("word/styles.xml", "<w:styles $ns>" + (1..6).joinToString("") {
            "<w:style w:type=\"paragraph\" w:styleId=\"Heading$it\"><w:name w:val=\"heading $it\"/><w:rPr><w:b/><w:sz w:val=\"${36 - it * 2}\"/></w:rPr></w:style>" } + "</w:styles>")
        val d = "http://schemas.openxmlformats.org/drawingml/2006"
        z.put("word/document.xml", "<w:document $ns xmlns:r=\"$REL\" xmlns:wp=\"$d/wordprocessingDrawing\" xmlns:a=\"$d/main\" xmlns:pic=\"$d/picture\"><w:body>$body</w:body></w:document>")
        media.forEach { (n, b) -> z.put("word/media/$n", b) }
    }
}

object Rich {
    private fun dataUri(src: String) = if (src.startsWith("data:") && ";base64," in src)
        Base64.decode(src.substringAfter(";base64,"), Base64.DEFAULT) else null

    fun htmlToDocx(file: File, out: File) = DocxWriter().run {
        load = ::dataUri
        walk(styled(Jsoup.parse(file, null))); flush(); save(out)
    }

    fun epubToDocx(file: File, out: File) = ZipFile(file).use { zip ->
        fun bytes(n: String) = zip.getEntry(n)?.let { zip.getInputStream(it).readBytes() }
        fun xml(n: String) = Jsoup.parse(String(bytes(n) ?: error("epub ناقص: $n")), "", Parser.xmlParser())
        val opfPath = xml("META-INF/container.xml").selectFirst("rootfile")!!.attr("full-path")
        val opf = xml(opfPath)
        val items = opf.select("manifest > item").associate { it.attr("id") to it.attr("href") }
        val w = DocxWriter()
        for (ref in opf.select("spine > itemref")) {
            val path = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } +
                    Uri.decode(items[ref.attr("idref")] ?: continue)
            w.load = { src -> dataUri(src) ?: bytes(URI("file:///$path")
                .resolve(Uri.encode(Uri.decode(src), "/")).path.removePrefix("/")) }
            if (w.body.isNotEmpty()) w.body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
            w.walk(w.styled(Jsoup.parse(String(bytes(path) ?: continue)))); w.flush()
        }
        w.save(out)
    }

    // ---------- DOCX ترجمه‌شده -> HTML / EPUB ----------
    private fun toBody(zip: ZipFile, img: (String, ByteArray) -> String): String {
        fun xml(n: String) = Jsoup.parse(zip.getInputStream(zip.getEntry(n)), "UTF-8", "", Parser.xmlParser())
        val rels = xml("word/_rels/document.xml.rels").getElementsByTag("Relationship")
            .associate { it.attr("Id") to it.attr("Target") }
        fun on(r: Element, tag: String) = r.select("> w|rPr > w|$tag").firstOrNull()
            ?.attr("w:val")?.let { it !in listOf("0", "false", "none") } == true
        fun look(pr: Element?): String {
            if (pr == null) return ""
            fun v(q: String, a: String = "w:val") = pr.select(q).attr(a).replace(Regex("[\"'<>;]"), "")
            var c = ""
            v("> w|color").let { if (it.length == 6) c += "color:#$it;" }
            v("> w|sz").toIntOrNull()?.let { c += "font-size:${it / 2.0}pt;" }
            v("> w|rFonts", "w:ascii").let { if (it.isNotEmpty()) c += "font-family:'$it';" }
            return c
        }
        val styles = zip.getEntry("word/styles.xml")?.let { xml("word/styles.xml").getElementsByTag("w:style")
            .associateBy { it.attr("w:styleId") } } ?: emptyMap()
        fun styleCss(id: String, depth: Int = 0): String {
            val st = styles[id] ?: return ""
            if (depth > 8) return ""
            return styleCss(st.select("> w|basedOn").attr("w:val"), depth + 1) +
                    look(st.select("> w|rPr").first())
        }
        fun para(p: Element): String {
            val inner = p.getElementsByTag("w:r").joinToString("") { r ->
                var s = r.children().joinToString("") {
                    when (it.tagName()) { "w:t" -> esc(it.wholeText()); "w:br" -> "<br/>"; "w:tab" -> " "; else -> "" }
                }
                for ((x, h) in listOf("b" to "b", "i" to "i", "u" to "u", "strike" to "s"))
                    if (s.isNotEmpty() && on(r, x)) s = "<$h>$s</$h>"
                when (r.select("> w|rPr > w|vertAlign").attr("w:val")) {
                    "superscript" -> s = "<sup>$s</sup>"; "subscript" -> s = "<sub>$s</sub>" }
                for (b in r.getElementsByTag("a:blip")) {
                    val target = rels[b.attr("r:embed")] ?: continue
                    val name = "word/" + target.removePrefix("/word/")
                    val data = zip.getEntry(name)?.let { zip.getInputStream(it).readBytes() } ?: continue
                    s += "<img src=\"${img(name.substringAfterLast('/'), data)}\" alt=\"\"/>"
                }
                look(r.select("> w|rPr").first()).let { if (it.isNotEmpty() && s.isNotEmpty()) s = "<span style=\"$it\">$s</span>" }
                val link = r.parent()?.takeIf { it.tagName() == "w:hyperlink" }?.let { rels[it.attr("r:id")] }
                if (link != null) s = "<a href=\"${esc(link)}\">$s</a>"
                s
            }
            val style = p.select("> w|pPr > w|pStyle").attr("w:val")
            val level = Regex("(?i)heading ?([1-6])").find(style)?.groupValues?.get(1)
            val tag = if (level != null) "h$level" else "p"
            val jc = p.select("> w|pPr > w|jc").attr("w:val")
            val al = when (jc) { "center" -> "center"; "both" -> "justify"; "right" -> "right"; else -> "" }
            val look = styleCss(style) + (if (al.isEmpty()) "" else "text-align:$al;")
            val center = if (look.isEmpty()) "" else " style=\"$look\""
            val bullet = if (p.select("> w|pPr > w|numPr").isNotEmpty()) "• " else ""
            return "<$tag$center>$bullet$inner</$tag>"
        }
        fun blocks(parent: Element): String = parent.children().joinToString("\n") { e ->
            when (e.tagName()) {
                "w:p" -> para(e)
                "w:tbl" -> "<table border=\"1\">" + e.select("> w|tr").joinToString("") { tr ->
                    "<tr>" + tr.select("> w|tc").joinToString("") { tc ->
                        val span = tc.select("> w|tcPr > w|gridSpan").attr("w:val").ifEmpty { "1" }
                        "<td colspan=\"$span\">${blocks(tc)}</td>" } + "</tr>" } + "</table>"
                "w:sdt", "w:sdtContent" -> blocks(e)
                else -> ""
            }
        }
        return blocks(xml("word/document.xml").getElementsByTag("w:body").first()!!)
    }

    private fun page(body: String, lang: String, rtl: Boolean, title: String) =
        """<!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml" lang="$lang" dir="${if (rtl) "rtl" else "ltr"}"><head><meta charset="utf-8"/><title>${esc(title)}</title><style>img{max-width:100%;height:auto}table{border-collapse:collapse}</style></head><body>$body</body></html>"""

    fun html(docx: File, lang: String, rtl: Boolean, title: String) = ZipFile(docx).use { zip ->
        page(toBody(zip) { n, b ->
            "data:image/${n.substringAfterLast('.')};base64," + Base64.encodeToString(b, Base64.NO_WRAP)
        }, lang, rtl, title)
    }

    fun epub(docx: File, lang: String, rtl: Boolean, out: File, title: String) = ZipFile(docx).use { zip ->
        val imgs = LinkedHashMap<String, ByteArray>()
        val body = toBody(zip) { n, b -> imgs[n] = b; n }
        ZipOutputStream(out.outputStream()).use { z ->
            val mime = "application/epub+zip".toByteArray()
            z.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED; size = mime.size.toLong()
                crc = CRC32().apply { update(mime) }.value })
            z.write(mime); z.closeEntry()
            z.put("META-INF/container.xml", """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            val list = imgs.keys.mapIndexed { i, n ->
                val t = n.substringAfterLast('.').lowercase().replace("jpg", "jpeg")
                "<item id=\"i$i\" href=\"$n\" media-type=\"image/$t\"/>" }.joinToString("")
            val dir = if (rtl) " page-progression-direction=\"rtl\"" else ""
            z.put("book.opf", """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">urn:uuid:${java.util.UUID.randomUUID()}</dc:identifier><dc:title>${esc(title)}</dc:title><dc:language>$lang</dc:language><meta property="dcterms:modified">2026-01-01T00:00:00Z</meta></metadata><manifest><item id="c" href="c.xhtml" media-type="application/xhtml+xml"/><item id="n" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>$list</manifest><spine$dir><itemref idref="c"/></spine></package>""")
            z.put("nav.xhtml", """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>nav</title></head><body><nav epub:type="toc"><ol><li><a href="c.xhtml">Start</a></li></ol></nav></body></html>""")
            z.put("c.xhtml", page(body, lang, rtl, title))
            imgs.forEach { (n, b) -> z.put(n, b) }
        }
    }
}
