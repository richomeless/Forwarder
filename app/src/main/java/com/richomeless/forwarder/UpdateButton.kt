package com.richomeless.forwarder

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** The update button, drawn by hand so each stage has its own animation. */
class UpdateButton(
    context: Context,
    private val fill: Int,
    private val onFill: Int,
    private val accent: Int,
    private val onAccent: Int
) : View(context) {
    private var stage = Stage.IDLE
    private var label = ""
    private var target = 0f
    private var shown = 0f
    private var since = 0L
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val clip = Path()

    init {
        isClickable = true
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            Updater.tap(context)
        }
        Updater.attach(this)
    }

    fun show(s: Stage, t: String, p: Float) {
        if (s != stage) {
            since = SystemClock.uptimeMillis()
            if (s == Stage.CURRENT || s == Stage.AVAILABLE) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (s == Stage.DOWNLOADING) shown = 0f
        }
        stage = s
        label = t
        target = p
        contentDescription = t
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = if (e.action == MotionEvent.ACTION_DOWN) 0.96f else 1f
        if (e.action != MotionEvent.ACTION_MOVE) animate().scaleX(s).scaleY(s).setDuration(120).start()
        return super.onTouchEvent(e)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val t = (SystemClock.uptimeMillis() - since) / 1000f
        val hot = stage == Stage.AVAILABLE
        val fg = if (hot) onAccent else onFill
        canvas.save()
        if (stage == Stage.ERROR && t < 0.6f) canvas.translate(sin(t * 40) * 10 * d * (1 - t / 0.6f), 0f)

        box.set(0f, 0f, w, h)
        clip.reset()
        clip.addRoundRect(box, h / 2, h / 2, Path.Direction.CW)
        canvas.clipPath(clip)
        paint.style = Paint.Style.FILL
        paint.color = if (hot) accent else fill
        canvas.drawRect(box, paint)

        shown += (target - shown) * 0.15f
        if (stage == Stage.DOWNLOADING) {
            paint.color = accent
            paint.alpha = 110
            canvas.drawRect(0f, 0f, w * shown, h, paint)
        }
        // A light sweep while an update is waiting.
        if (hot) {
            val x = (t % 1.6f) / 1.6f * (w + 2 * h) - h
            paint.color = 0x55FFFFFF
            canvas.save()
            canvas.skew(-0.4f, 0f)
            canvas.drawRect(x, 0f, x + h * 0.7f, h, paint)
            canvas.restore()
        }

        paint.color = fg
        paint.textSize = 16 * resources.displayMetrics.scaledDensity
        paint.textAlign = Paint.Align.LEFT
        val icon = if (stage == Stage.IDLE) 0f else 30 * d
        val x = (w - paint.measureText(label) - icon) / 2
        val rise = 1 - exp(-t * 12)
        paint.alpha = (255 * rise).toInt()
        canvas.drawText(label, x + icon, h / 2 - (paint.ascent() + paint.descent()) / 2 + 8 * d * (1 - rise), paint)
        paint.alpha = 255

        val cx = x + 10 * d
        val cy = h / 2
        val r = 9 * d
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * d
        paint.strokeCap = Paint.Cap.ROUND
        box.set(cx - r, cy - r, cx + r, cy + r)
        when (stage) {
            Stage.CHECKING, Stage.INSTALLING ->
                canvas.drawArc(box, t * 360, 90 + 160 * (0.5f + 0.5f * sin(t * 5)), false, paint)
            Stage.AVAILABLE, Stage.DOWNLOADING -> {
                val y = cy + sin(t * 6) * 3 * d
                canvas.drawLine(cx, y - r * 0.8f, cx, y + r * 0.7f, paint)
                canvas.drawLine(cx - r * 0.6f, y + r * 0.1f, cx, y + r * 0.7f, paint)
                canvas.drawLine(cx + r * 0.6f, y + r * 0.1f, cx, y + r * 0.7f, paint)
            }
            Stage.CURRENT -> {
                val a = (t / 0.25f).coerceIn(0f, 1f)
                val b = ((t - 0.25f) / 0.3f).coerceIn(0f, 1f)
                canvas.drawLine(cx - r * 0.8f, cy, cx - r * (0.8f - 0.55f * a), cy + r * 0.55f * a, paint)
                if (b > 0) canvas.drawLine(
                    cx - r * 0.25f, cy + r * 0.55f, cx + r * (-0.25f + 1.1f * b), cy + r * (0.55f - 1.15f * b), paint
                )
                // Burst around the tick.
                if (t in 0.4f..1.2f) {
                    val k = (t - 0.4f) / 0.8f
                    paint.alpha = (255 * (1 - k)).toInt()
                    for (i in 0 until 8) {
                        val g = i * PI.toFloat() / 4
                        val from = r * (1.2f + k * 1.6f)
                        val to = from + 5 * d * (1 - k)
                        canvas.drawLine(cx + cos(g) * from, cy + sin(g) * from, cx + cos(g) * to, cy + sin(g) * to, paint)
                    }
                }
            }
            Stage.ERROR -> {
                canvas.drawLine(cx - r * 0.6f, cy - r * 0.6f, cx + r * 0.6f, cy + r * 0.6f, paint)
                canvas.drawLine(cx + r * 0.6f, cy - r * 0.6f, cx - r * 0.6f, cy + r * 0.6f, paint)
            }
            Stage.IDLE -> Unit
        }
        canvas.restore()

        val moving = when (stage) {
            Stage.CHECKING, Stage.AVAILABLE, Stage.DOWNLOADING, Stage.INSTALLING -> true
            Stage.CURRENT -> t < 1.3f
            else -> t < 0.7f
        }
        if (moving) postInvalidateOnAnimation()
    }
}
