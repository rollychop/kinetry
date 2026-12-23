package app.klabs.kinetry.core.video

/**
 * The user's own YouTube form-video links (critique R5, owner's choice: opened in a Chrome sheet). Only the
 * 11-character video id is ever kept; the rest of a pasted link (share tags, start time, playlist) is
 * dropped. Accepted: `youtube.com/watch?v=ID`, `youtube.com/shorts/ID`, `youtube.com/live/ID` (a past live
 * class) and `youtube.com/embed/ID` (also on `www.` and `m.`) and `youtu.be/ID`, over https or http, with or
 * without the scheme. Everything else is refused, look-alike hosts included (`youtube.com.evil.tld`,
 * `notyoutube.com`), and so are `youtube-nocookie.com` and `music.youtube.com` (stricter than R5: Kinetry
 * opens only the plain watch page, built from the id).
 */
object YouTubeLink {
    private val ID = Regex("[A-Za-z0-9_-]{11}")
    private val MAIN_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com")
    private const val SHORT_HOST = "youtu.be"
    private const val MAX_LENGTH = 2_048

    fun isId(id: String): Boolean = ID.matches(id)

    /** The video id in [input], or null when it isn't an accepted YouTube video link. */
    fun parse(input: String): String? {
        val text = input.trim()
        if (text.isEmpty() || text.length > MAX_LENGTH || text.any { it.isWhitespace() || it.code < 0x20 || it.code > 0x7E }) return null
        val rest = when {
            text.startsWith("https://", ignoreCase = true) -> text.substring(8)
            text.startsWith("http://", ignoreCase = true) -> text.substring(7)
            text.contains("://") -> return null
            else -> text
        }
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
        val host = rest.substring(0, authorityEnd).lowercase()
        // No user info, port or anything else in the authority: only the bare host.
        if (host.any { !(it.isLetterOrDigit() || it == '.' || it == '-') }) return null
        val after = rest.substring(authorityEnd)
        val path = after.substringBefore('#').substringBefore('?')
        val query = after.substringBefore('#').substringAfter('?', "")
        return when (host) {
            SHORT_HOST -> segmentId(path, prefix = "/")
            in MAIN_HOSTS -> when {
                path == "/watch" || path == "/watch/" -> query.split('&').firstNotNullOfOrNull { kv ->
                    if (kv.startsWith("v=")) kv.substring(2).takeIf { isId(it) } else null
                }
                path.startsWith("/shorts/") -> segmentId(path, prefix = "/shorts/")
                path.startsWith("/live/") -> segmentId(path, prefix = "/live/")
                path.startsWith("/embed/") -> segmentId(path, prefix = "/embed/")
                else -> null
            }
            else -> null
        }
    }

    /** The id right after [prefix] in [path], allowing one trailing slash and nothing more. */
    private fun segmentId(path: String, prefix: String): String? {
        if (!path.startsWith(prefix)) return null
        val id = path.substring(prefix.length).removeSuffix("/")
        return id.takeIf { isId(it) }
    }

    /** The one address Kinetry opens for a video: the plain watch page, built from the id alone. */
    fun watchUrl(id: String): String {
        require(isId(id)) { "not a video id" }
        return "https://www.youtube.com/watch?v=$id"
    }
}

/**
 * The form videos as kept in settings: exercise id → video id, one `exercise=video` pair per comma. Read
 * back through the same checks as a pasted link (critique R5: a restored or imported file is validated
 * too), so a bad entry is dropped, never opened.
 */
object FormVideos {
    private val EXERCISE = Regex("[a-z0-9_]{1,64}")

    fun encode(videos: Map<String, String>): String =
        videos.entries.filter { EXERCISE.matches(it.key) && YouTubeLink.isId(it.value) }
            .sortedBy { it.key }
            .joinToString(",") { "${it.key}=${it.value}" }

    fun decode(text: String?): Map<String, String> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in text.split(',')) {
            val ex = pair.substringBefore('=', "")
            val id = pair.substringAfter('=', "")
            if (EXERCISE.matches(ex) && YouTubeLink.isId(id)) out[ex] = id
        }
        return out
    }
}

/** How a form video opens, in the order tried (critique R1). */
enum class VideoOpen {
    /** A Partial Custom Tab: a sheet over the exercise page (Chrome 107+; other browsers show it full height). */
    PARTIAL_TAB,

    /** A full-height Custom Tab, when the sheet can't be started. */
    FULL_TAB,

    /** The YouTube app or the browser, by a plain link, when no browser offers Custom Tabs. */
    VIEW,
    ;

    companion object {
        /** The ways to try, given the Custom Tabs browser found on the phone (null: none). */
        fun order(customTabsPackage: String?): List<VideoOpen> =
            if (customTabsPackage.isNullOrBlank()) listOf(VIEW) else listOf(PARTIAL_TAB, FULL_TAB, VIEW)
    }
}
