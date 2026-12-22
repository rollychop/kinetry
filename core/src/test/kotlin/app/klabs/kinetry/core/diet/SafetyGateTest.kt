package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SafetyGateTest {
    @Test fun birthdayQuestionOnlyAtEighteen() {
        assertTrue(Safety.needsBirthdayQuestion(2008, 2026))
        assertFalse(Safety.needsBirthdayQuestion(2007, 2026))
        assertFalse(Safety.needsBirthdayQuestion(2009, 2026))
    }

    @Test fun ageFromBirthYear() {
        assertEquals(17, Safety.age(2008, 2026, hadBirthday = false))
        assertEquals(18, Safety.age(2008, 2026, hadBirthday = true))
        assertEquals(30, Safety.age(1996, 2026, hadBirthday = false), "only 18 asks")
        assertEquals(AgeBand.MINOR, Safety.band(17))
        assertEquals(AgeBand.ADULT, Safety.band(18))
        assertEquals(AgeBand.SENIOR, Safety.band(65))
    }

    @Test fun birthYearRange() {
        assertTrue(Safety.validBirthYear(1990, 2026))
        assertFalse(Safety.validBirthYear(2027, 2026))
        assertFalse(Safety.validBirthYear(1899, 2026))
    }

    @Test fun underEighteenNeverGetsNumbers() {
        assertEquals(DietMode.DIARY_NO_NUMBERS, Safety.mode(16, NoTargetsReason.NONE, false, Goal.LOSE, true))
        assertEquals(DietMode.DIARY_NO_NUMBERS, Safety.mode(null, NoTargetsReason.NONE, false, Goal.LOSE, true))
    }

    @Test fun noTargetsReasons() {
        assertEquals(DietMode.TRACK, Safety.mode(30, NoTargetsReason.PREGNANCY_OR_BREASTFEEDING, false, Goal.MAINTAIN, true))
        assertEquals(DietMode.TRACK, Safety.mode(30, NoTargetsReason.HEALTH_CONDITION, false, Goal.MAINTAIN, true))
        // A missing answer (after a restore) shows no targets until asked again.
        assertEquals(DietMode.TRACK, Safety.mode(30, null, false, Goal.MAINTAIN, true))
        assertEquals(DietMode.TARGETS, Safety.mode(30, NoTargetsReason.NONE, false, Goal.MAINTAIN, true))
    }

    @Test fun trackWithoutWeightOrInJustTrack() {
        assertEquals(DietMode.TRACK, Safety.mode(30, NoTargetsReason.NONE, false, Goal.MAINTAIN, hasWeight = false))
        assertEquals(DietMode.TRACK, Safety.mode(30, NoTargetsReason.NONE, true, Goal.MAINTAIN, true))
        assertEquals(DietMode.TRACK, Safety.mode(30, NoTargetsReason.NONE, false, Goal.TRACK, true))
    }

    @Test fun onlyTheOutcomeIsKept() {
        assertEquals(NoTargetsReason.NONE, SafetyAnswers().reason)
        assertEquals(NoTargetsReason.HEALTH_CONDITION, SafetyAnswers(eatingDisorder = true).reason)
        assertEquals(NoTargetsReason.HEALTH_CONDITION, SafetyAnswers(healthCondition = true).reason)
        assertEquals(NoTargetsReason.PREGNANCY_OR_BREASTFEEDING, SafetyAnswers(pregnantOrBreastfeeding = true, eatingDisorder = true).reason)
    }

    @Test fun flagsAtMostOncePerFortnight() {
        val day = 86_400_000L
        assertTrue(Safety.canShowFlag(null, 0))
        assertFalse(Safety.canShowFlag(0, 13 * day))
        assertTrue(Safety.canShowFlag(0, 14 * day))
    }
}
