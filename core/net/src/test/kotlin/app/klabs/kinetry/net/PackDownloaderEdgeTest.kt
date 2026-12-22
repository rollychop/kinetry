package app.klabs.kinetry.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Ignore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester (D1): PackDownloader under interruptions, lying servers, bad files, low disk, cancellation and
 * concurrent use. Most cases use an in-memory [Fetcher] so the interruption point is exact.
 */
class PackDownloaderEdgeTest {
    private val root: File = Files.createTempDirectory("packs-edge").toFile()
    private val packs = File(root, "packs")
    private val tmp = File(root, "tmp")

    @AfterTest
    fun cleanUp() { root.deleteRecursively() }

    // Random bytes, so the .gz is about as big as the content and the offsets below are inside it.
    private val content = ByteArray(200_000).also { java.util.Random(42).nextBytes(it) }
    private val gz: ByteArray = gzip(content)
    private val part get() = File(tmp, "food-base-v1-s1.db.gz.part")

    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun entry(
        file: ByteArray = gz, unpacked: ByteArray? = content, name: String = "food-base-v1-s1.db.gz", version: Int = 1,
        url: String = "https://github.com/rollychop/kinetry/releases/download/data-v1/$name",
    ) = PackEntry(
        id = "food-base", version = version, file = name, size = file.size.toLong(), sha256 = DataManifest.sha256Hex(file),
        unpackedSize = unpacked?.size?.toLong(), unpackedSha256 = unpacked?.let { DataManifest.sha256Hex(it) },
        roomIdentityHash = "abc", urls = listOf(url),
    )

