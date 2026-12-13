// SPDX-License-Identifier: GPL-3.0-or-later
package org.kontho.pdfreader

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView

class ReaderScrubber(
    private val activity: Activity,
    private val root: FrameLayout,
    private val onDrag: (fraction: Float, finished: Boolean) -> Unit
) {
    val view: TextView
    private var downY = 0f
    private var downAt = 0L
    private var dragging = false

    private fun dp(v: Int) = Ui.dp(activity, v)

    init {
        val slop = ViewConfiguration.get(activity).scaledTouchSlop
        view = TextView(activity).apply {
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            text = "⋮\n1/1"
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(Color.argb(224, 22, 29, 26))
                setStroke(dp(1), Color.argb(80, 255, 255, 255))
            }
            elevation = dp(8).toFloat()
            setPadding(dp(5), dp(5), dp(5), dp(5))
            contentDescription = if (Ui.isBangla(activity)) "টেনে পৃষ্ঠায় যান" else "Drag to scroll through pages"
            visibility = View.GONE
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = event.rawY
                        downAt = event.eventTime
                        dragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!dragging && kotlin.math.abs(event.rawY - downY) > maxOf(slop.toFloat(), dp(9).toFloat()) &&
                            event.eventTime - downAt >= 180L
                        ) {
                            dragging = true
                            v.scaleX = 1.06f
                            v.scaleY = 1.06f
                        }
                        if (dragging) onDrag(fractionAt(event.rawY), false)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            v.scaleX = 1f
                            v.scaleY = 1f
                            onDrag(fractionAt(event.rawY), true)
                        }
                        dragging = false
                        true
                    }
                    else -> true
                }
            }
        }
        root.addView(view, FrameLayout.LayoutParams(dp(58), dp(62), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(5)
        })
    }

    private fun fractionAt(rawY: Float): Float {
        val location = IntArray(2)
        root.getLocationOnScreen(location)
        val top = dp(58)
        val bottom = (root.height - dp(78)).coerceAtLeast(top + dp(1))
        return ((rawY - location[1] - top) / (bottom - top).toFloat()).coerceIn(0f, 1f)
    }

    fun setLabel(page: Int, total: Int) {
        view.text = "⋮\n${page.coerceAtLeast(1)}/${total.coerceAtLeast(1)}"
    }
}
