// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.app.Activity
import android.content.Context
import android.view.ViewGroup
import android.widget.LinearLayout

enum class ScrollMode(val id: String, val en: String, val bn: String, val enHint: String, val bnHint: String) {
    VERTICAL(
        "vertical", "Top to bottom", "ওপর থেকে নিচে",
        "Swipe up for the next page, down for the previous.", "পরের পৃষ্ঠার জন্য ওপরে সোয়াইপ, আগেরটির জন্য নিচে।"
    ),
    LTR(
        "ltr", "Left to right", "বাঁ থেকে ডানে",
        "Swipe from left to right for the next page, right to left for the previous (manga, Arabic, Urdu).",
        "পরের পৃষ্ঠার জন্য বাঁ থেকে ডানে সোয়াইপ, আগেরটির জন্য ডান থেকে বামে (মাঙ্গা, আরবি, উর্দু)।"
    ),
    RTL(
        "rtl", "Right to left", "ডান থেকে বামে",
        "Swipe from right to left for the next page, left to right for the previous.",
        "পরের পৃষ্ঠার জন্য ডান থেকে বামে সোয়াইপ, আগেরটির জন্য বাঁ থেকে ডানে।"
    );

    val horizontal: Boolean get() = this != VERTICAL

    fun label(context: Context): String = if (Ui.isBangla(context)) bn else en

    companion object {
        fun byId(id: String?): ScrollMode? = values().firstOrNull { it.id == id }
    }
}

object PageTurn {

    fun tapStep(mode: ScrollMode, x: Float, y: Float, width: Int, height: Int): Int {
        val (pos, size) = if (mode.horizontal) x to width else y to height
        if (size <= 0) return 0
        val forward = if (mode == ScrollMode.LTR) -1 else 1
        return when {
            pos < size / 3f -> -forward
            pos > size * 2f / 3f -> forward
            else -> 0
        }
    }

    fun swipeStep(mode: ScrollMode, dx: Float, dy: Float, minDistance: Float): Int {
        if (!mode.horizontal) return 0
        if (kotlin.math.abs(dx) < minDistance || kotlin.math.abs(dx) < kotlin.math.abs(dy) * 1.5f) return 0
        val forward = if (mode == ScrollMode.LTR) 1 else -1
        return if (dx * forward > 0) 1 else -1
    }
}

object ReaderScroll {
    private const val EDGE_TAPS = "reader_edge_taps"

    private fun prefs(context: Context) = context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE)

    fun mode(context: Context, bookKey: String, fallback: ScrollMode): ScrollMode =
        ScrollMode.byId(prefs(context).getString("scroll_mode_$bookKey", null))
            ?: ScrollMode.byId(prefs(context).getString("scroll_mode_default", null))
            ?: fallback

    fun save(context: Context, bookKey: String, mode: ScrollMode) {
        prefs(context).edit()
            .putString("scroll_mode_$bookKey", mode.id)
            .putString("scroll_mode_default", mode.id)
            .apply()
    }

    fun edgeTaps(context: Context): Boolean = prefs(context).getBoolean(EDGE_TAPS, true)

    fun tapStep(context: Context, mode: ScrollMode, x: Float, y: Float, width: Int, height: Int): Int =
        if (edgeTaps(context)) PageTurn.tapStep(mode, x, y, width, height) else 0

    fun showDialog(activity: Activity, current: ScrollMode, onChosen: (ScrollMode) -> Unit, onClosed: () -> Unit) {
        val palette = Ui.palette(activity)
        fun dp(v: Int) = Ui.dp(activity, v)
        fun t(en: String, bn: String) = if (Ui.isBangla(activity)) bn else en
        var selected = current
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        fun render() {
            box.removeAllViews()
            for (mode in ScrollMode.values()) {
                val on = mode == selected
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = Ui.rippleShape(
                        if (on) palette.accent else palette.surfaceAlt, dp(14).toFloat(), palette.ripple
                    )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        selected = mode
                        onChosen(mode)
                        render()
                    }
                }
                row.addView(Ui.text(activity, (if (on) "● " else "○ ") + mode.label(activity), 15f,
                    if (on) palette.onAccent else palette.text, bold = true))
                row.addView(Ui.text(activity, if (Ui.isBangla(activity)) mode.bnHint else mode.enHint, 12.5f,
                    if (on) palette.onAccent else palette.textMuted))
                box.addView(row, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) })
            }
            val taps = edgeTaps(activity)
            val tapRow = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = Ui.rippleShape(palette.surfaceAlt, dp(14).toFloat(), palette.ripple)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    prefs(activity).edit().putBoolean(EDGE_TAPS, !taps).apply()
                    render()
                }
            }
            tapRow.addView(Ui.text(activity, (if (taps) "☑ " else "☐ ") + t("Tap the screen edge to turn the page", "পৃষ্ঠা ঘোরাতে স্ক্রিনের কিনারায় ট্যাপ"), 15f, palette.text, bold = true))
            tapRow.addView(Ui.text(activity, t(
                "Off: only swiping turns pages. The middle always shows or hides the controls.",
                "বন্ধ থাকলে শুধু সোয়াইপে পৃষ্ঠা বদলাবে। মাঝখানে ট্যাপ করলে সবসময় বোতাম দেখা যাবে বা লুকাবে।"
            ), 12.5f, palette.textMuted))
            box.addView(tapRow, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) })
        }
        render()
        KDialog(activity)
            .setTitle(t("Scroll & gestures", "স্ক্রল ও জেসচার"))
            .setView(box)
            .setPositiveButton(t("Done", "শেষ")) { _, _ -> onClosed() }
            .setOnCancelListener { onClosed() }
            .show()
    }
}
