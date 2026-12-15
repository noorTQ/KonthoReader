// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.content.Intent
import android.net.Uri
import android.widget.Toast

class UpdatesActivity : PageActivity() {
    private lateinit var changelog: android.widget.TextView
    private var releaseUrl: String? = null

    override fun pageTitle() = t("Updates", "আপডেট")

    override fun build() {
        paragraph(t("Installed version ${versionName()}", "ইনস্টল করা সংস্করণ ${versionName()}"), bold = true)
        button(t("Check for update now", "এখনই আপডেট দেখুন"), primary = true) { checkForUpdates() }

        val automatic = prefs.getBoolean("auto_check_updates", true)
        val toggle = paragraph(autoLabel(automatic))
        button(if (automatic) t("Turn automatic checks off", "স্বয়ংক্রিয় পরীক্ষা বন্ধ করুন")
            else t("Turn automatic checks on", "স্বয়ংক্রিয় পরীক্ষা চালু করুন")) {
            prefs.edit().putBoolean("auto_check_updates", !automatic).apply()
            recreate()
        }
        toggle.setPadding(0, dp(10), 0, 0)

        section(t("LATEST CHANGELOG", "সর্বশেষ পরিবর্তন"))
        changelog = paragraph(t("Loading from GitHub…", "GitHub থেকে আনা হচ্ছে…"), muted = true)
        button(t("Open release page", "রিলিজ পাতা খুলুন")) { openRelease(releaseUrl) }
        loadChangelog()
    }

    private fun autoLabel(on: Boolean) = if (on) {
        t("Automatic checks are on: at most once a day while you use Kontho.", "স্বয়ংক্রিয় পরীক্ষা চালু: কণ্ঠ ব্যবহারের সময় দিনে সর্বোচ্চ একবার।")
    } else {
        t("Automatic checks are off.", "স্বয়ংক্রিয় পরীক্ষা বন্ধ।")
    }

    private fun loadChangelog() {
        GithubReleaseChecker.check(this) { result ->
            if (isFinishing || isDestroyed) return@check
            releaseUrl = result.releaseUrl
            if (result.latestVersion == null) {
                changelog.text = t(
                    "Could not load the release notes. ${result.errorMessage ?: ""}",
                    "রিলিজের বিবরণ আনা যায়নি। ${result.errorMessage ?: ""}"
                )
                return@check
            }
            val notes = result.releaseNotes?.let { formatNotes(it) }?.takeIf { it.isNotBlank() }
                ?: t("The latest release has no changelog yet.", "সর্বশেষ রিলিজে এখনো পরিবর্তনের বিবরণ নেই।")
            changelog.text = "${result.releaseTitle ?: "Kontho Reader"} · ${result.latestVersion}\n\n$notes"
        }
    }

    private fun formatNotes(markdown: String): String =
        markdown.lineSequence().map { source ->
            var line = source.trim()
            line = line.replace(Regex("^#{1,6}\\s*"), "")
            line = line.replace(Regex("^[-*+]\\s+"), "• ")
            line = line.replace("**", "")
            Regex("\\[([^]]+)]\\((https?://[^)]+)\\)").replace(line) { "${it.groupValues[1]} (${it.groupValues[2]})" }
        }.joinToString("\n").trim()

    private fun checkForUpdates() {
        Toast.makeText(this, t("Checking GitHub for updates…", "GitHub-এ আপডেট খোঁজা হচ্ছে…"), Toast.LENGTH_SHORT).show()
        GithubReleaseChecker.check(this) { result ->
            if (isFinishing || isDestroyed) return@check
            if (result.latestVersion != null) {
                prefs.edit().putLong("last_update_success_ms", System.currentTimeMillis()).apply()
            }
            if (result.updateAvailable) {
                val apkUrl = result.apkDownloadUrl
                KDialog(this)
                    .setTitle(t("Kontho update available", "কণ্ঠের আপডেট পাওয়া গেছে"))
                    .setMessage(t(
                        "Installed version: ${result.installedVersion}\nLatest version: ${result.latestVersion}\n\nChoose Download update to open the APK in your default browser.",
                        "ইনস্টল করা সংস্করণ: ${result.installedVersion}\nসর্বশেষ সংস্করণ: ${result.latestVersion}\n\nআপডেট ডাউনলোড চাপলে APK আপনার ডিফল্ট ব্রাউজারে খুলবে।"
                    ))
                    .setPositiveButton(if (!apkUrl.isNullOrBlank()) t("Download update", "আপডেট ডাউনলোড") else t("Open release", "রিলিজ খুলুন")) { _, _ ->
                        if (!apkUrl.isNullOrBlank()) openApk(apkUrl) else openRelease(result.releaseUrl)
                    }
                    .setNegativeButton(t("Later", "পরে"), null)
                    .show()
            } else {
                val message = if (result.latestVersion == null) {
                    t(
                        "Could not check GitHub for an update. Please check your internet connection and try again. Details: ${result.errorMessage ?: "unknown error"}",
                        "GitHub-এ আপডেট পরীক্ষা করা যায়নি। ইন্টারনেট সংযোগ পরীক্ষা করে আবার চেষ্টা করুন। বিবরণ: ${result.errorMessage ?: "অজানা ত্রুটি"}"
                    )
                } else {
                    t(
                        "You are up to date. Installed version: ${result.installedVersion}. Latest published version: ${result.latestVersion}.",
                        "আপনার অ্যাপটি সর্বশেষ সংস্করণে আছে। ইনস্টল করা সংস্করণ: ${result.installedVersion}। সর্বশেষ প্রকাশিত সংস্করণ: ${result.latestVersion}।"
                    )
                }
                KDialog(this).setTitle(t("Update check", "আপডেট পরীক্ষা")).setMessage(message)
                    .setPositiveButton(t("Close", "বন্ধ"), null).show()
            }
        }
    }

    private fun openApk(url: String) {
        if (!GithubReleaseChecker.isTrustedApkDownloadUrl(url)) {
            Toast.makeText(this, t("The APK link is not a trusted GitHub release.", "APK লিংকটি নির্ভরযোগ্য GitHub রিলিজের নয়।"), Toast.LENGTH_LONG).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)

            val browser = packageManager.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
            if (!browser.isNullOrBlank() && browser != "android" && browser != packageName) intent.setPackage(browser)
            UpdateInstaller.markDownloadStarted(this)
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, t("Could not open your default browser.", "ডিফল্ট ব্রাউজার খোলা যায়নি।"), Toast.LENGTH_LONG).show()
        }
    }

    private fun openRelease(url: String?) = openLink(url ?: GithubReleaseChecker.RELEASES_URL)
}
