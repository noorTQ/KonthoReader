// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.content.Context
import android.net.Uri
import android.util.Xml
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.xmlpull.v1.XmlPullParser

object DocConverter {
    private const val MAX_TEXT_BYTES = 30L * 1024 * 1024
    private const val CHAPTER_CHARS = 60_000

    fun isConverted(name: String?): Boolean = BookFormats.extensionOf(name) in setOf("txt", "docx", "csv", "tsv", "xlsx")

    fun epubFor(context: Context, uri: Uri, name: String, progress: ((Int) -> Unit)? = null): File {
        val extension = BookFormats.extensionOf(name)
        val source = ArchiveCache.fileFor(context, uri, extension, progress)
        val key = BookFormats.key(uri) + "-" + source.length() + "-" + source.lastModified()
        val target = File(ArchiveCache.dir(context), "$key.conv3.epub")
        if (target.isFile && target.length() > 0) {
            target.setLastModified(System.currentTimeMillis())
            return target
        }
        val title = BookFormats.title(name)
        val part = File(ArchiveCache.dir(context), "$key.conv.part")
        try {
            val book = when (extension) {
                "docx" -> fromDocx(source, title)
                "xlsx" -> SheetConverter.fromXlsx(source, title)
                "csv", "tsv" -> SheetConverter.fromCsv(source, title, extension)
                else -> fromText(source, title)
            }
            FileOutputStream(part).use { writeEpub(it, book) }
        } catch (error: Exception) {
            part.delete()
            throw if (error is IOException) error else IOException("Could not read this file: " + (error.message ?: ""), error)
        }
        target.delete()
        if (!part.renameTo(target)) throw IOException("Could not store the book for reading.")
        return target
    }

    class Chapter(val title: String, val html: String)
    class Heading(val title: String, val chapter: Int, val anchor: String)
    class Media(val path: String, val type: String, val bytes: ByteArray)
    class DocComment(val number: Int, val author: String, val date: String, val text: String, val chapter: Int, val anchor: String)
    class Built(
        val title: String,
        val chapters: List<Chapter>,
        val headings: List<Heading> = emptyList(),
        val media: List<Media> = emptyList(),
        val comments: List<DocComment> = emptyList()
    )

    const val COMMENTS_PATH = "OEBPS/kontho-comments.json"

    fun commentsJson(comments: List<DocComment>): String {
        val sb = StringBuilder("[")
        comments.forEachIndexed { i, c ->
            if (i > 0) sb.append(',')
            sb.append("{\"n\":").append(c.number)
                .append(",\"a\":\"").append(jsonEscape(c.author))
                .append("\",\"d\":\"").append(jsonEscape(c.date))
                .append("\",\"t\":\"").append(jsonEscape(c.text))
                .append("\",\"c\":").append(c.chapter)
                .append(",\"i\":\"").append(jsonEscape(c.anchor)).append("\"}")
        }
        return sb.append(']').toString()
    }

