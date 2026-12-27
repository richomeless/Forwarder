package com.richomeless.forwarder

import android.animation.ValueAnimator
import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.TextView

/** The status line: a green dot that breathes while forwarding, a steady red one when off. */
class StatusText(context: Context) : TextView(context) {
    private var on = false
    private var pulse: ValueAnimator? = null

    fun show(value: Boolean) {
        on = value
        pulse?.cancel()
        pulse = null
        paintDot(1f)
        if (on) pulse = ValueAnimator.ofFloat(1f, 0.3f).apply {
            duration = 1100
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { paintDot(it.animatedValue as Float) }
            start()
        }
    }

    private fun paintDot(level: Float) {
        val base = if (on) 0x34C759 else 0xE5484D
        val line = SpannableString("●  Forwarding is ${if (on) "on" else "off"}")
        line.setSpan(
            ForegroundColorSpan(((255 * level).toInt() shl 24) or base),
            0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        text = line
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pulse?.let { if (!it.isStarted) it.start() }
    }

    override fun onDetachedFromWindow() {
        pulse?.cancel()
        super.onDetachedFromWindow()
    }
}
