package app.klabs.kinetry.core.cue

/**
 * Which bed plays for a hold (real-breath critique B3): Real breath when its loop is ready; Air for the whole hold
 * when it isn't ready by the time the hold's first breath is due, or when the takes can't be decoded or rendered. Never
 * silence, and never a switch mid-hold (a hold that started on Air stays on Air, also after a pause and resume: it
 * is known by [BreathBed.holdKey], not by its clock). Pure, so a JVM test covers the fallback.
 */
class BedChoice {
    private var airHold: String? = null

    /**
     * The style that plays for [bed] at [now] on [route]: null while Real breath is still rendering and the first
     * breath isn't due yet (nothing breathes before then anyway).
     */
    fun choose(bed: BreathBed, route: AudioRoute, realReady: Boolean, realFailed: Boolean, now: Long): BreathStyle? {
        val style = bed.style.resolve(route)
        if (style != BreathStyle.REAL) return style
        if (realFailed || airHold == bed.holdKey) return BreathStyle.airFor(route)
        if (realReady) return BreathStyle.REAL
        if (now >= bed.zeroMs + bed.startMs - GRACE_MS) {
            airHold = bed.holdKey
            return BreathStyle.airFor(route)
        }
        return null
    }

    companion object {
        /** Real breath has until this long before the first breath to be ready. */
        const val GRACE_MS = 150L
    }
}
