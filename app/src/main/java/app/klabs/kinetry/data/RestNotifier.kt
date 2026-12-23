package app.klabs.kinetry.data

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.klabs.kinetry.R

/**
 * What the rest notification says: when the rest ends and what comes next.
 * @property endsAt the end, as an epoch time on the player's clock.
 * @property remainingMs time left as the player's clock reads it (the notification's chronometer runs on
 *   the wall clock, which may have been changed since); null to take [endsAt] as a wall time.
 * @property alertWhenOver tell the user when the rest runs out while the app is in the background.
 */
data class RestInfo(
    val endsAt: Long,
    val nextName: String,
    val nextSet: Int,
    val nextSets: Int,
    val remainingMs: Long? = null,
    val alertWhenOver: Boolean = false,
)

/**
 * A hold, a work block or a side switch being timed, for the ongoing notification, so a countdown that
 * runs on (and logs the set) while the phone is in a pocket can be seen.
 */
data class TimerInfo(
    val name: String,
    val kind: Kind,
    val elapsedMs: Long,
    val targetMs: Long,
    val running: Boolean,
) {
    enum class Kind { HOLD, WORK, SWITCH }
}

/** The player's way to show and clear its timers outside the app. */
interface RestAlerts {
    fun restStarted(info: RestInfo)
    fun restEnded()

    /** The rest ran out by itself (not skipped or ended by the user). */
    fun restRanOut(info: RestInfo) = restEnded()

    /** The rest was paused: a still "Rest paused" notification instead of the countdown, and no alarm. */
    fun restPaused(info: RestInfo) = restEnded()

    /** A hold, work block or side switch is being timed (or was paused). */
    fun timerShown(info: TimerInfo) = Unit
    fun timerHidden() = Unit

    object None : RestAlerts {
        override fun restStarted(info: RestInfo) = Unit
        override fun restEnded() = Unit
    }
}

/**
 * An ongoing, silent notification with a counting-down chronometer, so the rest can be followed from
 * the lock screen. It removes itself when the rest ends. When the rest runs out while the app is in the
 * background, a short "Rest over" alert (its own channel, which the user can mute) says so: posted by
 * the player when it notices, or by an alarm at the rest's end if the process was frozen or killed.
 * Holds and work blocks get an ongoing chronometer too. Nothing shows without the permission.
 */
class RestNotifier(context: Context) : RestAlerts {
    private val app = context.applicationContext
    private val manager = NotificationManagerCompat.from(app)

