package app.klabs.kinetry.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Epoch milliseconds that only move forward: read from the wall clock once, then advanced by
 * [SystemClock.elapsedRealtime] (which counts deep sleep and never jumps). Timers run on it, so setting
 * the phone's clock, or a network time correction, mid-rest neither stretches nor ends the rest. The
 * values are still epoch times, close to the wall clock, so they can be stored and shown as times; a new
 * clock (a new player) re-anchors to the wall clock.
 */
class MonotonicClock(
    private val wall: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) : () -> Long {
    private val wall0 = wall()
    private val elapsed0 = elapsed()

    override fun invoke(): Long = wall0 + (elapsed() - elapsed0)

    /** The wall-clock time of [t], a time on this clock (for a notification's chronometer, which runs on the wall clock). */
    fun toWall(t: Long): Long = wall() + (t - invoke())
}

/** The user's day and time zone, as of now. */
data class Today(val date: LocalDate, val zone: ZoneId) {
    companion object {
        fun now(): Today = ZoneId.systemDefault().let { Today(LocalDate.now(it), it) }
    }
}

/**
 * "Today" as a Flow that changes at midnight, when the date or time is set, and when the time zone
 * changes (travel), so a screen left open past midnight moves to the new day. Collect it with
 * `collectAsStateWithLifecycle(Today.now())`: it is read again each time the app comes back.
 */
object DateTicker {
    /** Milliseconds from [now] until the next local midnight, plus a second so the new day has begun. */
    fun msUntilNextDay(now: ZonedDateTime): Long =
        Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone)).toMillis().coerceAtLeast(0) + 1_000

    /** Emits each time the phone's clock or time zone is set (not at midnight). */
    fun clockChanges(context: Context): Flow<Unit> = callbackFlow {
        val app = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                trySend(Unit)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { runCatching { app.unregisterReceiver(receiver) } }
    }

    fun today(context: Context): Flow<Today> = callbackFlow {
        val app = context.applicationContext
        trySend(Today.now())
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                trySend(Today.now())
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        // System broadcasts reach a non-exported receiver.
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        val midnight = launch {
            while (true) {
                delay(msUntilNextDay(ZonedDateTime.now(ZoneId.systemDefault())))
                trySend(Today.now())
            }
        }
        awaitClose {
            midnight.cancel()
            runCatching { app.unregisterReceiver(receiver) }
        }
    }.distinctUntilChanged()
}
