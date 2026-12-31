package app.klabs.kinetry.core.packs

import java.io.File

/**
 * When the automatic content check may run, and how many bytes automatic downloads may still take (plan §6.2, §3.4).
 * Kept in one small text file in the no-backup folder (`content/sync`), so a restore starts fresh.
 *
 * - The index is fetched on an app open only if a day has passed since the last good check, or, after failures,
 *   `min(24 h, 1 h × 2^(failures-1))` since the last try (a check that never ended: an hour). A clock that went
 *   backwards counts as due.
 * - "Check now" skips that wait, but not twice within [MANUAL_GAP_MS].
 * - Automatic downloads may take at most [BUDGET_BYTES] per 24 h window ([spend] counts them; taps don't).
 *
 * Every write goes to a temp file and is renamed; an unreadable file reads as "never checked". Not thread-safe
 * across processes; one process serialises through the instance lock.
 */
class ContentSyncState(private val file: File) {
    data class Snapshot(
        val lastOk: Long = 0,
        val lastTry: Long = 0,
        val failures: Int = 0,
        val windowStart: Long = 0,
        val windowBytes: Long = 0,
    )

    private val lock = Any()

    fun read(): Snapshot = synchronized(lock) {
        runCatching {
            val m = file.readLines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
            Snapshot(
                lastOk = m["lastOk"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
                lastTry = m["lastTry"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
                failures = m["failures"]?.toIntOrNull()?.coerceIn(0, 30) ?: 0,
                windowStart = m["windowStart"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
                windowBytes = m["windowBytes"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
            )
        }.getOrDefault(Snapshot())
    }

    /** The automatic check may run at [now]. */
    fun due(now: Long): Boolean {
        val s = read()
        if (s.lastTry == 0L && s.lastOk == 0L) return true
        if (now < s.lastTry || now < s.lastOk) return true
        // a check that started and never ended (killed): try again an hour after it started
        if (s.failures == 0) return if (s.lastTry > s.lastOk) now - s.lastTry >= HOUR_MS else now - s.lastOk >= DAY_MS
        val wait = minOf(DAY_MS, HOUR_MS shl (s.failures - 1).coerceAtMost(5))
        return now - s.lastTry >= wait
    }

    /** "Check now" may run at [now] (not twice within [MANUAL_GAP_MS]). */
    fun manualAllowed(now: Long): Boolean {
        val t = read().lastTry
        return t == 0L || now < t || now - t >= MANUAL_GAP_MS
    }

    /** A check starts (written first, so two app opens racing don't both fetch). */
    fun started(now: Long) = edit { it.copy(lastTry = now) }

    fun succeeded(now: Long) = edit { it.copy(lastOk = now, lastTry = now, failures = 0) }

    fun failed(now: Long) = edit { it.copy(lastTry = now, failures = (it.failures + 1).coerceAtMost(30)) }

    /** Bytes automatic downloads may still take in the window that holds [now]. */
    fun budgetLeft(now: Long): Long {
        val s = read()
        val fresh = s.windowStart == 0L || now < s.windowStart || now - s.windowStart >= DAY_MS
        return (BUDGET_BYTES - if (fresh) 0 else s.windowBytes).coerceAtLeast(0)
    }

    /** Counts [bytes] an automatic download took. */
    fun spend(bytes: Long, now: Long) = edit { s ->
        val fresh = s.windowStart == 0L || now < s.windowStart || now - s.windowStart >= DAY_MS
        if (fresh) s.copy(windowStart = now, windowBytes = bytes.coerceAtLeast(0))
        else s.copy(windowBytes = (s.windowBytes + bytes.coerceAtLeast(0)).coerceAtMost(Long.MAX_VALUE / 2))
    }

    private fun edit(change: (Snapshot) -> Snapshot) = synchronized(lock) {
        val n = change(read())
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(
                "lastOk=${n.lastOk}\nlastTry=${n.lastTry}\nfailures=${n.failures}\nwindowStart=${n.windowStart}\nwindowBytes=${n.windowBytes}\n",
            )
            if (!tmp.renameTo(file)) { tmp.delete(); throw java.io.IOException("rename") }
        }
        Unit
    }

    companion object {
        const val HOUR_MS = 3_600_000L
        const val DAY_MS = 24 * HOUR_MS
        const val MANUAL_GAP_MS = 30_000L
        /** Automatic downloads per 24 h (plan §3.4): a body, its muscles and the light are about 2.6 MB. */
        const val BUDGET_BYTES = 30L * 1024 * 1024
    }
}
