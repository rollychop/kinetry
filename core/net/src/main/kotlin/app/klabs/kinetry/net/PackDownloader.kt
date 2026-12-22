package app.klabs.kinetry.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

/**
 * Downloads one pack file and installs it (docs/diet-plan.md §7 Downloader):
 * - refuses to run unless the URL guard is installed ([guardState], fail closed);
 * - resumes a `.part` file with `Range` (206 appends, 200 restarts), always from the pack's first URL;
 * - rejects more bytes than the manifest says, a wrong `Content-Length`, and anything over [HARD_CAP];
 * - checks the SHA-256 of the downloaded file, gunzips it, checks the SHA-256 of the result;
 * - runs [validate] (the diet module's SQLite `quick_check` and Room identity check);
 * - moves the file into `packs/` with an atomic rename and records it in [InstalledPacks].
 * Any failed check deletes the bad file. Cancelling the coroutine leaves the `.part` file for a later resume.
 */
class PackDownloader(
    private val fetcher: Fetcher,
    private val packsDir: File,
    private val tmpDir: File,
    private val guardState: () -> NetGuard.State,
    private val freeBytes: (File) -> Long = { it.usableSpace },
) {
    class Refused(message: String) : IOException(message)
    class BadFile(message: String) : IOException(message)

    val installed = InstalledPacks(packsDir)

    /**
     * Downloads and installs [entry]; [onProgress] gets (bytes so far, total bytes). Returns the installed file.
     * The previous file of the same pack is deleted after [onInstalled] (which reopens the database) returns.
     */
    suspend fun install(
        entry: PackEntry,
        dataVersion: Int,
        validate: (File) -> Boolean,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        onInstalled: suspend (File) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        if (guardState() != NetGuard.State.INSTALLED) throw Refused("URL guard not installed: ${guardState()}")
        val url = entry.urls.firstOrNull() ?: throw Refused("No URL for ${entry.id}")
        if (entry.size !in 1..HARD_CAP || (entry.unpackedSize ?: 0) > HARD_CAP_UNPACKED) throw Refused("Pack too big")
        tmpDir.mkdirs(); packsDir.mkdirs()
        val need = 2 * (entry.size + (entry.unpackedSize ?: 0))
        if (freeBytes(tmpDir) < need) throw Refused("Not enough free space")

        val part = File(tmpDir, "${entry.file}.part")
        download(url, entry, part, onProgress)
        if (part.length() != entry.size || !sha256(part).equals(entry.sha256, ignoreCase = true)) {
            part.delete(); throw BadFile("Hash mismatch for ${entry.file}")
        }
        val unpacked = File(tmpDir, entry.installedName + ".tmp")
        if (entry.gzipped) {
            gunzip(part, unpacked, entry.unpackedSize ?: HARD_CAP_UNPACKED)
            part.delete()
            val expected = entry.unpackedSha256 ?: run { unpacked.delete(); throw BadFile("No unpacked hash") }
            if (!sha256(unpacked).equals(expected, ignoreCase = true)) { unpacked.delete(); throw BadFile("Unpacked hash mismatch") }
        } else {
            Files.move(part.toPath(), unpacked.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        if (!runCatching { validate(unpacked) }.getOrDefault(false)) { unpacked.delete(); throw BadFile("Pack failed its checks") }

        val previous = installed.entry(entry.id)
        // Never overwrite the file that is open now: a reinstall of the same version alternates names.
        val name = if (previous?.file == entry.installedName) "r-${entry.installedName}" else entry.installedName
        val target = File(packsDir, name)
        Files.move(unpacked.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        val hash = entry.unpackedSha256 ?: entry.sha256
        installed.put(InstalledPacks.Entry(entry.id, entry.version, target.name, target.length(), hash, entry.roomIdentityHash), dataVersion)
        onInstalled(target)
        if (previous != null && previous.file != target.name) File(packsDir, previous.file).delete()
        target
    }

    private suspend fun download(url: String, entry: PackEntry, part: File, onProgress: (Long, Long) -> Unit) {
        var from = if (part.exists()) part.length() else 0L
        if (from > entry.size) { part.delete(); from = 0 }
        if (from == entry.size) return
        fetcher.get(url, rangeFrom = from.takeIf { it > 0 }).use { r ->
            val append = when (r.code) {
                206 -> {
                    val start = r.contentRange?.let { Regex("bytes (\\d+)-").find(it)?.groupValues?.get(1)?.toLongOrNull() }
                    if (start != from) throw IOException("Content-Range does not match the resume point")
                    true
                }
                200 -> false
                416 -> { part.delete(); throw IOException("Range not satisfiable; will restart") }
                else -> throw IOException("HTTP ${r.code}")
            }
            if (!append) from = 0
            val expected = entry.size - from
            if (r.contentLength >= 0 && r.contentLength != expected) {
                if (!append) part.delete()
                throw BadFile("Content-Length ${r.contentLength} != $expected")
            }
            FileOutputStream(part, append).use { out ->
                copyCapped(r.body, out, from, entry.size, part, onProgress)
            }
        }
    }

    private suspend fun copyCapped(input: InputStream, out: OutputStream, start: Long, total: Long, part: File, onProgress: (Long, Long) -> Unit) {
        val buf = ByteArray(64 * 1024)
        var done = start
        onProgress(done, total)
        while (true) {
            coroutineContext.ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            done += n
            if (done > total) { out.close(); part.delete(); throw BadFile("More bytes than the manifest says") }
            out.write(buf, 0, n)
            onProgress(done, total)
        }
    }

    private fun gunzip(src: File, dst: File, cap: Long) {
        GZIPInputStream(src.inputStream().buffered()).use { input ->
            FileOutputStream(dst).use { out ->
                val buf = ByteArray(64 * 1024)
                var n: Int
                var total = 0L
                while (input.read(buf).also { n = it } >= 0) {
                    total += n
                    if (total > cap) { out.close(); dst.delete(); throw BadFile("Unpacked file too big") }
                    out.write(buf, 0, n)
                }
            }
        }
    }

    companion object {
        const val HARD_CAP = 64L * 1024 * 1024
        const val HARD_CAP_UNPACKED = 256L * 1024 * 1024

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buf = ByteArray(64 * 1024)
                var n: Int
                while (input.read(buf).also { n = it } >= 0) md.update(buf, 0, n)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
