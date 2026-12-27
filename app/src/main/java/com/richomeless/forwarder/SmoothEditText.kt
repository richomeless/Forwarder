package com.richomeless.forwarder

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.text.Editable
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.text.method.TransformationMethod
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import android.view.View
import android.view.autofill.AutofillValue
import android.widget.EditText
import kotlin.math.PI
import kotlin.math.cos

/** A text field whose cursor and characters fade instead of popping. */
class SmoothEditText(context: Context, private val allowAutofill: Boolean, private val accent: Int) :
    EditText(context) {

    private class Fade : CharacterStyle(), UpdateAppearance {
        var level = 0f
        override fun updateDrawState(tp: TextPaint) {
            tp.alpha = (tp.alpha * level).toInt()
        }
    }

    private class Ghost(val c: String, val x: Float, val y: Float, val born: Long)

    /** Password dots that keep the fade spans. */
    private class Dots(private val src: Spanned) : Spanned by src {
        override fun get(index: Int) = '•'
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = "•".repeat(endIndex - startIndex)
        override fun toString() = "•".repeat(length)
    }

    private val ghosts = ArrayList<Ghost>()
    private var old = ""
    private var oldSpots = listOf<Pair<Float, Float>>()
    private var secret = false
    private var cursorSince = 0L
    private var focusSince = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density

    init {
        textCursorDrawable = ColorDrawable(0)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                old = s.substring(start, start + count)
                val l = layout
                oldSpots = if (l == null || count > 40) emptyList() else (start until start + count).map {
                    val i = it.coerceAtMost(l.text.length)
                    l.getPrimaryHorizontal(i) to l.getLineBaseline(l.getLineForOffset(i)).toFloat()
                }
            }

            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                cursorSince = SystemClock.uptimeMillis()
                if (!hasFocus()) return
                // Keyboards rewrite the whole word: only animate what really changed.
                val new = s.substring(start, start + count)
                val head = old.commonPrefixWith(new).length
                val tail = old.substring(head).commonSuffixWith(new.substring(head)).length
                for (i in head until old.length - tail) {
                    val spot = oldSpots.getOrNull(i) ?: continue
                    ghosts.add(Ghost(if (secret) "•" else old[i].toString(), spot.first, spot.second, cursorSince))
                }
                if (count - tail > head) fadeIn(start + head, start + count - tail)
                invalidate()
            }

            override fun afterTextChanged(s: Editable) {}
        })
    }

    fun hideAsPassword() {
        secret = true
        transformationMethod = object : TransformationMethod {
            override fun getTransformation(source: CharSequence, view: View): CharSequence =
                if (source is Spanned) Dots(source) else "•".repeat(source.length)

            override fun onFocusChanged(v: View, s: CharSequence, f: Boolean, dir: Int, r: Rect?) {}
        }
    }

    private fun fadeIn(from: Int, to: Int) {
        val span = Fade()
        editableText.setSpan(span, from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200
            addUpdateListener {
                val t = editableText
                val a = t.getSpanStart(span)
                if (a < 0) return@addUpdateListener
                span.level = it.animatedValue as Float
                if (span.level >= 1f) t.removeSpan(span)
                else t.setSpan(span, a, t.getSpanEnd(span), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            start()
        }
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        cursorSince = SystemClock.uptimeMillis()
        focusSince = cursorSince
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val left = totalPaddingLeft.toFloat()
        val top = totalPaddingTop.toFloat()

        ghosts.removeAll { now - it.born >= 200 }
        paint.textSize = textSize
        paint.typeface = typeface
        for (g in ghosts) {
            val k = (now - g.born) / 200f
            paint.color = currentTextColor
            paint.alpha = (255 * (1 - k)).toInt()
            canvas.drawText(g.c, left + g.x, top + g.y - 6 * d * k, paint)
        }

        paint.color = accent
        val l = layout
        if (isFocused && l != null && selectionStart >= 0 && selectionStart == selectionEnd) {
            val pos = selectionStart.coerceAtMost(l.text.length)
            val line = l.getLineForOffset(pos)
            val x = left + l.getPrimaryHorizontal(pos)
            val wave = 0.5 + 0.5 * cos((now - cursorSince) / 550.0 * PI)
            paint.alpha = (255 * wave).toInt()
            canvas.drawRoundRect(
                x - d, top + l.getLineTop(line), x + d, top + l.getLineBottom(line), d, d, paint
            )
        }

        // The underline grows from the middle when the field gets focus.
        val grow = ((now - focusSince) / 250f).coerceIn(0f, 1f)
        val amount = if (isFocused) grow else 1 - grow
        if (amount > 0f) {
            paint.alpha = 255
            val mid = scrollX + width / 2f
            val half = (width / 2f - 4 * d) * amount
            val y = (scrollY + height).toFloat()
            canvas.drawRect(mid - half, y - 9 * d, mid + half, y - 7 * d, paint)
        }
        if (isFocused || ghosts.isNotEmpty() || grow < 1f) postInvalidateOnAnimation()
    }

    // importantForAutofill is only a hint that services ignore; these two really block it.
    override fun getAutofillType() = if (allowAutofill) super.getAutofillType() else View.AUTOFILL_TYPE_NONE

    override fun autofill(value: AutofillValue) {
        if (allowAutofill) super.autofill(value)
    }
}
