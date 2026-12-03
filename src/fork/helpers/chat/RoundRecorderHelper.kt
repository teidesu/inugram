package desu.inugram.helpers.chat

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import desu.inugram.InuConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.ZoomControlView

object RoundRecorderHelper {
    // physical finger spread is capped by the small recorder container;
    // 3x finger ratio is what comfortably reaches edge-to-edge.
    private const val MAX_PINCH_RATIO = 3f

    @JvmStatic
    fun pinchDeltaT(fingerRatio: Float): Float {
        val dR = fingerRatio - 1f
        val magnitude = minOf(1f, kotlin.math.abs(dR) / (MAX_PINCH_RATIO - 1f))
        return kotlin.math.sign(dR) * magnitude * magnitude
    }

    @JvmStatic
    fun mapZoomT(t: Float, min: Float, max: Float): Float =
        if (InuConfig.ROUND_RECORDER_EXPONENTIAL_ZOOM.value && min > 0f) {
            (min * Math.pow((max / min).toDouble(), t.toDouble())).toFloat()
        } else {
            min + t * (max - min)
        }

    private fun tFromZoom(zoom: Float, min: Float, max: Float): Float {
        if (max <= min) return 0f
        val t = if (InuConfig.ROUND_RECORDER_EXPONENTIAL_ZOOM.value && min > 0f) {
            (Math.log((zoom / min).toDouble()) / Math.log((max / min).toDouble())).toFloat()
        } else {
            (zoom - min) / (max - min)
        }
        return t.coerceIn(0f, 1f)
    }

    // new recorder's setZoom takes linear progress over [1, maxRatio]
    @JvmStatic
    fun zoomTToProgress(t: Float, maxRatio: Float): Float =
        if (maxRatio <= 1f) 0f else (mapZoomT(t.coerceIn(0f, 1f), 1f, maxRatio) - 1f) / (maxRatio - 1f)

    @JvmStatic
    fun zoomProgressToT(progress: Float, maxRatio: Float): Float =
        tFromZoom(1f + progress * (maxRatio - 1f), 1f, maxRatio)

    @JvmStatic
    fun attachZoomSlider(parent: FrameLayout, onZoom: Utilities.Callback<Float>): ZoomControlView? {
        if (!InuConfig.ROUND_RECORDER_ZOOM_SLIDER.value) return null
        val view = ZoomControlView(parent.context)
        view.alpha = 0f
        view.visibility = View.GONE
        view.setZoom(0f, false)
        view.setDelegate { z -> onZoom.run(z) }
        parent.addView(
            view,
            LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, 50f,
                Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM,
                24f, 0f, 24f, 70f,
            ),
        )
        return view
    }

    @JvmStatic
    fun setSliderVisible(slider: ZoomControlView?, visible: Boolean) {
        if (slider == null) return
        slider.animate().cancel()
        if (visible) {
            slider.visibility = View.VISIBLE
            slider.animate().alpha(1f).setDuration(180).start()
        } else {
            slider.animate().alpha(0f).setDuration(180)
                .withEndAction { slider.visibility = View.GONE }
                .start()
        }
    }
}
