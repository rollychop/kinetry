package app.klabs.kinetry.data

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.player.PlayerDeps
import app.klabs.kinetry.ui.player.PlayerLaunch
import app.klabs.kinetry.ui.player.PlayerViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNotificationManager
import java.time.ZoneOffset

/** The rest notification, posted and cleared through Robolectric's notification manager. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RestNotifierTest {
    private lateinit var app: Application
    private lateinit var nm: NotificationManager
    private lateinit var shadowNm: ShadowNotificationManager
    private lateinit var db: KinetryDatabase

    @Before fun setUp() {
        app = RuntimeEnvironment.getApplication()
        nm = app.getSystemService(NotificationManager::class.java)
        shadowNm = shadowOf(nm)
        db = KinetryDatabase.inMemory(app)
    }

    @After fun tearDown() = db.close()

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    private fun deny() = shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    private fun posted(): Notification? = shadowNm.getNotification(RestNotifier.ID)

    private fun info(inMs: Long = 90_000) = RestInfo(System.currentTimeMillis() + inMs, "Barbell back squat", 2, 3)

    @Test fun postsAnOngoingSilentCountdownAndCancelsIt() {
        grant()
        val n = RestNotifier(app)
        val i = info()
        n.restStarted(i)
        val note = posted()
        assertNotNull(note)
        note!!
        assertEquals(RestNotifier.CHANNEL, note.channelId)
        assertTrue(note.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(i.endsAt, note.`when`)
        assertTrue(note.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(note.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertTrue(note.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Barbell back squat"))
        assertNotNull(note.contentIntent)
        val channel = nm.getNotificationChannel(RestNotifier.CHANNEL)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertNull(channel.sound)
        // A new rest replaces the notification rather than adding one.
        n.restStarted(info(120_000))
        assertEquals(1, shadowNm.allNotifications.size)
        n.restEnded()
        assertNull(posted())
        assertEquals(0, shadowNm.allNotifications.size)
    }

    @Test fun deniedPermissionPostsNothingAndDoesNotCrash() {
        deny()
        val n = RestNotifier(app)
        n.restStarted(info())
        assertEquals(0, shadowNm.allNotifications.size)
        n.restEnded()
    }

    @Test fun notificationsSwitchedOffPostsNothing() {
        grant()
        shadowNm.setNotificationsEnabled(false)
        RestNotifier(app).restStarted(info())
        assertEquals(0, shadowNm.allNotifications.size)
    }

    @Test fun anAlreadyEndedRestStillPostsBriefly() {
        grant()
        // endsAt in the past (restored after process death): no crash, a short timeout.
        RestNotifier(app).restStarted(info(-30_000))
        assertNotNull(posted())
    }

    // ---- through the player ----

    private var now = TestData.wednesday.atTime(18, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun player(store: ViewModelStore): PlayerViewModel {
        val deps = PlayerDeps(
            TestData.repo, TrainingRepository(db), settings = { TestData.fresh }, updateSettings = { },
            alerts = RestNotifier(app), clock = { now }, zone = ZoneOffset.UTC, autoTick = false,
        )
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                PlayerViewModel(SavedStateHandle(), PlayerLaunch.PlanDay("beginner_barbell_linear", 0), deps, autoLoad = false) as T
        }
        return ViewModelProvider(store, factory)[PlayerViewModel::class.java].also { runBlocking { it.load() } }
    }

    @Test fun playerPostsOnRestAndClearsOnSkipFinishAndClose() {
        grant()
        val store = ViewModelStore()
        val vm = player(store)
        vm.logSet()
        assertNotNull(posted())
        vm.skipRest()
        assertNull(posted())
        vm.logSet()
        assertNotNull(posted())
        vm.finish()
        assertNull(posted())
        vm.resume()
        vm.logSet()
        assertNotNull(posted())
        // Leaving the player (the ViewModel is cleared) takes the notification away.
        store.clear()
        assertNull(posted())
    }

    @Test fun playerSaveClearsTheNotification() {
        grant()
        val vm = player(ViewModelStore())
        vm.logSet()
        assertNotNull(posted())
        runBlocking { vm.save(3) }
        assertNull(posted())
    }

    @Test fun permissionDeniedThenGrantedMidRest() {
        deny()
        val vm = player(ViewModelStore())
        vm.logSet()
        assertNull(posted())
        // The user allows notifications from the prompt during the rest.
        grant()
        vm.refreshRestAlert()
        assertNotNull(posted())
        vm.skipRest()
        assertNull(posted())
        // Not resting: nothing to refresh.
        vm.refreshRestAlert()
        assertNull(posted())
    }
}
