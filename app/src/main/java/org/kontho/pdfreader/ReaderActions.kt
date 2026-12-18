// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.content.Context

enum class ReaderZone(val id: String, val en: String, val bn: String) {
    LEFT("L", "Left", "বাঁ"),
    BOTTOM("B", "Bottom", "নিচে"),
    RIGHT("R", "Right", "ডান");

    fun label(context: Context): String = if (Ui.isBangla(context)) bn else en
}

enum class ReaderAction(val id: String, val icon: Int, val en: String, val bn: String) {
    READ_ALOUD("read_aloud", R.drawable.ic_read_aloud, "Read aloud", "পড়ে শোনান"),
    ROTATE("rotate", R.drawable.ic_rotate_screen, "Rotate screen", "স্ক্রিন ঘোরান"),
    SHARE("share", R.drawable.ic_share, "Share", "শেয়ার"),
    DOWNLOAD("download", R.drawable.ic_download, "Download", "ডাউনলোড"),
    CONTENTS("contents", R.drawable.ic_book, "Contents", "সূচিপত্র"),
    BOOKMARKS("bookmarks", R.drawable.ic_bookmark, "Bookmarks", "বুকমার্ক"),
    NOTES("notes", R.drawable.ic_note, "Notes", "নোট"),
    LONG_PRESS("long_press", R.drawable.ic_edit, "Long-press text tools", "লং-প্রেস লেখার টুল"),
    SLEEP_TIMER("sleep_timer", R.drawable.ic_sleep, "Sleep timer", "স্লিপ টাইমার"),
    COMMENTS("comments", R.drawable.ic_comment, "Comments", "মন্তব্য"),
    TEXT_SIZE("text_size", R.drawable.ic_text_size, "Text size / zoom", "লেখার আকার / জুম"),
    THEME("theme", R.drawable.ic_theme, "Reading colours", "পড়ার রং"),
    DIRECTION("direction", R.drawable.ic_swap, "Scroll direction", "স্ক্রল দিক"),
    KEEP_AWAKE("keep_awake", R.drawable.ic_awake, "Keep screen awake", "স্ক্রিন জাগিয়ে রাখুন"),
    PRINT("print", R.drawable.ic_print, "Print", "প্রিন্ট"),
    SETTINGS("settings", R.drawable.ic_settings, "Settings", "সেটিংস");

    fun label(context: Context): String = if (Ui.isBangla(context)) bn else en

    fun appliesTo(kind: BookKind): Boolean = when (this) {
        COMMENTS -> kind != BookKind.COMIC
        LONG_PRESS -> kind != BookKind.COMIC
        PRINT -> kind == BookKind.PDF
        else -> true
    }

    companion object {
        fun byId(id: String): ReaderAction? = values().firstOrNull { it.id == id }
    }
}

class ReaderLayout(zones: Map<ReaderZone, List<ReaderAction>>) {
    private val map: Map<ReaderZone, List<ReaderAction>>

    init {
        val seen = HashSet<ReaderAction>()
        map = ReaderZone.values().associateWith { zone ->
            (zones[zone] ?: emptyList()).filter { seen.add(it) }
        }
    }

    fun inZone(zone: ReaderZone): List<ReaderAction> = map.getValue(zone)

    fun zoneOf(action: ReaderAction): ReaderZone? = ReaderZone.values().firstOrNull { action in map.getValue(it) }

    fun place(action: ReaderAction, zone: ReaderZone?): ReaderLayout {
        val next = ReaderZone.values().associateWith { z -> map.getValue(z).filter { it != action } }.toMutableMap()
        if (zone != null) next[zone] = next.getValue(zone) + action
        return ReaderLayout(next)
    }

    fun nudge(action: ReaderAction, delta: Int): ReaderLayout {
        val zone = zoneOf(action) ?: return this
        val list = map.getValue(zone).toMutableList()
        val from = list.indexOf(action)
        val to = from + delta
        if (to !in list.indices) return this
        list.add(to, list.removeAt(from))
        return ReaderLayout(map + (zone to list))
    }

    fun serialize(): String = ReaderZone.values().joinToString(";") { z ->
        z.id + ":" + map.getValue(z).joinToString(",") { it.id }
    }

