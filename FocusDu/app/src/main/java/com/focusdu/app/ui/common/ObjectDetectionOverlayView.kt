package com.focusdu.app.ui.common

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.View
import com.focusdu.app.vision.protocol.VisionObject
import com.focusdu.app.vision.protocol.VisionObjectMapper
import kotlin.math.max

internal class ObjectDetectionOverlayView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = Color.rgb(70, 180, 145)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            10f,
            resources.displayMetrics,
        )
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val labelBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 25, 60, 50)
    }
    private val rect = RectF()
    private var detections: List<VisionObject> = emptyList()
    private var mirrorHorizontally = true

    init {
        setWillNotDraw(false)
    }

    fun setDetections(items: List<VisionObject>) {
        detections = items
        invalidate()
    }

    fun setMirrorHorizontally(mirror: Boolean) {
        if (mirrorHorizontally == mirror) return
        mirrorHorizontally = mirror
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (detections.isEmpty() || width == 0 || height == 0) return
        detections.forEach { item ->
            val displayItem = if (mirrorHorizontally) {
                VisionObjectMapper.mirrorHorizontally(item)
            } else {
                item
            }
            rect.set(
                displayItem.left * width,
                displayItem.top * height,
                displayItem.right * width,
                displayItem.bottom * height,
            )
            if (rect.width() < 1f || rect.height() < 1f) return@forEach
            canvas.drawRect(rect, boxPaint)
            val label = "${displayItem.label} ${"%.2f".format(displayItem.score)}"
            val textWidth = textPaint.measureText(label)
            val textHeight = textPaint.descent() - textPaint.ascent()
            val labelLeft = rect.left.coerceIn(0f, max(0f, width - textWidth - 8f * density))
            val labelTop = (rect.top - textHeight - 4f * density).coerceAtLeast(0f)
            canvas.drawRoundRect(
                labelLeft,
                labelTop,
                labelLeft + textWidth + 8f * density,
                labelTop + textHeight + 4f * density,
                3f * density,
                3f * density,
                labelBackgroundPaint,
            )
            canvas.drawText(
                label,
                labelLeft + 4f * density,
                labelTop - textPaint.ascent() + 2f * density,
                textPaint,
            )
        }
    }
}
