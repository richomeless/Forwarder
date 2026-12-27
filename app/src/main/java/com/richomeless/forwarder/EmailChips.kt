package com.richomeless.forwarder

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView

/** One SIM's recipients as Material You chips plus an input line. */
class EmailChips(
    context: Context,
    private val key: String,
    cText: Int,
    cSub: Int,
    private val fill: Int,
    private val onFill: Int,
    accent: Int
) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val title = TextView(context)
    private val flow = Flow(context)
    private val input = SmoothEditText(context, false, accent)

    fun showField(show: Boolean) {
        val next = if (show) View.VISIBLE else View.GONE
        if (next == visibility) return
        visibility = next
        if (show) {
            alpha = 0f
            translationY = -dp(12).toFloat()
            animate().alpha(1f).translationY(0f).setDuration(300).start()
        }
    }

    var hint: CharSequence
        get() = title.text
        set(v) { title.text = v }

    /** Chips plus whatever is still being typed, one address per line. */
    val text: String
        get() = (chips() + input.text.toString().trim()).filter { it.isNotEmpty() }.joinToString("\n")

    init {
        orientation = VERTICAL
        title.textSize = 13f
        title.setTextColor(cSub)
        addView(title, LayoutParams(-1, -2).apply { topMargin = dp(12) })
        addView(flow, LayoutParams(-1, -2))
        input.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            imeOptions = EditorInfo.IME_ACTION_DONE
            this.hint = "Type an email, press Enter"
            textSize = 15f
            setTextColor(cText)
            setHintTextColor(cSub)
            setOnEditorActionListener { _, _, e ->
                if (e == null || e.action == KeyEvent.ACTION_DOWN) commit()
                true
            }
            setOnFocusChangeListener { _, focused ->
                if (!focused && Mail.recipients(input.text.toString()) != null) commit()
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable) {
                    if (s.any { it == ' ' || it == ',' || it == ';' || it == '\n' }) post { commit() }
                }
            })
        }
        addView(input, LayoutParams(-1, -2))
        Mail.recipients(Forward.prefs(context).getString(key, "")!!)?.forEach { add(it) }
    }

    private fun chips() = (0 until flow.childCount).mapNotNull { flow.getChildAt(it).tag as? String }

    private fun store() {
        Forward.prefs(context).edit().putString(key, chips().joinToString("\n")).apply()
    }

    private fun commit() {
        val typed = input.text.toString()
        if (typed.isBlank()) return
        val list = Mail.recipients(typed)
        if (list == null) {
            ObjectAnimator.ofFloat(input, "translationX", 0f, dp(12).toFloat(), -dp(12).toFloat(), dp(6).toFloat(), 0f)
                .setDuration(350).start()
            return
        }
        list.filter { it !in chips() }.forEach { add(it) }
        input.setText("")
        store()
    }

    private fun add(email: String) {
        val chip = LinearLayout(context).apply {
            tag = email
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(4), 0)
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(fill) }
        }
        chip.addView(TextView(context).apply {
            this.text = email
            textSize = 14f
            setTextColor(onFill)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MIDDLE
            maxWidth = resources.displayMetrics.widthPixels - dp(150)
        })
        chip.addView(TextView(context).apply {
            this.text = "✕"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(onFill)
            contentDescription = "Remove $email"
            setOnClickListener {
                chip.tag = null
                store()
                chip.animate().scaleX(0f).scaleY(0f).alpha(0f).setDuration(180)
                    .withEndAction { flow.removeView(chip) }.start()
            }
        }, LayoutParams(dp(36), dp(36)))
        flow.addView(chip)
        chip.scaleX = 0.5f
        chip.scaleY = 0.5f
        chip.alpha = 0f
        chip.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(320)
            .setInterpolator(OvershootInterpolator(2.5f)).start()
    }

    /** Places chips side by side and wraps to new rows. */
    private class Flow(context: Context) : ViewGroup(context) {
        private val gap = (8 * resources.displayMetrics.density).toInt()

        private var shownHeight = 0
        private var goal = -1
        private var growth: ValueAnimator? = null

        private fun arrange(width: Int, place: Boolean): Int {
            var x = 0
            var y = gap
            var row = 0
            for (i in 0 until childCount) {
                val c: View = getChildAt(i)
                if (x > 0 && x + c.measuredWidth > width) {
                    x = 0
                    y += row + gap
                    row = 0
                }
                if (place) {
                    // Slide chips that move instead of jumping.
                    if (c.isLaidOut && (c.left != x || c.top != y)) {
                        c.translationX += (c.left - x).toFloat()
                        c.translationY += (c.top - y).toFloat()
                        c.animate().translationX(0f).translationY(0f).setDuration(260).start()
                    }
                    c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
                }
                x += c.measuredWidth + gap
                row = maxOf(row, c.measuredHeight)
            }
            return if (childCount == 0) 0 else y + row
        }

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val width = MeasureSpec.getSize(widthSpec)
            val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            for (i in 0 until childCount) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), free)
            }
            val target = arrange(width, false)
            if (goal < 0 || !isLaidOut) {
                growth?.cancel()
                goal = target
                shownHeight = target
            } else if (target != goal) {
                // Grow or shrink smoothly so everything below glides.
                goal = target
                growth?.cancel()
                val next = ValueAnimator.ofInt(shownHeight, target).apply {
                    duration = 260
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        shownHeight = it.animatedValue as Int
                        requestLayout()
                    }
                }
                growth = next
                post { if (growth === next) next.start() }
            }
            setMeasuredDimension(width, shownHeight)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            arrange(r - l, true)
        }
    }
}