    private fun jsonEscape(text: String): String {
        val out = StringBuilder(text.length + 8)
        for (ch in text) {
            when {
                ch == '"' -> out.append("\\\"")
                ch == '\\' -> out.append("\\\\")
                ch == '\n' -> out.append("\\n")
                ch == '\r' || ch == '\t' -> out.append(' ')
                ch < ' ' -> {}
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    fun escape(text: String): String {
        val out = StringBuilder(text.length + 16)
        for (c in text) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\u0000', '\u0001', '\u0002', '\u0003', '\u0004', '\u0005', '\u0006', '\u0007', '\u0008',
                '\u000B', '\u000C', '\u000E', '\u000F' -> {}
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private fun page(title: String, body: String) =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
            "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta charset=\"utf-8\"/><title>${escape(title)}</title></head>" +
            "<body>$body</body></html>"

    private fun writeEpub(out: java.io.OutputStream, built: Built) {
        ZipOutputStream(out).use { zip ->
            fun put(path: String, text: String) = put(zip, path, text.toByteArray(Charsets.UTF_8))
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">" +
                    "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>"
            )
            val manifest = StringBuilder("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>")
            val spine = StringBuilder()
            built.chapters.forEachIndexed { i, chapter ->
                manifest.append("<item id=\"c$i\" href=\"c$i.xhtml\" media-type=\"application/xhtml+xml\"/>")
                spine.append("<itemref idref=\"c$i\"/>")
                put("OEBPS/c$i.xhtml", page(chapter.title, chapter.html))
            }
            built.media.forEachIndexed { i, media ->
                manifest.append("<item id=\"m$i\" href=\"${escape(media.path)}\" media-type=\"${media.type}\"/>")
                put(zip, "OEBPS/" + media.path, media.bytes)
            }
            if (built.comments.isNotEmpty()) put(COMMENTS_PATH, commentsJson(built.comments))
            val nav = StringBuilder("<nav epub:type=\"toc\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><ol>")
            if (built.headings.isNotEmpty()) {
                for (h in built.headings) nav.append("<li><a href=\"c${h.chapter}.xhtml#${h.anchor}\">${escape(h.title)}</a></li>")
            } else if (built.chapters.size > 1) {
                built.chapters.forEachIndexed { i, c -> nav.append("<li><a href=\"c$i.xhtml\">${escape(c.title)}</a></li>") }
            }
            nav.append("</ol></nav>")
            put("OEBPS/nav.xhtml", page(built.title, nav.toString()))
            put(
                "OEBPS/content.opf",
                "<?xml version=\"1.0\" encoding=\"utf-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\">" +
                    "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">kontho-converted</dc:identifier>" +
                    "<dc:title>${escape(built.title)}</dc:title><dc:language>und</dc:language></metadata>" +
                    "<manifest>$manifest</manifest><spine>$spine</spine></package>"
            )
        }
    }

    private fun put(zip: ZipOutputStream, path: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(bytes)
        zip.closeEntry()
    }

    fun decodeText(bytes: ByteArray): String {
        fun cs(name: String): Charset = Charset.forName(name)
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, cs("UTF-16LE"))
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, cs("UTF-16BE"))
        }
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, cs("windows-1252"))
        }
    }

    fun paragraphs(text: String): List<String> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val filled = lines.filter { it.isNotBlank() }
        if (filled.isEmpty()) return emptyList()
        val hasBlanks = lines.size > filled.size
        val wrapped = filled.count { it.trim().length in 50..95 }
        val hardWrapped = hasBlanks && wrapped * 10 >= filled.size * 6
        val result = ArrayList<String>()
        if (hardWrapped) {
            val block = StringBuilder()
            for (line in lines) {
                if (line.isBlank()) {
                    if (block.isNotEmpty()) result += block.toString().also { block.setLength(0) }
                } else {
                    if (block.isNotEmpty()) block.append(' ')
                    block.append(line.trim())
                }
            }
            if (block.isNotEmpty()) result += block.toString()
        } else {
            for (line in filled) result += line.trim()
        }
        return result
    }

    fun fromText(file: File, title: String): Built {
        if (file.length() > MAX_TEXT_BYTES) throw IOException("This text file is larger than 30 MB.")
        val paragraphs = paragraphs(decodeText(file.readBytes()))
        if (paragraphs.isEmpty()) throw IOException("This text file is empty.")
        val chapters = ArrayList<Chapter>()
        val body = StringBuilder()
        var size = 0
        fun flush() {
            if (body.isEmpty()) return
            chapters += Chapter(title + " · " + (chapters.size + 1), body.toString())
            body.setLength(0)
            size = 0
        }
        for (p in paragraphs) {
            body.append("<p>").append(escape(p)).append("</p>")
            size += p.length
            if (size >= CHAPTER_CHARS) flush()
        }
        flush()
        val named = if (chapters.size == 1) listOf(Chapter(title, chapters[0].html)) else chapters
        return Built(title, named)
    }

    fun headingLevel(style: String?): Int {
        val s = style.orEmpty().lowercase(Locale.ROOT).replace(" ", "")
        if (s == "title") return 1
        if (s == "subtitle") return 2
        val m = Regex("^heading([1-9])$").find(s) ?: return 0
        return m.groupValues[1].toInt().coerceAtMost(6)
    }

    private val paragraphEnd = Regex("</(?:\\w+:)?p>")
    private val textRun = Regex("<(?:\\w+:)?t(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?t>", RegexOption.DOT_MATCHES_ALL)
    private val entity = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);")

    internal fun plainParagraphs(xml: ByteArray): List<String> =
        paragraphEnd.split(String(xml, Charsets.UTF_8)).mapNotNull { part ->
            val text = textRun.findAll(part).joinToString("") { unescapeEntities(it.groupValues[1]) }.trim()
            text.ifEmpty { null }
        }

    internal fun unescapeEntities(text: String): String = entity.replace(text) {
        when (val name = it.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            else -> {
                val code = if (name.startsWith("#x")) name.substring(2).toIntOrNull(16) else name.substring(1).toIntOrNull()
                code?.let { c -> String(Character.toChars(c)) } ?: it.value
            }
        }
    }

    private fun localTag(name: String?): String = name.orEmpty().substringAfter(':')

    private fun attr(parser: XmlPullParser, local: String): String? {
        for (i in 0 until parser.attributeCount) {
            if (parser.getAttributeName(i).substringAfter(':') == local) return parser.getAttributeValue(i)
        }
        return null
    }

    private fun xmlParser(bytes: ByteArray): XmlPullParser =
        Xml.newPullParser().apply { setInput(bytes.inputStream(), null) }

    fun fromDocx(file: File, title: String): Built {
        val zip = try { ZipFile(file) } catch (_: Exception) { throw IOException("This is not a valid Word (.docx) file.") }
        zip.use {
            fun bytes(path: String): ByteArray? = zip.getEntry(path)?.let { e -> zip.getInputStream(e).use { s -> s.readBytes() } }
            val documentBytes = bytes("word/document.xml") ?: throw IOException(
                "This file has no readable document. Old .doc files and password-protected files are not supported."
            )

            val styleNames = HashMap<String, String>()
            try { bytes("word/styles.xml")?.let { sb ->
                val p = xmlParser(sb)
                var id: String? = null
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG) when (localTag(p.name)) {
                        "style" -> id = attr(p, "styleId")
                        "name" -> id?.let { styleNames[it] = attr(p, "val").orEmpty() }
                    }
                    ev = p.next()
                }
            } } catch (_: Exception) { }

            class RawComment(val author: String, val date: String, val text: String)
            val rawComments = HashMap<String, RawComment>()
            try { bytes("word/comments.xml")?.let { cb ->
                val p = xmlParser(cb)
                var id: String? = null
                var author = ""
                var date = ""
                val text = StringBuilder()
                var inT = false
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    when (ev) {
                        XmlPullParser.START_TAG -> when (localTag(p.name)) {
                            "comment" -> { id = attr(p, "id"); author = attr(p, "author").orEmpty(); date = attr(p, "date").orEmpty(); text.setLength(0) }
                            "t" -> inT = true
                        }
                        XmlPullParser.TEXT -> if (inT) text.append(p.text.orEmpty())
                        XmlPullParser.END_TAG -> when (localTag(p.name)) {
                            "t" -> inT = false
                            "p" -> if (id != null && text.isNotEmpty() && !text.endsWith("\n")) text.append('\n')
                            "comment" -> {
                                id?.let { rawComments[it] = RawComment(author, date.substringBefore('T'), text.toString().trim()) }
                                id = null
                            }
                        }
                    }
                    ev = p.next()
                }
            } } catch (_: Exception) { }
            val foundComments = ArrayList<DocComment>()
            val paragraphRefs = ArrayList<Pair<String, Int>>()

            val rels = HashMap<String, String>()
            try { bytes("word/_rels/document.xml.rels")?.let { rb ->
                val p = xmlParser(rb)
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && p.name == "Relationship") {
                        val id = p.getAttributeValue(null, "Id")
                        val target = p.getAttributeValue(null, "Target")
                        if (id != null && target != null && target.contains("media/")) {
                            rels[id] = EpubPaths.resolve("word", target)
                        }
                    }
                    ev = p.next()
                }
            } } catch (_: Exception) { }

            val chapters = ArrayList<Chapter>()
            val headings = ArrayList<Heading>()
            val media = LinkedHashMap<String, Media>()
            val chapterHtml = StringBuilder()
            var chapterTitle: String? = null
            var chapterChars = 0
            var tableDepth = 0
            var headingCount = 0

            fun closeChapter() {
                if (chapterHtml.isBlank()) return
                chapters += Chapter(chapterTitle ?: (title + " · " + (chapters.size + 1)), chapterHtml.toString())
                chapterHtml.setLength(0)
                chapterTitle = null
                chapterChars = 0
            }

            fun addImage(relId: String?, into: StringBuilder) {
                val path = relId?.let { rels[it] } ?: return
                val ext = BookFormats.extensionOf(path)
                val type = when (ext) {
                    "png" -> "image/png"
                    "jpg", "jpeg" -> "image/jpeg"
                    "gif" -> "image/gif"
                    "webp" -> "image/webp"
                    else -> return
                }
                val name = "media/" + path.substringAfterLast('/')
                if (name !in media) {
                    val data = bytes(path) ?: return
                    if (data.size > 8 * 1024 * 1024) return
                    media[name] = Media(name, type, data)
                }
                into.append("<img src=\"").append(escape(name)).append("\" alt=\"\" style=\"max-width:100%;height:auto\"/>")
            }

            val parser = xmlParser(documentBytes)
            val runs = StringBuilder()
            var inParagraph = false
            var styleId: String? = null
            var inList = false
            var bold = false
            var italic = false
            var underline = false
            var inRunProps = false
            var inText = false
            var inField = false
            var runOpen = false
            var textPlain = StringBuilder()

            var ev = parser.eventType
            try {
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> when (localTag(parser.name)) {
                        "tbl" -> { tableDepth++; chapterHtml.append("<table border=\"1\" style=\"border-collapse:collapse\">") }
                        "tr" -> chapterHtml.append("<tr>")
                        "tc" -> chapterHtml.append("<td>")
                        "p" -> { inParagraph = true; runs.setLength(0); textPlain = StringBuilder(); styleId = null; inList = false }
                        "pStyle" -> if (inParagraph) styleId = attr(parser, "val")
                        "numPr" -> if (inParagraph) inList = true
                        "r" -> { bold = false; italic = false; underline = false; runOpen = true }
                        "rPr" -> inRunProps = true
                        "b" -> if (inRunProps) bold = attr(parser, "val") !in setOf("0", "false")
                        "i" -> if (inRunProps) italic = attr(parser, "val") !in setOf("0", "false")
                        "u" -> if (inRunProps) underline = attr(parser, "val") != "none"
                        "t" -> inText = true
                        "instrText" -> inField = true
                        "tab" -> if (inParagraph && runOpen && !inRunProps) { runs.append("&#160;&#160;&#160;&#160;"); textPlain.append("    ") }
                        "br", "cr" -> if (inParagraph && attr(parser, "type") != "page") runs.append("<br/>")
                        "commentReference" -> if (inParagraph) attr(parser, "id")?.let { cid ->
                            val raw = rawComments[cid]
                            if (raw != null) {
                                val number = foundComments.size + paragraphRefs.size + 1
                                runs.append("<a href=\"kontho-comment:").append(number).append("\" style=\"text-decoration:none;color:inherit\"><sup id=\"kc").append(number).append("\">[\uD83D\uDCAC").append(number).append("]</sup></a>")
                                paragraphRefs += cid to number
                            }
                        }
                        "blip" -> if (inParagraph) addImage(attr(parser, "embed"), runs)
                        "imagedata" -> if (inParagraph) addImage(attr(parser, "id"), runs)
                    }
                    XmlPullParser.TEXT -> if (inText && inParagraph && !inField) {
                        val raw = parser.text.orEmpty()
                        var piece = escape(raw)
                        if (bold) piece = "<b>$piece</b>"
                        if (italic) piece = "<i>$piece</i>"
                        if (underline) piece = "<u>$piece</u>"
                        runs.append(piece)
                        textPlain.append(raw)
                    }
                    XmlPullParser.END_TAG -> when (localTag(parser.name)) {
                        "t" -> inText = false
                        "instrText" -> inField = false
                        "rPr" -> inRunProps = false
                        "r" -> runOpen = false
                        "tc" -> chapterHtml.append("</td>")
                        "tr" -> chapterHtml.append("</tr>")
                        "tbl" -> { tableDepth = (tableDepth - 1).coerceAtLeast(0); chapterHtml.append("</table>") }
                        "p" -> {
                            inParagraph = false
                            val content = runs.toString()
                            val plain = textPlain.toString().trim()
                            if (content.isNotBlank() || plain.isNotEmpty()) {
                                val level = headingLevel(styleId).takeIf { it > 0 } ?: headingLevel(styleNames[styleId])
                                if (level in 1..2 && tableDepth == 0 && plain.isNotEmpty()) {

                                    if (level == 1 && chapterChars > 2000) closeChapter()
                                    val anchor = "h" + (++headingCount)
                                    if (chapterTitle == null) chapterTitle = plain.take(80)
                                    headings += Heading(plain.take(120), chapters.size, anchor)
                                    chapterHtml.append("<h$level id=\"$anchor\">$content</h$level>")
                                } else if (level > 2) {
                                    chapterHtml.append("<h$level>$content</h$level>")
                                } else if (inList) {
                                    chapterHtml.append("<p>• $content</p>")
                                } else {
                                    chapterHtml.append("<p>$content</p>")
                                }
                                chapterChars += plain.length
                                for ((cid, number) in paragraphRefs) {
                                    rawComments[cid]?.let { foundComments += DocComment(number, it.author, it.date, it.text, chapters.size, "kc$number") }
                                }
                                paragraphRefs.clear()
                                if (tableDepth == 0 && chapterChars >= CHAPTER_CHARS) closeChapter()
                            }
                        }
                    }
                }
                ev = parser.next()
            }
            } catch (_: org.xmlpull.v1.XmlPullParserException) {
            }
            closeChapter()
            if (chapters.isEmpty()) {
                plainParagraphs(documentBytes).forEach { chapterHtml.append("<p>").append(escape(it)).append("</p>") }
                closeChapter()
            }
            if (chapters.isEmpty()) throw IOException("This Word file has no text to show.")

            val named = if (chapters.size == 1 && headings.isEmpty()) listOf(Chapter(title, chapters[0].html)) else chapters
            return Built(title, named, headings, media.values.toList(), foundComments)
        }
    }
}
