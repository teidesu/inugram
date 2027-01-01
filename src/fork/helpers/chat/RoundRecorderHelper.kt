package desu.inugram.helpers.chat

import desu.inugram.InuConfig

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
}
