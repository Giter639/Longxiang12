package com.focusdu.app.ui.common

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.focusdu.app.R
import kotlin.math.atan2
import kotlin.math.min

/** 报告页无交互环形进度图。 */
class ReportRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = ContextCompat.getColor(context, R.color.focusdu_ink)
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            25f,
            resources.displayMetrics,
        )
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = ContextCompat.getColor(context, R.color.focusdu_ink_secondary)
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            11f,
            resources.displayMetrics,
        )
    }
    private var progress = 0f
    private var centerText = ""
    private var labelText = ""
    private var progressColor = ContextCompat.getColor(context, R.color.focusdu_primary)
    private var trackColor = ContextCompat.getColor(context, R.color.focusdu_primary_tint)

    fun configure(
        progress: Float,
        centerText: String,
        labelText: String,
        progressColor: Int = ContextCompat.getColor(context, R.color.focusdu_primary),
        trackColor: Int = ContextCompat.getColor(context, R.color.focusdu_primary_tint),
    ) {
        this.progress = progress.coerceIn(0f, 1f)
        this.centerText = centerText
        this.labelText = labelText
        this.progressColor = progressColor
        this.trackColor = trackColor
        contentDescription = "$labelText $centerText"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        val stroke = 16f * density
        val radius = (size - stroke) / 2f - 2f * density
        val cx = width / 2f
        val cy = height / 2f
        val box = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        ringPaint.strokeWidth = stroke
        ringPaint.color = trackColor
        canvas.drawArc(box, 0f, 360f, false, ringPaint)
        if (progress > 0f) {
            ringPaint.color = progressColor
            ringPaint.strokeCap = Paint.Cap.ROUND
            canvas.drawArc(box, -90f, 360f * progress, false, ringPaint)
        }
        canvas.drawText(centerText, cx, cy + centerPaint.textSize * 0.18f, centerPaint)
        canvas.drawText(labelText, cx, cy + centerPaint.textSize * 0.18f + labelPaint.textSize * 1.45f, labelPaint)
    }
}

