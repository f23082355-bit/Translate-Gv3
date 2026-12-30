package com.example.doctranslator

import java.io.*
import java.util.zip.*

/** یک پاراگراف؛ level=0 متن عادی، 1..6 تیتر */
data class Para(val level: Int, val text: String)

object Convert {
    private fun esc(s: String) = s
        .filter { it >= ' ' || it == '\t' }
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun ZipOutputStream.add(name: String, text: String) {
        putNextEntry(ZipEntry(name)); write(text.toByteArray()); closeEntry()
    }

    // ---------- ورودی‌ها ----------
    fun fromText(s: String) = s.split(Regex("\\r?\\n")).filter { it.isNotBlank() }.map { Para(0, it) }

    // ---------- ساخت docx ----------
    fun writeDocx(paras: List<Para>, out: File) = ZipOutputStream(out.outputStream()).use { z ->
        val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
        val pkg = "http://schemas.openxmlformats.org/package/2006"
        val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val ct = "application/vnd.openxmlformats-officedocument.wordprocessingml"
        z.add("[Content_Types].xml", """<Types xmlns="$pkg/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="$ct.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="$ct.styles+xml"/></Types>""")
        z.add("_rels/.rels", """<Relationships xmlns="$pkg/relationships"><Relationship Id="r1" Type="$rel/officeDocument" Target="word/document.xml"/></Relationships>""")
        z.add("word/_rels/document.xml.rels", """<Relationships xmlns="$pkg/relationships"><Relationship Id="r1" Type="$rel/styles" Target="styles.xml"/></Relationships>""")
        z.add("word/styles.xml", "<w:styles $w>" + (1..6).joinToString("") {
            "<w:style w:type=\"paragraph\" w:styleId=\"Heading$it\"><w:name w:val=\"heading $it\"/><w:rPr><w:b/><w:sz w:val=\"${36 - it * 2}\"/></w:rPr></w:style>"
        } + "</w:styles>")
        z.add("word/document.xml", "<w:document $w><w:body>" + paras.joinToString("") {
            val style = if (it.level > 0) "<w:pPr><w:pStyle w:val=\"Heading${it.level}\"/></w:pPr>" else ""
            "<w:p>$style<w:r><w:t xml:space=\"preserve\">${esc(it.text)}</w:t></w:r></w:p>"
        } + "</w:body></w:document>")
    }

}
