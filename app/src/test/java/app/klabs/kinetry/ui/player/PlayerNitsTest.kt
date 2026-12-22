package app.klabs.kinetry.ui.player

import androidx.lifecycle.SavedStateHandle
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.RestAlerts
import app.klabs.kinetry.data.RestInfo
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/** N14 (the rest alarm follows the Rest over setting and a clock change) and the saved-workout hook. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlayerNitsTest {
    private val t0 = TestData.wednesday.atTime(18, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private var settings = TestData.fresh
    private lateinit var db: KinetryDatabase
    private lateinit var log: TrainingRepository
    private val starts = CopyOnWriteArrayList<RestInfo>()

    private val recorder = object : RestAlerts {
        override fun restStarted(info: RestInfo) { starts += info }
        override fun restEnded() = Unit
    }

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        log = TrainingRepository(db)
    }

    @After fun close() = runCatching { db.close() }.let { }

    private fun eventually(timeoutMs: Long = 3_000, check: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (check()) return true
            Thread.sleep(20)
        }
        return check()
    }

    private fun vm(
        settingsFlow: MutableStateFlow<AppSettings>? = null,
        clock: MutableSharedFlow<Unit>? = null,
        onSaved: suspend (LogSession) -> Unit = {},
    ): PlayerViewModel {
        val deps = PlayerDeps(
            TestData.repo, log, settings = { settings }, updateSettings = { f -> settings = f(settings) },
            alerts = recorder, clock = { t0 }, zone = ZoneOffset.UTC, autoTick = false, settingsFlow = settingsFlow,
            clockChanges = clock, onSaved = onSaved,
        )
        return PlayerViewModel(SavedStateHandle(), PlayerLaunch.PlanDay("beginner_barbell_linear", 0), deps, autoLoad = false)
            .also { runBlocking { it.load() } }
    }

    @Test fun turningRestOverOffMidRestCancelsTheAlarmAlreadySet() {
        val flow = MutableStateFlow(settings)
        val vm = vm(settingsFlow = flow)
        assertTrue(eventually { true })
        vm.logSet()
        assertTrue(eventually { starts.lastOrNull()?.alertWhenOver == true })
        flow.value = settings.copy(restOverAlert = false)
        // Posted again with no alarm (the notifier cancels the one set before).
        assertTrue(eventually { starts.lastOrNull()?.alertWhenOver == false })
    }

    @Test fun aClockChangePostsTheRestNotificationAgain() {
        val clock = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val vm = vm(clock = clock)
        vm.logSet()
        assertTrue(eventually { starts.isNotEmpty() })
        val before = starts.size
        assertTrue(eventually { clock.tryEmit(Unit) && starts.size > before })
    }

    @Test fun aSavedWorkoutIsHandedOnOnce() {
        val saved = CopyOnWriteArrayList<LogSession>()
        val vm = vm(onSaved = { saved += it })
        vm.logSet()
        vm.finish()
        val id = runBlocking { vm.save(3) }
        assertTrue(id != null)
        assertTrue(eventually { saved.size == 1 })
        assertEquals(vm.state.value?.uid ?: saved[0].uid, saved[0].uid)
        assertEquals(1, saved[0].sets.size)
    }
}
