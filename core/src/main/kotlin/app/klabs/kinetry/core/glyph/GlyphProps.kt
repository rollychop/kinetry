package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.geom.Rect
import app.klabs.kinetry.core.geom.Vec2
import app.klabs.kinetry.core.glyph.GlyphPoint as P

/** How a prop shape is drawn. */
enum class PropStyle {
    /** A bar or handle: ink, about the limb stroke. */
    BAR,

    /** A weight plate, bell or dumbbell head: ink outline filled with the tile colour. */
    PLATE,

    /** Bench, step, chair or wall: a thin muted outline. */
    FURNITURE,

    /** Band or strap: a thin line in the working colour. */
    BAND,
}

/** One drawable piece of a prop, in glyph units. [front] shapes draw over the figure. */
sealed interface PropShape {
    val style: PropStyle
    val front: Boolean

    /** Box holding the shape. */
    val box: Rect

    data class Line(val a: Vec2, val b: Vec2, override val style: PropStyle, override val front: Boolean = false) : PropShape {
        override val box: Rect get() = Rect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
    }

    data class Circle(val c: Vec2, val r: Double, override val style: PropStyle, override val front: Boolean = false) : PropShape {
        override val box: Rect get() = Rect(c.x - r, c.y - r, c.x + r, c.y + r)
    }

    data class Box(val rect: Rect, override val style: PropStyle, override val front: Boolean = false) : PropShape {
        override val box: Rect get() = rect
    }
}

/**
 * Equipment drawn with a glyph where it defines the move (a bar on the back, a bench under the
 * body). Dynamic props follow the hands; fixed ones are placed from the first keyframe.
 */
enum class GlyphProp(val fixed: Boolean) {
    /** Barbell in the hands: a plate end-on (side view) or a bar with plates (front view). */
    BARBELL(false),

    /** Barbell across the upper back (back squat). */
    BARBELL_BACK(false),

    /** Barbell on the front of the shoulders (front squat). */
    BARBELL_FRONT(false),

    /** Barbell across the hips (hip thrust). */
    BARBELL_HIPS(false),

    /** A dumbbell in each hand. */
    DUMBBELLS(false),

    /** One dumbbell held in both hands. */
    DUMBBELL(false),

    /** A kettlebell in the hands, hanging along the forearms. */
    KETTLEBELL(false),

    /** Flat bench under the back. */
    BENCH(true),

    /** Incline bench: a seat under the hips and a backrest along the torso. */
    BENCH_INCLINE(true),

    /** Bench or box under the hands. */
    BENCH_HANDS(true),

    /** Bench under the shoulders (hip thrust). */
    BENCH_SHOULDERS(true),

    /** Bench under the rear foot (Bulgarian split squat). */
    BENCH_REAR_FOOT(true),

    /** Bench or box under the feet (decline push-up). */
    BENCH_FEET(true),

    /** Step or box under the near (front) foot. */
    STEP(true),

    /** A seat under the hips. */
    SEAT(true),

    /** A chair under the hips, backrest behind. */
    CHAIR(true),

    /** A chair in front, hands on its backrest. */
    CHAIR_HANDS(true),

    /** A fixed bar at the hands (pull-up bar). */
    PULLUP_BAR(true),

    /** A handle bar at the hands with a cable (pulldown, cable row). */
    CABLE_BAR(false),

    /** A wall just behind the back. */
    WALL_BACK(true),

    /** A wall (or sofa back) behind the rearmost point: the rear shin rests on it (couch stretch). */
    WALL_REAR(true),

    /** A wall at the front-most hand or foot. */
    WALL_FRONT(true),

    /** A door frame through the near hand. */
    DOOR_FRAME(true),

    /** A band between the hands. */
    BAND(false),

    /** A strap from the near hand to the near foot. */
    STRAP(false),

    /** A machine foot plate across the near foot, square to the hip-to-foot line (leg press, rowing machine). */
    FOOTPLATE(false),

    /** A water bottle in the near hand. */
    BOTTLE(false),

    /** A band from the hands back to a post beside the person at chest height (Pallof press). */
    BAND_ANCHOR(false),

    /** A rope from the hands forward to a post at head height (face pull). */
    ROPE_FRONT(false),

    /** A stationary bike: saddle, seat post, crank circle between the feet and the handlebar. */
    BIKE(true),
    ;

