package lk.pulseping

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat

class CyberBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Path()
    private val glowMatrix = Matrix()
    private var glowColor = ContextCompat.getColor(context, R.color.crimson)
    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var colorAnimator: ValueAnimator? = null

    fun setSignalColor(color: Int) {
        if (itColorTarget == color) return
        itColorTarget = color
        colorAnimator?.cancel()
        colorAnimator = ValueAnimator.ofArgb(glowColor, color).apply {
            duration = 360L
            addUpdateListener {
                glowColor = it.animatedValue as Int
                updateGlowShader()
                invalidate()
            }
            start()
        }
    }
    private var itColorTarget = glowColor

    fun setActive(active: Boolean) {
        if (active && animator == null && isAttachedToWindow) {
            animator = ObjectAnimator.ofFloat(this, "gridPhase", 0f, 1f).apply {
                duration = 8_000L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        } else if (!active) {
            animator?.cancel()
            animator = null
        }
    }

    @Suppress("unused")
    fun setGridPhase(value: Float) {
        phase = value
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animator == null && visibility == VISIBLE) {
            animator = ObjectAnimator.ofFloat(this, "gridPhase", 0f, 1f).apply {
                duration = 8_000L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val glowAlpha = (24 + (kotlin.math.sin(phase * Math.PI * 2).toFloat() + 1f) * 10).toInt()
        glowPaint.alpha = glowAlpha
        if (glowPaint.shader == null) updateGlowShader()
        glowMatrix.setTranslate(w * (phase - 0.5f) * 0.2f, 0f)
        glowPaint.shader?.setLocalMatrix(glowMatrix)
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        gridPaint.color = (glowColor and 0x00FFFFFF) or (0x1A shl 24)
        val horizon = h * 0.42f
        val vanishingX = w * 0.5f
        grid.reset()
        for (index in -8..8) {
            val bottomX = w * (index + 8) / 16f
            grid.moveTo(vanishingX, horizon)
            grid.lineTo(bottomX, h)
        }
        for (index in 1..11) {
            val progress = index / 11f
            val y = horizon + (h - horizon) * progress * progress
            grid.moveTo(0f, y)
            grid.lineTo(w, y)
        }
        canvas.drawPath(grid, gridPaint)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateGlowShader()
    }

    private fun updateGlowShader() {
        if (width <= 0 || height <= 0) return
        glowPaint.shader = RadialGradient(
            width * 0.5f,
            height * 0.32f,
            width * 0.75f,
            intArrayOf(glowColor, glowColor and 0x00FFFFFF, 0x00000000),
            floatArrayOf(0f, 0.35f, 1f),
            Shader.TileMode.CLAMP
        ).also { shader ->
            glowMatrix.setTranslate(width * (phase - 0.5f) * 0.2f, 0f)
            shader.setLocalMatrix(glowMatrix)
        }
    }

    private fun dp(value: Float) = value * resources.displayMetrics.density
}

class SegmentedReactorRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private var ringColor = ContextCompat.getColor(context, R.color.crimson)
    private var ringIndex = 0
    private var active = false
    private var animator: ObjectAnimator? = null

    fun setRingIndex(index: Int) {
        ringIndex = index
    }

    fun setRingColor(color: Int) {
        ringColor = color
        invalidate()
    }

    fun setActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        animator?.cancel()
        animator = if (isActive && isAttachedToWindow) {
            val from = if (ringIndex == 0) 0f else 360f
            val to = if (ringIndex == 0) 360f else 0f
            ObjectAnimator.ofFloat(this, View.ROTATION, from, to).apply {
                duration = if (ringIndex == 0) 7_000L else 5_500L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        } else {
            rotation = 0f
            null
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (active) {
            active = false
            setActive(true)
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        if (minOf(width, height) <= 0) return
        paint.color = ringColor
        paint.alpha = if (active) 235 else 65
        paint.strokeWidth = if (ringIndex == 0) 2.4f * density else 1.7f * density
        val segments = if (ringIndex == 0) 12 else 9
        val sweep = if (ringIndex == 0) 17f else 23f
        for (segment in 0 until segments) {
            val start = segment * (360f / segments) + if (ringIndex == 0) 0f else 9f
            canvas.drawArc(
                2f * density,
                2f * density,
                width - 2f * density,
                height - 2f * density,
                start,
                sweep,
                false,
                paint
            )
        }
    }
}
