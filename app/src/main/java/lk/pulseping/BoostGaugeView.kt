package lk.pulseping

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

class BoostGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val density = resources.displayMetrics.density
    private val arcBounds = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF35131F.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF1E42.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        setShadowLayer(10f * density, 0f, 0f, color)
    }
    private val percentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
    }
    private val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFA9949A.toInt()
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
    }

    var progress: Int = 0
        set(value) {
            field = value.coerceIn(0, 100)
            invalidate()
        }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        contentDescription = "RAM load gauge"
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val stroke = 8f * density
        val inset = stroke / 2f + 12f * density
        val diameter = min(width, height).toFloat()
        val left = (width - diameter) / 2f + inset
        val top = (height - diameter) / 2f + inset
        val right = (width + diameter) / 2f - inset
        val bottom = (height + diameter) / 2f - inset
        arcBounds.set(left, top, right, bottom)
        trackPaint.strokeWidth = stroke
        progressPaint.strokeWidth = stroke

        canvas.drawArc(arcBounds, 135f, 270f, false, trackPaint)
        canvas.drawArc(arcBounds, 135f, 270f * progress / 100f, false, progressPaint)

        val centerX = width / 2f
        val centerY = height / 2f
        percentPaint.textSize = 34f * density
        canvas.drawText("$progress%", centerX, centerY + 2f * density, percentPaint)
        subtitlePaint.textSize = 9f * density
        canvas.drawText("RAM LOAD", centerX, centerY + 20f * density, subtitlePaint)
    }
}
