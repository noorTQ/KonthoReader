// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipFile

object SheetConverter {
    const val MAX_ROWS = 100_000
    const val MAX_COLUMNS = 200
    private const val ROWS_PER_CHAPTER = 250
    private const val MAX_FILE_BYTES = 30L * 1024 * 1024
    private const val MAX_XLSX_BYTES = 60L * 1024 * 1024
    private const val MAX_SHARED_STRINGS = 1_000_000

    private const val STYLE =
        "<style>table{border-collapse:collapse;font-size:0.9em}td,th{border:1px solid rgba(128,128,128,0.55);" +
            "padding:4px 8px;vertical-align:top;word-break:break-word;min-width:3em}th{font-weight:bold;text-align:left}</style>"

    fun isSheet(name: String?): Boolean = BookFormats.extensionOf(name) in setOf("csv", "tsv", "xlsx")

    fun detectDelimiter(text: String, extension: String): Char {
        if (extension == "tsv") return '\t'
        val line = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val counts = listOf(',', ';', '\t', '|').associateWith { d -> line.count { it == d } }
        val best = counts.maxByOrNull { it.value }
        return if (best == null || best.value == 0) ',' else best.key
    }

    fun parseCsv(text: String, delimiter: Char, maxRows: Int = MAX_ROWS + 1): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var cellStarted = false
        var i = 0
        fun endCell() {
            row.add(cell.toString())
            cell.setLength(0)
            cellStarted = false
        }
        fun endRow() {
            endCell()
            if (row.any { it.isNotEmpty() }) rows.add(row)
            row = ArrayList()
        }
        while (i < text.length && rows.size < maxRows) {
            val c = text[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        quoted = false
                    }
                } else {
                    cell.append(c)
                }
            } else when {
                c == '"' && !cellStarted -> { quoted = true; cellStarted = true }
                c == delimiter -> endCell()
                c == '\r' -> {
                    if (i + 1 < text.length && text[i + 1] == '\n') i++
                    endRow()
                }
                c == '\n' -> endRow()
                else -> { cell.append(c); cellStarted = true }
            }
            i++
        }
        if (rows.size < maxRows && (cell.isNotEmpty() || row.isNotEmpty())) endRow()
        return rows
    }

    fun fromCsv(file: File, title: String, extension: String): DocConverter.Built {
        if (file.length() > MAX_FILE_BYTES) throw IOException("This file is larger than 30 MB.")
        val text = DocConverter.decodeText(file.readBytes())
        val rows = parseCsv(text, detectDelimiter(text, extension))
        if (rows.isEmpty()) throw IOException("This file is empty.")
        return Built(title, listOf(Sheet(title, rows)))
    }

    private class Sheet(val name: String, val rows: List<List<String>>)

    private fun Built(title: String, sheets: List<Sheet>): DocConverter.Built {
        val chapters = ArrayList<DocConverter.Chapter>()
        for (sheet in sheets) {
            val capped = sheet.rows.size > MAX_ROWS
            val rows = if (capped) sheet.rows.subList(0, MAX_ROWS) else sheet.rows
            val width = rows.maxOfOrNull { it.size.coerceAtMost(MAX_COLUMNS) } ?: 0
            var start = 0
            var part = 1
            while (start < rows.size || (rows.isEmpty() && part == 1)) {
                val end = (start + ROWS_PER_CHAPTER).coerceAtMost(rows.size)
                val html = StringBuilder(STYLE)
                html.append("<h2>").append(DocConverter.escape(sheet.name)).append("</h2>")
                html.append("<div style=\"overflow-x:auto\"><table>")
                for (r in start until end) {
                    val row = rows[r]
                    val tag = if (r == 0) "th" else "td"
                    html.append("<tr>")
                    for (c in 0 until width) {
                        html.append('<').append(tag).append('>')
                        html.append(DocConverter.escape(row.getOrNull(c).orEmpty()))
                        html.append("</").append(tag).append('>')
                    }
                    html.append("</tr>")
                }
                html.append("</table></div>")
                if (capped && end == rows.size) {
                    html.append("<p>Only the first ").append(MAX_ROWS).append(" rows are shown. / প্রথম ")
                        .append(MAX_ROWS).append(" সারি দেখানো হয়েছে।</p>")
                }
                val name = if (part == 1) sheet.name else sheet.name + " · " + part
                chapters += DocConverter.Chapter(name, html.toString())
                start = end
                part++
                if (rows.isEmpty()) break
            }
        }
        if (chapters.isEmpty()) throw IOException("This file is empty.")
        return DocConverter.Built(title, chapters)
    }

    fun columnIndex(ref: String?): Int {
        var n = 0
        var any = false
        for (ch in ref.orEmpty()) {
            if (ch in 'A'..'Z') { n = n * 26 + (ch - 'A' + 1); any = true }
            else if (ch in 'a'..'z') { n = n * 26 + (ch - 'a' + 1); any = true }
            else break
        }
        return if (any) n - 1 else -1
    }

    fun formatNumber(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return ""
        return try {
            val rounded = BigDecimal(value).round(MathContext(15))
            val plain = rounded.stripTrailingZeros().toPlainString()
            if (plain == "-0") "0" else plain
        } catch (_: Exception) {
            value
        }
    }

    private val builtinDateFormats = (14..22).toSet() + (27..36).toSet() + (45..47).toSet() + (50..58).toSet()

    fun isDateFormat(id: Int, code: String?): Boolean {
        if (code == null) return id in builtinDateFormats
        val cleaned = code.replace(Regex("\"[^\"]*\""), "").replace(Regex("\\[[^\\]]*\\]"), "").replace(Regex("\\\\."), "")
        return cleaned.any { it in "dmyhsDMYHS" } && !cleaned.contains("General", true)
    }

    fun formatDate(serial: Double): String {
        if (serial.isNaN() || serial < 0 || serial > 2_958_465) return formatNumber(serial.toString())
        val millis = Math.round((serial - 25569.0) * 86_400_000.0)
        val zone = TimeZone.getTimeZone("UTC")
        val pattern = when {
            serial < 1.0 -> "HH:mm:ss"
            serial % 1.0 == 0.0 -> "yyyy-MM-dd"
            else -> "yyyy-MM-dd HH:mm"
        }
        return SimpleDateFormat(pattern, Locale.ROOT).apply { timeZone = zone }.format(Date(millis))
    }

    private fun local(name: String?) = name.orEmpty().substringAfter(':')
    private fun attr(p: XmlPullParser, local: String): String? {
        for (i in 0 until p.attributeCount) if (local(p.getAttributeName(i)) == local) return p.getAttributeValue(i)
        return null
    }
    private fun parser(bytes: ByteArray): XmlPullParser = Xml.newPullParser().apply { setInput(bytes.inputStream(), null) }

    private fun entryBytes(zip: ZipFile, path: String): ByteArray? =
        zip.getEntry(path)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }

    fun fromXlsx(file: File, title: String): DocConverter.Built {
        if (file.length() > MAX_XLSX_BYTES) throw IOException("This spreadsheet is larger than 60 MB.")
        val zip = try { ZipFile(file) } catch (_: Exception) { throw IOException("This is not a valid Excel (.xlsx) file.") }
        zip.use {
            val workbook = entryBytes(zip, "xl/workbook.xml") ?: throw IOException("This is not a valid Excel (.xlsx) file.")
            val rels = HashMap<String, String>()
            entryBytes(zip, "xl/_rels/workbook.xml.rels")?.let { bytes ->
                val p = parser(bytes)
                while (p.next() != XmlPullParser.END_DOCUMENT) {
                    if (p.eventType == XmlPullParser.START_TAG && local(p.name) == "Relationship") {
                        val id = attr(p, "Id")
                        val target = attr(p, "Target")
                        if (id != null && target != null) {
                            rels[id] = if (target.startsWith("/")) target.removePrefix("/") else "xl/" + target.removePrefix("./")
                        }
                    }
                }
            }
            val sheetRefs = ArrayList<Pair<String, String>>()
            run {
                val p = parser(workbook)
                while (p.next() != XmlPullParser.END_DOCUMENT) {
                    if (p.eventType == XmlPullParser.START_TAG && local(p.name) == "sheet") {
                        val name = attr(p, "name") ?: "Sheet ${sheetRefs.size + 1}"
                        val target = attr(p, "id")?.let { rels[it] }
                        if (target != null) sheetRefs += name to target
                    }
                }
            }
            if (sheetRefs.isEmpty()) throw IOException("This spreadsheet has no sheets.")

            val shared = ArrayList<String>()
            entryBytes(zip, "xl/sharedStrings.xml")?.let { bytes ->
                val p = parser(bytes)
                val sb = StringBuilder()
                var inSi = false
                var inT = false
                var inPhonetic = false
                while (p.next() != XmlPullParser.END_DOCUMENT && shared.size < MAX_SHARED_STRINGS) {
                    when (p.eventType) {
                        XmlPullParser.START_TAG -> when (local(p.name)) {
                            "si" -> { inSi = true; sb.setLength(0) }
                            "rPh" -> inPhonetic = true
                            "t" -> inT = inSi && !inPhonetic
                        }
                        XmlPullParser.TEXT -> if (inT) sb.append(p.text)
                        XmlPullParser.END_TAG -> when (local(p.name)) {
                            "t" -> inT = false
                            "rPh" -> inPhonetic = false
                            "si" -> { shared += sb.toString(); inSi = false }
                        }
                    }
                }
            }

            val customFormats = HashMap<Int, String>()
            val styleIsDate = ArrayList<Boolean>()
            entryBytes(zip, "xl/styles.xml")?.let { bytes ->
                val p = parser(bytes)
                var inXfs = false
                while (p.next() != XmlPullParser.END_DOCUMENT) {
                    when (p.eventType) {
                        XmlPullParser.START_TAG -> when (local(p.name)) {
                            "numFmt" -> {
                                val id = attr(p, "numFmtId")?.toIntOrNull()
                                val code = attr(p, "formatCode")
                                if (id != null && code != null) customFormats[id] = code
                            }
                            "cellXfs" -> inXfs = true
                            "xf" -> if (inXfs) {
                                val id = attr(p, "numFmtId")?.toIntOrNull() ?: 0
                                styleIsDate += isDateFormat(id, customFormats[id])
                            }
                        }
                        XmlPullParser.END_TAG -> if (local(p.name) == "cellXfs") inXfs = false
                    }
                }
            }

            val sheets = ArrayList<Sheet>()
            for ((name, path) in sheetRefs) {
                val bytes = entryBytes(zip, path) ?: continue
                sheets += Sheet(name, readSheet(bytes, shared, styleIsDate))
            }
            val nonEmpty = sheets.filter { it.rows.isNotEmpty() }
            if (nonEmpty.isEmpty()) throw IOException("This spreadsheet is empty.")
            return Built(title, nonEmpty)
        }
    }

    private fun readSheet(bytes: ByteArray, shared: List<String>, styleIsDate: List<Boolean>): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val p = parser(bytes)
        var row = ArrayList<String>()
        var rowNumber = -1
        var col = 0
        var type: String? = null
        var style = 0
        var value = StringBuilder()
        var inValue = false
        var inInline = false
        var inCell = false
        var inInlineText = false
        var cellColumn = 0

        fun finishCell() {
            val text = when (type) {
                "s" -> value.toString().trim().toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                "b" -> if (value.toString().trim() == "1") "TRUE" else "FALSE"
                "str", "inlineStr", "e" -> value.toString()
                else -> {
                    val raw = value.toString().trim()
                    val number = raw.toDoubleOrNull()
                    if (number != null && styleIsDate.getOrNull(style) == true) formatDate(number) else formatNumber(raw)
                }
            }
            if (cellColumn in 0 until MAX_COLUMNS) {
                while (row.size < cellColumn) row.add("")
                if (row.size == cellColumn) row.add(text) else row[cellColumn] = text
            }
            col = cellColumn + 1
        }

        while (p.next() != XmlPullParser.END_DOCUMENT && rows.size <= MAX_ROWS) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (local(p.name)) {
                    "row" -> {
                        val number = attr(p, "r")?.toIntOrNull()?.minus(1)
                        if (number != null && rowNumber >= 0) {
                            while (rowNumber + 1 < number && rows.size <= MAX_ROWS) { rows.add(emptyList()); rowNumber++ }
                        }
                        rowNumber = number ?: (rowNumber + 1)
                        row = ArrayList()
                        col = 0
                    }
                    "c" -> {
                        inCell = true
                        type = attr(p, "t")
                        style = attr(p, "s")?.toIntOrNull() ?: 0
                        val column = columnIndex(attr(p, "r"))
                        cellColumn = if (column >= 0) column else col
                        value = StringBuilder()
                    }
                    "v" -> if (inCell) inValue = true
                    "is" -> if (inCell) inInline = true
                    "t" -> if (inInline) inInlineText = true
                    "rPh" -> inInlineText = false
                }
                XmlPullParser.TEXT -> {
                    if (inValue || inInlineText) value.append(p.text)
                }
                XmlPullParser.END_TAG -> when (local(p.name)) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "is" -> inInline = false
                    "c" -> { finishCell(); inCell = false }
                    "row" -> rows.add(row)
                }
            }
        }
        while (rows.isNotEmpty() && rows.last().all { it.isEmpty() }) rows.removeAt(rows.size - 1)
        return rows
    }
}