    companion object {
        val DEFAULT = ReaderLayout(mapOf(
            ReaderZone.LEFT to listOf(ReaderAction.CONTENTS, ReaderAction.BOOKMARKS, ReaderAction.NOTES, ReaderAction.COMMENTS, ReaderAction.TEXT_SIZE),
            ReaderZone.BOTTOM to listOf(
                ReaderAction.READ_ALOUD, ReaderAction.SLEEP_TIMER, ReaderAction.ROTATE, ReaderAction.SHARE, ReaderAction.DOWNLOAD
            ),
            ReaderZone.RIGHT to listOf(ReaderAction.THEME, ReaderAction.DIRECTION, ReaderAction.LONG_PRESS)
        ))

        fun parse(text: String?): ReaderLayout {
            if (text.isNullOrBlank()) return DEFAULT
            val zones = HashMap<ReaderZone, List<ReaderAction>>()
            for (part in text.split(';')) {
                val zone = ReaderZone.values().firstOrNull { part.startsWith(it.id + ":") } ?: continue
                zones[zone] = part.substringAfter(':').split(',').mapNotNull { ReaderAction.byId(it.trim()) }
            }
            return ReaderLayout(zones)
        }

        fun fromLegacyBottom(text: String?): ReaderLayout {
            if (text == null) return DEFAULT
            val bottom = text.split(',').mapNotNull { ReaderAction.byId(it.trim()) }
            val sides = DEFAULT.inZone(ReaderZone.LEFT) + DEFAULT.inZone(ReaderZone.RIGHT)
            return ReaderLayout(mapOf(
                ReaderZone.LEFT to DEFAULT.inZone(ReaderZone.LEFT),
                ReaderZone.RIGHT to DEFAULT.inZone(ReaderZone.RIGHT),
                ReaderZone.BOTTOM to bottom.filter { it !in sides }
            ))
        }

        private const val KEY = "reader_layout"
        private const val LEGACY_KEY = "reader_buttons"

        private const val MIGRATED = "reader_layout_added_v2"
        private const val MIGRATED_3 = "reader_layout_added_v3"

        fun load(context: Context): ReaderLayout {
            val prefs = context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE)
            val saved = prefs.getString(KEY, null)
            val legacy = prefs.getString(LEGACY_KEY, null)
            if ((saved != null || legacy != null) && !prefs.getBoolean(MIGRATED_3, false)) {
                var layout = if (saved != null) parse(saved) else fromLegacyBottom(legacy)
                if (layout.zoneOf(ReaderAction.NOTES) == null) layout = layout.place(ReaderAction.NOTES, ReaderZone.LEFT)
                if (layout.zoneOf(ReaderAction.LONG_PRESS) == null) layout = layout.place(ReaderAction.LONG_PRESS, ReaderZone.RIGHT)
                if (layout.zoneOf(ReaderAction.BOOKMARKS) == null) layout = layout.place(ReaderAction.BOOKMARKS, ReaderZone.LEFT)
                if (layout.zoneOf(ReaderAction.SLEEP_TIMER) == null) layout = layout.place(ReaderAction.SLEEP_TIMER, ReaderZone.BOTTOM)
                if (layout.zoneOf(ReaderAction.DIRECTION) == null) layout = layout.place(ReaderAction.DIRECTION, ReaderZone.RIGHT)
                prefs.edit().putString(KEY, layout.serialize()).putBoolean(MIGRATED, true).putBoolean(MIGRATED_3, true).apply()
                return layout
            }
            saved?.let { return parse(it) }
            return fromLegacyBottom(legacy)
        }

        fun save(context: Context, layout: ReaderLayout) {
            context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, layout.serialize()).apply()
        }

        fun reset(context: Context) {
            context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY).remove(LEGACY_KEY).apply()
        }
    }
}

object KeepAwake {
    private const val KEY = "keep_screen_awake"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun toggle(context: Context): Boolean {
        val next = !enabled(context)
        context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, next).apply()
        return next
    }

    fun apply(window: android.view.Window, context: Context) {
        if (enabled(context)) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun message(context: Context, on: Boolean): String = if (Ui.isBangla(context)) {
        if (on) "বই খোলা থাকা অবস্থায় স্ক্রিন চালু থাকবে।" else "স্ক্রিন জাগিয়ে রাখার বিকল্প বন্ধ করা হয়েছে।"
    } else {
        if (on) "The screen will stay awake while a book is open." else "Keep screen awake is turned off."
    }
}

object LongPressTools {
    private const val KEY = "longpress_tools"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun toggle(context: Context): Boolean {
        val next = !enabled(context)
        context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, next).apply()
        return next
    }
}
