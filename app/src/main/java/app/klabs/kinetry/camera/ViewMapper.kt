package app.klabs.kinetry.camera

import androidx.compose.ui.geometry.Offset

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
 */
class ViewMapper(
    private val imageWidth: Int,
    private val imageHeight: Int,
    private val rotationDegrees: Int,
    val viewWidth: Float,
    val viewHeight: Float,
    private val mirror: Boolean,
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

    /** View pixels per upright image pixel (cover: the larger of the two ratios). */
    val scale: Float = maxOf(viewWidth / uprightWidth, viewHeight / uprightHeight)

    private val drawnW = uprightWidth * scale
    private val drawnH = uprightHeight * scale

    /** Where the image's left edge lands (negative when the sides are cropped). */
    val left: Float = (viewWidth - drawnW) / 2f

    /** Where the image's top edge lands (negative when the top and bottom are cropped). */
    val top: Float = (viewHeight - drawnH) / 2f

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
    fun matches(w: Int, h: Int, vw: Float, vh: Float, mirror: Boolean): Boolean =
        rotationDegrees == 0 && w == imageWidth && h == imageHeight && vw == viewWidth && vh == viewHeight && mirror == this.mirror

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
