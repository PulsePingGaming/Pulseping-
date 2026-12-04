package lk.pulseping

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator

class PulseCoreView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val density = resources.displayMetrics.density
    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create(
            "sans-serif-condensed",
            android.graphics.Typeface.BOLD
        )
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            20f,
            resources.displayMetrics
        )
    }
    private val waveform = Path()
    private var isActive = false
    private var isPingLow = false
    private var phase = 0f
    private var animator: ValueAnimator? = null

    init {
        contentDescription = "Start network monitoring"
        isClickable = true
        isFocusable = true
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setPulseState(active: Boolean, pingLow: Boolean) {
        if (isActive == active && isPingLow == pingLow) return
        isActive = active
        isPingLow = pingLow
        contentDescription = if (active) "Stop network monitoring" else "Start network monitoring"
        restartAnimation()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        restartAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centerX = width / 2f
        val centerY = height / 2f
        val color = when {
            !isActive -> COLOR_CRIMSON
            isPingLow -> COLOR_EMERALD
            else -> COLOR_HYPER_CRIMSON
        }
        val radius = (minOf(width, height) / 2f) - borderPaint.strokeWidth / 2f

        circlePaint.color = if (isActive && isPingLow) COLOR_ACTIVE_BACKGROUND else COLOR_IDLE_BACKGROUND
        canvas.drawCircle(centerX, centerY, radius, circlePaint)
        borderPaint.color = color
        canvas.drawCircle(centerX, centerY, radius, borderPaint)

        val left = centerX - 56f * density
        val right = centerX + 56f * density
        val baseline = centerY - 12f * density
        val cycleWidth = 72f * density
        val offset = phase * cycleWidth
        waveform.reset()
        var x = left
        while (x <= right) {
            val y = baseline + waveformAt((x + offset) / cycleWidth) * 17f * density
            if (x == left) waveform.moveTo(x, y) else waveform.lineTo(x, y)
            x += 2f * density
        }
        wavePaint.color = if (isActive) color else Color.WHITE
        wavePaint.alpha = 55
        wavePaint.shader = null
        canvas.drawPath(waveform, wavePaint)

        val dotX = left + phase * (right - left)
        val trailStart = maxOf(left, dotX - 70f * density)
        val trail = Path()
        x = trailStart
        while (x <= dotX) {
            val y = baseline + waveformAt((x + offset) / cycleWidth) * 17f * density
            if (x == trailStart) trail.moveTo(x, y) else trail.lineTo(x, y)
            x += 2f * density
        }
        val shader = LinearGradient(
            trailStart,
            baseline,
            dotX.coerceAtLeast(trailStart + 1f),
            baseline,
            if (isActive) {
                Color.argb(20, Color.red(color), Color.green(color), Color.blue(color))
            } else {
                Color.argb(20, Color.red(Color.WHITE), Color.green(Color.WHITE), Color.blue(Color.WHITE))
            },
            color,
            Shader.TileMode.CLAMP
        )
        wavePaint.shader = shader
        wavePaint.color = color
        wavePaint.alpha = 255
        wavePaint.setShadowLayer(7f * density, 0f, 0f, color)
        canvas.drawPath(trail, wavePaint)
        wavePaint.clearShadowLayer()
        wavePaint.shader = null

        val dotY = baseline + waveformAt((dotX + offset) / cycleWidth) * 17f * density
        dotPaint.color = color
        dotPaint.setShadowLayer(9f * density, 0f, 0f, color)
        canvas.drawCircle(dotX, dotY, 3.2f * density, dotPaint)
        dotPaint.clearShadowLayer()
        canvas.drawCircle(dotX, dotY, 1.8f * density, dotPaint)

        textPaint.color = Color.WHITE
        canvas.drawText(if (isActive) "STOP" else "START", centerX, centerY + 48f * density, textPaint)
    }

    private fun waveformAt(position: Float): Float {
        val normalized = position - kotlin.math.floor(position)
        val points = ECG_POINTS
        for (index in 0 until points.size - 3 step 2) {
            val startX = points[index]
            val endX = points[index + 2]
            if (normalized <= endX) {
                val progress = (normalized - startX) / (endX - startX)
                return points[index + 1] + (points[index + 3] - points[index + 1]) * progress
            }
        }
        return 0f
    }

    private fun restartAnimation() {
        animator?.cancel()
        if (!isAttachedToWindow) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (isActive) ACTIVE_CYCLE_MILLIS else IDLE_CYCLE_MILLIS
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                postInvalidateOnAnimation()
            }
            start()
        }
    }

    companion object {
        private const val ACTIVE_CYCLE_MILLIS = 850L
        private const val IDLE_CYCLE_MILLIS = 1800L
        private const val COLOR_CRIMSON = 0xFFFF1744.toInt()
        private const val COLOR_HYPER_CRIMSON = 0xFFFF1744.toInt()
        private const val COLOR_EMERALD = 0xFF00E676.toInt()
        private const val COLOR_IDLE_BACKGROUND = 0xFF1A080D.toInt()
        private const val COLOR_ACTIVE_BACKGROUND = 0xFF071A12.toInt()
        private val ECG_POINTS = floatArrayOf(
            0f, 0f,
            0.13f, 0f,
            0.19f, -0.18f,
            0.25f, 0f,
            0.31f, 0.16f,
            0.37f, -1f,
            0.43f, 0.56f,
            0.49f, 0f,
            0.68f, 0f,
            0.75f, -0.23f,
            0.82f, 0f,
            1f, 0f
        )
    }
}
