// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.app.Dialog
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.widget.LinearLayout

object CommentsUi {
    class Item(val head: String, val quote: String, val text: String, val go: () -> Unit)

    private fun tr(context: Context, en: String, bn: String) = if (Ui.isBangla(context)) bn else en

    fun showEmpty(context: Context, onClosed: () -> Unit) {
        KDialog(context)
            .setTitle(tr(context, "Comments", "মন্তব্য"))
            .setMessage(tr(context, "This book has no comments in it.", "এই বইয়ে কোনো মন্তব্য নেই।"))
            .setPositiveButton(tr(context, "OK", "ঠিক আছে")) { _, _ -> onClosed() }
            .setOnCancelListener { onClosed() }
            .show()
    }

    fun show(context: Context, items: List<Item>, focus: Item? = null, onClosed: () -> Unit) {
        val palette = Ui.palette(context)
        fun dp(v: Int) = Ui.dp(context, v)
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var dialog: Dialog? = null
        var focusRow: LinearLayout? = null
        items.forEach { item ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = if (item === focus) {
                    Ui.rippleShape(palette.accentSoft, dp(14).toFloat(), palette.ripple, palette.accent, dp(1))
                } else {
                    Ui.rippleShape(palette.surfaceAlt, dp(14).toFloat(), palette.ripple)
                }
                isClickable = true
                isFocusable = true
            }
            if (item === focus) focusRow = row
            row.addView(Ui.text(context, item.head, 13f, palette.accent, bold = true))
            if (item.quote.isNotEmpty()) {
                row.addView(
                    Ui.text(context, "“${item.quote}”", 14f, palette.text).apply {
                        maxLines = 3
                        ellipsize = TextUtils.TruncateAt.END
                        setLineSpacing(0f, 1.1f)
                    },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }
                )
            }
            if (item.text.isNotEmpty()) {
                row.addView(
                    Ui.text(context, item.text, 15f, palette.text, bold = true).apply {
                        maxLines = 4
                        ellipsize = TextUtils.TruncateAt.END
                        setLineSpacing(0f, 1.1f)
                    },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) }
                )
            }
            val open = Ui.text(context, tr(context, "Open", "খুলুন"), 13.5f, palette.onAccent, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(8), dp(18), dp(8))
                background = Ui.rippleShape(palette.accent, dp(14).toFloat(), 0x33FFFFFF)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog?.dismiss()
                    showDetail(context, items, item, onClosed)
                }
            }
            row.addView(open, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.END
                topMargin = dp(8)
            })
            row.setOnClickListener {
                dialog?.dismiss()
                item.go()
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        dialog = KDialog(context)
            .setTitle(tr(context, "Comments (${items.size})", "মন্তব্য (${items.size})"))
            .setView(list)
            .setNegativeButton(tr(context, "Close", "বন্ধ")) { _, _ -> onClosed() }
            .setOnCancelListener { onClosed() }
            .show()
        focusRow?.let { target ->
            target.post {
                var y = 0
                var node: android.view.View = target
                var scroller: android.widget.ScrollView? = null
                while (true) {
                    y += node.top
                    val parent = node.parent as? android.view.View ?: break
                    if (parent is android.widget.ScrollView) { scroller = parent; break }
                    node = parent
                }
                scroller?.scrollTo(0, (y - dp(12)).coerceAtLeast(0))
            }
        }
    }

    fun showDetail(context: Context, items: List<Item>, item: Item, onClosed: () -> Unit) {
        val palette = Ui.palette(context)
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (item.quote.isNotEmpty()) {
            box.addView(
                Ui.text(context, "“${item.quote}”", 14.5f, palette.text).apply {
                    setLineSpacing(0f, 1.15f)
                    setTextIsSelectable(true)
                },
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(context, 12) }
            )
        }
        box.addView(
            Ui.text(context, item.text.ifEmpty { tr(context, "(no note)", "(কোনো নোট নেই)") }, 16f, palette.text, bold = true).apply {
                setLineSpacing(0f, 1.2f)
                setTextIsSelectable(true)
            }
        )
        KDialog(context)
            .setTitle(item.head)
            .setView(box)
            .setPositiveButton(tr(context, "Go to place", "জায়গায় যান")) { _, _ -> item.go() }
            .setNegativeButton(tr(context, "Back", "ফিরে যান")) { _, _ -> show(context, items, item, onClosed) }
            .setOnCancelListener { show(context, items, item, onClosed) }
            .show()
    }
}
