// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.net.Uri
import java.security.MessageDigest
import java.util.Locale

enum class BookKind { PDF, EPUB, COMIC }

object BookFormats {
    const val EXTRA_URI = "org.kontho.pdfreader.extra.BOOK_URI"
    const val EXTRA_NAME = "org.kontho.pdfreader.extra.BOOK_NAME"

    val PICKER_TYPES = arrayOf(
        "application/pdf",
        "application/epub+zip",
        "text/plain",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "text/csv",
        "text/comma-separated-values",
        "text/tab-separated-values",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.comicbook+zip",
        "application/vnd.comicbook-rar",
        "application/x-cbz",
        "application/x-cbr",
        "application/zip",
        "application/x-rar-compressed",
        "application/vnd.rar",
        "application/octet-stream"
    )

    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

    fun extensionOf(name: String?): String =
        name.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun kindOf(name: String?): BookKind? = when (extensionOf(name)) {
        "pdf" -> BookKind.PDF
        "epub", "txt", "docx", "csv", "tsv", "xlsx" -> BookKind.EPUB
        "cbz", "cbr" -> BookKind.COMIC
        else -> null
    }

    fun extensionForMime(mime: String?): String? = when (mime?.lowercase(Locale.ROOT)) {
        "application/epub+zip" -> "epub"
        "text/plain" -> "txt"
        "text/csv", "text/comma-separated-values" -> "csv"
        "text/tab-separated-values" -> "tsv"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        "application/vnd.comicbook+zip", "application/x-cbz" -> "cbz"
        "application/vnd.comicbook-rar", "application/x-cbr" -> "cbr"
        else -> null
    }

    fun title(name: String): String = if (kindOf(name) != null) name.substringBeforeLast('.') else name

    fun isImageEntry(path: String): Boolean {
        val normal = path.replace('\\', '/')
        if (normal.endsWith("/") || normal.contains("__MACOSX/")) return false
        val file = normal.substringAfterLast('/')
        if (file.startsWith(".")) return false
        return extensionOf(file) in imageExtensions
    }

    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ie = i
                while (ie < a.length && a[ie].isDigit()) ie++
                var je = j
                while (je < b.length && b[je].isDigit()) je++
                val na = a.substring(i, ie).trimStart('0')
                val nb = b.substring(j, je).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ie
                j = je
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    fun key(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
