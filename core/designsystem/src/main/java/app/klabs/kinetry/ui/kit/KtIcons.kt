package app.klabs.kinetry.ui.kit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/*
 * Domain icons drawn in code (design.md B5): 24dp grid, 1.75dp stroke, round caps and joins, no fills,
 * so they sit with the outlined material-icons-core set. Tint them with Icon(tint = …).
 */

private fun outline(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
        .build()

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx + r, y1 = cy)
    arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx - r, y1 = cy)
    close()
}

private fun PathBuilder.line(x0: Float, y0: Float, x1: Float, y1: Float) {
    moveTo(x0, y0)
    lineTo(x1, y1)
}

private fun PathBuilder.rect(l: Float, t: Float, r: Float, b: Float) {
    moveTo(l, t)
    lineTo(r, t)
    lineTo(r, b)
    lineTo(l, b)
    close()
}

object KtIcons {
    /** Settings, as an outlined gear matching the 1.75dp nav icons. */
    val Gear: ImageVector by lazy {
        outline("Gear") {
            moveTo(10.29f, 5.11f)
            lineTo(10.63f, 2.90f)
            lineTo(13.37f, 2.90f)
            lineTo(13.71f, 5.11f)
            lineTo(15.66f, 5.92f)
            lineTo(17.47f, 4.60f)
            lineTo(19.40f, 6.53f)
            lineTo(18.08f, 8.34f)
            lineTo(18.89f, 10.29f)
            lineTo(21.10f, 10.63f)
            lineTo(21.10f, 13.37f)
            lineTo(18.89f, 13.71f)
            lineTo(18.08f, 15.66f)
            lineTo(19.40f, 17.47f)
            lineTo(17.47f, 19.40f)
            lineTo(15.66f, 18.08f)
            lineTo(13.71f, 18.89f)
            lineTo(13.37f, 21.10f)
            lineTo(10.63f, 21.10f)
            lineTo(10.29f, 18.89f)
            lineTo(8.34f, 18.08f)
            lineTo(6.53f, 19.40f)
            lineTo(4.60f, 17.47f)
            lineTo(5.92f, 15.66f)
            lineTo(5.11f, 13.71f)
            lineTo(2.90f, 13.37f)
            lineTo(2.90f, 10.63f)
            lineTo(5.11f, 10.29f)
            lineTo(5.92f, 8.34f)
            lineTo(4.60f, 6.53f)
            lineTo(6.53f, 4.60f)
            lineTo(8.34f, 5.92f)
            close()
            circle(12f, 12f, 3f)
        }
    }

    val Dumbbell: ImageVector by lazy {
        outline("Dumbbell") {
            line(7.5f, 12f, 16.5f, 12f)
            rect(5f, 7.5f, 7.5f, 16.5f)
            rect(16.5f, 7.5f, 19f, 16.5f)
            line(3f, 10f, 3f, 14f)
            line(21f, 10f, 21f, 14f)
        }
    }

    val Mat: ImageVector by lazy {
        outline("Mat") {
            circle(7.5f, 12f, 4f)
            circle(7.5f, 12f, 1.25f)
            line(7.5f, 8f, 20.5f, 8f)
            line(20.5f, 8f, 20.5f, 16f)
            line(20.5f, 16f, 7.5f, 16f)
        }
    }

    val Timer: ImageVector by lazy {
        outline("Timer") {
            circle(12f, 13.5f, 7f)
            line(12f, 13.5f, 12f, 9.5f)
            line(9.5f, 3f, 14.5f, 3f)
            line(12f, 3f, 12f, 6.5f)
            line(18.5f, 6.5f, 19.75f, 5.25f)
        }
    }

    val Camera: ImageVector by lazy {
        outline("Camera") {
            moveTo(3f, 8.5f)
            lineTo(7.5f, 8.5f)
            lineTo(9f, 5.5f)
            lineTo(15f, 5.5f)
            lineTo(16.5f, 8.5f)
            lineTo(21f, 8.5f)
            lineTo(21f, 19f)
            lineTo(3f, 19f)
            close()
            circle(12f, 13.5f, 3.5f)
        }
    }

    val CameraFlip: ImageVector by lazy {
        outline("CameraFlip") {
            moveTo(3f, 8.5f)
            lineTo(7.5f, 8.5f)
            lineTo(9f, 5.5f)
            lineTo(15f, 5.5f)
            lineTo(16.5f, 8.5f)
            lineTo(21f, 8.5f)
            lineTo(21f, 19f)
            lineTo(3f, 19f)
            close()
            // Two arrows chasing round the lens.
            moveTo(8.5f, 13f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 14.8f, y1 = 11f)
            line(14.8f, 11f, 15.5f, 9.25f)
            line(14.8f, 11f, 13f, 10.4f)
            moveTo(15.5f, 14f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 9.2f, y1 = 16f)
            line(9.2f, 16f, 8.5f, 17.75f)
            line(9.2f, 16f, 11f, 16.6f)
        }
    }

    val Voice: ImageVector by lazy {
        outline("Voice") {
            moveTo(3.5f, 9.5f)
            lineTo(7f, 9.5f)
            lineTo(11f, 6f)
            lineTo(11f, 18f)
            lineTo(7f, 14.5f)
            lineTo(3.5f, 14.5f)
            close()
            moveTo(14.5f, 9f)
            arcTo(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 14.5f, y1 = 15f)
            moveTo(17f, 6.5f)
            arcTo(7.5f, 7.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 17f, y1 = 17.5f)
        }
    }

