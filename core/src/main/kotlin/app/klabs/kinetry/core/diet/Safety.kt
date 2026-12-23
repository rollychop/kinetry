package app.klabs.kinetry.core.diet

/** Why a person gets no targets (docs/diet-plan.md §3.2). Only this outcome is stored, never which box was ticked. */
enum class NoTargetsReason { NONE, PREGNANCY_OR_BREASTFEEDING, HEALTH_CONDITION }

/** The optional question's answers (§2.1 step 1). Serializable only so a half-filled form survives process death. */
@kotlinx.serialization.Serializable
data class SafetyAnswers(
    val pregnantOrBreastfeeding: Boolean = false,
    val eatingDisorder: Boolean = false,
    val healthCondition: Boolean = false,
) {
    /** The stored outcome: pregnancy first (its own copy), then the two health boxes as one reason. */
    val reason: NoTargetsReason
        get() = when {
            pregnantOrBreastfeeding -> NoTargetsReason.PREGNANCY_OR_BREASTFEEDING
            eatingDisorder || healthCondition -> NoTargetsReason.HEALTH_CONDITION
            else -> NoTargetsReason.NONE
        }
}

/** Age bands for the diet module (§3.1). */
enum class AgeBand { MINOR, ADULT, SENIOR }

/** How the diet screens behave (§3.1, §3.2, §2.10). */
enum class DietMode {
    /** Under 18: a food diary with portions only. No kcal, no targets, no Body tab. */
    DIARY_NO_NUMBERS,
    /** Totals but no targets: Just track, no weight yet, or a no-targets reason. */
    TRACK,
    /** Energy, protein, fibre and water targets. */
    TARGETS,
}

object Safety {
    const val ADULT_AGE = 18
    const val SENIOR_AGE = 65
    const val FLAG_GAP_DAYS = 14
    const val MIN_BIRTH_YEAR = 1900

    /** A plausible four-digit birth year (no future years). */
    fun validBirthYear(year: Int, currentYear: Int): Boolean = year in MIN_BIRTH_YEAR..currentYear

    /** "Have you had your birthday this year?" is asked only when the year alone gives exactly 18. */
    fun needsBirthdayQuestion(birthYear: Int, currentYear: Int): Boolean = currentYear - birthYear == ADULT_AGE

    /** Age from the birth year; at exactly 18 a "no" to the birthday question makes it 17. */
    fun age(birthYear: Int, currentYear: Int, hadBirthday: Boolean? = null): Int {
        val a = currentYear - birthYear
        return if (a == ADULT_AGE && hadBirthday == false) a - 1 else a
    }

    /**
     * The age the diet screens use (§3.1), or null without a valid birth year (no age: the diary without numbers).
     * At exactly 18 by year the birthday answer counts only if it was given this year ([answeredYear]); a missing
     * or old answer (the year rolled over since it was given) counts as 17 until the question is answered again.
     */
    fun effectiveAge(birthYear: Int?, currentYear: Int, hadBirthday: Boolean?, answeredYear: Int?): Int? {
        if (birthYear == null || !validBirthYear(birthYear, currentYear)) return null
        if (needsBirthdayQuestion(birthYear, currentYear)) {
            val answer = hadBirthday?.takeIf { answeredYear == currentYear }
            return if (answer == true) ADULT_AGE else ADULT_AGE - 1
        }
        return currentYear - birthYear
    }

    /** At exactly 18 by year with no answer given this year: the Log asks "Have you had your birthday this year?". */
    fun birthdayAnswerDue(birthYear: Int?, currentYear: Int, answeredYear: Int?): Boolean =
        birthYear != null && validBirthYear(birthYear, currentYear) && needsBirthdayQuestion(birthYear, currentYear) && answeredYear != currentYear

    fun band(age: Int): AgeBand = when {
        age < ADULT_AGE -> AgeBand.MINOR
        age >= SENIOR_AGE -> AgeBand.SENIOR
        else -> AgeBand.ADULT
    }

    /**
     * The mode: under 18 always gets the diary without numbers; targets need an adult with a weight, a goal other
     * than Just track, Just track mode off, and a stored safety answer of NONE ([reason] null means the answer is
     * missing, as after a restore: no targets until it is asked again).
     */
    fun mode(age: Int?, reason: NoTargetsReason?, justTrack: Boolean, goal: Goal?, hasWeight: Boolean): DietMode = when {
        age == null || band(age) == AgeBand.MINOR -> DietMode.DIARY_NO_NUMBERS
        justTrack || goal == null || goal == Goal.TRACK || !hasWeight -> DietMode.TRACK
        reason != NoTargetsReason.NONE -> DietMode.TRACK
        else -> DietMode.TARGETS
    }

    /** A gentle flag of one kind is shown at most once per 14 days (§3.4). */
    fun canShowFlag(lastShownMs: Long?, nowMs: Long): Boolean =
        lastShownMs == null || nowMs - lastShownMs >= FLAG_GAP_DAYS * 86_400_000L
}
