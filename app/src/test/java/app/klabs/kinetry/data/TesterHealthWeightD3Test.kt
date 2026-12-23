package app.klabs.kinetry.data

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.records.WeightRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/**
 * D3 tester: weigh-ins reach Health Connect only when both settings are on and the weight permission is granted,
 * one record per day that a rewrite replaces, and a delete removes only Kinetry's own record. The client is a fake
 * (a dynamic proxy), so every call is counted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TesterHealthWeightD3Test {
    private class Fake(var granted: Set<String>) {
        var made = 0
        val inserted = mutableListOf<Any?>()
        val deleted = mutableListOf<List<*>>()

        private val permissions = Proxy.newProxyInstance(PermissionController::class.java.classLoader, arrayOf(PermissionController::class.java)) { p, m, _ ->
            when (m.name) {
                "getGrantedPermissions" -> granted
                "hashCode" -> System.identityHashCode(p)
                "equals" -> false
                "toString" -> "FakePermissions"
                else -> null
            }
        } as PermissionController

        val client: HealthConnectClient = Proxy.newProxyInstance(HealthConnectClient::class.java.classLoader, arrayOf(HealthConnectClient::class.java)) { p, m, args ->
            when (m.name) {
                "getPermissionController" -> permissions
                "insertRecords" -> { inserted.addAll(args!![0] as List<*>); null }
                "deleteRecords" -> { deleted += (args!![2] as List<*>); Unit }
                "hashCode" -> System.identityHashCode(p)
                "equals" -> false
                "toString" -> "FakeHealthConnect"
                else -> null
            }
        } as HealthConnectClient

        /** [weightWrites]: the build flag; the code it guards is checked with it on (fix round 1 turned it off). */
        fun sync(weightWrites: Boolean = true) = HealthConnectSync(
            RuntimeEnvironment.getApplication(),
            sdkStatus = { HealthConnectClient.SDK_AVAILABLE },
            clientProvider = { made++; client },
            weightWrites = weightWrites,
        )
    }

    private val day = 20_444L
    private val both = AppSettings(healthConnect = true, healthConnectWeight = true)

    /** D3 fix round 1: the owner hasn't approved writing weight, so the build writes nothing even with both on. */
    @Test fun thisBuildWritesNoWeightEvenWithBothSettingsOn() = runBlocking {
        assertFalse(HealthConnectMapping.WEIGHT_WRITES)
        val f = Fake(HealthConnectMapping.WEIGHT_PERMISSIONS + HealthConnectMapping.PERMISSIONS)
        val s = f.sync(weightWrites = HealthConnectMapping.WEIGHT_WRITES)
        assertFalse(s.writeWeightIfOn(day, 70.0, both))
        assertFalse(s.deleteWeightIfOn(day, both))
        assertEquals(0, f.made)
        assertTrue(f.inserted.isEmpty() && f.deleted.isEmpty())
    }

    @Test fun nothingIsWrittenOrAskedUnlessBothSettingsAreOn() = runBlocking {
        val f = Fake(HealthConnectMapping.WEIGHT_PERMISSIONS)
        val s = f.sync()
        for (settings in listOf(AppSettings(), AppSettings(healthConnect = true), AppSettings(healthConnectWeight = true))) {
            assertFalse(s.writeWeightIfOn(day, 70.0, settings))
            assertFalse(s.deleteWeightIfOn(day, settings))
        }
        assertEquals("the client isn't even made while off", 0, f.made)
        assertTrue(f.inserted.isEmpty() && f.deleted.isEmpty())
    }

    @Test fun withoutTheWeightPermissionNothingIsWritten() = runBlocking {
        // Only the exercise permission granted (the older Health Connect setting).
        val f = Fake(HealthConnectMapping.PERMISSIONS)
        val s = f.sync()
        assertFalse(s.writeWeightIfOn(day, 70.0, both))
        assertFalse(s.deleteWeightIfOn(day, both))
        assertTrue(f.inserted.isEmpty() && f.deleted.isEmpty())
    }

    @Test fun onAndGrantedWritesOneRecordPerDayThatARewriteReplaces() = runBlocking {
        val f = Fake(HealthConnectMapping.WEIGHT_PERMISSIONS + HealthConnectMapping.PERMISSIONS)
        val s = f.sync()
        assertTrue(s.writeWeightIfOn(day, 70.2, both, now = 1_000L))
        assertTrue(s.writeWeightIfOn(day, 69.9, both, now = 2_000L))
        val records = f.inserted.map { it as WeightRecord }
        assertEquals(2, records.size)
        assertEquals(setOf(HealthConnectMapping.weightId(day)), records.map { it.metadata.clientRecordId }.toSet())
        assertTrue("a rewrite carries a higher version", records[1].metadata.clientRecordVersion > records[0].metadata.clientRecordVersion)
        assertEquals(69.9, records[1].weight.inKilograms, 1e-9)
        assertTrue(s.deleteWeightIfOn(day, both))
        assertEquals(listOf(listOf(HealthConnectMapping.weightId(day))), f.deleted)
    }

    @Test fun aClientThatThrowsIsSwallowed() = runBlocking {
        val s = HealthConnectSync(
            RuntimeEnvironment.getApplication(),
            sdkStatus = { HealthConnectClient.SDK_AVAILABLE },
            clientProvider = { throw SecurityException("revoked") },
            weightWrites = true,
        )
        assertFalse(s.writeWeightIfOn(day, 70.0, both))
        assertFalse(s.deleteWeightIfOn(day, both))
    }
}
