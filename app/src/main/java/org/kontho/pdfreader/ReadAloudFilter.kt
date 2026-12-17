// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout

object ReadAloudFilter {
    private val numberOnly = Regex(
        "^(?:page|pg\\.?|p\\.?|পৃষ্ঠা|পৃ\\.?)?\\s*[-–—(\\[]?\\s*[0-9০-৯]{1,4}\\s*[-–—)\\]]?\\s*(?:(?:of|/|এর)\\s*[0-9০-৯]{1,4})?$",
        RegexOption.IGNORE_CASE
    )

    fun isPageNumber(segment: String): Boolean = numberOnly.matches(segment.trim())

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE).getBoolean("read_aloud_skip_page_numbers", true)

    fun clean(context: Context, bookKey: String, segments: List<String>): List<String> {
        val numbered = if (enabled(context)) segments.filterNot { isPageNumber(it) } else segments
        return dropSegments(context, bookKey, numbered)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(Ui.PREFS, Context.MODE_PRIVATE)

    fun phrases(context: Context, bookKey: String): List<String> =
        prefs(context).getString("read_aloud_skip_text_$bookKey", "").orEmpty()
            .lines().map { it.trim() }.filter { it.isNotEmpty() }

    fun savePhrases(context: Context, bookKey: String, phrases: List<String>) {
        val value = phrases.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
        prefs(context).edit().apply {
            if (value.isEmpty()) remove("read_aloud_skip_text_$bookKey") else putString("read_aloud_skip_text_$bookKey", value)
        }.apply()
    }

    fun phraseRegexes(phrases: List<String>): List<Regex> = phrases.mapNotNull { phrase ->
        val tokens = phrase.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) null
        else Regex(tokens.joinToString("\\s+") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
    }

    fun keepLine(line: String, regexes: List<Regex>): Boolean {
        if (regexes.isEmpty() || line.isBlank()) return true
        var rest = line
        var matched = false
        for (regex in regexes) {
            if (regex.containsMatchIn(rest)) {
                matched = true
                rest = regex.replace(rest, " ")
            }
        }
        return !matched || rest.any { it.isLetter() }
    }

    fun dropLines(text: String, phrases: List<String>): String {
        val regexes = phraseRegexes(phrases)
        if (regexes.isEmpty()) return text
        return text.lines().filter { keepLine(it, regexes) }.joinToString("\n")
    }

    fun dropSegments(context: Context, bookKey: String, segments: List<String>): List<String> {
        val regexes = phraseRegexes(phrases(context, bookKey))
        return if (regexes.isEmpty()) segments else segments.filter { keepLine(it, regexes) }
    }

    fun showDialog(activity: android.app.Activity, bookKey: String, bookTitle: String, onClosed: () -> Unit) {
        val bn = Ui.isBangla(activity)
        fun t(en: String, bnText: String) = if (bn) bnText else en
        val palette = Ui.palette(activity)
        val shared = prefs(activity)
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        var skipNumbers = shared.getBoolean("read_aloud_skip_page_numbers", true)
        var skipTitle = shared.getBoolean("read_aloud_skip_book_title", true)
        fun toggle(label: String, initial: Boolean, change: (Boolean) -> Unit) {
            var on = initial
            val row = Ui.text(activity, "", 15f, palette.text, bold = true).apply {
                setPadding(Ui.dp(activity, 4), Ui.dp(activity, 10), Ui.dp(activity, 4), Ui.dp(activity, 10))
                isClickable = true
                isFocusable = true
            }
            fun refresh() { row.text = (if (on) "☑  " else "☐  ") + label }
            row.setOnClickListener { on = !on; change(on); refresh() }
            refresh()
            box.addView(row)
        }
        toggle(t("Skip page numbers", "পৃষ্ঠা নম্বর বাদ দিন"), skipNumbers) { skipNumbers = it }
        toggle(t("Skip the book name on every page", "প্রতি পাতায় বইয়ের নাম বাদ দিন"), skipTitle) { skipTitle = it }
        box.addView(
            Ui.text(
                activity,
                t(
                    "Also skip these lines in this book (one per line). A line is skipped only when it is just this text, with or without a page number. Example: a running chapter title.",
                    "এই বইয়ে এই লাইনগুলোও বাদ যাবে (প্রতি লাইনে একটি)। কোনো লাইনে শুধু এই লেখা (সঙ্গে পৃষ্ঠা নম্বর থাকলেও) থাকলে সেটি বাদ যাবে। যেমন: প্রতি পাতার অধ্যায়ের নাম।"
                ),
                13f, palette.textMuted
            ).apply { setPadding(Ui.dp(activity, 4), Ui.dp(activity, 8), Ui.dp(activity, 4), Ui.dp(activity, 6)) }
        )
        val input = EditText(activity).apply {
            setText(phrases(activity, bookKey).joinToString("\n"))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 8
            gravity = Gravity.TOP
            setTextColor(palette.text)
            setHintTextColor(palette.textMuted)
            hint = t("Book name or header text", "বইয়ের নাম বা শিরোনামের লেখা")
        }
        box.addView(input)
        box.addView(
            Ui.text(activity, t("＋ Add the book name", "＋ বইয়ের নাম যোগ করুন"), 14f, palette.accent, bold = true).apply {
                setPadding(Ui.dp(activity, 4), Ui.dp(activity, 12), Ui.dp(activity, 4), Ui.dp(activity, 4))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val existing = input.text.toString().lines().map { it.trim() }
                    if (bookTitle.isNotBlank() && bookTitle !in existing) {
                        val current = input.text.toString().trimEnd()
                        input.setText(if (current.isEmpty()) bookTitle else current + "\n" + bookTitle)
                        input.setSelection(input.text.length)
                    }
                }
            }
        )
        box.addView(
            Ui.text(
                activity,
                t("Changes apply from the next page or chapter that is read.", "পরিবর্তন পরের পাতা বা অধ্যায় থেকে কার্যকর হবে।"),
                12.5f, palette.textMuted
            ).apply { setPadding(Ui.dp(activity, 4), Ui.dp(activity, 10), Ui.dp(activity, 4), 0) }
        )
        KDialog(activity)
            .setTitle(t("Skip while reading aloud", "পড়ার সময় বাদ দিন"))
            .setView(box)
            .setPositiveButton(t("Save", "সংরক্ষণ")) { _, _ ->
                shared.edit()
                    .putBoolean("read_aloud_skip_page_numbers", skipNumbers)
                    .putBoolean("read_aloud_skip_book_title", skipTitle)
                    .apply()
                savePhrases(activity, bookKey, input.text.toString().lines())
                onClosed()
            }
            .setNegativeButton(t("Cancel", "বাতিল")) { _, _ -> onClosed() }
            .setOnCancelListener { onClosed() }
            .show()
    }
}
