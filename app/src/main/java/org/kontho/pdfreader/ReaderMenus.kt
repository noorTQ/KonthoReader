package org.kontho.pdfreader

import android.content.Context

/** One ⋮ menu for every reader, so PDF, EPUB/Word and comics read the same to the user. */
object ReaderMenus {
    class Spec(
        val narrating: Boolean,
        val onReadAloud: () -> Unit,
        val onVoiceSettings: () -> Unit,
        val pageCount: Int,
        val currentPage: Int,
        val onPage: (Int) -> Unit,
        val onSearch: (() -> Unit)?,
        val onRotate: () -> Unit,
        val keepAwake: Boolean,
        val onKeepAwake: () -> Unit,
        val extras: List<ReaderMenuEntry> = emptyList(),
        val onShare: () -> Unit,
        val onPrint: (() -> Unit)? = null,
        val onDownload: () -> Unit,
        val onCover: (() -> Unit)? = null,
        val onSettings: () -> Unit
    )

    fun build(context: Context, s: Spec): List<ReaderMenuEntry> {
        fun tr(en: String, bn: String) = if (Ui.isBangla(context)) bn else en
        val list = ArrayList<ReaderMenuEntry>()
        list += ReaderMenuEntry.Action(
            if (s.narrating) tr("Stop reading aloud", "পড়া বন্ধ করুন") else tr("Read aloud", "পড়ে শোনান"),
            s.onReadAloud, s.onVoiceSettings
        )
        if (s.pageCount > 0) list += ReaderMenuEntry.PageJump(s.pageCount, s.currentPage, s.onPage)
        s.onSearch?.let { list += ReaderMenuEntry.Action(tr("Search in book…", "বইয়ে খুঁজুন…"), it) }
        list += ReaderMenuEntry.Action(tr("Rotate screen", "স্ক্রিন ঘোরান"), s.onRotate)
        list += ReaderMenuEntry.Action(
            if (s.keepAwake) tr("Keep screen awake ✓", "স্ক্রিন জাগিয়ে রাখুন ✓")
            else tr("Keep screen awake", "স্ক্রিন জাগিয়ে রাখুন"),
            s.onKeepAwake
        )
        list += s.extras
        list += ReaderMenuEntry.Action(tr("Share book", "বই শেয়ার করুন"), s.onShare)
        s.onPrint?.let { list += ReaderMenuEntry.Action(tr("Print book", "বই প্রিন্ট করুন"), it) }
        list += ReaderMenuEntry.Action(tr("Download book", "বই ডাউনলোড"), s.onDownload)
        s.onCover?.let { list += ReaderMenuEntry.Action(tr("Set current page as cover", "বর্তমান পৃষ্ঠাটি কভার করুন"), it) }
        list += ReaderMenuEntry.Action(tr("Settings", "সেটিংস"), s.onSettings)
        return list
    }
}
