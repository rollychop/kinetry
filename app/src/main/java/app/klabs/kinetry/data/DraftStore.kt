package app.klabs.kinetry.data

import app.klabs.kinetry.data.db.KinetryDatabase
import app.klabs.kinetry.data.db.SessionDraftEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Where the workout in progress (the player's state JSON) is kept between app starts. One draft at most. */
interface DraftStore {
    val draft: Flow<String?>
    suspend fun get(): String?
    suspend fun put(json: String, now: Long)
    suspend fun clear()
}

/** The draft in the database's `session_draft` table (tests; and the place older builds kept it). */
class RoomDraftStore(db: KinetryDatabase) : DraftStore {
    private val dao = db.drafts()
    override val draft: Flow<String?> = dao.watch().map { it?.json }
    override suspend fun get(): String? = dao.get()?.json
    override suspend fun put(json: String, now: Long) = dao.put(SessionDraftEntity(json = json, updatedAt = now))
    override suspend fun clear() = dao.clear()
}

/**
 * The draft as a file in `no_backup/`, so cloud backup and device transfer never carry a half-done
 * workout to another phone (where it would show as a stale "Unfinished workout"). Written whole to a
 * temporary file and renamed, so a crash mid-write leaves the old draft. A draft an older build left in
 * [legacy] is moved here on first read.
 */
class FileDraftStore(private val file: File, private val legacy: DraftStore? = null) : DraftStore {
    private val lock = Mutex()
    private val state = MutableStateFlow<String?>(null)
    @Volatile private var loaded = false

    private suspend fun ensureLoaded() {
        if (loaded) return
        lock.withLock {
            if (loaded) return
            var text = withContext(Dispatchers.IO) { runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull() }
            val old = legacy
            if (text == null && old != null) {
                val moved = runCatching { old.get() }.getOrNull()
                if (moved != null) {
                    // The old copy goes only once the file holds it, so a failed write can't lose the draft.
                    val written = withContext(Dispatchers.IO) { runCatching { write(moved) }.isSuccess }
                    if (written) runCatching { old.clear() }
                }
                text = moved
            }
            state.value = text
            loaded = true
        }
    }

    private fun write(text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "draft rename failed" }
        }
    }

    override val draft: Flow<String?> = flow {
        ensureLoaded()
        emitAll(state)
    }

    override suspend fun get(): String? {
        ensureLoaded()
        return state.value
    }

    override suspend fun put(json: String, now: Long) {
        ensureLoaded()
        lock.withLock {
            withContext(Dispatchers.IO) { write(json) }
            state.value = json
        }
    }

    override suspend fun clear() {
        ensureLoaded()
        lock.withLock {
            withContext(Dispatchers.IO) { file.delete() }
            state.value = null
        }
    }
}
