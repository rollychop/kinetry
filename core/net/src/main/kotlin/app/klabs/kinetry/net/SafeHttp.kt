package app.klabs.kinetry.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Kinetry's one HTTP client (docs/diet-plan.md §7c). It can only GET or HEAD: the public API has no way to
 * send a body. Every hop is checked by [AllowedHosts]; redirects are followed by hand (at most [MAX_REDIRECTS])
 * so each one is checked before it is requested. No cookies, no cache, no identifiers: the only headers are a
 * generic User-Agent, `Accept-Encoding: identity` and, for a resumed download, `Range`.
 */
class SafeHttp internal constructor(
    private val userAgent: String,
    private val allowed: AllowedHosts,
    configure: (OkHttpClient.Builder) -> Unit,
) : Fetcher {

    /** The production client: [AllowedHosts.DOWNLOAD] only. */
    constructor(appVersion: String) : this("Kinetry/$appVersion", AllowedHosts.DOWNLOAD, {})

    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .also(configure)
        // Defence in depth: whatever builds the request, only GET/HEAD to an allowed host reaches the wire.
        .addNetworkInterceptor(GuardInterceptor(allowed))
        .build()

    override suspend fun get(url: String, rangeFrom: Long?): FetchResult = withContext(Dispatchers.IO) {
        val response = execute("GET", url, rangeFrom)
        val body = response.body ?: run { response.close(); throw IOException("Empty response") }
        FetchResult(
            code = response.code,
            contentLength = body.contentLength(),
            contentRange = response.header("Content-Range"),
            body = body.byteStream(),
            onClose = { response.close() },
        )
    }

    /** HEAD [url] after redirects; returns the status code and Content-Length (-1 if unknown). */
    suspend fun head(url: String): Pair<Int, Long> = withContext(Dispatchers.IO) {
        execute("HEAD", url, null).use { it.code to (it.header("Content-Length")?.toLongOrNull() ?: -1L) }
    }

    private fun execute(method: String, url: String, rangeFrom: Long?): Response {
        var current: HttpUrl = url.toHttpUrlOrNull() ?: throw AllowedHosts.Refused("Not a URL")
        for (hop in 0..MAX_REDIRECTS) {
            allowed.check(current, hop)
            val request = Request.Builder()
                .url(current)
                .method(method, null)
                .header("User-Agent", userAgent)
                .header("Accept-Encoding", "identity")
                .apply { if (rangeFrom != null && rangeFrom > 0) header("Range", "bytes=$rangeFrom-") }
                .build()
            val response = client.newCall(request).execute()
            if (response.code !in REDIRECTS) return response
            val location = response.header("Location")
            response.close()
            current = location?.let { current.resolve(it) } ?: throw IOException("Redirect without Location")
        }
        throw IOException("Too many redirects")
    }

    private class GuardInterceptor(private val allowed: AllowedHosts) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (request.method != "GET" && request.method != "HEAD") throw AllowedHosts.Refused("Method not allowed: ${request.method}")
            if (request.body != null) throw AllowedHosts.Refused("No request body allowed")
            // Hop 1: the query rule for the first URL was already applied before the call.
            allowed.check(request.url, hop = 1)
            return chain.proceed(request)
        }
    }

    companion object {
        const val MAX_REDIRECTS = 5
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)

        /** The client with a plain `Kinetry` User-Agent: no app version (the automatic 3D downloads, P1). */
        fun noVersion(): SafeHttp = SafeHttp(USER_AGENT_PLAIN, AllowedHosts.DOWNLOAD, {})

        const val USER_AGENT_PLAIN = "Kinetry"

        /** Tests only: a client for [AllowedHosts.forTest] hosts, with test TLS settings. */
        internal fun forTest(allowed: AllowedHosts, configure: (OkHttpClient.Builder) -> Unit) =
            SafeHttp("Kinetry/test", allowed, configure)
    }
}
