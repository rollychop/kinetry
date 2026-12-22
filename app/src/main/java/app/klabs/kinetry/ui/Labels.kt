package app.klabs.kinetry.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.BodyRegion
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Equipment
import app.klabs.kinetry.core.content.Level
import app.klabs.kinetry.core.content.Muscle
import app.klabs.kinetry.core.training.Insight
import app.klabs.kinetry.core.training.InsightKind

/* Display names for content enums. Exercise text itself stays English in v1 (content.md). */

@StringRes
fun disciplineRes(d: Discipline): Int = when (d) {
    Discipline.STRENGTH -> R.string.discipline_strength
    Discipline.YOGA -> R.string.discipline_yoga
    Discipline.MOBILITY -> R.string.discipline_mobility
    Discipline.CARDIO -> R.string.discipline_cardio
}

@Composable
fun disciplineLabel(d: Discipline): String = stringResource(disciplineRes(d))

/** Disciplines in the order the UI lists them (B8 chip row). */
val DisciplineOrder = listOf(Discipline.STRENGTH, Discipline.YOGA, Discipline.MOBILITY, Discipline.CARDIO)

@StringRes
fun equipmentRes(e: Equipment): Int = when (e) {
    Equipment.NONE -> R.string.equipment_none
    Equipment.MAT -> R.string.equipment_mat
    Equipment.DUMBBELL -> R.string.equipment_dumbbell
    Equipment.BARBELL -> R.string.equipment_barbell
    Equipment.BENCH -> R.string.equipment_bench
    Equipment.PULLUP_BAR -> R.string.equipment_pullup_bar
    Equipment.KETTLEBELL -> R.string.equipment_kettlebell
    Equipment.CABLE -> R.string.equipment_cable
    Equipment.MACHINE -> R.string.equipment_machine
    Equipment.BAND -> R.string.equipment_band
    Equipment.JUMP_ROPE -> R.string.equipment_jump_rope
    Equipment.BLOCK -> R.string.equipment_block
    Equipment.WALL -> R.string.equipment_wall
    Equipment.STRAP -> R.string.equipment_strap
    Equipment.CHAIR -> R.string.equipment_chair
}

@Composable
fun equipmentLabel(e: Equipment): String = stringResource(equipmentRes(e))

/** Short mono form for tile meta lines (`DB`). */
@StringRes
fun equipmentShortRes(e: Equipment): Int = when (e) {
    Equipment.NONE -> R.string.equipment_short_none
    Equipment.MAT -> R.string.equipment_short_mat
    Equipment.DUMBBELL -> R.string.equipment_short_dumbbell
    Equipment.BARBELL -> R.string.equipment_short_barbell
    Equipment.BENCH -> R.string.equipment_short_bench
    Equipment.PULLUP_BAR -> R.string.equipment_short_pullup_bar
    Equipment.KETTLEBELL -> R.string.equipment_short_kettlebell
    Equipment.CABLE -> R.string.equipment_short_cable
    Equipment.MACHINE -> R.string.equipment_short_machine
    Equipment.BAND -> R.string.equipment_short_band
    Equipment.JUMP_ROPE -> R.string.equipment_short_jump_rope
    Equipment.BLOCK -> R.string.equipment_short_block
    Equipment.WALL -> R.string.equipment_short_wall
    Equipment.STRAP -> R.string.equipment_short_strap
    Equipment.CHAIR -> R.string.equipment_short_chair
}

@StringRes
fun regionRes(r: BodyRegion): Int = when (r) {
    BodyRegion.CHEST -> R.string.region_chest
    BodyRegion.BACK -> R.string.region_back
    BodyRegion.SHOULDERS -> R.string.region_shoulders
    BodyRegion.ARMS -> R.string.region_arms
    BodyRegion.CORE -> R.string.region_core
    BodyRegion.HIPS -> R.string.region_hips
    BodyRegion.LEGS -> R.string.region_legs
    BodyRegion.FULL_BODY -> R.string.region_full_body
}

@Composable
fun regionLabel(r: BodyRegion): String = stringResource(regionRes(r))

@StringRes
fun levelRes(l: Level): Int = when (l) {
    Level.BEGINNER -> R.string.level_beginner
    Level.INTERMEDIATE -> R.string.level_intermediate
    Level.ADVANCED -> R.string.level_advanced
}

@Composable
fun levelLabel(l: Level): String = stringResource(levelRes(l))

@StringRes
fun muscleRes(m: Muscle): Int = when (m) {
    Muscle.QUADS -> R.string.muscle_quads
    Muscle.HAMSTRINGS -> R.string.muscle_hamstrings
    Muscle.CALVES -> R.string.muscle_calves
    Muscle.GLUTES -> R.string.muscle_glutes
    Muscle.ADDUCTORS -> R.string.muscle_adductors
    Muscle.HIP_FLEXORS -> R.string.muscle_hip_flexors
    Muscle.CORE -> R.string.muscle_core
    Muscle.OBLIQUES -> R.string.muscle_obliques
    Muscle.LOWER_BACK -> R.string.muscle_lower_back
    Muscle.UPPER_BACK -> R.string.muscle_upper_back
    Muscle.LATS -> R.string.muscle_lats
    Muscle.CHEST -> R.string.muscle_chest
    Muscle.SHOULDERS -> R.string.muscle_shoulders
    Muscle.TRICEPS -> R.string.muscle_triceps
    Muscle.BICEPS -> R.string.muscle_biceps
    Muscle.FOREARMS -> R.string.muscle_forearms
    Muscle.FULL_BODY -> R.string.muscle_full_body
    Muscle.CARDIO -> R.string.muscle_cardio
}

