package app.klabs.kinetry.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.klabs.kinetry.camera.ProcessingChoice
import app.klabs.kinetry.camera.Processor
import app.klabs.kinetry.camera.ProcessorMemory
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

/** rc2 tester: Processing and Health Connect settings persist; Automatic's choice is kept per phone. */
class ProcessingSettingsRc2Test {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun stop() = scope.cancel()

    private fun store(name: String) = SettingsStore(PreferenceDataStoreFactory.create(scope = scope) { tmp.newFile("$name.preferences_pb").also { it.delete() } })

    @Test fun defaultsAreAutomaticNothingRememberedAndHealthConnectOff() = runBlocking {
        val s = store("d").settings.first()
        assertEquals(ProcessingChoice.AUTO, s.cameraProcessing)
        assertNull(s.cameraAutoProcessor)
        assertFalse(s.healthConnect)
    }

    @Test fun theChoiceAndAutomaticsResultRoundTrip() = runBlocking {
        val st = store("r")
        val device = "Maker/Phone/35"
        st.update { it.copy(cameraAutoProcessor = ProcessorMemory.encode(Processor.GPU, device), healthConnect = true) }
        val s = st.settings.first()
        assertEquals(Processor.GPU, ProcessorMemory.decode(s.cameraAutoProcessor, device))
        assertNull("another phone restoring this backup times its own chip", ProcessorMemory.decode(s.cameraAutoProcessor, "Maker/Other/35"))
        assertTrue(s.healthConnect)
        // A manual choice clears what Automatic found (as Settings does), and the clear is stored.
        st.update { it.copy(cameraProcessing = ProcessingChoice.CPU, cameraAutoProcessor = null) }
        val after = st.settings.first()
        assertEquals(ProcessingChoice.CPU, after.cameraProcessing)
        assertNull(after.cameraAutoProcessor)
    }
}