    /** A stream over [bytes] that throws after [failAfter] bytes (null = never). */
    private class CutStream(private val bytes: ByteArray, private val failAfter: Int?, private val chunk: Int = 4096) : InputStream() {
        var pos = 0
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (failAfter != null && pos >= failAfter) throw IOException("connection reset at $pos")
            if (pos >= bytes.size) return -1
            var n = minOf(len, chunk, bytes.size - pos)
            if (failAfter != null) n = minOf(n, failAfter - pos)
            System.arraycopy(bytes, pos, b, off, n)
            pos += n
            return n
        }
    }

    /** A server in memory: answers Range with 206 (or 200 when [ignoreRange]), can cut the body. */
    private inner class FakeServer(
        val file: ByteArray = gz,
        var ignoreRange: Boolean = false,
        var failAfter: Int? = null,
        var code: Int? = null,
        var lengthOverride: Long? = null,
        var contentRangeOverride: String? = null,
    ) : Fetcher {
        val ranges = mutableListOf<Long?>()
        override suspend fun get(url: String, rangeFrom: Long?): FetchResult {
            ranges += rangeFrom
            val from = if (rangeFrom != null && !ignoreRange) rangeFrom.toInt() else 0
            val body = file.copyOfRange(from, file.size)
            val c = code ?: if (from > 0) 206 else 200
            val cr = contentRangeOverride ?: if (c == 206) "bytes $from-${file.size - 1}/${file.size}" else null
            return FetchResult(c, lengthOverride ?: body.size.toLong(), cr, CutStream(body, failAfter?.let { it - from }))
        }
    }

    private fun downloader(f: Fetcher, free: Long = Long.MAX_VALUE) = PackDownloader(f, packs, tmp, { NetGuard.State.INSTALLED }, { free })

    private fun assertInstalledCorrectly(f: File) {
        assertContentEquals(content, f.readBytes())
        assertTrue(tmp.listFiles().orEmpty().isEmpty(), "tmp is empty: ${tmp.list()?.toList()}")
        assertEquals(f.name, InstalledPacks(packs).entry("food-base")!!.file)
    }

    // ---- resume ----

    @Test
    fun resumesFromAnInterruptionAtManyOffsets() = runBlocking {
        val offsets = listOf(1, 2, 511, 4095, 4096, 4097, 65535, 65536, 65537, gz.size / 2, gz.size - 2, gz.size - 1)
        for (cut in offsets) {
            root.deleteRecursively()
            val s = FakeServer(failAfter = cut)
            assertFailsWith<IOException>("cut at $cut") { downloader(s).install(entry(), 1, { true }) }
            assertEquals(cut.toLong(), part.length(), "the .part keeps the bytes before the cut at $cut")
            assertNull(InstalledPacks(packs).entry("food-base"))
            s.failAfter = null
            val f = downloader(s).install(entry(), 1, { true })
            assertInstalledCorrectly(f)
            assertEquals(listOf<Long?>(null, cut.toLong()), s.ranges, "second request resumes at $cut")
        }
    }

    @Test
    fun resumesAcrossSeveralInterruptions() = runBlocking {
        val s = FakeServer()
        val cuts = listOf(1000, 1001, 70_000, gz.size - 10)
        for (c in cuts) {
            s.failAfter = c
            assertFailsWith<IOException> { downloader(s).install(entry(), 1, { true }) }
            assertEquals(c.toLong(), part.length())
        }
        s.failAfter = null
        assertInstalledCorrectly(downloader(s).install(entry(), 1, { true }))
        assertEquals(listOf<Long?>(null) + cuts.map { it.toLong() }, s.ranges)
    }

    @Test
    fun serverIgnoringRangeRestartsCleanlyWithoutDoublingBytes() = runBlocking {
        tmp.mkdirs()
        part.writeBytes(gz.copyOfRange(0, 50_000)) // a correct prefix
        val s = FakeServer(ignoreRange = true)
        val f = downloader(s).install(entry(), 1, { true })
        assertInstalledCorrectly(f)
        assertEquals(listOf<Long?>(50_000), s.ranges)
    }

    @Test
    fun aCompletePartFileIsUsedWithoutAnyRequest() = runBlocking {
        tmp.mkdirs()
        part.writeBytes(gz)
        val s = FakeServer()
        assertInstalledCorrectly(downloader(s).install(entry(), 1, { true }))
        assertTrue(s.ranges.isEmpty(), "no request: ${s.ranges}")
    }

    @Test
    fun aPartFileLongerThanThePackStartsOver() = runBlocking {
        tmp.mkdirs()
        part.writeBytes(gz + ByteArray(10))
        val s = FakeServer()
        assertInstalledCorrectly(downloader(s).install(entry(), 1, { true }))
        assertEquals(listOf<Long?>(null), s.ranges)
    }

    @Test
    fun aCompletePartWithWrongBytesIsDeletedAndTheNextRunDownloadsAgain() = runBlocking {
        tmp.mkdirs()
        part.writeBytes(ByteArray(gz.size) { 1 })
        val s = FakeServer()
        assertFailsWith<PackDownloader.BadFile> { downloader(s).install(entry(), 1, { true }) }
        assertFalse(part.exists())
        assertInstalledCorrectly(downloader(s).install(entry(), 1, { true }))
    }

    @Test
    fun a206WithTheWrongStartIsRefusedAndKeepsThePart() = runBlocking {
        tmp.mkdirs()
        part.writeBytes(gz.copyOfRange(0, 1000))
        for (cr in listOf("bytes 0-${gz.size - 1}/${gz.size}", "bytes 999-${gz.size - 1}/${gz.size}", "garbage", "")) {
            val s = FakeServer(contentRangeOverride = cr)
            assertFailsWith<IOException>(cr) { downloader(s).install(entry(), 1, { true }) }
            assertEquals(1000, part.length(), cr)
        }
        // A 206 without Content-Range at all.
        val s = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?) =
                FetchResult(206, gz.size - 1000L, null, gz.copyOfRange(1000, gz.size).inputStream())
        }
        assertFailsWith<IOException> { downloader(s).install(entry(), 1, { true }) }
        assertEquals(1000, part.length())
    }

    @Test
    fun rangeNotSatisfiableDeletesThePartSoTheNextRunRestarts() = runBlocking {
        tmp.mkdirs()
        part.writeBytes(gz.copyOfRange(0, 1000))
        val s = FakeServer(code = 416)
        assertFailsWith<IOException> { downloader(s).install(entry(), 1, { true }) }
        assertFalse(part.exists())
        s.code = null
        assertInstalledCorrectly(downloader(s).install(entry(), 1, { true }))
        assertEquals(listOf<Long?>(1000, null), s.ranges)
    }

    @Test
    fun httpErrorsKeepThePart() = runBlocking {
        for (code in listOf(403, 404, 500, 502, 503, 204, 304)) {
            tmp.mkdirs()
            part.writeBytes(gz.copyOfRange(0, 777))
            assertFailsWith<IOException>("$code") { downloader(FakeServer(code = code)).install(entry(), 1, { true }) }
            assertEquals(777, part.length(), "$code")
        }
    }

    // ---- wrong lengths ----

    @Test
    fun wrongContentLengthOnAFreshDownloadIsRefusedAndLeavesNothing() = runBlocking {
        for (len in listOf(gz.size + 1L, gz.size - 1L, 0L, 1L)) {
            root.deleteRecursively()
            assertFailsWith<PackDownloader.BadFile>("$len") { downloader(FakeServer(lengthOverride = len)).install(entry(), 1, { true }) }
            assertFalse(part.exists(), "$len")
        }
    }

    @Test
    fun wrongContentLengthOnAResumeIsRefused() = runBlocking {
        tmp.mkdirs()
        part.writeBytes(gz.copyOfRange(0, 1000))
        assertFailsWith<PackDownloader.BadFile> { downloader(FakeServer(lengthOverride = gz.size.toLong())).install(entry(), 1, { true }) }
        Unit
    }

    @Test
    fun aBodyThatEndsEarlyWithoutLengthIsABadFile() = runBlocking {
        val s = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?) = FetchResult(200, -1, null, gz.copyOfRange(0, gz.size - 5).inputStream())
        }
        assertFailsWith<PackDownloader.BadFile> { downloader(s).install(entry(), 1, { true }) }
        assertFalse(part.exists())
        assertNull(InstalledPacks(packs).entry("food-base"))
    }

    @Test
    fun aBodyThatRunsLongWithoutLengthIsCutAtTheManifestSize() = runBlocking {
        var read = 0L
        val endless = object : InputStream() {
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int { read += len; return len }
        }
        val s = object : Fetcher { override suspend fun get(url: String, rangeFrom: Long?) = FetchResult(200, -1, null, endless) }
        assertFailsWith<PackDownloader.BadFile> { downloader(s).install(entry(), 1, { true }) }
        assertTrue(read < gz.size + 200_000, "stopped soon after the manifest size: $read")
        assertFalse(part.exists())
    }

    @Test
    fun packsOverTheHardCapAreRefusedBeforeAnyRequest() = runBlocking {
        val s = FakeServer()
        val big = entry().copy(size = PackDownloader.HARD_CAP + 1)
        assertFailsWith<PackDownloader.Refused> { downloader(s).install(big, 1, { true }) }
        assertFailsWith<PackDownloader.Refused> { downloader(s).install(entry().copy(unpackedSize = PackDownloader.HARD_CAP_UNPACKED + 1), 1, { true }) }
        assertFailsWith<PackDownloader.Refused> { downloader(s).install(entry().copy(size = 0), 1, { true }) }
        assertFailsWith<PackDownloader.Refused> { downloader(s).install(entry().copy(size = -1), 1, { true }) }
        assertFailsWith<PackDownloader.Refused> { downloader(s).install(entry().copy(urls = emptyList()), 1, { true }) }
        assertTrue(s.ranges.isEmpty())
    }

    // ---- hashes ----

    @Test
    fun hashMismatchDeletesTheFileAndKeepsTheInstalledVersion() = runBlocking {
        val s = FakeServer()
        val v1 = downloader(s).install(entry(), 1, { true })
        val bad = entry(version = 2, name = "food-base-v2-s1.db.gz").copy(sha256 = "11".repeat(32))
        val e = assertFailsWith<PackDownloader.BadFile> { downloader(s).install(bad, 2, { true }) }
        assertTrue(e.message!!.contains("Hash mismatch"), e.message)
        assertTrue(tmp.listFiles().orEmpty().isEmpty())
        val installed = InstalledPacks(packs).entry("food-base")!!
        assertEquals(1, installed.version)
        assertEquals(v1.name, installed.file)
        assertContentEquals(content, v1.readBytes())
    }

    @Test
    fun hashIsComparedCaseInsensitively() = runBlocking {
        assertInstalledCorrectly(downloader(FakeServer()).install(entry().let { it.copy(sha256 = it.sha256.uppercase()) }, 1, { true }))
    }

    @Test
    fun unpackedHashMismatchIsABadFileAndCleansUp() = runBlocking {
        val e = entry().copy(unpackedSha256 = "22".repeat(32))
        assertFailsWith<PackDownloader.BadFile> { downloader(FakeServer()).install(e, 1, { true }) }
        assertTrue(tmp.listFiles().orEmpty().isEmpty(), "${tmp.list()?.toList()}")
        assertNull(InstalledPacks(packs).entry("food-base"))
    }

    @Test
    fun aGzipPackWithoutAnUnpackedHashIsRefused() = runBlocking {
        val e = entry().copy(unpackedSha256 = null)
        assertFailsWith<PackDownloader.BadFile> { downloader(FakeServer()).install(e, 1, { true }) }
        assertTrue(tmp.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun aPlainFilePackIsInstalledAsDownloaded() = runBlocking {
        val e = entry(file = content, unpacked = null, name = "food-vision-index-v1.bin")
        val f = downloader(FakeServer(file = content)).install(e, 1, { true })
        assertEquals("food-vision-index-v1.bin", f.name)
        assertContentEquals(content, f.readBytes())
        assertEquals(e.sha256, InstalledPacks(packs).entry("food-base")!!.sha256)
    }

    @Test
    fun aGzipBombIsStoppedAtTheManifestsUnpackedSize() = runBlocking {
        val bomb = gzip(ByteArray(5_000_000))
        val e = entry(file = bomb, unpacked = content) // manifest claims 200 KB unpacked
        assertFailsWith<PackDownloader.BadFile> { downloader(FakeServer(file = bomb)).install(e, 1, { true }) }
        assertNull(InstalledPacks(packs).entry("food-base"))
        assertTrue(packs.listFiles().orEmpty().none { it.name.endsWith(".db") })
    }

    @Ignore("BUG: an unpack failure (gzip bomb / unpacked-size cap) leaves the verified .part in tmp; every retry re-gunzips it and fails again")
    @Test
    fun aGzipBombLeavesNoFilesBehind() = runBlocking {
        val bomb = gzip(ByteArray(5_000_000))
        assertFailsWith<PackDownloader.BadFile> { downloader(FakeServer(file = bomb)).install(entry(file = bomb, unpacked = content), 1, { true }) }
        assertTrue(tmp.listFiles().orEmpty().isEmpty(), "tmp: ${tmp.list()?.toList()}")
    }

    @Ignore("BUG: a corrupt .gz whose SHA-256 matches the pin throws ZipException (plain IOException, so PackWorker retries forever) and leaves .part and .tmp in tmp")
    @Test
    fun aCorruptGzipIsABadFileAndLeavesNoFilesBehind() = runBlocking {
        val corrupt = gz.copyOf().also { for (i in 20 until 60) it[i] = 0x55 }
        val e = entry(file = corrupt, unpacked = content)
        assertFailsWith<PackDownloader.BadFile> { downloader(FakeServer(file = corrupt)).install(e, 1, { true }) }
        assertTrue(tmp.listFiles().orEmpty().isEmpty(), "tmp: ${tmp.list()?.toList()}")
    }

    @Test
    fun aCorruptGzipIsNeverInstalled() = runBlocking {
        val corrupt = gz.copyOf().also { for (i in 20 until 60) it[i] = 0x55 }
        assertFailsWith<IOException> { downloader(FakeServer(file = corrupt)).install(entry(file = corrupt, unpacked = content), 1, { true }) }
        assertNull(InstalledPacks(packs).entry("food-base"))
        assertTrue(packs.listFiles().orEmpty().none { it.name.endsWith(".db") })
    }

    @Test
    fun aValidatorThatThrowsCountsAsAFailedCheck() = runBlocking {
        assertFailsWith<PackDownloader.BadFile> { downloader(FakeServer()).install(entry(), 1, validate = { error("sqlite exploded") }) }
        assertTrue(tmp.listFiles().orEmpty().isEmpty())
        assertNull(InstalledPacks(packs).entry("food-base"))
    }

    @Test
    fun theValidatorSeesTheUnpackedTempFileBeforeTheSwap() = runBlocking {
        var seen: File? = null
        val f = downloader(FakeServer()).install(entry(), 1, validate = { file ->
            seen = file
            assertContentEquals(content, file.readBytes())
            assertNull(InstalledPacks(packs).entry("food-base"), "not recorded yet")
            true
        })
        assertEquals(tmp, seen!!.parentFile)
        assertFalse(seen!!.exists(), "moved, not copied")
        assertInstalledCorrectly(f)
    }

    // ---- disk ----

    @Test
    fun freeSpaceBoundary() = runBlocking {
        val need = 2 * (gz.size.toLong() + content.size)
        val s = FakeServer()
        assertFailsWith<PackDownloader.Refused> { downloader(s, free = need - 1).install(entry(), 1, { true }) }
        assertTrue(s.ranges.isEmpty())
        assertInstalledCorrectly(downloader(s, free = need).install(entry(), 1, { true }))
    }

    @Test
    fun diskFullMidWriteKeepsWhatWasWrittenAndInstallsNothing() = runBlocking {
        // A write failure surfaces as an IOException from the stream copy, like a cut connection.
        val s = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?) = FetchResult(200, gz.size.toLong(), null, object : InputStream() {
                var pos = 0
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= 30_000) throw IOException("ENOSPC (No space left on device)")
                    val n = minOf(len, 30_000 - pos); System.arraycopy(gz, pos, b, off, n); pos += n; return n
                }
            })
        }
        val e = assertFailsWith<IOException> { downloader(s).install(entry(), 1, { true }) }
        assertTrue(e !is PackDownloader.BadFile)
        assertEquals(30_000, part.length())
        assertNull(InstalledPacks(packs).entry("food-base"))
    }

    // ---- progress ----

    @Test
    fun progressStartsAtTheResumePointAndEndsAtTheTotal() = runBlocking {
        tmp.mkdirs()
        part.writeBytes(gz.copyOfRange(0, 12_345))
        val seen = mutableListOf<Pair<Long, Long>>()
        downloader(FakeServer()).install(entry(), 1, { true }, onProgress = { d, t -> seen += d to t })
        assertEquals(12_345L to gz.size.toLong(), seen.first())
        assertEquals(gz.size.toLong() to gz.size.toLong(), seen.last())
        assertTrue(seen.zipWithNext().all { (a, b) -> b.first >= a.first }, "monotonic")
    }

    // ---- cancel ----

    @Test
    fun cancelMidDownloadLeavesThePartForAResume() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val slow = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?) = FetchResult(200, gz.size.toLong(), null, object : InputStream() {
                var pos = 0
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= gz.size) return -1
                    if (pos >= 40_000) { gate.complete(Unit); Thread.sleep(5) }
                    val n = minOf(len, 1000, gz.size - pos); System.arraycopy(gz, pos, b, off, n); pos += n; return n
                }
            })
        }
        val job = launch(Dispatchers.Default) { downloader(slow).install(entry(), 1, { true }) }
        withTimeout(10_000) { gate.await() }
        job.cancelAndJoin()
        val kept = part.length()
        assertTrue(kept in 40_000 until gz.size, "kept $kept")
        assertNull(InstalledPacks(packs).entry("food-base"))
        val s = FakeServer()
        assertInstalledCorrectly(downloader(s).install(entry(), 1, { true }))
        assertEquals(listOf<Long?>(kept), s.ranges)
    }

    @Test
    fun cancellationIsNotTurnedIntoABadFile() = runBlocking {
        val job = launch(Dispatchers.Default) {
            downloader(FakeServer()).install(entry(), 1, validate = { true }, onProgress = { d, _ -> if (d > 50_000) throw kotlinx.coroutines.CancellationException("stop") })
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(part.exists(), "a cancelled download keeps its part")
    }

    // ---- concurrency ----

    @Test
    fun twoConcurrentInstallsOfTheSamePackEndWithOneGoodInstalledFile() = runBlocking {
        // Run 1 stops half way (blocked); run 2 starts, sees the half .part, resumes and installs; then run 1 goes on.
        val half = gz.size / 2
        val atHalf = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = object : Fetcher {
            override suspend fun get(url: String, rangeFrom: Long?) = FetchResult(200, gz.size.toLong(), null, object : InputStream() {
                var pos = 0
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= gz.size) return -1
                    if (pos == half) { atHalf.countDown(); release.await(10, TimeUnit.SECONDS) }
                    val n = minOf(len, 1000, (if (pos < half) half else gz.size) - pos)
                    System.arraycopy(gz, pos, b, off, n); pos += n; return n
                }
            })
        }
        val a = async(Dispatchers.IO) { runCatching { downloader(first).install(entry(), 1, { true }) } }
        assertTrue(atHalf.await(10, TimeUnit.SECONDS))
        // Let the FileOutputStream flush what it has: it writes through, so the part is at `half` already.
        val b = runCatching { downloader(FakeServer()).install(entry(), 1, { true }) }
        release.countDown()
        val ra = a.await()
        val installed = assertNotNull(InstalledPacks(packs).entry("food-base"))
        val f = File(packs, installed.file)
        assertContentEquals(content, f.readBytes(), "the installed file is good whatever the order")
        assertTrue(ra.isSuccess || b.isSuccess, "at least one succeeds: a=${ra.exceptionOrNull()} b=${b.exceptionOrNull()}")
        println("concurrent install: a=${ra.exceptionOrNull() ?: "ok"} b=${b.exceptionOrNull() ?: "ok"} tmp=${tmp.list()?.toList()}")
    }

    @Test
    fun reinstallingAlternatesNamesSoTheOpenFileIsNeverOverwritten() = runBlocking {
        val s = FakeServer()
        val names = (1..4).map { downloader(s).install(entry(), 1, { true }).name }
        assertEquals(listOf("food-base-v1-s1.db", "r-food-base-v1-s1.db", "food-base-v1-s1.db", "r-food-base-v1-s1.db"), names)
        assertEquals(listOf("installed.json", names.last()).sorted(), packs.list()!!.sorted())
    }

    @Test
    fun onInstalledRunsBeforeTheOldFileIsDeleted() = runBlocking {
        val s = FakeServer()
        val v1 = downloader(s).install(entry(), 1, { true })
        var oldExistedDuringReopen = false
        downloader(s).install(entry(version = 2, name = "food-base-v2-s1.db.gz"), 2, { true }, onInstalled = { oldExistedDuringReopen = v1.exists() })
        assertTrue(oldExistedDuringReopen)
        assertFalse(v1.exists())
    }

    @Test
    fun aFailingReopenStillLeavesTheNewPackRecorded() = runBlocking {
        val s = FakeServer()
        val v1 = downloader(s).install(entry(), 1, { true })
        assertFailsWith<IllegalStateException> {
            downloader(s).install(entry(version = 2, name = "food-base-v2-s1.db.gz"), 2, { true }, onInstalled = { error("reopen failed") })
        }
        // The record already points at v2; the old file is kept because the delete comes after onInstalled.
        assertEquals(2, InstalledPacks(packs).entry("food-base")!!.version)
        assertTrue(v1.exists(), "old file left behind (harmless, but takes space)")
    }

    // ---- names from the manifest ----

    @Ignore("BUG (low; the manifest is pinned): a pack file name with path separators writes outside tmp/ and packs/")
    @Test
    fun packFileNamesWithPathSeparatorsAreRefused() = runBlocking {
        val evil = entry(name = "../../escaped.db.gz")
        assertFailsWith<PackDownloader.Refused> { downloader(FakeServer()).install(evil, 1, { true }) }
        assertFalse(File(root, "escaped.db").exists() || File(root.parentFile, "escaped.db").exists())
    }

    // ---- through the real client ----

    @Test
    fun resumeThroughSafeHttpAndAMockServerAtSeveralOffsets() = runBlocking {
        for (from in listOf(1, 8192, gz.size - 1)) {
            root.deleteRecursively()
            tmp.mkdirs()
            part.writeBytes(gz.copyOfRange(0, from))
            TestServer().use { t ->
                t.server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/storage/blob?sig=x"))
                t.server.enqueue(MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes $from-${gz.size - 1}/${gz.size}")
                    .setBody(Buffer().write(gz.copyOfRange(from, gz.size))))
                val f = PackDownloader(t.client(), packs, tmp, { NetGuard.State.INSTALLED }).install(entry(url = t.url("/p.gz")), 1, { true })
                assertInstalledCorrectly(f)
                assertEquals("bytes=$from-", t.server.takeRequest().getHeader("Range"))
                assertEquals("bytes=$from-", t.server.takeRequest().getHeader("Range"))
            }
        }
    }

    @Test
    fun aServerThatDropsTheConnectionMidBodyKeepsThePart() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody(Buffer().write(gz)).setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
            assertFailsWith<IOException> {
                PackDownloader(t.client(), packs, tmp, { NetGuard.State.INSTALLED }).install(entry(url = t.url("/p.gz")), 1, { true })
            }
            assertTrue(part.length() in 0 until gz.size)
            assertNull(InstalledPacks(packs).entry("food-base"))
        }
    }

    @Test
    fun theFirstUrlOffTheListIsRefusedByTheClient() = runBlocking {
        TestServer().use { t ->
            val e = entry(url = "https://evil.example/p.gz")
            assertFailsWith<AllowedHosts.Refused> { PackDownloader(t.client(), packs, tmp, { NetGuard.State.INSTALLED }).install(e, 1, { true }) }
            assertEquals(0, t.server.requestCount)
            assertFalse(part.exists())
        }
    }
}
