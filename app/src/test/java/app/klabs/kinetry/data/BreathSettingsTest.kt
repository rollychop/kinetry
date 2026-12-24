package app.klabs.kinetry.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.BreathVoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real breath settings (critique B4): defaults (Auto = Real breath, first minute and rep breath off), round trip. */
class BreathSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun stop() = scope.cancel()

    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("$name.preferences_pb").also { it.delete() } }

    @Test fun defaultsGuideTheWholeHoldWithNoRepBreath() = runBlocking {
        val s = SettingsStore(store("d")).settings.first()
        assertEquals(BreathStyle.AUTO, s.breathStyle)
        assertEquals(BreathVoice.DEEPER, s.breathVoice)
        assertFalse(s.breathFirstMinute)
        assertFalse(s.repBreath)
    }

    @Test fun choicesSurviveARestartAndABadVoiceReadsAsDeeper() = runBlocking {
        val st = store("rt")
        SettingsStore(st).update { it.copy(breathStyle = BreathStyle.REAL, breathVoice = BreathVoice.LIGHTER, breathFirstMinute = true, repBreath = true) }
        val s = SettingsStore(st).settings.first()
        assertEquals(BreathStyle.REAL, s.breathStyle)
        assertEquals(BreathVoice.LIGHTER, s.breathVoice)
        assertTrue(s.breathFirstMinute && s.repBreath)
        st.edit { it[stringPreferencesKey("breath_voice")] = "Female" }
        assertEquals(BreathVoice.DEEPER, SettingsStore(st).settings.first().breathVoice)
    }
}
