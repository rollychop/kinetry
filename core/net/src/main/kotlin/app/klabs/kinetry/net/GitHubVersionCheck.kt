package app.klabs.kinetry.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream

/**
 * The manual "Check for updates on GitHub" in Settings → About, for builds not installed from Google Play
 * (docs/release-checklist.md "In-app updates"). It runs only when the user taps it: one GET through [SafeHttp]
 * (GET only, the GitHub hosts of [AllowedHosts.DOWNLOAD], no query on the first hop) for the small `version.json`
 * that the release workflow attaches to every `release-N`. GitHub sees the request and the app version in the
 * User-Agent (`Kinetry/<version>`); nothing else is sent.
 *
 * The body is capped at [MAX_BYTES] and read with a strict schema. The release page is built here from the tag
 * (`release-<n>` only); no URL is ever taken from the JSON. Anything unexpected, a 404 or a timeout is "couldn't
 * check", never "up to date".
 */
class GitHubVersionCheck(
    private val fetcher: Fetcher,
    private val url: String = LATEST_URL,
    private val timeoutMs: Long = 20_000,
) {
    suspend fun check(installedVersionCode: Long, installedCertSha256: String?): GitHubCheckResult {
        val body = fetchWithin() ?: return GitHubCheckResult.CouldNotCheck("timeout")
        if (body is Fail) return GitHubCheckResult.CouldNotCheck(body.why)
        val v = parse(body as ByteArray) ?: return GitHubCheckResult.CouldNotCheck("bad version.json")
        val page = releasePage(v.tag) ?: return GitHubCheckResult.CouldNotCheck("bad tag")
        if (v.versionCode <= installedVersionCode) return GitHubCheckResult.UpToDate
        val reinstall = v.certSha256 != null && installedCertSha256 != null && !v.certSha256.equals(installedCertSha256, ignoreCase = true)
        return GitHubCheckResult.Newer(v.versionName, v.versionCode, v.tag, page, reinstall)
    }

    private class Fail(val why: String)

    /**
     * The whole request, headers and body, within [timeoutMs]. The body is read on an IO thread with blocking
     * reads that a coroutine timeout can't interrupt, so on timeout the response is closed under the reader (its
     * read then fails at once): a server that trickles bytes can't hold "Checking…" past the timeout.
     */
    private suspend fun fetchWithin(): Any? {
        val open = AtomicReference<FetchResult?>(null)
        // Not a child of the caller: on timeout the caller returns at once, even if the request is still stuck
        // in a blocking call (it then ends on OkHttp's own timeouts and closes its response).
        val work = CoroutineScope(Dispatchers.IO).async {
            try {
                read(open)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Fail("${e::class.simpleName}: ${e.message}")
            }
        }
        return withTimeoutOrNull(timeoutMs) { work.await() } ?: run {
            open.getAndSet(null)?.let { r -> runCatching { r.close() } }
            work.cancel()
            null
        }
    }

    private suspend fun read(open: AtomicReference<FetchResult?>): Any {
        fetcher.get(url).use { r ->
            open.set(r)
            if (r.code != 200) return Fail("HTTP ${r.code}")
            if (r.contentLength > MAX_BYTES) return Fail("too big")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (true) {
                val n = r.body.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_BYTES) return Fail("too big")
            }
            return out.toByteArray()
        }
    }

    companion object {
        /** `latest` is the newest non-draft, non-prerelease release: the debug and data prereleases are skipped. */
        const val LATEST_URL = "https://github.com/rollychop/kinetry/releases/latest/download/version.json"
        const val RELEASES = "https://github.com/rollychop/kinetry/releases/tag/"
        const val MAX_BYTES = 4096
        const val SCHEMA = 1

        private val TAG = Regex("^release-[0-9]{1,9}$")
        private val NAME = Regex("^[0-9A-Za-z.+_-]{1,32}$")
        private val SHA = Regex("^[0-9a-fA-F]{64}$")
        private val json = Json { ignoreUnknownKeys = false; isLenient = false }

        /** The release page for [tag], or null unless the tag is `release-<number>`. */
        fun releasePage(tag: String): String? = if (TAG.matches(tag)) RELEASES + tag else null

        /** The version file, or null unless it is exactly the expected shape. */
        fun parse(bytes: ByteArray): GitHubVersion? {
            if (bytes.size > MAX_BYTES) return null
            val v = runCatching { json.decodeFromString(GitHubVersion.serializer(), bytes.decodeToString(throwOnInvalidSequence = true)) }
                .getOrNull() ?: return null
            val ok = v.schema == SCHEMA && v.versionCode > 0 && NAME.matches(v.versionName) && TAG.matches(v.tag) &&
                (v.certSha256 == null || SHA.matches(v.certSha256))
            return v.takeIf { ok }
        }
    }
}

/** `version.json`: `{schema, versionCode, versionName, tag}` and an optional `certSha256` of the signing cert. */
@Serializable
data class GitHubVersion(
    val schema: Int,
    val versionCode: Long,
    val versionName: String,
    val tag: String,
    val certSha256: String? = null,
)

sealed interface GitHubCheckResult {
    /** A newer build. [needsReinstall]: it is signed with another key, so it can't install over this one. */
    data class Newer(val versionName: String, val versionCode: Long, val tag: String, val releasePage: String, val needsReinstall: Boolean) : GitHubCheckResult

    data object UpToDate : GitHubCheckResult

    /** Offline, a 404, a timeout or an unexpected answer: "Couldn't check, try later". */
    data class CouldNotCheck(val why: String) : GitHubCheckResult
}
