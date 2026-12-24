package app.klabs.kinetry.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.Tempo
import app.klabs.kinetry.core.cue.VoiceDetail
import app.klabs.kinetry.core.log.SetAdvance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Guided mode G-A settings: defaults, the Guided → Bell migration (critique R13), and bad values read safely. */
class GuidedSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun stop() = scope.cancel()

    private fun file(name: String) = tmp.newFile("$name.preferences_pb").also { it.delete() }
    private fun dataStore(f: File) = PreferenceDataStoreFactory.create(scope = scope) { f }

    @Test fun defaults() = runBlocking {
        val s = SettingsStore(dataStore(file("d"))).settings.first()
        assertEquals("nothing starts by itself until chosen (D1)", SetAdvance.MANUAL, s.setAdvance)
        assertEquals(BreathStyle.AUTO, s.breathStyle)
        assertEquals(BreathPace.DEFAULT.encode(), s.breathPace)
        assertEquals(Tempo.NORMAL, s.tempo)
        assertFalse("earphone buttons are opt-in until the phone check (D3)", s.earphoneButtons)
        assertFalse("auto-on is off (D6)", s.handsFreeAutoOn)
        assertNull(s.handsFreeMode)
        assertFalse(s.guideChipSeen)
    }

    @Test fun guidedBeforeGaKeepsTheBell() = runBlocking {
        val store = dataStore(file("old"))
        store.edit { it[stringPreferencesKey("voice_detail")] = VoiceDetail.GUIDED.name }
        assertEquals(BreathStyle.BELL, SettingsStore(store).settings.first().breathStyle)
        val std = dataStore(file("std"))
        std.edit { it[stringPreferencesKey("voice_detail")] = VoiceDetail.STANDARD.name }
        assertEquals("no new sound for someone who never picked one (code review F5)", BreathStyle.OFF, SettingsStore(std).settings.first().breathStyle)
    }

    @Test fun aFreshInstallStartsOnAutoAndKeepsItOnceSaved() = runBlocking {
        val store = dataStore(file("fresh"))
        assertEquals(BreathStyle.AUTO, SettingsStore(store).settings.first().breathStyle)
        // The first save (onboarding, any setting) writes the style, so it stays Auto afterwards.
        SettingsStore(store).update { it.copy(cueVolume = 70) }
        assertEquals(BreathStyle.AUTO, SettingsStore(store).settings.first().breathStyle)
    }

    @Test fun choicesSurviveARestartAndBadValuesReadSafely() = runBlocking {
        val store = dataStore(file("rt"))
        SettingsStore(store).update {
            it.copy(
                setAdvance = SetAdvance.ASK, breathStyle = BreathStyle.AIR_TONE, breathPace = BreathPace(5_000, 7_500).encode(),
                tempo = Tempo.SLOW, earphoneButtons = true, handsFreeMode = HANDS_FREE_POCKET, handsFreeAutoOn = true,
            )
        }
        val s = SettingsStore(store).settings.first()
        assertEquals(SetAdvance.ASK, s.setAdvance)
        assertEquals(BreathStyle.AIR_TONE, s.breathStyle)
        assertEquals("5000/7500", s.breathPace)
        assertEquals(Tempo.SLOW, s.tempo)
        assertEquals(HANDS_FREE_POCKET, s.handsFreeMode)
        store.edit {
            it[stringPreferencesKey("set_advance")] = "sometimes"
            it[stringPreferencesKey("breath_pace")] = "20000/20000"
            it[stringPreferencesKey("hands_free_mode")] = "table"
            it[stringPreferencesKey("breath_style")] = "WAVES"
        }
        val bad = SettingsStore(store).settings.first()
        assertEquals(SetAdvance.MANUAL, bad.setAdvance)
        assertEquals("8000/8000", bad.breathPace)
        assertNull(bad.handsFreeMode)
        assertEquals(BreathStyle.AUTO, bad.breathStyle)
    }
}
