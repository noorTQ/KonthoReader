package org.kontho.pdfreader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.documentfile.provider.DocumentFile

object UpdateInstaller {
    data class Found(val version: String, val uri: Uri)
    data class Scan(val found: Found?, val downloading: Boolean)

    private const val WAIT_KEY = "update_wait_until_ms"
    private const val WAIT_MS = 20L * 60L * 1000L

    private fun prefs(context: Context) = context.getSharedPreferences("kontho_library", Context.MODE_PRIVATE)

    fun markDownloadStarted(context: Context) {
        prefs(context).edit().putLong(WAIT_KEY, System.currentTimeMillis() + WAIT_MS).apply()
    }

    fun waitingForDownload(context: Context): Boolean = System.currentTimeMillis() < prefs(context).getLong(WAIT_KEY, 0L)

    fun clearWait(context: Context) {
        prefs(context).edit().remove(WAIT_KEY).apply()
    }

    fun isCompleteApk(context: Context, uri: Uri): Boolean = try {
        if (uri.scheme == "file") {
            java.util.zip.ZipFile(java.io.File(uri.path.orEmpty())).use { it.getEntry("AndroidManifest.xml") != null }
        } else {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                java.util.zip.ZipFile(java.io.File("/proc/self/fd/${descriptor.fd}")).use { it.getEntry("AndroidManifest.xml") != null }
            } ?: false
        }
    } catch (_: Exception) {
        false
    }

    private val NAME = Regex("^Kontho-PDF-Reader-v?(\\d+(?:\\.\\d+)*)(?:\\s*\\(\\d+\\))?\\.apk$", RegexOption.IGNORE_CASE)

    fun versionOf(fileName: String): String? = NAME.find(fileName.trim())?.groupValues?.get(1)

    fun newest(names: List<String>, installed: String): String? =
        names.mapNotNull { name -> versionOf(name)?.let { name to it } }
            .filter { GithubReleaseChecker.isNewer(it.second, installed) }
            .reduceOrNull { best, next -> if (GithubReleaseChecker.isNewer(next.second, best.second)) next else best }
            ?.first

    fun findDownloaded(context: Context, installed: String): Found? = scan(context, installed).found

    fun scan(context: Context, installed: String): Scan {
        val candidates = ArrayList<Pair<String, Uri>>()
        try {
            if (AllFilesAccess.granted(context)) {
                val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                folder?.listFiles()?.forEach { if (it.isFile) candidates += it.name to Uri.fromFile(it) }
            }
        } catch (_: Exception) {
        }
        for (tree in BookFolders.all(context)) {
            try {
                DocumentFile.fromTreeUri(context, tree)?.listFiles()?.forEach { file ->
                    val name = file.name
                    if (file.isFile && name != null) candidates += name to file.uri
                }
            } catch (_: Exception) {
            }
        }
        val newer = candidates
            .filter { entry -> versionOf(entry.first)?.let { GithubReleaseChecker.isNewer(it, installed) } == true }
            .sortedWith { a, b ->
                val va = versionOf(a.first).orEmpty()
                val vb = versionOf(b.first).orEmpty()
                when {
                    GithubReleaseChecker.isNewer(va, vb) -> -1
                    GithubReleaseChecker.isNewer(vb, va) -> 1
                    else -> 0
                }
            }
        if (newer.isEmpty()) return Scan(null, false)
        for (entry in newer) {
            if (isCompleteApk(context, entry.second)) return Scan(Found(versionOf(entry.first).orEmpty(), entry.second), false)
        }
        return Scan(null, true)
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun requestPermission(context: Context) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }

    fun install(context: Context, found: Found): Boolean = try {
        val uri = if (found.uri.scheme == "file") AllFilesAccess.shareable(context, found.uri) else found.uri
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (_: Exception) {
        false
    }
}
