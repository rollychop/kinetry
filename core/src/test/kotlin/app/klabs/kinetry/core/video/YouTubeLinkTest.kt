package app.klabs.kinetry.core.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The form-video link parser (critique R5) and how a video opens (R1). */
class YouTubeLinkTest {
    private val id = "dQw4w9WgXcQ"

    @Test fun acceptedForms() {
        val ok = listOf(
            "https://www.youtube.com/watch?v=$id",
            "https://youtube.com/watch?v=$id",
            "http://m.youtube.com/watch?v=$id",
            "HTTPS://WWW.YOUTUBE.COM/watch?v=$id",
            "www.youtube.com/watch?v=$id",
            "youtube.com/watch?feature=share&v=$id&t=42s",
            "https://www.youtube.com/watch?v=$id&list=PL123&index=2",
            "https://www.youtube.com/watch?v=$id#t=30",
            "https://youtu.be/$id",
            "https://youtu.be/$id?si=AbCdEfGh12345&t=10",
            "youtu.be/$id/",
            "https://www.youtube.com/shorts/$id",
            "https://youtube.com/shorts/$id?si=xyz",
            "https://m.youtube.com/shorts/$id/",
            "  https://youtu.be/$id  ",
            "https://www.youtube.com/watch?v=a-b_c-d_e-f",
            "https://www.youtube.com/live/$id?si=abc",
            "https://youtube.com/live/$id/",
            "https://www.youtube.com/embed/$id",
        )
        for (link in ok) {
            val got = YouTubeLink.parse(link)
            assertTrue("accepted: $link → $got", got != null && YouTubeLink.isId(got))
        }
        assertEquals(id, YouTubeLink.parse("https://youtu.be/$id?si=AbCdEfGh12345&t=10"))
        assertEquals("a-b_c-d_e-f", YouTubeLink.parse("https://www.youtube.com/watch?v=a-b_c-d_e-f"))
    }

    @Test fun refusedForms() {
        val bad = listOf(
            "", " ", "dQw4w9WgXcQ",
            "https://www.youtube.com.evil.tld/watch?v=$id",
            "https://notyoutube.com/watch?v=$id",
            "https://youtube.co/watch?v=$id",
            "https://youtu.be.evil.tld/$id",
            "https://evil.tld/youtu.be/$id",
            "https://evil.tld/?u=https://youtu.be/$id",
            "https://user@youtube.com/watch?v=$id",
            "https://youtube.com:443/watch?v=$id",
            "https://youtube.com:8080/watch?v=$id",
            "ftp://youtube.com/watch?v=$id",
            "javascript://youtube.com/watch?v=$id",
            "intent://youtube.com/watch?v=$id#Intent;end",
            "https://www.youtube.com/watch?v=dQw4w9WgXc",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQQ",
            "https://www.youtube.com/watch?v=dQw4w9WgX%63Q",
            "https://www.youtube.com/watch?v=dQw4w9WgX.Q",
            "https://www.youtube.com/watch?vv=$id",
            "https://www.youtube.com/watch/$id",
            "https://www.youtube.com/embed/$id/extra",
            "https://www.youtube.com/live/dQw4w9WgXc",
            "https://www.youtube.com/live/",
            "https://www.youtube-nocookie.com/embed/$id",
            "https://music.youtube.com/watch?v=$id",
            "https://www.youtube.com/playlist?list=PL123",
            "https://www.youtube.com/@channel",
            "https://www.youtube.com/shorts/$id/extra",
            "https://youtu.be/$id/extra",
            "https://youtu.be/",
            "https://www.youtube.com/watch?v=$id with space",
            "https://www.youtube.com/watch?v=\u0434Qw4w9WgXcQ",
            "https://www.yоutube.com/watch?v=$id", // a Cyrillic о
            "https://www.youtube.com\\@evil.tld/watch?v=$id",
            "https://youtube.com./watch?v=$id",
            "https://youtu.be/$id\u0000x",
            "x".repeat(3000),
        )
        for (link in bad) assertNull("refused: $link", YouTubeLink.parse(link))
    }

    /** Random junk and mutated good links: never a crash, and anything accepted is a clean 11-char id. */
    @Test fun fuzz() {
        val r = Random(20261223)
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_./:?=&#%@\\ \u0000\u00e9\u0430"
        val seeds = listOf("https://www.youtube.com/watch?v=$id", "https://youtu.be/$id", "https://youtube.com/shorts/$id")
        repeat(20_000) {
            val s = if (r.nextBoolean()) {
                String(CharArray(r.nextInt(0, 80)) { alphabet[r.nextInt(alphabet.length)] })
            } else {
                val b = StringBuilder(seeds[r.nextInt(seeds.size)])
                repeat(r.nextInt(1, 4)) {
                    when (r.nextInt(3)) {
                        0 -> if (b.isNotEmpty()) b.deleteCharAt(r.nextInt(b.length))
                        1 -> b.insert(r.nextInt(b.length + 1), alphabet[r.nextInt(alphabet.length)])
                        else -> if (b.isNotEmpty()) b.setCharAt(r.nextInt(b.length), alphabet[r.nextInt(alphabet.length)])
                    }
                }
                b.toString()
            }
            val got = YouTubeLink.parse(s)
            if (got != null) {
                assertTrue("'$s' → '$got'", YouTubeLink.isId(got))
                // What is opened is always the plain watch page on YouTube's own host.
                assertEquals("https://www.youtube.com/watch?v=$got", YouTubeLink.watchUrl(got))
            }
        }
    }

    @Test fun storedVideosAreCheckedWhenReadBack() {
        val stored = FormVideos.encode(mapOf("tree_pose" to id, "cobra_pose" to "short", "Bad Id" to id, "squat" to "a-b_c-d_e-f"))
        assertEquals("squat=a-b_c-d_e-f,tree_pose=$id", stored)
        assertEquals(mapOf("squat" to "a-b_c-d_e-f", "tree_pose" to id), FormVideos.decode(stored))
        // A restored or edited file with junk: only valid pairs survive.
        assertEquals(mapOf("tree_pose" to id), FormVideos.decode("tree_pose=$id,x=,=y,cobra=https://evil.tld,,squat=$id$id"))
        assertTrue(FormVideos.decode(null).isEmpty())
        assertTrue(FormVideos.decode("").isEmpty())
    }

    @Test fun openOrder() {
        assertEquals(listOf(VideoOpen.PARTIAL_TAB, VideoOpen.FULL_TAB, VideoOpen.VIEW), VideoOpen.order("com.android.chrome"))
        assertEquals(listOf(VideoOpen.VIEW), VideoOpen.order(null))
        assertEquals(listOf(VideoOpen.VIEW), VideoOpen.order(""))
    }
}
