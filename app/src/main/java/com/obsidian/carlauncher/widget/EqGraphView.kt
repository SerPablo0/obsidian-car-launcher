package com.obsidian.carlauncher.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.obsidian.carlauncher.Accent
import com.obsidian.carlauncher.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A graphic equalizer drawn as its response curve: one column per band, a thumb on each,
 * and a smooth line through them. Dragging anywhere in a column moves that band, so a finger
 * does not have to land on the thumb in a moving car.
 */
class EqGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Gains in dB, one per band; the view draws them and changes them as they are dragged. */
    var gains: FloatArray = FloatArray(0)
        set(value) {
            field = value
            invalidate()
        }

    /** Band labels under the columns, such as "31" or "1k". */
    var labels: List<String> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    var maxGain = 12f

    /** Drawn dimmed while the equalizer is off; still draggable. */
    var active = true
        set(value) {
            field = value
            invalidate()
        }

    /** While a band is dragged, with its new gain. */
    var onBandChange: ((band: Int, gain: Float) -> Unit)? = null
    /** When a drag ends. */
    var onBandDone: ((band: Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val accent = Accent.color(context)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.track)
        strokeWidth = density
    }
    private val zeroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.text_secondary)
        alpha = 110
        strokeWidth = density
    }
    private val columnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.track)
        strokeWidth = 4 * density
        strokeCap = Paint.Cap.ROUND
    }
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        style = Paint.Style.STROKE
        strokeWidth = 3 * density
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val thumbCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.bg) }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.text_secondary)
        textSize = 14 * density
        textAlign = Paint.Align.CENTER
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.text_primary)
        textSize = 16 * density
        textAlign = Paint.Align.CENTER
    }
    private val scalePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.text_secondary)
        textSize = 12 * density
        textAlign = Paint.Align.RIGHT
    }

    private val curve = Path()
    private val fill = Path()
    private val thumbRadius = 11 * density
    private val scaleWidth = 34 * density
    private val labelHeight = 30 * density
    private val valueHeight = 26 * density

    private var dragging = -1

    private val left get() = paddingLeft + scaleWidth
    private val right get() = width - paddingRight - thumbRadius
    private val top get() = paddingTop + valueHeight
    private val bottom get() = height - paddingBottom - labelHeight

    private fun columnX(band: Int): Float {
        val step = (right - left) / gains.size
        return left + step * (band + 0.5f)
    }

    private fun gainY(gain: Float) = top + (bottom - top) * (maxGain - gain) / (2 * maxGain)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Brightest at the top of the scale, fading to nothing well below the zero line.
        fillPaint.shader = LinearGradient(
            0f, top, 0f, bottom,
            (accent and 0x00FFFFFF) or 0x55000000, accent and 0x00FFFFFF, Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        if (gains.isEmpty()) return
        val alpha = if (active) 255 else 110
        for (db in intArrayOf(12, 6, 0, -6, -12)) {
            if (abs(db) > maxGain) continue
            val y = gainY(db.toFloat())
            canvas.drawLine(left, y, right, y, if (db == 0) zeroPaint else gridPaint)
            canvas.drawText(if (db > 0) "+$db" else "$db", left - 8 * density, y + 4 * density, scalePaint)
        }
        for (band in gains.indices) {
            val x = columnX(band)
            canvas.drawLine(x, top, x, bottom, columnPaint)
            labels.getOrNull(band)?.let { canvas.drawText(it, x, bottom + labelHeight * 0.75f, textPaint) }
        }

        buildCurve()
        fillPaint.alpha = alpha
        curvePaint.alpha = alpha
        thumbPaint.alpha = alpha
        canvas.drawPath(fill, fillPaint)
        canvas.drawPath(curve, curvePaint)

        for (band in gains.indices) {
            val x = columnX(band)
            val y = gainY(gains[band])
            val radius = if (band == dragging) thumbRadius * 1.3f else thumbRadius
            canvas.drawCircle(x, y, radius, thumbPaint)
            canvas.drawCircle(x, y, radius * 0.45f, thumbCorePaint)
        }
        if (dragging >= 0) {
            val gain = gains[dragging]
            val text = (if (gain > 0) "+" else "") + formatDb(gain)
            canvas.drawText(text, columnX(dragging), (gainY(gain) - thumbRadius * 1.8f).coerceAtLeast(valueHeight * 0.8f), valuePaint)
        }
    }

    /** A Catmull-Rom spline through the thumbs, carried flat to both edges. */
    private fun buildCurve() {
        curve.reset()
        fill.reset()
        val xs = FloatArray(gains.size + 2)
        val ys = FloatArray(gains.size + 2)
        xs[0] = left
        ys[0] = gainY(gains.first())
        for (band in gains.indices) {
            xs[band + 1] = columnX(band)
            ys[band + 1] = gainY(gains[band])
        }
        xs[xs.size - 1] = right
        ys[ys.size - 1] = gainY(gains.last())

        curve.moveTo(xs[0], ys[0])
        for (i in 0 until xs.size - 1) {
            val p0 = (i - 1).coerceAtLeast(0)
            val p3 = (i + 2).coerceAtMost(xs.size - 1)
            curve.cubicTo(
                xs[i] + (xs[i + 1] - xs[p0]) / 6, ys[i] + (ys[i + 1] - ys[p0]) / 6,
                xs[i + 1] - (xs[p3] - xs[i]) / 6, ys[i + 1] - (ys[p3] - ys[i]) / 6,
                xs[i + 1], ys[i + 1],
            )
        }
        fill.addPath(curve)
        fill.lineTo(right, bottom)
        fill.lineTo(left, bottom)
        fill.close()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (gains.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // The page scrolls; a drag that starts on the graph belongs to the graph.
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = bandAt(event.x)
                moveTo(event.y)
            }
            MotionEvent.ACTION_MOVE -> if (dragging >= 0) moveTo(event.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging >= 0) {
                val band = dragging
                dragging = -1
                invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                onBandDone?.invoke(band)
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun bandAt(x: Float): Int {
        val step = (right - left) / gains.size
        return ((x - left) / step).toInt().coerceIn(0, gains.size - 1)
    }

    private fun moveTo(y: Float) {
        val band = dragging
        val raw = maxGain - (y - top) / (bottom - top) * 2 * maxGain
        // Half-decibel steps, with a light pull towards 0 dB so flat is easy to find.
        var gain = ((raw * 2).roundToInt() / 2f).coerceIn(-maxGain, maxGain)
        if (abs(gain) <= 0.5f) gain = 0f
        if (gain == gains[band]) return
        if ((gains[band] == 0f) != (gain == 0f)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        gains[band] = gain
        invalidate()
        onBandChange?.invoke(band, gain)
    }

    private fun formatDb(db: Float) = if (db % 1f == 0f) "${db.toInt()} dB" else "$db dB"
}
