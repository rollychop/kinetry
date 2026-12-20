package app.klabs.kinetry.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.klabs.kinetry.R

/** What the rest notification says: when the rest ends and what comes next. */
data class RestInfo(val endsAt: Long, val nextName: String, val nextSet: Int, val nextSets: Int)

/** The player's way to show and clear the rest countdown outside the app. */
interface RestAlerts {
    fun restStarted(info: RestInfo)
    fun restEnded()

    object None : RestAlerts {
        override fun restStarted(info: RestInfo) = Unit
        override fun restEnded() = Unit
    }
}

/**
 * An ongoing, silent notification with a counting-down chronometer, so the rest can be followed from
 * the lock screen. It removes itself when the rest ends. Nothing shows without the permission.
 */
class RestNotifier(context: Context) : RestAlerts {
    private val app = context.applicationContext
    private val manager = NotificationManagerCompat.from(app)

    private fun allowed(): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            manager.areNotificationsEnabled()

    private fun channel() {
        val ch = NotificationChannel(CHANNEL, app.getString(R.string.rest_channel), NotificationManager.IMPORTANCE_LOW).apply {
            description = app.getString(R.string.rest_channel_sub)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
    }

    override fun restStarted(info: RestInfo) {
        if (!allowed()) return
        channel()
        val remaining = (info.endsAt - System.currentTimeMillis()).coerceAtLeast(1_000)
        // Back to the app as it was, like tapping its icon.
        val open = app.packageManager.getLaunchIntentForPackage(app.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val pending = open?.let { PendingIntent.getActivity(app, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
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
            .setWhen(info.endsAt)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setTimeoutAfter(remaining)
            .apply { if (pending != null) setContentIntent(pending) }
            .build()
        try {
            manager.notify(ID, n)
        } catch (_: SecurityException) {
            // Permission withdrawn between the check and the post: no notification, nothing else changes.
        }
    }

    override fun restEnded() {
        manager.cancel(ID)
    }

    companion object {
        const val CHANNEL = "rest"
        const val ID = 4201
    }
}
