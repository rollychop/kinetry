package app.klabs.kinetry.net

import okhttp3.HttpUrl

/**
 * The hosts Kinetry may download from (docs/diet-plan.md §7c). Every hop of every request is checked:
 * HTTPS only, the host exactly in [hosts], the default port; the first URL carries no query or fragment;
 * a redirect hop may carry a query only to [signedRedirectHosts] (GitHub's signed storage URLs).
 */
class AllowedHosts internal constructor(
    val hosts: Set<String>,
    val signedRedirectHosts: Set<String>,
    private val requireDefaultPort: Boolean,
) {
    class Refused(message: String) : java.io.IOException(message)

    /** Throws [Refused] when [url] may not be fetched as hop number [hop] (0 = the first request). */
    fun check(url: HttpUrl, hop: Int) {
        if (url.scheme != "https") throw Refused("Not HTTPS: ${url.scheme}")
        if (url.host !in hosts) throw Refused("Host not allowed: ${url.host}")
        if (requireDefaultPort && url.port != 443) throw Refused("Port not allowed: ${url.port}")
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw Refused("No credentials in URLs")
        if (url.fragment != null) throw Refused("No fragment allowed")
        if (url.query != null && (hop == 0 || url.host !in signedRedirectHosts)) throw Refused("No query allowed")
    }

    companion object {
        /** Kept equal to core/net/allowed-hosts.txt and the app's network security config. */
        val DOWNLOAD = AllowedHosts(
            hosts = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com"),
            signedRedirectHosts = setOf("objects.githubusercontent.com", "release-assets.githubusercontent.com"),
            requireDefaultPort = true,
        )

        /** Tests only: a local MockWebServer host on any port. */
        internal fun forTest(vararg hosts: String) = AllowedHosts(hosts.toSet(), hosts.toSet(), requireDefaultPort = false)
    }
}