    /** Shapes for [f]; fixed props use [ref] (the first keyframe) so they stay put. */
    fun shapes(f: GlyphFigure, ref: GlyphFigure): List<PropShape> {
        val g = if (fixed) ref else f
        val side = g.view == GlyphView.SIDE
        fun hands() = Vec2.mid(g[P.L_WRIST], g[P.R_WRIST])
        fun forward(from: P, to: P): Vec2 = (g[to] - g[from]).let { it * (1.0 / it.length.coerceAtLeast(1e-9)) }
        return when (this) {
            BARBELL -> if (side) plate(g[P.L_WRIST] + forward(P.L_ELBOW, P.L_WRIST) * 0.02, PLATE_R) else frontBar(g)
            BARBELL_BACK -> plate(g[P.L_SHOULDER] + Vec2(-0.075, -0.01).rot(g), PLATE_R)
            BARBELL_FRONT -> plate(g[P.L_SHOULDER] + Vec2(0.08, -0.005).rot(g), PLATE_R * 0.8)
            BARBELL_HIPS -> plate(g.pelvis + Vec2(0.0, -0.06).rot(g), PLATE_R)
            DUMBBELLS -> if (side) {
                listOf(P.R_WRIST to P.R_ELBOW, P.L_WRIST to P.L_ELBOW).map { (w, e) ->
                    PropShape.Circle(g[w] + forward(e, w) * 0.015, DB_R, PropStyle.PLATE, front = w == P.L_WRIST)
                }
            } else {
                listOf(P.L_WRIST, P.R_WRIST).flatMap { frontDumbbell(g[it]) }
            }
            DUMBBELL -> if (side) {
                val c = hands() + forward(P.L_ELBOW, P.L_WRIST) * 0.02
                listOf(
                    PropShape.Line(c + Vec2(0.0, -0.045), c + Vec2(0.0, 0.045), PropStyle.BAR, front = true),
                    PropShape.Box(Rect(c.x - 0.03, c.y - 0.065, c.x + 0.03, c.y - 0.035), PropStyle.PLATE, front = true),
                    PropShape.Box(Rect(c.x - 0.03, c.y + 0.035, c.x + 0.03, c.y + 0.065), PropStyle.PLATE, front = true),
                )
            } else {
                frontDumbbell(hands())
            }
            KETTLEBELL -> {
                val w = hands()
                val c = w + Vec2(0.0, 0.065)
                listOf(
                    PropShape.Line(w + Vec2(-0.02, 0.0), c + Vec2(-0.03, -0.035), PropStyle.BAR, front = true),
                    PropShape.Line(w + Vec2(0.02, 0.0), c + Vec2(0.03, -0.035), PropStyle.BAR, front = true),
                    PropShape.Circle(c, 0.045, PropStyle.PLATE, front = true),
                )
            }
            BENCH -> {
                val a = g[P.L_SHOULDER]
                val b = g.pelvis
                val top = maxOf(a.y, b.y) + 0.03
                bench(minOf(a.x, b.x) - 0.05, maxOf(a.x, b.x) + 0.08, top)
            }
            BENCH_INCLINE -> {
                val hip = g.pelvis
                val sh = g[P.L_SHOULDER]
                val axis = (sh - hip).let { it * (1.0 / it.length) }
                val back = Vec2(axis.y, -axis.x).let { if (it.x > 0) it * -1.0 else it } * 0.035
                val seatTop = hip.y + 0.03
                bench(hip.x - 0.08, hip.x + 0.12, seatTop) +
                    PropShape.Line(hip + back + axis * -0.02, sh + back + axis * 0.08, PropStyle.FURNITURE)
            }
            BENCH_HANDS -> {
                val w = g[P.L_WRIST]
                bench(w.x - 0.12, w.x + 0.1, w.y + 0.02)
            }
            BENCH_SHOULDERS -> {
                val s = g[P.L_SHOULDER]
                bench(s.x - 0.16, s.x + 0.05, s.y + 0.035)
            }
            BENCH_REAR_FOOT -> {
                val a = g[P.R_ANKLE]
                bench(a.x - 0.16, a.x + 0.05, a.y + 0.02)
            }
            BENCH_FEET -> {
                val a = g[P.L_ANKLE]
                bench(a.x - 0.12, a.x + 0.06, a.y + 0.025)
            }
            STEP -> {
                val a = g[P.L_ANKLE]
                listOf(PropShape.Box(Rect(a.x - 0.07, a.y + 0.012, a.x + 0.17, 1.0), PropStyle.FURNITURE))
            }
            SEAT -> {
                val p = g.pelvis
                bench(p.x - 0.1, p.x + 0.1, p.y + 0.03)
            }
            CHAIR -> {
                val p = g.pelvis
                val top = p.y + 0.03
                bench(p.x - 0.1, p.x + 0.1, top) +
                    PropShape.Line(Vec2(p.x - 0.1, top), Vec2(p.x - 0.11, top - 0.26), PropStyle.FURNITURE)
            }
            CHAIR_HANDS -> {
                val w = hands()
                val seat = 1.0 - 0.24
                bench(w.x, w.x + 0.18, seat) +
                    PropShape.Line(Vec2(w.x, seat), Vec2(w.x, w.y + 0.015), PropStyle.FURNITURE)
            }
            PULLUP_BAR, CABLE_BAR -> {
                val w = hands()
                val y = minOf(g[P.L_WRIST].y, g[P.R_WRIST].y) - 0.012
                val half = if (side) 0.07 else (kotlin.math.abs(g[P.L_WRIST].x - g[P.R_WRIST].x) / 2 + 0.07)
                val bar = PropShape.Line(Vec2(w.x - half, y), Vec2(w.x + half, y), PropStyle.BAR, front = this == CABLE_BAR)
                if (this == PULLUP_BAR) listOf(bar) else listOf(bar, PropShape.Line(Vec2(w.x, y), Vec2(w.x, y - 0.35), PropStyle.FURNITURE))
            }
            WALL_BACK -> {
                val x = minOf(g[P.NECK].x, g.pelvis.x, g[P.L_SHOULDER].x) - 0.035
                listOf(PropShape.Line(Vec2(x, 1.0), Vec2(x, g.bounds.top - 0.06), PropStyle.FURNITURE))
            }
            WALL_REAR -> {
                val x = g.points.minOf { it.x } - 0.015
                listOf(PropShape.Line(Vec2(x, 1.0), Vec2(x, g.bounds.top - 0.06), PropStyle.FURNITURE))
            }
            WALL_FRONT -> {
                val x = maxOf(g[P.L_WRIST].x, g[P.R_WRIST].x, g[P.L_ANKLE].x, g[P.R_ANKLE].x, g.feet.maxOf { it.toe.x }) + 0.015
                listOf(PropShape.Line(Vec2(x, 1.0), Vec2(x, g.bounds.top - 0.06), PropStyle.FURNITURE))
            }
            DOOR_FRAME -> {
                val x = g[P.L_WRIST].x + 0.015
                listOf(PropShape.Line(Vec2(x, 1.0), Vec2(x, g.bounds.top - 0.06), PropStyle.FURNITURE))
            }
            BAND -> listOf(PropShape.Line(g[P.L_WRIST], g[P.R_WRIST], PropStyle.BAND, front = true))
            STRAP -> listOf(PropShape.Line(g[P.L_WRIST], g.feet.first().toe, PropStyle.BAND, front = true))
            FOOTPLATE -> {
                val a = g[P.L_ANKLE]
                val along = forward(P.L_HIP, P.L_ANKLE)
                val across = Vec2(-along.y, along.x)
                val c = a + along * 0.03
                listOf(PropShape.Line(c - across * 0.1, c + across * 0.1, PropStyle.FURNITURE, front = true))
            }
            BOTTLE -> {
                val w = g[P.L_WRIST]
                listOf(PropShape.Box(Rect(w.x - 0.018, w.y - 0.03, w.x + 0.018, w.y + 0.075), PropStyle.PLATE, front = true))
            }
            BAND_ANCHOR -> {
                // The post stays where the first keyframe puts it; the band follows the hands.
                val x = ref.pelvis.x - 0.26
                val at = Vec2(x, ref[P.L_SHOULDER].y + 0.1)
                listOf(
                    PropShape.Line(Vec2(x, 1.0), Vec2(x, at.y - 0.12), PropStyle.FURNITURE),
                    PropShape.Line(at, hands(), PropStyle.BAND, front = true),
                )
            }
            ROPE_FRONT -> {
                val start = Vec2.mid(ref[P.L_WRIST], ref[P.R_WRIST])
                val x = start.x + 0.1
                val at = Vec2(x, ref[P.HEAD].y + 0.02)
                listOf(
                    PropShape.Line(Vec2(x, 1.0), Vec2(x, at.y - 0.1), PropStyle.FURNITURE),
                    PropShape.Line(at, hands(), PropStyle.BAND, front = true),
                )
            }
            BIKE -> {
                val p = g.pelvis
                val crank = Vec2.mid(g[P.L_ANKLE], g[P.R_ANKLE])
                // The pedals' circle, kept off the floor.
                val r = minOf((g[P.L_ANKLE] - g[P.R_ANKLE]).length / 2 + 0.01, 1.0 - crank.y - 0.03).coerceAtLeast(0.03)
                val bar = hands()
                val seat = Vec2(p.x, p.y + 0.035)
                listOf(
                    PropShape.Line(Vec2(seat.x - 0.06, seat.y), Vec2(seat.x + 0.05, seat.y), PropStyle.BAR),
                    PropShape.Line(seat, crank, PropStyle.FURNITURE),
                    PropShape.Line(crank, Vec2(bar.x + 0.02, bar.y + 0.03), PropStyle.FURNITURE),
                    PropShape.Line(Vec2(bar.x - 0.02, bar.y + 0.005), Vec2(bar.x + 0.05, bar.y + 0.005), PropStyle.BAR),
                    PropShape.Circle(crank, r, PropStyle.FURNITURE),
                    PropShape.Line(Vec2(crank.x, crank.y + r), Vec2(crank.x, 1.0), PropStyle.FURNITURE),
                    PropShape.Line(Vec2(crank.x - 0.2, 1.0), Vec2(crank.x + 0.2, 1.0), PropStyle.FURNITURE),
                )
            }
        }
    }

