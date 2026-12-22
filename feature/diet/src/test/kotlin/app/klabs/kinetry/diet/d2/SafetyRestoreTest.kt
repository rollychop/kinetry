package app.klabs.kinetry.diet.d2

import app.klabs.kinetry.core.diet.DietMode
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.SafetyStore
import app.klabs.kinetry.diet.ui.DietUi
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/diet-plan.md §3.2: the safety answer lives only in no_backup/diet/safety.json, holds only the outcome,
 * and after a restore (file missing) setup asks again before any target shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SafetyRestoreTest {
    private val context = RuntimeEnvironment.getApplication()
    private val file = File(context.noBackupFilesDir, SafetyStore.PATH)
    private val today = LocalDate.of(2026, 12, 22)
    private val profile = DietProfile(birthYear = 1996, sexForEstimate = "F", heightCm = 160.0, activity = "LIGHT", goal = "MAINTAIN")

    @Test fun answerIsKeptInNoBackupAsTheOutcomeOnly() {
        file.delete()
        val store = SafetyStore(file)
        assertNull(store.reason.value)
        store.save(NoTargetsReason.HEALTH_CONDITION)
        assertTrue(file.path.startsWith(context.noBackupFilesDir.path), "never in diet.db, DataStore or backed-up files")
        assertEquals("{\"reason\":\"HEALTH_CONDITION\"}", file.readText())
        assertEquals(NoTargetsReason.HEALTH_CONDITION, SafetyStore(file).reason.value, "read back after a restart")
        assertFalse(File(file.parentFile, file.name + ".tmp").exists())
    }

    @Test fun afterARestoreTheQuestionIsAskedAgainBeforeTargets() {
        file.delete()
        val restored = SafetyStore(file)
        val ui = DietUi(profile = profile, safety = restored.reason.value, weightKg = 58.0, today = today)
        assertTrue(ui.needsSafetyAnswer)
        assertEquals(DietMode.TRACK, ui.mode)
        assertNull(ui.targets)
        restored.save(NoTargetsReason.NONE)
        val answered = ui.copy(safety = restored.reason.value)
        assertFalse(answered.needsSafetyAnswer)
        assertEquals(DietMode.TARGETS, answered.mode)
        assertNotNull(answered.targets?.kcal)
    }

    @Test fun clearRemovesTheFile() {
        val store = SafetyStore(file)
        store.save(NoTargetsReason.PREGNANCY_OR_BREASTFEEDING)
        store.clear()
        assertFalse(file.exists())
        assertNull(store.reason.value)
    }

    @Test fun underEighteenNeverSeesNumbersWhateverTheAnswer() {
        val teen = DietUi(profile = profile.copy(birthYear = 2010), safety = NoTargetsReason.NONE, weightKg = 50.0, today = today)
        assertEquals(DietMode.DIARY_NO_NUMBERS, teen.mode)
        assertFalse(teen.showKcal)
        assertNull(teen.targets)
        assertFalse(teen.needsSafetyAnswer)
        // Exactly 18 by year, birthday not yet: 17.
        val almost = teen.copy(profile = profile.copy(birthYear = 2008, birthdayPassed = false))
        assertEquals(17, almost.age)
        assertTrue(almost.minor)
    }
}
