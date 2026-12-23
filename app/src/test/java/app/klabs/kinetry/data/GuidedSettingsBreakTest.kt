package app.klabs.kinetry.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.klabs.kinetry.core.cue.BreathStyle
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Tester pass on the G-A settings: level migration keeps every earlier choice; the opt-ins stay off. */
class GuidedSettingsBreakTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun stop() = scope.cancel()

    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "$name.preferences_pb") }

    @Test fun everyEarlierLevelKeepsItsMeaning() = runBlocking {
        for (d in VoiceDetail.entries) {
            val st = store("lvl_${d.name}")
            st.edit {
                it[stringPreferencesKey("voice_detail")] = d.name
                it[booleanPreferencesKey("voice_detail_picked")] = true
            }
            val s = SettingsStore(st).settings.first()
            assertEquals(d, s.voiceDetail)
            assertTrue(s.voiceDetailPicked)
            assertEquals("$d: nothing starts by itself after the update", SetAdvance.MANUAL, s.setAdvance)
            assertEquals(if (d == VoiceDetail.GUIDED) BreathStyle.BELL else BreathStyle.AUTO, s.breathStyle)
        }
    }

    @Test fun aBreathStylePickedLaterWinsOverTheGuidedMigration() = runBlocking {
        val st = store("picked")
        st.edit {
            it[stringPreferencesKey("voice_detail")] = VoiceDetail.GUIDED.name
            it[stringPreferencesKey("breath_style")] = BreathStyle.OFF.name
        }
        assertEquals(BreathStyle.OFF, SettingsStore(st).settings.first().breathStyle)
        SettingsStore(st).update { it.copy(breathStyle = BreathStyle.AIR) }
        assertEquals(BreathStyle.AIR, SettingsStore(st).settings.first().breathStyle)
    }

    @Test fun anUnknownLevelReadsAsTheDefaultNotACrash() = runBlocking {
        val st = store("bad")
        st.edit { it[stringPreferencesKey("voice_detail")] = "FULL_PLUS" }
        val s = SettingsStore(st).settings.first()
        assertEquals(AppSettings().voiceDetail, s.voiceDetail)
        assertFalse("earphone buttons stay opt-in (D3)", s.earphoneButtons)
    }
}
