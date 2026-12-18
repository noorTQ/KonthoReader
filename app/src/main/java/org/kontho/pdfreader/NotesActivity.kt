// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class NotesActivity : ComponentActivity() {
    private val palette by lazy { Ui.palette(this) }
    private val selected = LinkedHashSet<String>()
    private var bookKey: String? = null
    private var bookTitle: String? = null
    private lateinit var title: TextView
    private lateinit var actionRow: LinearLayout
    private lateinit var columns: LinearLayout
    private lateinit var leftColumn: LinearLayout
    private lateinit var rightColumn: LinearLayout
    private lateinit var empty: TextView
    private var notes: List<Note> = emptyList()
    private var names: Map<String, String> = emptyMap()

    private fun tr(en: String, bn: String) = if (Ui.isBangla(this)) bn else en
    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.edgeToEdge(window)
        Ui.applySystemBars(window, palette, palette.background)
        bookKey = intent.getStringExtra(EXTRA_KEY)
        bookTitle = intent.getStringExtra(EXTRA_TITLE)
        names = intent.getStringArrayExtra(EXTRA_NAMES)?.associate {
            it.substringBefore('\u0001') to it.substringAfter('\u0001')
        }.orEmpty()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        bar.addView(Ui.iconButton(this, palette, R.drawable.ic_back, tr("Back", "পেছনে")) { finish() },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        title = Ui.text(this, "", 20f, palette.text, bold = true).apply { setPadding(dp(8), 0, dp(8), 0); maxLines = 1 }
        bar.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(actionRow)
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))

        empty = Ui.text(this, "", 15f, palette.textMuted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(60), dp(24), dp(24))
        }
        leftColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rightColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        columns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(4), dp(8), dp(16))
            addView(leftColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rightColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(empty)
        body.addView(columns)
        root.addView(ScrollView(this).apply { addView(body) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onBackPressed() {
        if (selected.isNotEmpty()) {
            selected.clear()
            render()
        } else super.onBackPressed()
    }

    private fun reload() {
        notes = bookKey?.let { Notes.forBook(this, it) } ?: Notes.all(this)
        selected.retainAll(notes.map { it.id }.toSet())
        render()
    }

    private fun bookName(note: Note): String =
        names[note.bookKey] ?: note.book.ifBlank { bookTitle ?: tr("Unknown book", "অজানা বই") }

    private fun render() {
        leftColumn.removeAllViews()
        rightColumn.removeAllViews()
        actionRow.removeAllViews()
        title.text = when {
            selected.isNotEmpty() -> tr("${selected.size} selected", "${selected.size}টি বাছাই")
            bookTitle != null -> tr("Notes · $bookTitle", "নোট · $bookTitle")
            else -> tr("Notes", "নোট")
        }
        empty.visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE
        empty.text = tr(
            "No notes yet. Long-press text while reading and choose Add to note.",
            "এখনও কোনো নোট নেই। পড়ার সময় লেখা চেপে ধরে “নোটে যোগ করুন” বেছে নিন।"
        )
        if (selected.isNotEmpty()) {
            if (selected.size == 1) addAction(tr("Edit", "সম্পাদনা")) { notes.firstOrNull { it.id in selected }?.let { edit(it) } }
            addAction(tr("Copy", "কপি")) { copySelected() }
            addAction(tr("Share", "শেয়ার")) { shareSelected() }
            addAction(tr("Delete", "মুছুন")) { deleteSelected() }
            addAction(tr("All", "সব")) { selected.addAll(notes.map { it.id }); render() }
        }
        var leftHeight = 0
        var rightHeight = 0
        notes.forEach { note ->
            val weight = 60 + note.text.length.coerceAtMost(400)
            val card = card(note)
            if (leftHeight <= rightHeight) {
                leftColumn.addView(card); leftHeight += weight
            } else {
                rightColumn.addView(card); rightHeight += weight
            }
        }
    }

    private fun addAction(label: String, click: () -> Unit) {
        actionRow.addView(Ui.text(this, label, 13.5f, palette.accent, bold = true).apply {
            setPadding(dp(10), dp(10), dp(10), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { click() }
        })
    }

    private fun card(note: Note): View {
        val isSelected = note.id in selected
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = Ui.shape(
                if (isSelected) palette.accentSoft else palette.surfaceAlt, dp(14).toFloat(),
                if (isSelected) palette.accent else palette.outline, dp(if (isSelected) 2 else 1)
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (selected.isNotEmpty()) toggle(note) else edit(note)
            }
            setOnLongClickListener { toggle(note); true }
        }
        card.addView(Ui.text(this, note.text, 14f, palette.text).apply { maxLines = 12; ellipsize = android.text.TextUtils.TruncateAt.END })
        card.addView(Ui.text(this, bookName(note), 12f, palette.accent, bold = true).apply {
            maxLines = 2
            setPadding(0, dp(8), 0, 0)
        })
        card.addView(Ui.text(
            this,
            DateUtils.formatDateTime(this, note.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH),
            11.5f, palette.textMuted
        ))
        card.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        return card
    }

    private fun toggle(note: Note) {
        if (!selected.add(note.id)) selected.remove(note.id)
        render()
    }

    private fun selectedNotes() = notes.filter { it.id in selected }

    private fun joined() = selectedNotes().joinToString("\n\n") { it.text }

    private fun copySelected() {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notes", joined()))
        Toast.makeText(this, tr("Copied.", "কপি হয়েছে।"), Toast.LENGTH_SHORT).show()
        selected.clear()
        render()
    }

    private fun shareSelected() {
        val text = selectedNotes().joinToString("\n\n") { "${it.text}\n— ${bookName(it)}" }
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), tr("Share notes", "নোট শেয়ার")
        ))
    }

    private fun deleteSelected() {
        val ids = selected.toSet()
        KDialog(this)
            .setTitle(tr("Delete ${ids.size} note(s)?", "${ids.size}টি নোট মুছবেন?"))
            .setPositiveButton(tr("Delete", "মুছুন")) { _, _ ->
                Notes.remove(this, ids)
                selected.clear()
                reload()
            }
            .setNegativeButton(tr("Cancel", "বাতিল"), null)
            .show()
    }

    private fun edit(note: Note) {
        val input = EditText(this).apply {
            setText(note.text)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = Gravity.TOP
            setTextColor(palette.text)
        }
        KDialog(this)
            .setTitle(bookName(note))
            .setView(input)
            .setPositiveButton(tr("Save", "সংরক্ষণ")) { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotEmpty()) Notes.update(this, note.id, value)
                selected.clear()
                reload()
            }
            .setNegativeButton(tr("Cancel", "বাতিল"), null)
            .show()
    }

    companion object {
        const val EXTRA_KEY = "notes_book_key"
        const val EXTRA_TITLE = "notes_book_title"
        const val EXTRA_NAMES = "notes_names"
    }
}
