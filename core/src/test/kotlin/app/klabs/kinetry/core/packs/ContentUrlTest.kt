package app.klabs.kinetry.core.packs

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The app builds every content address itself from a known tag and a plain name (plan §3.3). */
class ContentUrlTest {
    @Test fun goodTagsAndNamesGiveTheAppsOwnReleaseAssets() {
        assertEquals("https://github.com/rollychop/kinetry/releases/download/human3d-v5/body-f.zip", ContentUrls.asset("human3d-v5", "body-f.zip"))
        assertEquals("https://github.com/rollychop/kinetry/releases/download/content-index/index.json", ContentUrls.index("stable"))
        assertEquals("https://github.com/rollychop/kinetry/releases/download/content-index/index-beta.json", ContentUrls.index("beta"))
        for (t in listOf("content-index", "content-files", "content-files-2", "content-files-9999", "human3d-v1", "human3d-v9999", "muscles3d-v3")) assertTrue(ContentUrls.isTag(t), t)
        for (t in listOf("content-files", "content-files-2", "content-files-9999")) assertTrue(ContentUrls.isFilesTag(t), t)
        for (t in listOf("content-index", "human3d-v7", "muscles3d-v3", "content-files-0", "content-files-02", "content-files-10000", "content-files-"))
            assertFalse(ContentUrls.isFilesTag(t), t)
    }

    @Test fun attacksAreRefused() {
        val tags = listOf("", "human3d-v", "human3d-v0", "human3d-v01", "human3d-v10000", "Human3d-v5", "human3d-v5/..", "../human3d-v5",
            "human3d-v5%2F..", "human3d-v5?x=1", "human3d-v5#x", "human3d-v5\n", " human3d-v5", "content-index/../x", "release-20",
            "v1.0", "human3d-v５", "human3d-v5\u0000", "muscles3d-v-1", "content-files.", "content-files-", "content-files-0", "content-files-2/..", "content-files-10000", "evil.example")
        for (t in tags) assertFailsWith<ContentIndexException>(t) { ContentUrls.asset(t, "a.zip") }
        val names = listOf("", ".", "..", "../a.zip", "a/b.zip", "a\\b.zip", ".hidden", "a..zip", "a.zip.", "a zip", "a%2Fb", "a?b", "a#b",
            "a:b", "https://evil.example/a.zip", "//evil.example/a", "a\u0000.zip", "ä.zip", "a\u202E.zip", "x".repeat(65), "-a.zip", "a@b")
        for (n in names) assertFailsWith<ContentIndexException>(n) { ContentUrls.asset("human3d-v5", n) }
        // whatever passes, the address starts with the app's own release prefix and has no extra path
        val u = ContentUrls.asset("content-files", "squat-f-1a2b3c4d.kmove")
        assertTrue(u.startsWith(ContentUrls.PREFIX))
        assertEquals(2, u.removePrefix(ContentUrls.PREFIX).count { it == '/' } + 1)
    }
}
