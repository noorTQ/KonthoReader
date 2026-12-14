// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.github.junrar.Archive
import java.io.ByteArrayOutputStream
import java.io.File

object BookCovers {
    fun load(context: Context, uri: Uri, name: String, maxWidth: Int, maxHeight: Int): Bitmap? {
        val extension = BookFormats.extensionOf(name)
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->

                val file = File("/proc/self/fd/${descriptor.fd}")
                val title = BookFormats.title(name)
                when (extension) {
                    "txt" -> CoverPage.render(title, textParagraphs(file), maxWidth, maxHeight)
                    "docx" -> CoverPage.render(title, docxParagraphs(file), maxWidth, maxHeight)
                    "csv", "tsv" -> CoverPage.render(title, csvLines(file, extension), maxWidth, maxHeight)
                    "xlsx" -> CoverPage.render(title, emptyList(), maxWidth, maxHeight)
                    "epub" -> epubCover(file)?.let { decode(it, maxWidth, maxHeight) }
                        ?: CoverPage.render(title, epubParagraphs(file), maxWidth, maxHeight)
                    else -> comicCover(file)?.let { decode(it, maxWidth, maxHeight) }
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun csvLines(file: File, extension: String): List<String> {
        val head = file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            buffer.copyOf(input.read(buffer).coerceAtLeast(0))
        }
        val text = DocConverter.decodeText(head)
        return SheetConverter.parseCsv(text, SheetConverter.detectDelimiter(text, extension), 12)
            .map { row -> row.filter { it.isNotBlank() }.joinToString(" · ") }
            .filter { it.isNotBlank() }
    }

    private fun textParagraphs(file: File): List<String> {
        val head = file.inputStream().use { input ->
            val buffer = ByteArray(24 * 1024)
            val read = input.read(buffer).coerceAtLeast(0)
            buffer.copyOf(read)
        }
        return DocConverter.paragraphs(DocConverter.decodeText(head)).take(14)
    }

    private fun docxParagraphs(file: File): List<String> {
        val zip = java.util.zip.ZipFile(file)
        try {
            val entry = zip.getEntry("word/document.xml") ?: return emptyList()
            val head = zip.getInputStream(entry).use { input ->
                val buffer = ByteArray(300 * 1024)
                var total = 0
                while (total < buffer.size) {
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read <= 0) break
                    total += read
                }
                buffer.copyOf(total)
            }
            return DocConverter.plainParagraphs(head).take(14)
        } finally {
            zip.close()
        }
    }

    private fun epubParagraphs(file: File): List<String> {
        val book = EpubBook.open(file)
        try {
            val out = ArrayList<String>()
            for (path in book.spine.take(4)) {
                val html = book.read(path)?.let { String(it, Charsets.UTF_8) } ?: continue
                out += EpubText.paragraphs(html, 400)
                if (out.size >= 14) break
            }
            return out.take(14)
        } finally {
            book.close()
        }
    }

    private fun epubCover(file: File): ByteArray? {
        val book = EpubBook.open(file)
        try {
            val path = book.declaredCoverPath() ?: return null
            return book.read(path)
        } finally {
            book.close()
        }
    }

    private fun comicCover(file: File): ByteArray? {
        val head = ByteArray(4)
        val read = file.inputStream().use { it.read(head) }
        if (read < 4) return null
        return if (head[0] == 'R'.code.toByte() && head[1] == 'a'.code.toByte()) rarCover(file) else zipCover(file)
    }

    private fun zipCover(file: File): ByteArray? {
        val zip = ComicArchive.openZip(file)
        try {
            val entry = zip.entries().toList()
                .filter { !it.isDirectory && BookFormats.isImageEntry(it.name) }
                .minWithOrNull { a, b -> BookFormats.naturalCompare(a.name, b.name) } ?: return null
            return zip.getInputStream(entry).use { it.readBytes() }
        } finally {
            zip.close()
        }
    }

    private fun rarCover(file: File): ByteArray? {
        Archive(file).use { archive ->
            val header = archive.fileHeaders
                .filter { !it.isDirectory && BookFormats.isImageEntry(it.fileName) }
                .minWithOrNull { a, b ->
                    BookFormats.naturalCompare(a.fileName.replace('\\', '/'), b.fileName.replace('\\', '/'))
                } ?: return null
            val output = ByteArrayOutputStream()
            archive.extractFile(header, output)
            return output.toByteArray()
        }
    }

    private fun decode(bytes: ByteArray, maxWidth: Int, maxHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth && bounds.outHeight / (sample * 2) >= maxHeight) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}
