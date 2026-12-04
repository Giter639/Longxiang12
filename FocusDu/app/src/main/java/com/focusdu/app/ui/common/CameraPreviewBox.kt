package com.focusdu.app.ui.common

import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.camera.view.PreviewView
import com.focusdu.app.vision.protocol.VisionObject

/**
 * Shared 3:4 camera preview box used by both calibration and focus pages.
 *
 * PreviewView uses FIT_CENTER, so the complete camera frame remains visible. The preview
 * is centered and reduced by width or height when space is insufficient, never cropped.
 */
class CameraPreviewBox @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    val previewView: PreviewView = PreviewView(context).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
    }
    private val objectOverlay = ObjectDetectionOverlayView(context)

    private var fittedWidth = 0
    private var fittedHeight = 0

    init {
        setBackgroundColor(Color.BLACK)
        addView(
            previewView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(
            objectOverlay,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val availableWidth = if (widthMode == MeasureSpec.UNSPECIFIED) {
            dp(MAX_PREVIEW_WIDTH_DP)
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val availableHeight = when (heightMode) {
            MeasureSpec.AT_MOST, MeasureSpec.EXACTLY -> MeasureSpec.getSize(heightMeasureSpec)
            else -> null
        }
        val previewSize = CameraPreviewSizing.fit(
            availableWidthPx = availableWidth,
            availableHeightPx = availableHeight,
            maxWidthPx = dp(MAX_PREVIEW_WIDTH_DP),
        )
        fittedWidth = previewSize.widthPx
        fittedHeight = previewSize.heightPx
        setMeasuredDimension(
            resolveSize(availableWidth, widthMeasureSpec),
            resolveSize(fittedHeight, heightMeasureSpec),
        )
        previewView.measure(
            MeasureSpec.makeMeasureSpec(fittedWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(fittedHeight, MeasureSpec.EXACTLY),
        )
        objectOverlay.measure(
            MeasureSpec.makeMeasureSpec(fittedWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(fittedHeight, MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val contentLeft = (width - fittedWidth) / 2
        val contentTop = (height - fittedHeight) / 2
        previewView.layout(
            contentLeft,
            contentTop,
            contentLeft + fittedWidth,
            contentTop + fittedHeight,
        )
        objectOverlay.layout(
            contentLeft,
            contentTop,
            contentLeft + fittedWidth,
            contentTop + fittedHeight,
        )
    }

    fun setObjectDetections(items: List<VisionObject>) {
        objectOverlay.setDetections(items)
    }

    fun setMirrorHorizontally(mirror: Boolean) {
        objectOverlay.setMirrorHorizontally(mirror)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val MAX_PREVIEW_WIDTH_DP = 320
    }
}
