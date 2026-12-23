package app.klabs.kinetry.net

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackDownloaderTest {
    private val root: File = Files.createTempDirectory("packs").toFile()
    private val packs = File(root, "packs")
    private val tmp = File(root, "tmp")

    @AfterTest
    fun cleanUp() { root.deleteRecursively() }

    private val content = ByteArray(300_000) { ((it * 7) % 253).toByte() }
    private val gz: ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(content) } }.toByteArray()

    private fun entry(url: String, sha: String = DataManifest.sha256Hex(gz), size: Long = gz.size.toLong()) = PackEntry(
        id = "food-base", version = 1, file = "food-base-v1-s1.db.gz", size = size, sha256 = sha,
        unpackedSize = content.size.toLong(), unpackedSha256 = DataManifest.sha256Hex(content),
        roomIdentityHash = "abc", urls = listOf(url),
    )

    private fun downloader(t: TestServer, state: NetGuard.State = NetGuard.State.INSTALLED, free: Long = Long.MAX_VALUE) =
        PackDownloader(t.client(), packs, tmp, { state }, { free })

    @Test
    fun downloadsVerifiesAndInstallsAtomically() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody(Buffer().write(gz)))
            var last = 0L
            val f = downloader(t).install(entry(t.url("/p.gz")), dataVersion = 1, validate = { true }, onProgress = { d, _ -> last = d })
            assertEquals(gz.size.toLong(), last)
            assertEquals(File(packs, "food-base-v1-s1.db"), f)
            assertContentEquals(content, f.readBytes())
            assertTrue(tmp.listFiles()!!.isEmpty(), "tmp is empty")
            val e = InstalledPacks(packs).entry("food-base")!!
            assertEquals(f.name, e.file)
            assertEquals(f.length(), e.size)
            assertTrue(File(packs, InstalledPacks.FILE).exists())
        }
    }

    @Test
    fun resumesWith206() = runBlocking {
        TestServer().use { t ->
            tmp.mkdirs()
            File(tmp, "food-base-v1-s1.db.gz.part").writeBytes(gz.copyOfRange(0, 1000))
            t.server.enqueue(MockResponse().setResponseCode(206)
                .setHeader("Content-Range", "bytes 1000-${gz.size - 1}/${gz.size}")
                .setBody(Buffer().write(gz.copyOfRange(1000, gz.size))))
            val f = downloader(t).install(entry(t.url("/p.gz")), 1, { true })
            assertContentEquals(content, f.readBytes())
            assertEquals("bytes=1000-", t.server.takeRequest().getHeader("Range"))
        }
    }

    @Test
    fun restartsOn200() = runBlocking {
        TestServer().use { t ->
            tmp.mkdirs()
            File(tmp, "food-base-v1-s1.db.gz.part").writeBytes(ByteArray(500) { 9 })
            t.server.enqueue(MockResponse().setBody(Buffer().write(gz)))
            val f = downloader(t).install(entry(t.url("/p.gz")), 1, { true })
            assertContentEquals(content, f.readBytes())
        }
    }

    @Test
    fun abortsWhenMoreBytesThanTheManifestSays() = runBlocking {
        TestServer().use { t ->
            // The server sends the whole file but the manifest says it is 100 bytes shorter (no Content-Length).
            t.server.enqueue(MockResponse().setChunkedBody(Buffer().write(gz), 4096))
            assertFailsWith<PackDownloader.BadFile> { downloader(t).install(entry(t.url("/p.gz"), size = gz.size - 100L), 1, { true }) }
            assertFalse(File(tmp, "food-base-v1-s1.db.gz.part").exists())
            assertNull(InstalledPacks(packs).entry("food-base"))
        }
    }

    @Test
    fun wrongContentLengthIsRefused() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody(Buffer().write(gz.copyOfRange(0, 10))))
            assertFailsWith<PackDownloader.BadFile> { downloader(t).install(entry(t.url("/p.gz")), 1, { true }) }
            Unit
        }
    }

    @Test
    fun badHashDeletesTheFile() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody(Buffer().write(gz)))
            assertFailsWith<PackDownloader.BadFile> { downloader(t).install(entry(t.url("/p.gz"), sha = "00".repeat(32)), 1, { true }) }
            assertTrue(tmp.listFiles().orEmpty().isEmpty())
            assertNull(InstalledPacks(packs).entry("food-base"))
        }
    }

    @Test
    fun failedValidationDeletesTheFile() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody(Buffer().write(gz)))
            assertFailsWith<PackDownloader.BadFile> { downloader(t).install(entry(t.url("/p.gz")), 1, validate = { false }) }
            assertTrue(tmp.listFiles().orEmpty().isEmpty())
            assertTrue(packs.listFiles().orEmpty().none { it.name.endsWith(".db") })
        }
    }

    @Test
    fun refusesWithoutTheGuard() = runBlocking {
        TestServer().use { t ->
            for (s in listOf(NetGuard.State.NOT_INSTALLED, NetGuard.State.FAILED)) {
                assertFailsWith<PackDownloader.Refused> { downloader(t, state = s).install(entry(t.url("/p.gz")), 1, { true }) }
            }
            assertEquals(0, t.server.requestCount)
        }
    }

    @Test
    fun refusesWithoutFreeSpace() = runBlocking {
        TestServer().use { t ->
            assertFailsWith<PackDownloader.Refused> { downloader(t, free = 1000).install(entry(t.url("/p.gz")), 1, { true }) }
            assertEquals(0, t.server.requestCount)
        }
    }

    @Test
    fun httpErrorKeepsThePartForResume() = runBlocking {
        TestServer().use { t ->
            tmp.mkdirs()
            val part = File(tmp, "food-base-v1-s1.db.gz.part").apply { writeBytes(gz.copyOfRange(0, 1000)) }
            t.server.enqueue(MockResponse().setResponseCode(503))
            assertFailsWith<IOException> { downloader(t).install(entry(t.url("/p.gz")), 1, { true }) }
            assertEquals(1000, part.length())
        }
    }

    @Test
    fun aNewVersionReplacesTheOldFileAfterReopen() = runBlocking {
        TestServer().use { t ->
            t.server.enqueue(MockResponse().setBody(Buffer().write(gz)))
            t.server.enqueue(MockResponse().setBody(Buffer().write(gz)))
            val d = downloader(t)
            val first = d.install(entry(t.url("/p.gz")), 1, { true })
            var reopened: File? = null
            val second = d.install(entry(t.url("/p.gz")).copy(version = 2, file = "food-base-v2-s1.db.gz"), 2, { true }, onInstalled = { reopened = it })
            assertEquals(second, reopened)
            assertFalse(first.exists())
            assertEquals(2, InstalledPacks(packs).entry("food-base")!!.version)
            // Reinstalling the same version never overwrites the open file.
            t.server.enqueue(MockResponse().setBody(Buffer().write(gz)))
            val third = d.install(entry(t.url("/p.gz")).copy(version = 2, file = "food-base-v2-s1.db.gz"), 2, { true })
            assertTrue(third != second && third.exists() && !second.exists())
        }
    }
}