/** 可点击的分段环形图，用于专注构成和风险构成。 */
class ReportDonutView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    data class Segment(
        val key: String,
        val label: String,
        val value: Long,
        val color: Int,
    )

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = ContextCompat.getColor(context, R.color.focusdu_primary_tint)
    }
    private var segments: List<Segment> = emptyList()
    private var selectedKey: String? = null
    var onSelected: ((Segment) -> Unit)? = null

    fun setData(data: List<Segment>, selectedKey: String? = data.firstOrNull()?.key) {
        segments = data.filter { it.value > 0L }
        this.selectedKey = selectedKey?.takeIf { key -> segments.any { it.key == key } }
            ?: segments.firstOrNull()?.key
        contentDescription = segments.joinToString("，") { "${it.label} ${it.value}" }
        invalidate()
        this.selectedKey?.let { key -> segments.firstOrNull { it.key == key }?.let { onSelected?.invoke(it) } }
    }

    fun select(key: String) {
        val segment = segments.firstOrNull { it.key == key } ?: return
        selectedKey = key
        onSelected?.invoke(segment)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        val stroke = 20f * density
        val selectedStroke = stroke + 5f * density
        val radius = (size - selectedStroke) / 2f - 4f * density
        val cx = width / 2f
        val cy = height / 2f
        val box = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        trackPaint.strokeWidth = stroke
        canvas.drawCircle(cx, cy, radius, trackPaint)
        val total = segments.sumOf { it.value }.coerceAtLeast(1L)
        var start = -90f
        segments.forEach { segment ->
            val sweep = segment.value.toFloat() / total * 360f
            paint.strokeWidth = if (segment.key == selectedKey) selectedStroke else stroke
            paint.strokeCap = Paint.Cap.BUTT
            paint.color = segment.color
            paint.alpha = if (selectedKey == null || segment.key == selectedKey) 255 else 118
            canvas.drawArc(box, start + 1f, (sweep - 2f).coerceAtLeast(0.5f), false, paint)
            start += sweep
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_UP || segments.isEmpty()) return false
        val cx = width / 2f
        val cy = height / 2f
        val dx = event.x - cx
        val dy = event.y - cy
        val radius = min(width, height) / 2f
        val distance = kotlin.math.sqrt(dx * dx + dy * dy)
        if (distance < radius * 0.45f || distance > radius) return false
        var angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() + 90f
        if (angle < 0f) angle += 360f
        val total = segments.sumOf { it.value }.coerceAtLeast(1L)
        var start = 0f
        val selected = segments.firstOrNull { segment ->
            val sweep = segment.value.toFloat() / total * 360f
            val hit = angle in start..(start + sweep)
            start += sweep
            hit
        } ?: return false
        selectedKey = selected.key
        onSelected?.invoke(selected)
        invalidate()
        performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/** 可点击的专注状态时间线。 */
class ReportTimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    data class Segment(
        val state: String,
        val label: String,
        val startOffsetMs: Long,
        val durationMs: Long,
        val color: Int,
    )

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.focusdu_primary_dark)
    }
    private val markerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = ContextCompat.getColor(context, R.color.focusdu_card)
    }
    private var segments: List<Segment> = emptyList()
    private var reminders: List<Long> = emptyList()
    private var selectedIndex = 0
    var onSelected: ((Segment, Int) -> Unit)? = null

    fun setData(data: List<Segment>, reminderOffsetsMs: List<Long>, selected: Int = 0) {
        segments = data
        reminders = reminderOffsetsMs
        selectedIndex = selected.coerceIn(0, (segments.size - 1).coerceAtLeast(0))
        contentDescription = "专注时间线，共 ${segments.size} 个状态区段，${reminders.size} 个提醒节点"
        invalidate()
        segments.getOrNull(selectedIndex)?.let { onSelected?.invoke(it, selectedIndex) }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (segments.isEmpty()) return
        val total = segments.sumOf { it.durationMs }.coerceAtLeast(1L)
        val top = 6f * density
        val bottom = height - 6f * density
        val radius = 8f * density
        val clip = RectF(0f, top, width.toFloat(), bottom)
        canvas.save()
        canvas.clipPath(Path().apply {
            addRoundRect(clip, radius, radius, Path.Direction.CW)
        })
        var x = 0f
        segments.forEachIndexed { index, segment ->
            val nextX = x + segment.durationMs.toFloat() / total * width
            paint.color = segment.color
            paint.alpha = if (index == selectedIndex) 255 else 205
            canvas.drawRect(x, top, nextX, bottom, paint)
            x = nextX
        }
        canvas.restore()
        reminders.forEach { offset ->
            val cx = (offset.toFloat() / total * width).coerceIn(5f * density, width - 5f * density)
            val cy = height / 2f
            canvas.drawCircle(cx, cy, 4.5f * density, markerPaint)
            canvas.drawCircle(cx, cy, 4.5f * density, markerBorderPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_UP || segments.isEmpty()) return false
        val total = segments.sumOf { it.durationMs }.coerceAtLeast(1L)
        var widthCursor = 0f
        val selected = segments.indexOfFirst { segment ->
            widthCursor += segment.durationMs.toFloat() / total * width
            event.x <= widthCursor
        }.takeIf { it >= 0 } ?: segments.lastIndex
        selectedIndex = selected
        onSelected?.invoke(segments[selected], selected)
        invalidate()
        performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/** 本轮与最近 7 轮中位数对比条，可点击查看差异说明。 */
class ReportComparisonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    data class Row(
        val key: String,
        val label: String,
        val current: Double,
        val median: Double,
        val maxValue: Double,
        val currentText: String,
        val medianText: String,
        val betterWhenLower: Boolean,
    )

    private val density = resources.displayMetrics.density
    private val rowHeight = 43f * density
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.focusdu_ink_secondary)
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            11f,
            resources.displayMetrics,
        )
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.focusdu_ink)
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            11f,
            resources.displayMetrics,
        )
        textAlign = Paint.Align.RIGHT
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.focusdu_primary_tint)
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.focusdu_primary)
    }
    private val medianPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.focusdu_warning)
        strokeWidth = 2f * density
    }
    private var rows: List<Row> = emptyList()
    var onSelected: ((Row) -> Unit)? = null

    fun setRows(data: List<Row>) {
        rows = data
        contentDescription = data.joinToString("，") {
            "${it.label} 本轮 ${it.currentText}，近七轮中位 ${it.medianText}"
        }
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val desiredHeight = (rows.size * rowHeight + 4f * density).toInt()
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (rows.isEmpty()) return
        val labelWidth = 86f * density
        val valueWidth = 54f * density
        val trackLeft = labelWidth
        val trackRight = width - valueWidth
        rows.forEachIndexed { index, row ->
            val centerY = index * rowHeight + rowHeight / 2f
            canvas.drawText(row.label, 0f, centerY + labelPaint.textSize * 0.34f, labelPaint)
            val trackRect = RectF(trackLeft, centerY - 4f * density, trackRight, centerY + 4f * density)
            canvas.drawRoundRect(trackRect, 4f * density, 4f * density, trackPaint)
            val currentRatio = (row.current / row.maxValue.coerceAtLeast(0.0001)).toFloat().coerceIn(0f, 1f)
            val currentRect = RectF(
                trackLeft,
                centerY - 4f * density,
                trackLeft + (trackRight - trackLeft) * currentRatio,
                centerY + 4f * density,
            )
            canvas.drawRoundRect(currentRect, 4f * density, 4f * density, barPaint)
            val medianRatio = (row.median / row.maxValue.coerceAtLeast(0.0001)).toFloat().coerceIn(0f, 1f)
            val medianX = trackLeft + (trackRight - trackLeft) * medianRatio
            canvas.drawLine(medianX, centerY - 7f * density, medianX, centerY + 7f * density, medianPaint)
            canvas.drawText(row.currentText, width.toFloat(), centerY + valuePaint.textSize * 0.34f, valuePaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_UP || rows.isEmpty()) return false
        val index = (event.y / rowHeight).toInt().coerceIn(0, rows.lastIndex)
        onSelected?.invoke(rows[index])
        performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
