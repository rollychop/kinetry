package app.klabs.kinetry.core.coach

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Priority, persistence, minimum display, flicker and voice rules of [CueArbiter] under random input. */
class CueArbiterPropertyTest {
    private val bySafety = listOf(CueKey.HIPS_SAG.cue, CueKey.GO_LOWER.cue, CueKey.SLOW_DOWN.cue, CueKey.CHEST_UP.cue)

    @Test
    fun everyPairOfPrioritiesPicksTheHigher() {
        for (i in bySafety.indices) for (j in bySafety.indices) if (i != j) {
            val a = CueArbiter()
            var out: CueOutput? = null
            for (t in 0..600L step 33) out = a.update(t, listOf(bySafety[i], bySafety[j]))
            assertEquals(bySafety[minOf(i, j)].key, out!!.cue!!.key, "${bySafety[i].key} vs ${bySafety[j].key}")
        }
    }

    @Test
    fun allFourAtOnceShowsSafetyFirstThenDepthAfterItClears() {
        val a = CueArbiter()
        val shown = mutableListOf<String>()
        for (t in 0..6000L step 33) {
            val faults = if (t < 2500) bySafety else bySafety.drop(1)
            val o = a.update(t, faults)
            // Faults are present from the first frame, so "Looks good" never shows; nothing shows until they persist.
            val k = o.cue?.key ?: continue
            if (shown.lastOrNull() != k) shown += k
        }
        assertEquals(listOf(CueKey.HIPS_SAG.key, CueKey.GO_LOWER.key), shown)
    }

    @Test
    fun twoFaultsAlternatingEvery200msNeverShowOrSpeak() {
        val a = CueArbiter()
        for (t in 0..10_000L step 33) {
            val fault = if ((t / 200) % 2 == 0L) CueKey.CHEST_UP.cue else CueKey.HEELS_DOWN.cue
            val o = a.update(t, listOf(fault))
            // A fault is always pending, so neither a fault nor "Looks good" shows.
            assertNull(o.cue, "t=$t")
            assertNull(o.spoken, "t=$t")
        }
    }

    @Test
    fun twoFaultsAlternatingEvery600msEachStayAtLeast1500ms() {
        val a = CueArbiter()
        var last: String? = null
        var lastChange = 0L
        val faultsShown = mutableListOf<String>()
        for (t in 0..12_000L step 33) {
            val fault = if ((t / 600) % 2 == 0L) CueKey.CHEST_UP.cue else CueKey.HEELS_DOWN.cue
            val o = a.update(t, listOf(fault))
            val k = o.cue?.key ?: continue
            assertTrue(k != CueKey.LOOKS_GOOD.key, "'Looks good' shown at $t with a fault present")
            if (k != last) {
                if (last != null) assertTrue(t - lastChange >= 1500, "$last replaced after ${t - lastChange} ms")
                faultsShown += k
                last = k; lastChange = t
            }
        }
        assertTrue(faultsShown.size in 5..8, "fault cues shown: $faultsShown")
    }

    @Test
    fun looksGoodIsNotSpokenWhileAFaultIsPresent() {
        val a = CueArbiter()
        for (t in 0..12_000L step 33) {
            val fault = if ((t / 600) % 2 == 0L) CueKey.CHEST_UP.cue else CueKey.HEELS_DOWN.cue
            val o = a.update(t, listOf(fault))
            assertTrue(o.cue?.key != CueKey.LOOKS_GOOD.key, "'Looks good' shown at $t with ${fault.key} present")
            assertTrue(o.spoken?.key != CueKey.LOOKS_GOOD.key, "'Looks good' spoken at $t with ${fault.key} present")
        }
    }

    @Test
    fun looksGoodIsSpokenAtMostOncePer8sOfCorrections() {
        val a = CueArbiter()
        var spoken = 0
        var lastSpoken = -100_000L
        // A fault for 1 s, then 1 s clean, over and over: each correction may say "Looks good", but not within 8 s.
        for (t in 0..40_000L step 33) {
            val fault = if ((t / 2000) % 2 == 0L) listOf(CueKey.CHEST_UP.cue) else emptyList()
            val o = a.update(t, fault)
            if (o.spoken?.key == CueKey.LOOKS_GOOD.key) {
                assertTrue(t - lastSpoken >= 8000, "'Looks good' spoken again after ${t - lastSpoken} ms")
                lastSpoken = t; spoken++
            }
        }
        assertTrue(spoken in 3..5, "spoken $spoken times")
    }

    @Test
    fun looksGoodIsNeverShownWhileNotTracking() {
        val a = CueArbiter()
        for (t in 0..1000L step 33) assertEquals(CueKey.LOOKS_GOOD.key, a.update(t, emptyList()).cue?.key)
        for (t in 1033..1500L step 33) assertNull(a.update(t, emptyList(), tracking = false).cue, "t=$t")
        // Tracking again: "Looks good" returns silently.
        val back = a.update(1533, emptyList())
        assertEquals(CueKey.LOOKS_GOOD.key, back.cue?.key)
        assertNull(back.spoken)
    }

