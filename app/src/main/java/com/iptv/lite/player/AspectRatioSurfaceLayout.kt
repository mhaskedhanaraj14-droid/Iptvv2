package com.iptv.lite.player

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Lightweight aspect-ratio container for SurfaceView, avoiding the dependency
 * and view hierarchy overhead of media3-ui PlayerView on low-RAM Android TV devices.
 */
class AspectRatioSurfaceLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private var videoAspectRatio: Float = 0f

    fun setAspectRatio(widthHeightRatio: Float) {
        if (widthHeightRatio > 0f && abs(videoAspectRatio - widthHeightRatio) > MAX_ASPECT_RATIO_DEFORMATION_FRACTION) {
            videoAspectRatio = widthHeightRatio
            requestLayout()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (videoAspectRatio <= 0f) return

        var width = measuredWidth
        var height = measuredHeight
        if (width <= 0 || height <= 0) return

        val viewAspectRatio = width.toFloat() / height
        val aspectDeformation = videoAspectRatio / viewAspectRatio - 1f
        if (abs(aspectDeformation) <= MAX_ASPECT_RATIO_DEFORMATION_FRACTION) {
            return
        }

        if (aspectDeformation > 0f) {
            height = (width / videoAspectRatio).toInt()
        } else {
            width = (height * videoAspectRatio).toInt()
        }

        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        )
    }

    companion object {
        private const val MAX_ASPECT_RATIO_DEFORMATION_FRACTION = 0.01f
    }
}
