package app.klabs.kinetry.net

import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Tester (D1). Runs in its own JVM (netGuardTest): when another library set the URL handler factory first,
 * install() reports FAILED, keeps reporting it, and a downloader reading the real state refuses to run.
 */
class FailedNetGuardOkHttpTest {
    @Test
    fun anotherFactoryFirstMeansFailedAndTheDownloaderRefuses() = runBlocking {
        java.net.URL.setURLStreamHandlerFactory { null }
        assertEquals(NetGuard.State.FAILED, NetGuard.install())
        assertEquals(NetGuard.State.FAILED, NetGuard.install(), "no second attempt flips it")
        assertEquals(NetGuard.State.FAILED, NetGuard.state)

        val root: File = Files.createTempDirectory("failed-guard").toFile()
        try {
            var fetched = 0
            val fetcher = object : Fetcher {
                override suspend fun get(url: String, rangeFrom: Long?): FetchResult { fetched++; error("must not fetch") }
            }
            val d = PackDownloader(fetcher, File(root, "packs"), File(root, "tmp"), { NetGuard.state })
            val e = PackEntry("food-base", 1, "f.db.gz", 10, "00", urls = listOf("https://github.com/x"))
            assertFailsWith<PackDownloader.Refused> { d.install(e, 1, { true }) }
            assertEquals(0, fetched)
        } finally {
            root.deleteRecursively()
        }
    }
}