    /** Voice cues off: the speaker with a cross where the sound waves were. */
    val VoiceOff: ImageVector by lazy {
        outline("VoiceOff") {
            moveTo(3.5f, 9.5f)
            lineTo(7f, 9.5f)
            lineTo(11f, 6f)
            lineTo(11f, 18f)
            lineTo(7f, 14.5f)
            lineTo(3.5f, 14.5f)
            close()
            line(15f, 9.5f, 20f, 14.5f)
            line(20f, 9.5f, 15f, 14.5f)
        }
    }

    /** Stepper minus (B5 stroke), paired with [Plus] so both glyphs have the same weight. */
    val Minus: ImageVector by lazy {
        outline("Minus") { line(5f, 12f, 19f, 12f) }
    }

    val Plus: ImageVector by lazy {
        outline("Plus") {
            line(5f, 12f, 19f, 12f)
            line(12f, 5f, 12f, 19f)
        }
    }

    val Pause: ImageVector by lazy {
        outline("Pause") {
            line(9f, 6f, 9f, 18f)
            line(15f, 6f, 15f, 18f)
        }
    }

    /** Previous rep: a bar and a triangle pointing back. */
    val RepPrev: ImageVector by lazy {
        outline("RepPrev") {
            line(6f, 6f, 6f, 18f)
            moveTo(18f, 6.5f)
            lineTo(9.5f, 12f)
            lineTo(18f, 17.5f)
            close()
        }
    }

    /** Next rep: a triangle pointing on and a bar. */
    val RepNext: ImageVector by lazy {
        outline("RepNext") {
            line(18f, 6f, 18f, 18f)
            moveTo(6f, 6.5f)
            lineTo(14.5f, 12f)
            lineTo(6f, 17.5f)
            close()
        }
    }

    val Play: ImageVector by lazy {
        outline("Play") {
            moveTo(8f, 5.5f)
            lineTo(18.5f, 12f)
            lineTo(8f, 18.5f)
            close()
        }
    }

    val Filters: ImageVector by lazy {
        outline("Filters") {
            line(4f, 7f, 7f, 7f)
            line(11f, 7f, 20f, 7f)
            circle(9f, 7f, 2f)
            line(4f, 12f, 13f, 12f)
            line(17f, 12f, 20f, 12f)
            circle(15f, 12f, 2f)
            line(4f, 17f, 6f, 17f)
            line(10f, 17f, 20f, 17f)
            circle(8f, 17f, 2f)
        }
    }

    /** Today: a page with the plumb line through it. */
    val Today: ImageVector by lazy {
        outline("Today") {
            rect(4f, 5.5f, 20f, 20f)
            line(4f, 9.5f, 20f, 9.5f)
            line(8.5f, 3.5f, 8.5f, 7f)
            line(15.5f, 3.5f, 15.5f, 7f)
            line(12f, 12f, 12f, 17.5f)
        }
    }

    /** Food: a katori with a spoon resting in it. */
    val Food: ImageVector by lazy {
        outline("Food") {
            line(3.5f, 11f, 20.5f, 11f)
            moveTo(4.3f, 11f)
            arcTo(7.7f, 7.7f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 19.7f, y1 = 11f)
            line(9f, 19.4f, 15f, 19.4f)
            line(13.5f, 11f, 18.5f, 3.5f)
        }
    }

    /** Library: four plates. */
    val Library: ImageVector by lazy {
        outline("Library") {
            rect(4f, 4f, 10.5f, 10.5f)
            rect(13.5f, 4f, 20f, 10.5f)
            rect(4f, 13.5f, 10.5f, 20f)
            rect(13.5f, 13.5f, 20f, 20f)
        }
    }

    /** Progress: an angle arc swept from a vertex. */
    val Progress: ImageVector by lazy {
        outline("Progress") {
            line(4f, 19.5f, 20.5f, 19.5f)
            line(4f, 19.5f, 15f, 5.5f)
            moveTo(12f, 19.5f)
            arcTo(8f, 8f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 8.95f, y1 = 13.2f)
        }
    }

    /** Plans: rows hung from a plumb rule. */
    val Plans: ImageVector by lazy {
        outline("Plans") {
            line(5f, 4f, 5f, 20f)
            line(9f, 7f, 19.5f, 7f)
            line(9f, 12f, 16.5f, 12f)
            line(9f, 17f, 19.5f, 17f)
        }
    }

    /** Store / open elsewhere: a box with an arrow out of it. */
    val OpenOut: ImageVector by lazy {
        outline("OpenOut") {
            moveTo(18f, 13.5f)
            lineTo(18f, 19f)
            lineTo(5f, 19f)
            lineTo(5f, 6f)
            lineTo(10.5f, 6f)
            line(13.5f, 4.5f, 19.5f, 4.5f)
            line(19.5f, 4.5f, 19.5f, 10.5f)
            line(19.5f, 4.5f, 11f, 13f)
        }
    }

    /** Drag handle: two short rules, for reordering. */
    val Grip: ImageVector by lazy {
        outline("Grip") {
            line(6f, 9.5f, 18f, 9.5f)
            line(6f, 14.5f, 18f, 14.5f)
        }
    }
}