    private companion object {
        const val PLATE_R = 0.085
        const val DB_R = 0.035

        fun plate(c: Vec2, r: Double) = listOf(
            PropShape.Circle(c, r, PropStyle.PLATE),
            PropShape.Circle(c, r * 0.22, PropStyle.BAR),
        )

        fun frontBar(g: GlyphFigure): List<PropShape> {
            val l = g[P.R_WRIST]
            val r = g[P.L_WRIST]
            val y = (l.y + r.y) / 2
            val x0 = minOf(l.x, r.x) - 0.17
            val x1 = maxOf(l.x, r.x) + 0.17
            return listOf(
                PropShape.Line(Vec2(x0, y), Vec2(x1, y), PropStyle.BAR, front = true),
                PropShape.Box(Rect(x0 + 0.02, y - 0.075, x0 + 0.05, y + 0.075), PropStyle.PLATE, front = true),
                PropShape.Box(Rect(x1 - 0.05, y - 0.075, x1 - 0.02, y + 0.075), PropStyle.PLATE, front = true),
            )
        }

        fun frontDumbbell(c: Vec2): List<PropShape> = listOf(
            PropShape.Line(c + Vec2(-0.045, 0.0), c + Vec2(0.045, 0.0), PropStyle.BAR, front = true),
            PropShape.Box(Rect(c.x - 0.06, c.y - 0.03, c.x - 0.035, c.y + 0.03), PropStyle.PLATE, front = true),
            PropShape.Box(Rect(c.x + 0.035, c.y - 0.03, c.x + 0.06, c.y + 0.03), PropStyle.PLATE, front = true),
        )

        /** A bench: padded top box on two legs down to the floor. */
        fun bench(left: Double, right: Double, top: Double): List<PropShape> {
            val pad = minOf(0.045, (1.0 - top) * 0.4)
            val inset = (right - left) * 0.15
            return listOf(
                PropShape.Box(Rect(left, top, right, top + pad), PropStyle.FURNITURE),
                PropShape.Line(Vec2(left + inset, top + pad), Vec2(left + inset, 1.0), PropStyle.FURNITURE),
                PropShape.Line(Vec2(right - inset, top + pad), Vec2(right - inset, 1.0), PropStyle.FURNITURE),
            )
        }

        /** Rotates a torso-relative offset (x forward, y up when upright) with the torso. */
        fun Vec2.rot(g: GlyphFigure): Vec2 {
            val up = (g[P.NECK] - g.pelvis).let { it * (1.0 / it.length) }
            val fwd = Vec2(-up.y, up.x)
            return fwd * x + up * (-y)
        }
    }
}
