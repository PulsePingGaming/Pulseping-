package lk.pulseping

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.content.ContextCompat
import kotlin.math.max

class PingGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val samples = ArrayList<Int>()
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.border)
        strokeWidth = resources.displayMetrics.density
        style = Paint.Style.STROKE
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 5f * resources.displayMetrics.density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        alpha = 55
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2f * resources.displayMetrics.density
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val linePaths = mutableListOf<Path>()
    private val fillPaths = mutableListOf<Path>()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val beaconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private var lineColor = ContextCompat.getColor(context, R.color.crimson)
    private var active = false
    private var beaconPulse = 0f
    private var beaconX: Float? = null
    private var beaconY: Float? = null
    private var animator: ValueAnimator? = null

    fun setSamples(values: List<Int>) {
        samples.clear()
        samples.addAll(values.takeLast(MAX_SAMPLES))
        rebuildPaths()
        invalidate()
    }

    fun setSignalColor(color: Int) {
        lineColor = color
        linePaint.color = color
        glowPaint.color = color
        glowPaint.alpha = 55
        beaconPaint.color = color
        updateFillShader()
        invalidate()
    }

    fun setActive(isActive: Boolean) {
        if (active == isActive) return
        active = isActive
        animator?.cancel()
        animator = if (isActive && isAttachedToWindow) {
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener {
                    beaconPulse = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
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

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        updateFillShader()
        rebuildPaths()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        val left = 2f * density
        val right = width - 2f * density
        val top = 5f * density
        val bottom = height - 5f * density
        if (right <= left || bottom <= top) return

        for (row in 1..3) {
            val y = top + (bottom - top) * row / 4f
            canvas.drawLine(left, y, right, y, gridPaint)
        }
        for (column in 1..5) {
            val x = left + (right - left) * column / 6f
            canvas.drawLine(x, top, x, bottom, gridPaint)
        }
        for (index in linePaths.indices) {
            canvas.drawPath(fillPaths[index], fillPaint)
            canvas.drawPath(linePaths[index], glowPaint)
            canvas.drawPath(linePaths[index], linePaint)
        }

        val latestX = beaconX
        val latestY = beaconY
        if (latestX != null && latestY != null) {
            val radius = (4f + beaconPulse * 2f) * density
            beaconPaint.alpha = (80 + beaconPulse * 80).toInt()
            canvas.drawCircle(latestX, latestY, radius * 2f, beaconPaint)
            beaconPaint.alpha = 255
            canvas.drawCircle(latestX, latestY, 2.5f * density, beaconPaint)
        }
    }

    private fun rebuildPaths() {
        linePaths.clear()
        fillPaths.clear()
        beaconX = null
        beaconY = null
        if (width <= 0 || height <= 0 || samples.isEmpty()) return

        val density = resources.displayMetrics.density
        val left = 2f * density
        val right = width - 2f * density
        val top = 5f * density
        val bottom = height - 5f * density
        if (right <= left || bottom <= top) return

        val xStep = (right - left) / max(samples.size - 1, 1)
        val segments = mutableListOf<MutableList<Pair<Float, Float>>>()
        var currentSegment = mutableListOf<Pair<Float, Float>>()
        samples.forEachIndexed { index, sample ->
            if (sample < 0) {
                if (currentSegment.isNotEmpty()) segments.add(currentSegment)
                currentSegment = mutableListOf()
            } else {
                val magnitude = sample.coerceIn(0, MAX_PING_MS).toFloat() / MAX_PING_MS
                val y = bottom - magnitude * (bottom - top) * 0.82f
                currentSegment.add((left + index * xStep) to y)
            }
        }
        if (currentSegment.isNotEmpty()) segments.add(currentSegment)

        segments.filter { it.size >= 2 }.forEach { points ->
            val linePath = Path().apply {
                moveTo(points.first().first, points.first().second)
                appendSmoothCurve(this, points)
            }
            val fillPath = Path().apply {
                moveTo(points.first().first, points.first().second)
                appendSmoothCurve(this, points)
                lineTo(points.last().first, bottom)
                lineTo(points.first().first, bottom)
                close()
            }
            linePaths.add(linePath)
            fillPaths.add(fillPath)
        }

        samples.lastOrNull()?.takeIf { it >= 0 }?.let { latest ->
            val magnitude = latest.coerceIn(0, MAX_PING_MS).toFloat() / MAX_PING_MS
            beaconX = left + (samples.size - 1) * xStep
            beaconY = bottom - magnitude * (bottom - top) * 0.82f
        }
    }

    private fun updateFillShader() {
        if (height <= 0) return
        val density = resources.displayMetrics.density
        fillPaint.shader = LinearGradient(
            0f,
            5f * density,
            0f,
            height - 5f * density,
            Color.argb(78, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
    }

    private fun appendSmoothCurve(path: Path, points: List<Pair<Float, Float>>) {
        for (index in 1 until points.size) {
            val previous = points[index - 1]
            val current = points[index]
            val middleX = (previous.first + current.first) / 2f
            val middleY = (previous.second + current.second) / 2f
            path.quadTo(previous.first, previous.second, middleX, middleY)
        }
        path.lineTo(points.last().first, points.last().second)
    }

    companion object {
        private const val MAX_SAMPLES = 30
        private const val MAX_PING_MS = 400
    }
}