    override fun restStarted(info: RestInfo) {
        if (!allowed(app)) return
        channels(app)
        manager.cancel(OVER_ID)
        val wallNow = System.currentTimeMillis()
        val remaining = info.remainingMs ?: (info.endsAt - wallNow)
        val wallEnd = if (info.remainingMs == null) info.endsAt else wallNow + info.remainingMs
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rest)
            .setContentTitle(app.getString(R.string.rest_notification_title))
            .setContentText(app.getString(R.string.rest_next_line, info.nextName, info.nextSet, info.nextSets))
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(true)
            .setWhen(wallEnd)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setTimeoutAfter(remaining.coerceAtLeast(1_000))
            .apply { openApp(app)?.let(::setContentIntent) }
            .build()
        post(ID, n)
        if (info.alertWhenOver && remaining > 0) scheduleOver(info, remaining) else cancelOver()
    }

    override fun restEnded() {
        manager.cancel(ID)
        cancelOver()
    }

    override fun restPaused(info: RestInfo) {
        cancelOver()
        if (!allowed(app)) {
            manager.cancel(ID)
            return
        }
        channels(app)
        manager.cancel(OVER_ID)
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rest)
            .setContentTitle(app.getString(R.string.rest_paused_title))
            .setContentText(app.getString(R.string.rest_next_line, info.nextName, info.nextSet, info.nextSets))
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .apply { openApp(app)?.let(::setContentIntent) }
            .build()
        post(ID, n)
    }

    override fun restRanOut(info: RestInfo) {
        restEnded()
        if (info.alertWhenOver && !inForeground()) postOver(app, info.nextName, info.nextSet, info.nextSets)
    }

    override fun timerShown(info: TimerInfo) {
        if (!allowed(app)) return
        channels(app)
        val wallNow = System.currentTimeMillis()
        val title = app.getString(
            when (info.kind) {
                TimerInfo.Kind.HOLD -> R.string.timer_hold_title
                TimerInfo.Kind.WORK -> R.string.timer_work_title
                TimerInfo.Kind.SWITCH -> R.string.timer_switch_title
            },
        )
        val left = (info.targetMs - info.elapsedMs).coerceAtLeast(0)
        val b = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rest)
            .setContentTitle(title)
            .setContentText(if (info.running) info.name else app.getString(R.string.timer_paused, info.name))
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .apply { openApp(app)?.let(::setContentIntent) }
        if (info.running) {
            b.setShowWhen(true).setWhen(wallNow + left).setUsesChronometer(true).setChronometerCountDown(true)
        } else {
            b.setShowWhen(false)
        }
        post(TIMER_ID, b.build())
    }

    override fun timerHidden() {
        manager.cancel(TIMER_ID)
    }

    private fun post(id: Int, n: android.app.Notification) {
        try {
            manager.notify(id, n)
        } catch (_: SecurityException) {
            // Permission withdrawn between the check and the post: no notification, nothing else changes.
        }
    }

    private fun overIntent(info: RestInfo?): PendingIntent {
        val i = Intent(app, RestOverReceiver::class.java).setAction(ACTION_OVER)
        if (info != null) {
            i.putExtra(EXTRA_NAME, info.nextName).putExtra(EXTRA_SET, info.nextSet).putExtra(EXTRA_SETS, info.nextSets)
        }
        return PendingIntent.getBroadcast(app, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** An alarm at the rest's end on the monotonic clock, for when the process can't post the alert itself. */
    private fun scheduleOver(info: RestInfo, remainingMs: Long) {
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val at = SystemClock.elapsedRealtime() + remainingMs
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, overIntent(info))
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, overIntent(info))
            }
        } catch (_: SecurityException) {
            // Exact alarms refused: the player still posts the alert when it is running.
        }
    }

    private fun cancelOver() {
        app.getSystemService(AlarmManager::class.java)?.cancel(overIntent(null))
    }

    companion object {
        const val CHANNEL = "rest"
        const val OVER_CHANNEL = "rest_over"
        const val ID = 4201
        const val OVER_ID = 4202
        const val TIMER_ID = 4203

        /**
         * True while a rest countdown or timer notification is up (the rest's end alarm is only ever pending
         * while its notification shows): an update must not restart the app under it (docs/release-checklist.md
         * "In-app updates"). Read from the system each time, so it holds after the process was killed and can
         * never stick.
         */
        fun busy(context: Context): Boolean = runCatching {
            context.applicationContext.getSystemService(android.app.NotificationManager::class.java)
                ?.activeNotifications?.any { it.id == ID || it.id == TIMER_ID }
        }.getOrNull() == true
        const val ACTION_OVER = "app.klabs.kinetry.REST_OVER"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_SET = "set"
        private const val EXTRA_SETS = "sets"
        private const val OVER_TIMEOUT_MS = 2 * 60_000L

        /** True when rest notifications can show (permission granted and notifications on), for a Settings row. */
        fun enabled(context: Context): Boolean = allowed(context.applicationContext)

        /** Opens the system's notification settings for Kinetry, where a declined permission can be turned back on. */
        fun settingsIntent(context: Context): Intent =
            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        internal fun allowed(app: Context): Boolean =
            (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                NotificationManagerCompat.from(app).areNotificationsEnabled()

        internal fun channels(app: Context) {
            val nm = app.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, app.getString(R.string.rest_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    description = app.getString(R.string.rest_channel_sub)
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                },
            )
            nm.createNotificationChannel(
                NotificationChannel(OVER_CHANNEL, app.getString(R.string.rest_over_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = app.getString(R.string.rest_over_channel_sub)
                    setSound(null, null)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 250, 120, 250)
                    setShowBadge(false)
                },
            )
        }

        /** Back to the app as it was, like tapping its icon. */
        internal fun openApp(app: Context): PendingIntent? {
            val open = app.packageManager.getLaunchIntentForPackage(app.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            return open?.let { PendingIntent.getActivity(app, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        }

        internal fun inForeground(): Boolean {
            val info = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(info)
            return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        }

        /** The short "Rest over" alert; re-posting it while it shows doesn't buzz again. */
        internal fun postOver(app: Context, name: String, set: Int, sets: Int) {
            if (!allowed(app)) return
            channels(app)
            val n = NotificationCompat.Builder(app, OVER_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_rest)
                .setContentTitle(app.getString(R.string.rest_over_title))
                .setContentText(app.getString(R.string.rest_next_line, name, set, sets))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setTimeoutAfter(OVER_TIMEOUT_MS)
                .apply { openApp(app)?.let(::setContentIntent) }
                .build()
            try {
                NotificationManagerCompat.from(app).notify(OVER_ID, n)
            } catch (_: SecurityException) {
                // Permission withdrawn: nothing to show.
            }
        }

        /** The alarm at a rest's end: in front, the player itself shows it; in the background, the alert. */
        internal fun handleOver(app: Context, intent: Intent) {
            NotificationManagerCompat.from(app).cancel(ID)
            if (inForeground()) return
            postOver(app, intent.getStringExtra(EXTRA_NAME).orEmpty(), intent.getIntExtra(EXTRA_SET, 1), intent.getIntExtra(EXTRA_SETS, 1))
        }
    }
}

/** Fires at a rest's end; posts the "Rest over" alert when the app is in the background. */
class RestOverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == RestNotifier.ACTION_OVER) RestNotifier.handleOver(context.applicationContext, intent)
    }
}
