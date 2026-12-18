package com.focusdu.app.ui.common

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.View
import com.focusdu.app.R
import com.focusdu.app.vision.protocol.PersonRole
import com.focusdu.app.vision.protocol.VisionObject
import com.focusdu.app.vision.protocol.VisionObjectMapper
import kotlin.math.max

internal fun Context.detectionIndex(id: Int?): String = if (id == null) {
    getString(R.string.debug_hud_index_missing)
} else {
    getString(R.string.debug_hud_index_fmt, id)
}

/** The HUD and the preview use the same frame-local person number, even when mirrored. */
internal fun Context.detectionLabel(item: VisionObject): String {
    val name = if (item.label == "person") {
        val role = when (item.role) {
            PersonRole.PRIMARY -> R.string.debug_hud_person_primary
            PersonRole.BACKGROUND -> R.string.debug_hud_person_background
            PersonRole.PENDING -> R.string.debug_hud_person_pending
        }
        getString(R.string.debug_hud_person_fmt, detectionIndex(item.personId), getString(role))
    } else {
        item.label
    }
    return getString(R.string.debug_hud_scene_item_fmt, name, item.score)
}

internal class ObjectDetectionOverlayView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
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
    private val labelBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val labelBounds = mutableListOf<RectF>()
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
        var labelsDrawn = 0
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
            val person = item.label == "person"
            boxPaint.color = if (person) {
                when (item.role) {
                    PersonRole.PRIMARY -> Color.rgb(46, 230, 118)
                    PersonRole.BACKGROUND -> Color.rgb(190, 190, 190)
                    PersonRole.PENDING -> Color.rgb(255, 213, 56)
                }
            } else {
                Color.rgb(70, 180, 145)
            }
            labelBackgroundPaint.color = if (person) boxPaint.color else Color.argb(190, 25, 60, 50)
            textPaint.color = if (person) Color.BLACK else Color.WHITE
            canvas.drawRect(rect, boxPaint)
            val label = context.detectionLabel(item)
            val textWidth = textPaint.measureText(label)
            val textHeight = textPaint.descent() - textPaint.ascent()
            val labelLeft = rect.left.coerceIn(0f, max(0f, width - textWidth - 8f * density))
            val labelTop = (rect.top - textHeight - 4f * density).coerceAtLeast(0f)
            if (labelsDrawn == labelBounds.size) labelBounds.add(RectF())
            val bounds = labelBounds[labelsDrawn]
            bounds.set(labelLeft, labelTop, labelLeft + textWidth + 8f * density, labelTop + textHeight + 4f * density)
            // Overlapping people often share the same upper-left corner in a small preview.
            for (attempt in 0 until labelsDrawn) {
                val previous = (0 until labelsDrawn).firstOrNull { RectF.intersects(bounds, labelBounds[it]) }
                    ?: break
                val below = labelBounds[previous].bottom + density
                if (below + bounds.height() > height) break
                bounds.offsetTo(labelLeft, below)
            }
            labelsDrawn++
            canvas.drawRoundRect(bounds, 3f * density, 3f * density, labelBackgroundPaint)
            canvas.drawText(
                label,
                labelLeft + 4f * density,
                bounds.top - textPaint.ascent() + 2f * density,
                textPaint,
            )
        }
    }
}
