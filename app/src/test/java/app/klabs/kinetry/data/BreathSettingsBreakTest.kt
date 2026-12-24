package app.klabs.kinetry.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.core.DataStore
import app.klabs.kinetry.core.cue.AudioRoute
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.BreathVoice
import app.klabs.kinetry.core.cue.VoiceDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Tester pass on Real breath settings: people updating from release-13 (Air era) and broken stored values. */
class BreathSettingsBreakTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun stop() = scope.cancel()

    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("$name.preferences_pb").also { it.delete() } }

    /** What release-13 wrote: a breath style and pace, and no Real breath keys yet. */
    private suspend fun release13(st: DataStore<Preferences>, style: String, pace: String = "4000/6000") {
        st.edit {
            it[stringPreferencesKey("breath_style")] = style
            it[stringPreferencesKey("breath_pace")] = pace
            it[stringPreferencesKey("voice_detail")] = VoiceDetail.GUIDED.name
        }
    }

    @Test fun anAirUserFromRelease13KeepsTheirChoiceAndGetsTheNewDefaults() = runBlocking {
        for (style in listOf("AIR", "AIR_TONE", "BELL", "OFF")) {
            val st = store("r13-$style")
            release13(st, style, pace = "5000/5000")
            val s = SettingsStore(st).settings.first()
            assertEquals(style, BreathStyle.valueOf(style), s.breathStyle)
            assertEquals(BreathPace(5_000, 5_000).encode(), s.breathPace)
            assertEquals(BreathVoice.DEEPER, s.breathVoice)
            assertFalse(s.breathFirstMinute)
            assertFalse(s.repBreath)
        }
    }

    @Test fun aSaveAfterUpdatingKeepsTheOldChoice() = runBlocking {
        val st = store("save")
        release13(st, "AIR_TONE")
        SettingsStore(st).update { it.copy(repBreath = true) }
        val s = SettingsStore(st).settings.first()
        assertEquals(BreathStyle.AIR_TONE, s.breathStyle)
        assertEquals(true, s.repBreath)
    }

    @Test fun brokenStoredValuesReadAsDefaults() = runBlocking {
        val st = store("bad")
        st.edit {
            it[stringPreferencesKey("breath_style")] = "REAL_BREATH_V2"
            it[stringPreferencesKey("breath_pace")] = "abc"
            it[stringPreferencesKey("breath_voice")] = ""
        }
        val s = SettingsStore(st).settings.first()
        assertEquals(BreathStyle.AUTO, s.breathStyle)
        assertEquals(BreathPace.DEFAULT.encode(), s.breathPace)
        assertEquals(BreathVoice.DEEPER, s.breathVoice)
    }

    @Test fun aPaceOutsideTheLimitsIsClampedOnRead() = runBlocking {
        val st = store("pace")
        st.edit { it[stringPreferencesKey("breath_pace")] = "20000/1000" }
        assertEquals(BreathPace(8_000, 3_000).encode(), SettingsStore(st).settings.first().breathPace)
    }

    @Test fun aPreGuidedModeInstallStillGetsBellOrOff() = runBlocking {
        val g = store("preGa")
        g.edit { it[stringPreferencesKey("voice_detail")] = VoiceDetail.GUIDED.name }
        assertEquals(BreathStyle.BELL, SettingsStore(g).settings.first().breathStyle)
        val o = store("preGaOff")
        o.edit { it[booleanPreferencesKey("voice_cues")] = true }
        assertEquals(BreathStyle.OFF, SettingsStore(o).settings.first().breathStyle)
    }

    // CONFIRM-RUN @Ignore("BUG (owner decision D-B2): a release-13 user on Auto (stored \"AUTO\") hears Real breath after updating, without choosing it; the plan kept Auto on Air until Rohit approves the takes (UI/sound critique M2)")
    @Test fun anAutoUserFromRelease13StillHearsAirUntilRealBreathIsApproved() = runBlocking {
        val st = store("r13-auto")
        release13(st, "AUTO")
        val s = SettingsStore(st).settings.first()
        assertNotEquals(BreathStyle.REAL, s.breathStyle.resolve(AudioRoute.SPEAKER))
        assertNotEquals(BreathStyle.REAL, s.breathStyle.resolve(AudioRoute.HEADPHONES))
    }
}