@Composable
fun muscleLabel(m: Muscle): String = stringResource(muscleRes(m))

@StringRes
fun sectionRes(s: LibrarySection): Int = when (s) {
    LibrarySection.SQUAT_LUNGE -> R.string.section_squat_lunge
    LibrarySection.HINGE -> R.string.section_hinge
    LibrarySection.PUSH -> R.string.section_push
    LibrarySection.PULL -> R.string.section_pull
    LibrarySection.ARMS -> R.string.section_arms
    LibrarySection.CORE -> R.string.section_core
    LibrarySection.CARDIO_RUN -> R.string.section_cardio_run
    LibrarySection.CARDIO_CONDITIONING -> R.string.section_cardio_conditioning
    LibrarySection.YOGA_STANDING -> R.string.section_yoga_standing
    LibrarySection.YOGA_FLOOR -> R.string.section_yoga_floor
    LibrarySection.YOGA_SEATED -> R.string.section_yoga_seated
    LibrarySection.MOBILITY_LOWER -> R.string.section_mobility_lower
    LibrarySection.MOBILITY_SPINE -> R.string.section_mobility_spine
    LibrarySection.MOBILITY_UPPER -> R.string.section_mobility_upper
}

/**
 * A plan day's name for the UI: short codes are localised ("Day A" → "दिन A", "Phase 1 (weeks 1-3)" →
 * "Phase 1"); descriptive names come from the content as they are.
 */
@Composable
fun dayLabel(name: String): String {
    val code = SessionMath.dayCode(name) ?: return name
    return when (code.first) {
        "day" -> stringResource(R.string.day_letter, code.second)
        "upper" -> stringResource(R.string.day_upper, code.second)
        "lower" -> stringResource(R.string.day_lower, code.second)
        "circuit" -> stringResource(R.string.day_circuit, code.second)
        else -> stringResource(R.string.day_phase, code.second)
    }
}

/** An insight sentence from core, in the current language (plural forms where it has a quantity). */
@Composable
fun insightText(i: Insight): String {
    val kg = stringResource(R.string.unit_kg)
    val lb = stringResource(R.string.unit_lb)
    val grouping = java.text.NumberFormat.getIntegerInstance(java.util.Locale.getDefault())
    // Core gives unit symbols and plain numbers; show the unit in this language and group big numbers.
    val a = i.args.map { v ->
        when {
            v == "kg" -> kg
            v == "lb" -> lb
            v.toLongOrNull()?.let { it >= 1000 } == true -> grouping.format(v.toLong())
            else -> v
        }
    }.toTypedArray<Any>()
    val q = i.quantity ?: 0
    return when (i.kind) {
        InsightKind.E1RM_UP -> pluralStringResource(R.plurals.insight_e1rm_up, q, *a)
        InsightKind.E1RM_STEADY -> stringResource(R.string.insight_e1rm_steady, *a)
        InsightKind.E1RM_BELOW_BEST -> stringResource(R.string.insight_e1rm_below_best, *a)
        InsightKind.E1RM_FIRST -> stringResource(R.string.insight_e1rm_first, *a)
        InsightKind.VOLUME_UP -> pluralStringResource(R.plurals.insight_volume_up, q, *a)
        InsightKind.VOLUME_UP_BY -> pluralStringResource(R.plurals.insight_volume_up_by, q, *a)
        InsightKind.VOLUME_TOTAL -> stringResource(R.string.insight_volume_total, *a)
        InsightKind.MINUTES_UP -> pluralStringResource(R.plurals.insight_minutes_up, q, *a)
        InsightKind.MINUTES_TOTAL -> pluralStringResource(R.plurals.insight_minutes_total, q, *a)
        InsightKind.SESSION_LONGER -> pluralStringResource(R.plurals.insight_session_longer, q, *a)
        InsightKind.SESSION_LONGEST -> pluralStringResource(R.plurals.insight_session_longest, q, *a)
        InsightKind.SESSION_COUNT -> pluralStringResource(R.plurals.insight_session_count, q, *a)
        InsightKind.FORM_FIRST -> stringResource(R.string.insight_form_first, *a)
        InsightKind.FORM_UP -> stringResource(R.string.insight_form_up, *a)
        InsightKind.FORM_STEADY -> pluralStringResource(R.plurals.insight_form_steady, q, *a)
        InsightKind.NO_DATA -> stringResource(R.string.insight_no_data, *a)
    }
}
