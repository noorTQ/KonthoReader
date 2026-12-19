package org.kontho.pdfreader

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** The read-aloud player panel (same look as the PDF reader's) for EPUB/Word and comics. */
class NarrationPanel(
    private val activity: Activity,
    root: FrameLayout,
    private val chapters: Boolean,
    private val onPlayPause: () -> Unit,
    private val onSleep: () -> Unit,
    private val onSkip: () -> Unit,
    private val onStop: () -> Unit,
    private val onRestart: () -> Unit,
    private val onClose: () -> Unit
) {
    private val panel = LinearLayout(activity)
    private val label = TextView(activity)
    private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal)
    private val playButton: TextView

    val isShowing: Boolean get() = panel.visibility == View.VISIBLE

    init {
        val dp = { v: Int -> Ui.dp(activity, v) }
        panel.orientation = LinearLayout.VERTICAL
        panel.gravity = Gravity.CENTER
        panel.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(26).toFloat()
            setColor(Color.argb(218, 25, 32, 29))
            setStroke(dp(1), Color.argb(90, 255, 255, 255))
        }
        panel.setPadding(dp(9), dp(4), dp(9), dp(3))
        panel.elevation = dp(8).toFloat()
        panel.visibility = View.GONE
        label.textSize = 11f
        label.gravity = Gravity.CENTER
        label.setTextColor(Color.WHITE)
        label.maxLines = 1
        label.ellipsize = android.text.TextUtils.TruncateAt.END
        panel.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(20)))
        progress.max = 100
        progress.isIndeterminate = false
        progress.progressTintList = ColorStateList.valueOf(Color.rgb(98, 225, 164))
        progress.progressBackgroundTintList = ColorStateList.valueOf(Color.argb(90, 255, 255, 255))
        panel.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply { bottomMargin = dp(2) })
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        panel.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        fun button(symbol: String, desc: String, action: () -> Unit): TextView = TextView(activity).apply {
            text = symbol
            textSize = 21f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = desc
            setOnClickListener { action() }
            row.addView(this, LinearLayout.LayoutParams(dp(48), dp(40)))
        }
        playButton = button("Ⅱ", "Play or pause reading") { onPlayPause() }
        button("■", "Stop reading") { onStop() }
        button("↻", "Restart current " + if (chapters) "chapter" else "page") { onRestart() }
        button("×", "Close playback controls") { onClose() }
        row.addView(View(activity).apply { setBackgroundColor(Color.argb(70, 255, 255, 255)) },
            LinearLayout.LayoutParams(dp(1), dp(26)).apply { marginStart = dp(4); marginEnd = dp(4) })
        button("☾", "Sleep timer") { onSleep() }.apply { alpha = 0.75f; textSize = 18f }
        button("✂", "Skip book name and page numbers") { onSkip() }.apply { alpha = 0.75f; textSize = 18f }
        root.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = dp(16)
            leftMargin = dp(8)
            rightMargin = dp(8)
        })
    }

    /** [state]: playing → show Ⅱ, paused → ▶, null → hide. */
    fun update(playing: Boolean?, text: String, fraction: Float) {
        if (playing == null) {
            panel.visibility = View.GONE
            return
        }
        panel.visibility = View.VISIBLE
        playButton.text = if (playing) "Ⅱ" else "▶"
        label.text = text
        progress.progress = (fraction.coerceIn(0f, 1f) * 100).toInt()
    }
}
