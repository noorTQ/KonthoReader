// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import java.io.IOException

object BookSharing {
    fun mimeFor(name: String): String = when (BookFormats.extensionOf(name)) {
        "epub" -> "application/epub+zip"
        "txt" -> "text/plain"
        "csv" -> "text/csv"
        "tsv" -> "text/tab-separated-values"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "cbz" -> "application/vnd.comicbook+zip"
        "cbr" -> "application/vnd.comicbook-rar"
        "pdf" -> "application/pdf"
        else -> "application/octet-stream"
    }

    fun share(activity: Activity, uri: Uri, name: String) {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mimeFor(name)
                putExtra(Intent.EXTRA_STREAM, AllFilesAccess.shareable(activity, uri))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(send, name))
        } catch (error: Exception) {
            toast(activity, (if (Ui.isBangla(activity)) "শেয়ার করা যায়নি: " else "Could not share: ") + (error.localizedMessage ?: ""))
        }
    }

    fun download(activity: Activity, uri: Uri, name: String) {
        val bn = Ui.isBangla(activity)
        BookFolders.downloadFolder(activity)?.let { saveToFolder(activity, it, uri, name); return }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            toast(activity, if (bn) "এই ফোনে ডাউনলোড ফোল্ডারে সংরক্ষণ সমর্থিত নয়; শেয়ার ব্যবহার করুন।" else "Saving to Downloads needs Android 10 or newer on this phone; use Share instead.")
            return
        }
        toast(activity, if (bn) "ডাউনলোডে সংরক্ষণ হচ্ছে…" else "Saving to Downloads…")
        Thread({
            var target: Uri? = null
            try {
                val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "book" }
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safe)
                    put(MediaStore.Downloads.MIME_TYPE, mimeFor(safe))
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val created = activity.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Could not create a file in Downloads.")
                target = created
                activity.contentResolver.openInputStream(uri).use { input ->
                    if (input == null) throw IOException("Could not read the book.")
                    activity.contentResolver.openOutputStream(created, "w").use { output ->
                        if (output == null) throw IOException("Could not write to Downloads.")
                        input.copyTo(output)
                    }
                }
                activity.contentResolver.update(created, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                activity.runOnUiThread {
                    toast(activity, if (bn) "ডাউনলোড ফোল্ডারে সংরক্ষিত হয়েছে।" else "Saved to your Downloads folder.")
                }
            } catch (error: Exception) {
                target?.let { try { activity.contentResolver.delete(it, null, null) } catch (_: Exception) {} }
                activity.runOnUiThread {
                    toast(activity, (if (bn) "সংরক্ষণ করা যায়নি: " else "Could not save: ") + (error.localizedMessage ?: ""))
                }
            }
        }, "kontho-download").apply { isDaemon = true }.start()
    }

    private fun saveToFolder(activity: Activity, folder: Uri, source: Uri, name: String) {
        val bn = Ui.isBangla(activity)
        toast(activity, if (bn) "সংরক্ষণ হচ্ছে…" else "Saving…")
        Thread({
            var created: androidx.documentfile.provider.DocumentFile? = null
            try {
                val tree = androidx.documentfile.provider.DocumentFile.fromTreeUri(activity, folder)
                if (tree == null || !tree.canWrite()) throw IOException(if (bn) "ডাউনলোড ফোল্ডারে লেখার অনুমতি নেই। সেটিংসে আবার বেছে নিন।" else "No permission to write to the download folder. Choose it again in Settings.")
                val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "book" }
                val base = safe.substringBeforeLast('.', safe)
                val ext = safe.substringAfterLast('.', "")
                var finalName = safe
                var n = 1
                while (tree.findFile(finalName) != null) {
                    finalName = base + " (" + n++ + ")" + if (ext.isEmpty()) "" else ".$ext"
                }

                created = tree.createFile("application/octet-stream", finalName)
                    ?: throw IOException("Could not create the file.")
                activity.contentResolver.openInputStream(source).use { input ->
                    if (input == null) throw IOException("Could not read the book.")
                    activity.contentResolver.openOutputStream(created!!.uri, "w").use { output ->
                        if (output == null) throw IOException("Could not write the file.")
                        input.copyTo(output)
                    }
                }
                val where = BookFolders.displayName(activity, folder)
                activity.runOnUiThread {
                    toast(activity, if (bn) "$where ফোল্ডারে সংরক্ষিত হয়েছে।" else "Saved to $where.")
                }
            } catch (error: Exception) {
                try { created?.delete() } catch (_: Exception) {}
                activity.runOnUiThread {
                    toast(activity, (if (bn) "সংরক্ষণ করা যায়নি: " else "Could not save: ") + (error.localizedMessage ?: ""))
                }
            }
        }, "kontho-download-folder").apply { isDaemon = true }.start()
    }

    private fun toast(activity: Activity, text: String) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    }
}
