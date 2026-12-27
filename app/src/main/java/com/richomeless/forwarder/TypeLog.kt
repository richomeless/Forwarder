package com.richomeless.forwarder

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos

/** The activity log: new lines are typed out, oldest first, behind a soft cursor. */
class TypeLog(context: Context, private val accent: Int) : TextView(context) {
    private var shown = listOf<String>()
    private val queue = ArrayDeque<String>()
    private var current: String? = null
    private var typed = 0f
    private var last = 0L
    private var rest = 0L
    private var primed = false
    private var running = false
    private val area = Rect()

    private var shownHeight = 0
    private var goal = -1
    private var growth: ValueAnimator? = null

    /** [lines] is newest first. */
    fun feed(lines: List<String>) {
        if (!primed) {
            primed = true
            shown = lines
            text = lines.joinToString("\n").ifEmpty { "Nothing yet" }
            return
        }
        val known = queue.reversed() + listOfNotNull(current) + shown
        var fresh = 0
        while (fresh < lines.size && !lines.drop(fresh).zip(known).all { it.first == it.second }) fresh++
        if (fresh == 0) return
        lines.take(fresh).reversed().forEach { queue.addLast(it) }
        if (!running) {
            running = true
            last = SystemClock.uptimeMillis()
            postOnAnimation(tick)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val step = (now - last) / 24f
            last = now
            // Wait until the log is on screen, so the typing is actually seen.
            if (!getGlobalVisibleRect(area)) {
                postDelayed(this, 200)
                return
            }
            if (current == null && queue.isNotEmpty()) {
                current = queue.removeFirst()
                typed = 0f
            }
            val line = current
            if (line != null) {
                typed += step
                // A few extra steps let the last letters finish fading in.
                if (typed >= line.length + 4) {
                    shown = (listOf(line) + shown).take(20)
                    current = null
                    rest = now
                }
            }
            val busy = current != null || queue.isNotEmpty()
            val idle = !busy && now - rest > 2000
            render(now, !idle)
            if (idle) running = false else postOnAnimation(this)
        }
    }

    private fun render(now: Long, cursor: Boolean) {
        val out = SpannableStringBuilder()
        val line = current
        if (line != null) {
            val n = typed.toInt().coerceAtMost(line.length)
            out.append(line, 0, n)
            // The newest letters are still fading in.
            for (i in maxOf(0, n - 4) until n) tint(out, i, currentTextColor, (typed - i) / 4f)
        } else if (shown.isNotEmpty()) {
            out.append(shown.first())
        }
        if (cursor) {
            out.append("▍")
            val wave = if (line != null) 1f else (0.5 + 0.5 * cos((now - rest) / 450.0 * PI)).toFloat()
            tint(out, out.length - 1, accent, wave)
        }
        for (old in if (line != null) shown.take(19) else shown.drop(1)) out.append("\n").append(old)
        text = out
    }

    private fun tint(s: SpannableStringBuilder, at: Int, color: Int, level: Float) {
        val alpha = (255 * level.coerceIn(0f, 1f)).toInt()
        s.setSpan(
            ForegroundColorSpan((color and 0x00FFFFFF) or (alpha shl 24)),
            at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }

    // Grow smoothly when a line is added, so the buttons below glide.
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, heightSpec)
        val target = measuredHeight
        if (goal < 0 || !isLaidOut) {
            goal = target
            shownHeight = target
        } else if (target != goal) {
            goal = target
            growth?.cancel()
            val next = ValueAnimator.ofInt(shownHeight, target).apply {
                duration = 220
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    shownHeight = it.animatedValue as Int
                    requestLayout()
                }
            }
            growth = next
            post { if (growth === next) next.start() }
        }
        setMeasuredDimension(measuredWidth, shownHeight)
    }
}
