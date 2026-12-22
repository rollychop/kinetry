package app.klabs.kinetry.camera

import androidx.compose.ui.geometry.Offset
import app.klabs.kinetry.core.replay.NormRect

/**
 * Maps a pose landmark (normalised 0..1 in the image the detector saw) to a pixel of the preview
 * view, the way CameraX's `PreviewView` in `FILL_CENTER` shows that image (research-pose.md §4.3).
 *
 * - [rotationDegrees]: clockwise turn that makes the detector's image upright (0, 90, 180, 270). The live
 *   pipeline rotates the bitmap before detection, so it passes 0; the other values are for images
 *   detected as the sensor delivered them.
 * - FILL_CENTER scales the upright image to cover the view, keeping its aspect ratio, and centres it,
 *   so one dimension is cropped equally on both sides.
 * - [mirror] flips left and right for drawing only (the front camera's preview is a mirror image).
 *   Landmarks themselves always come from the unmirrored image, so anatomical left stays left.
 * - [fit] (motion replay): instead of covering the view with the whole image, the region [fit] of the
 *   upright image (normalised, before mirroring) is scaled uniformly to *fit* the view and centred, so
 *   angles stay true and the figure fills the screen however small it stood in frame.
 */
class ViewMapper(
    private val imageWidth: Int,
    private val imageHeight: Int,
    private val rotationDegrees: Int,
    val viewWidth: Float,
    val viewHeight: Float,
    private val mirror: Boolean,
    private val fit: NormRect? = null,
) {
    init {
        require(imageWidth > 0 && imageHeight > 0) { "image size must be positive" }
        require(rotationDegrees in RIGHT_ANGLES) { "rotation must be 0, 90, 180 or 270 (got $rotationDegrees)" }
    }

    private val turned = rotationDegrees == 90 || rotationDegrees == 270

    /** Width of the upright image in pixels. */
    val uprightWidth: Int = if (turned) imageHeight else imageWidth

    /** Height of the upright image in pixels. */
    val uprightHeight: Int = if (turned) imageWidth else imageHeight

    private val fitW = fit?.let { (it.right - it.left).coerceAtLeast(1e-3f) } ?: 1f
    private val fitH = fit?.let { (it.bottom - it.top).coerceAtLeast(1e-3f) } ?: 1f

    /** View pixels per upright image pixel (cover: the larger of the two ratios; [fit]: the smaller, for the region). */
    val scale: Float = if (fit == null) {
        maxOf(viewWidth / uprightWidth, viewHeight / uprightHeight)
    } else {
        minOf(viewWidth / (uprightWidth * fitW), viewHeight / (uprightHeight * fitH))
    }

    private val drawnW = uprightWidth * scale
    private val drawnH = uprightHeight * scale

    /** Where the image's left edge lands (negative when the sides are cropped). */
    val left: Float = if (fit == null) (viewWidth - drawnW) / 2f else {
        val fitLeft = if (mirror) 1f - fit.right else fit.left
        (viewWidth - fitW * drawnW) / 2f - fitLeft * drawnW
    }

    /** Where the image's top edge lands (negative when the top and bottom are cropped). */
    val top: Float = if (fit == null) (viewHeight - drawnH) / 2f else (viewHeight - fitH * drawnH) / 2f - fit.top * drawnH

    /** A detector-image point turned upright, still normalised. */
    fun upright(nx: Float, ny: Float): Pair<Float, Float> = when (rotationDegrees) {
        90 -> (1f - ny) to nx
        180 -> (1f - nx) to (1f - ny)
        270 -> ny to (1f - nx)
        else -> nx to ny
    }

    /** The view pixel for detector-image point ([nx], [ny]). */
    fun map(nx: Float, ny: Float): Offset {
        val (ux, uy) = upright(nx, ny)
        val x = if (mirror) 1f - ux else ux
        return Offset(left + x * drawnW, top + uy * drawnH)
    }

    /** True when this mapper was made for these sizes, unrotated (so it can be reused from frame to frame). */
    fun matches(w: Int, h: Int, vw: Float, vh: Float, mirror: Boolean, fit: NormRect? = null): Boolean =
        rotationDegrees == 0 && w == imageWidth && h == imageHeight && vw == viewWidth && vh == viewHeight && mirror == this.mirror && fit == this.fit

    /** True when [o] is inside the view (a landmark in a cropped-away strip is not). */
    fun inView(o: Offset): Boolean = o.x in 0f..viewWidth && o.y in 0f..viewHeight

    companion object {
        val RIGHT_ANGLES = setOf(0, 90, 180, 270)

        /** Size of the upright image for a [width] × [height] buffer turned by [rotationDegrees]. */
        fun uprightSize(width: Int, height: Int, rotationDegrees: Int): Pair<Int, Int> =
            if (rotationDegrees == 90 || rotationDegrees == 270) height to width else width to height

        /** [degrees] as one of 0, 90, 180, 270 (CameraX reports these; anything else is snapped). */
        fun normalise(degrees: Int): Int = (((degrees % 360) + 360) % 360 + 45) / 90 % 4 * 90
    }
}
