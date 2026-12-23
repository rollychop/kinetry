package app.klabs.kinetry.update

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import app.klabs.kinetry.core.update.FirstSeen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

/**
 * What the update policy keeps between launches (in `no_backup/`, so a restore onto another phone starts fresh):
 * the first-seen day and version ([FirstSeen]), the snooze, the day a card was put away, the last check time and
 * the version the app last ran as (for the What's-new sheet). Nothing here leaves the phone.
 */
class UpdateStore(private val data: DataStore<Preferences>) {
    data class Saved(
        val firstSeen: FirstSeen = FirstSeen(),
        val snoozedUntil: Long? = null,
        val dismissedOn: Long? = null,
        val lastCheckMs: Long = 0,
        val lastRunVersionCode: Long? = null,
        /**
         * Set while an immediate flow this app started may still be open in Play (the version it was for), so that
         * Play's "developer-triggered update in progress" is read as that flow and not as a flexible download.
         */
        val immediateFor: Long? = null,
    )

    val saved: Flow<Saved> = data.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { p ->
            Saved(
                firstSeen = firstSeen(p),
                snoozedUntil = p[SNOOZED],
                dismissedOn = p[DISMISSED],
                lastCheckMs = p[LAST_CHECK] ?: 0,
                lastRunVersionCode = p[LAST_RUN],
                immediateFor = p[IMMEDIATE_FOR],
            )
        }

    private fun firstSeen(p: Preferences) = FirstSeen(p[FS_DAY], p[FS_CODE], p[FS_STREAK] ?: 0, p[FS_NA_DAY])

    suspend fun now(): Saved = saved.first()

    suspend fun edit(change: (Saved) -> Saved) {
        data.edit { p ->
            val old = Saved(firstSeen(p), p[SNOOZED], p[DISMISSED], p[LAST_CHECK] ?: 0, p[LAST_RUN], p[IMMEDIATE_FOR])
            val s = change(old)
            fun <T> put(key: Preferences.Key<T>, v: T?) { if (v == null) p.remove(key) else p[key] = v }
            put(FS_DAY, s.firstSeen.epochDay)
            put(FS_CODE, s.firstSeen.versionCode)
            put(FS_STREAK, s.firstSeen.notAvailableStreak.takeIf { it > 0 })
            put(FS_NA_DAY, s.firstSeen.lastNotAvailableDay)
            put(IMMEDIATE_FOR, s.immediateFor)
            put(SNOOZED, s.snoozedUntil)
            put(DISMISSED, s.dismissedOn)
            put(LAST_CHECK, s.lastCheckMs.takeIf { it > 0 })
            put(LAST_RUN, s.lastRunVersionCode)
        }
    }

    companion object {
        private val FS_DAY = longPreferencesKey("first_seen_day")
        private val FS_CODE = longPreferencesKey("first_seen_code")
        private val FS_STREAK = intPreferencesKey("not_available_streak")
        private val FS_NA_DAY = longPreferencesKey("not_available_day")
        private val IMMEDIATE_FOR = longPreferencesKey("immediate_for")
        private val SNOOZED = longPreferencesKey("snoozed_until")
        private val DISMISSED = longPreferencesKey("dismissed_on")
        private val LAST_CHECK = longPreferencesKey("last_check_ms")
        private val LAST_RUN = longPreferencesKey("last_run_code")

        const val FILE = "updates.preferences_pb"

        @Volatile private var instance: UpdateStore? = null

        /** The app's one store (DataStore allows one instance per file per process). */
        fun get(context: Context): UpdateStore = instance ?: synchronized(this) {
            instance ?: UpdateStore(
                PreferenceDataStoreFactory.create { File(context.applicationContext.noBackupFilesDir, FILE) },
            ).also { instance = it }
        }

        /** Tests: a store over [file]. */
        fun forFile(file: File, scope: kotlinx.coroutines.CoroutineScope): UpdateStore =
            UpdateStore(PreferenceDataStoreFactory.create(scope = scope) { file })
    }
}