    @Test
    fun shownCountsIsASnapshot() {
        val a = CueArbiter()
        for (t in 0..600L step 33) a.update(t, listOf(CueKey.CHEST_UP.cue))
        val snap = a.shownCounts
        for (t in 633..3000L step 33) a.update(t, emptyList())
        assertEquals(mapOf(CueKey.CHEST_UP.key to 1), snap)
        assertEquals(2, a.shownCounts.size)
    }

    @Test
    fun randomInputKeepsEveryRule() {
        val pool = listOf(CueKey.HIPS_SAG.cue, CueKey.DONT_ARCH.cue, CueKey.GO_LOWER.cue, CueKey.SLOW_DOWN.cue, CueKey.CHEST_UP.cue, CueKey.HEELS_DOWN.cue)
        val good = CueKey.LOOKS_GOOD.key
        for (seed in 1..60) {
            val r = Random(seed)
            val a = CueArbiter()
            val active = mutableSetOf<Cue>()
            val presentSince = HashMap<String, Long>()
            val oneShotAt = HashMap<String, Long>()
            val lastSpoken = HashMap<String, Long>()
            var shown: Cue? = null
            var shownAt = 0L
            var t = 0L
            repeat(1500) { frame ->
                t += r.nextLong(15, 70)
                // Faults switch on and off with random durations (some shorter than 400 ms).
                if (r.nextInt(12) == 0) pool.random(r).let { if (!active.remove(it)) active += it }
                val shots = if (r.nextInt(80) == 0) listOf(listOf(CueKey.GO_LOWER.cue, CueKey.SLOW_DOWN.cue, CueKey.STAND_TALL.cue).random(r)) else emptyList()
                presentSince.keys.retainAll(active.map { it.key }.toSet())
                active.forEach { presentSince.getOrPut(it.key) { t } }
                shots.forEach { oneShotAt[it.key] = t }

                val o = a.update(t, active.toList(), shots)
                val cue = o.cue
                if (cue == null) {
                    assertTrue(active.isNotEmpty() || frame == 0, "seed $seed frame $frame: nothing shown with no fault present")
                    assertNull(o.spoken)
                    if (shown?.key == good) shown = null
                    return@repeat
                }
                if (cue.key == good) assertTrue(active.isEmpty(), "seed $seed frame $frame: 'Looks good' with ${active.map { it.key }} present")
                val changed = cue.key != shown?.key
                if (!changed) assertNull(o.spoken, "seed $seed frame $frame: spoken without a change")
                if (changed) {
                    if (shown != null && shown!!.key != good) {
                        assertTrue(t - shownAt >= 1500, "seed $seed: ${shown!!.key} replaced after ${t - shownAt} ms")
                    }
                    if (cue.key != good) {
                        val persisted = presentSince[cue.key]?.let { t - it >= 400 } ?: false
                        val fresh = oneShotAt[cue.key]?.let { t - it <= 3000 } ?: false
                        assertTrue(persisted || fresh, "seed $seed: ${cue.key} shown without 400 ms persistence or a one-shot")
                        val recent = lastSpoken[cue.key]?.let { t - it < 4000 } ?: false
                        if (recent) assertNull(o.spoken, "seed $seed: ${cue.key} re-spoken") else assertEquals(cue, o.spoken, "seed $seed frame $frame")
                    } else {
                        // "Looks good" is spoken only as a correction of a shown fault, at most every 8 s.
                        val recent = lastSpoken[good]?.let { t - it < 8000 } ?: false
                        val correction = shown != null && shown!!.key != good
                        if (recent || !correction) assertNull(o.spoken, "seed $seed: 'Looks good' spoken") else assertEquals(cue, o.spoken)
                    }
                    if (o.spoken != null) lastSpoken[cue.key] = t
                    shown = cue; shownAt = t
                }
            }
        }
    }

    @Test
    fun oneShotDuringMinimumDisplayStillShowsLater() {
        val a = CueArbiter()
        for (t in 0..500L step 50) a.update(t, listOf(CueKey.CHEST_UP.cue))
        a.update(550, listOf(CueKey.CHEST_UP.cue), listOf(CueKey.GO_LOWER.cue))
        var seen = false
        for (t in 600..3000L step 50) if (a.update(t, emptyList()).cue?.key == CueKey.GO_LOWER.key) seen = true
        assertTrue(seen, "the depth one-shot raised during the minimum display was lost")
    }

    @Test
    fun resetForgetsVoiceHistory() {
        val a = CueArbiter()
        for (t in 0..500L step 50) a.update(t, listOf(CueKey.CHEST_UP.cue))
        a.reset()
        var spoke = false
        for (t in 600..1200L step 50) if (a.update(t, listOf(CueKey.CHEST_UP.cue)).spoken?.key == CueKey.CHEST_UP.key) spoke = true
        assertTrue(spoke)
        assertEquals(1, a.shownCounts[CueKey.CHEST_UP.key])
    }
}
