package app.klabs.kinetry.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** N8: a backup restored to a new phone carries "notifications asked", but the new phone still asks. */
class DeviceMarksTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun stop() = scope.cancel()

    @Test fun askedOnTheOldPhoneOnlyIsNotAskedHere() = runBlocking {
        val prefs = tmp.newFile("settings.preferences_pb").also { it.delete() }
        val store = PreferenceDataStoreFactory.create(scope = scope) { prefs }
        val oldPhone = FileDeviceMarks(tmp.newFolder("old"))
        SettingsStore(store, oldPhone).update { it.copy(notificationsAsked = true) }
        assertTrue(oldPhone.notificationsAsked)
        assertTrue(SettingsStore(store, oldPhone).settings.first().notificationsAsked)

        // The same DataStore (restored by backup), a new phone's empty no_backup/.
        val newPhone = FileDeviceMarks(tmp.newFolder("new"))
        val restored = SettingsStore(store, newPhone)
        assertFalse(restored.settings.first().notificationsAsked)
        restored.update { it.copy(notificationsAsked = true) }
        assertTrue(newPhone.notificationsAsked)
        assertTrue(restored.settings.first().notificationsAsked)
    }

    @Test fun withoutMarksTheStoredValueIsUsed() = runBlocking {
        val prefs = tmp.newFile("s2.preferences_pb").also { it.delete() }
        val store = PreferenceDataStoreFactory.create(scope = scope) { prefs }
        SettingsStore(store).update { it.copy(notificationsAsked = true) }
        assertTrue(SettingsStore(store).settings.first().notificationsAsked)
    }
}
