package app.klabs.kinetry.net

import java.io.Closeable
import java.io.InputStream

/** A GET-only source of bytes: [SafeHttp] in the app, an in-memory fake in tests of code that downloads. */
interface Fetcher {
    /** GET [url] (after redirects), optionally from byte [rangeFrom]. The caller closes the result. */
    suspend fun get(url: String, rangeFrom: Long? = null): FetchResult
}

class FetchResult(
    val code: Int,
    /** Bytes in the body, or -1 when the server didn't say. */
    val contentLength: Long,
    /** The `Content-Range` header, if any ("bytes 100-999/1000"). */
    val contentRange: String?,
    val body: InputStream,
    private val onClose: () -> Unit = {},
) : Closeable {
    override fun close() {
        runCatching { body.close() }
        onClose()
    }
}
