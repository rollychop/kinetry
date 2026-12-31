package app.klabs.kinetry.human3d

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * P1 settings (plan §6.3): automatic downloads on and Wi-Fi only off by default; release-17..21 wrote `wifi_only` on
 * every save, so its stored true isn't carried over (a stored false equals the new default); the new keys are written
 * only when their switch changes, so a choice made after the update is kept.
 */
class AutoDownloadSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @After fun tearDown() = scope.cancel()

    private fun dataStore(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { tmp.newFile("h3d.preferences_pb").also { it.delete() } })

    private val oldWifi = booleanPreferencesKey("wifi_only")
    private val newWifi = booleanPreferencesKey("wifi_only_choice")
    private val auto = booleanPreferencesKey("auto_download")

    @Test fun neverSetIsAutoOnWifiOnlyOff() = runBlocking {
        val s = Human3dSettingsStore(dataStore()).settings.first()
        assertTrue(s.autoDownload)
        assertFalse(s.wifiOnly)
        assertNull(s.body)
    }

    @Test fun anOldStoredTrueIsNotCarriedOver() = runBlocking {
        val ds = dataStore()
        ds.edit { it[oldWifi] = true; it[stringPreferencesKey("body")] = "FEMALE" }
        val s = Human3dSettingsStore(ds).settings.first()
        assertFalse("release-17..21 wrote true on every save: not a choice", s.wifiOnly)
        assertEquals(Body.FEMALE, s.body)
    }

    @Test fun anOldStoredFalseStaysOff() = runBlocking {
        val ds = dataStore()
        ds.edit { it[oldWifi] = false }
        assertFalse(Human3dSettingsStore(ds).settings.first().wifiOnly)
    }

    @Test fun aChoiceAfterTheUpdateIsKeptAndOtherSavesDontWriteTheSwitches() = runBlocking {
        val ds = dataStore()
        ds.edit { it[oldWifi] = true }
        val st = Human3dSettingsStore(ds)
        // a tone change writes neither switch
        st.update { it.copy(skinTone = 2) }
        var p = ds.data.first()
        assertNull(p[newWifi]); assertNull(p[auto])
        // the user turns Wi-Fi only on: kept, also by a new store (process restart)
        st.update { it.copy(wifiOnly = true) }
        assertEquals(true, ds.data.first()[newWifi])
        assertTrue(Human3dSettingsStore(ds).settings.first().wifiOnly)
        // and off again
        st.update { it.copy(wifiOnly = false) }
        assertFalse(Human3dSettingsStore(ds).settings.first().wifiOnly)
        // automatic downloads off is kept
        st.update { it.copy(autoDownload = false) }
        p = ds.data.first()
        assertEquals(false, p[auto])
        assertFalse(Human3dSettingsStore(ds).settings.first().autoDownload)
        assertEquals(2, Human3dSettingsStore(ds).settings.first().skinTone)
    }
}
