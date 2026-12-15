// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

object AllFilesAccess {
    private const val KEY = "all_files_scan"
    private const val MAX_DEPTH = 6
    private const val MAX_FILES = 8000

    private fun prefs(context: Context) = context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE)

    fun granted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY, false) && granted(context)

    fun setWanted(context: Context, wanted: Boolean) {
        prefs(context).edit().putBoolean(KEY, wanted).apply()
    }

    fun request(activity: Activity) {
        setWanted(activity, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + activity.packageName))
                )
            } catch (_: Exception) {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            activity.requestPermissions(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 4711
            )
        }
    }

    fun storageRoots(context: Context): List<File> {
        val roots = LinkedHashSet<File>()
        Environment.getExternalStorageDirectory()?.let { roots += it }
        try {
            for (dir in context.getExternalFilesDirs(null)) {
                val path = dir?.absolutePath ?: continue
                val cut = path.indexOf("/Android/data")
                if (cut > 0) roots += File(path.substring(0, cut))
            }
        } catch (_: Exception) {
        }
        return roots.filter { it.isDirectory }
    }

    fun scan(context: Context, shouldStop: () -> Boolean): List<Triple<Uri, String, String?>> {
        val out = ArrayList<Triple<Uri, String, String?>>()
        val excluded = BookFolders.excluded(context)
        fun walk(dir: File, depth: Int) {
            if (shouldStop() || out.size >= MAX_FILES || depth > MAX_DEPTH) return
            val children = try { dir.listFiles() } catch (_: SecurityException) { null } ?: return
            for (child in children) {
                if (shouldStop() || out.size >= MAX_FILES) return
                val name = child.name
                if (name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (depth == 0 && name == "Android") continue
                    val id = LibraryFolders.docIdFromPath(child.absolutePath)
                    if (id != null && LibraryFolders.isExcluded(excluded, id)) continue
                    walk(child, depth + 1)
                } else if (BookFormats.kindOf(name) != null) {
                    out += Triple(Uri.fromFile(child), name, child.absolutePath)
                }
            }
        }
        for (root in storageRoots(context)) walk(root, 0)

        if (out.isEmpty() && Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && !shouldStop()) {
            out += mediaStoreBooks(context, excluded)
        }
        return out
    }

    @Suppress("DEPRECATION")
    private fun mediaStoreBooks(context: Context, excluded: List<String>): List<Triple<Uri, String, String?>> {
        val out = ArrayList<Triple<Uri, String, String?>>()
        val extensions = listOf("pdf", "epub", "cbz", "cbr", "txt", "docx", "csv", "tsv", "xlsx")
        val selection = extensions.joinToString(" OR ") { "${android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?" }
        try {
            val collection = android.provider.MediaStore.Files.getContentUri("external")
            context.contentResolver.query(
                collection,
                arrayOf(
                    android.provider.MediaStore.Files.FileColumns._ID,
                    android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME,
                    android.provider.MediaStore.Files.FileColumns.DATA
                ),
                selection, extensions.map { "%.$it" }.toTypedArray(), null
            )?.use { cursor ->
                while (cursor.moveToNext() && out.size < MAX_FILES) {
                    val name = cursor.getString(1) ?: continue
                    if (BookFormats.kindOf(name) == null) continue
                    val data = cursor.getString(2)
                    val folderId = data?.substringBeforeLast('/', "")?.let { LibraryFolders.docIdFromPath(it) }
                    if (folderId != null && LibraryFolders.isExcluded(excluded, folderId)) continue
                    out += Triple(android.content.ContentUris.withAppendedId(collection, cursor.getLong(0)), name, data)
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun shareable(context: Context, uri: Uri): Uri {
        if (uri.scheme != "file") return uri
        val path = uri.path ?: return uri
        return try {
            FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(path))
        } catch (_: Exception) {
            uri
        }
    }
}
