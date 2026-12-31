package app.klabs.kinetry.core.packs

/**
 * Every address the content index leads to, built by the app (plan §3.3): the index never carries a URL, only a
 * release tag and a plain file name, and both must pass the checks here. So even a validly signed index can only
 * point at release assets of the app's own repository, at the kinds of release this app knows.
 */
object ContentUrls {
    const val REPO = "rollychop/kinetry"
    const val PREFIX = "https://github.com/$REPO/releases/download/"
    /** The release holding the signed index files. */
    const val INDEX_TAG = "content-index"
    /**
     * The first release of content-named move and prop files (`<id>-<sha8>.kmove`): an index entry with no `release`
     * means this one. Each later full set goes to a new release, `content-files-<n>` (never into an existing one), and
     * every move and prop entry names its release.
     */
    const val FILES_TAG = "content-files"
    const val STABLE_FILE = "index.json"
    const val BETA_FILE = "index-beta.json"

    private val FILES = Regex("content-files(-[1-9][0-9]{0,3})?")
    private val TAG = Regex("content-index|content-files(-[1-9][0-9]{0,3})?|human3d-v[1-9][0-9]{0,3}|muscles3d-v[1-9][0-9]{0,3}")
    /** A plain file name: no path, no dot first, no "..", ASCII only. */
    private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9_-]*(\\.[A-Za-z0-9_-]+)*")

    fun isTag(tag: String): Boolean = TAG.matches(tag)

    /** A release of move and prop files: `content-files` or `content-files-<n>`. */
    fun isFilesTag(tag: String): Boolean = FILES.matches(tag)

    fun isPlainName(name: String): Boolean = name.length in 1..64 && NAME.matches(name)

    /** The asset address of [file] on [tag]; throws [ContentIndexException] for anything else. */
    fun asset(tag: String, file: String): String {
        if (!isTag(tag)) throw ContentIndexException("release tag ${tag.take(40)}")
        if (!isPlainName(file)) throw ContentIndexException("file name ${file.take(40)}")
        return "$PREFIX$tag/$file"
    }

    /** The signed index of [channel] ("stable" or "beta"). */
    fun index(channel: String): String = asset(INDEX_TAG, if (channel == "beta") BETA_FILE else STABLE_FILE)
}
