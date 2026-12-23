package app.klabs.kinetry.core.video

import app.klabs.kinetry.core.testing.TestContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * Tester pass on the form-video link parser (R5): hostile schemes, look-alike and IP hosts, user info,
 * ports, unicode, overlong ids, playlists and timestamps. Whatever is accepted opens only
 * `https://www.youtube.com/watch?v=<id>`, built from the id alone.
 */
class YouTubeLinkHostileTest {
    private val id = "dQw4w9WgXcQ"

    @Test fun hostileSchemesAndWrappers() {
        val bad = listOf(
            "javascript:alert(1)//www.youtube.com/watch?v=$id",
            "javascript:alert(document.cookie)",
            "JaVaScRiPt://youtu.be/$id",
            "intent://www.youtube.com/watch?v=$id#Intent;scheme=https;package=com.evil;end",
            "intent:#Intent;S.browser_fallback_url=https://youtu.be/$id;end",
            "vnd.youtube:$id",
            "vnd.youtube://$id",
            "youtube://watch?v=$id",
            "file:///sdcard/youtube.com/watch?v=$id",
            "content://com.evil/youtube.com/watch?v=$id",
            "data:text/html,https://youtu.be/$id",
            "market://details?id=com.google.android.youtube",
            "https:/youtu.be/$id",
            "https:///youtu.be/$id",
            "//youtu.be/$id",
            "https://https://youtu.be/$id",
            "https://www.google.com/url?q=https://www.youtube.com/watch?v=$id",
            "https://www.youtube.com/redirect?q=https://evil.tld&v=$id",
            "https://www.youtube.com/attribution_link?u=/watch?v=$id",
            "https://www.youtube.com/watch;v=$id",
        )
        for (s in bad) assertNull("refused: $s", YouTubeLink.parse(s))
    }

    @Test fun lookAlikeIpAndUserInfoHosts() {
        val bad = listOf(
            "https://evil.tld@www.youtube.com/watch?v=$id",
            "https://www.youtube.com@evil.tld/watch?v=$id",
            "https://user:pass@youtu.be/$id",
            "https://www.youtube.com%2F@evil.tld/watch?v=$id",
            "https://www.youtube%2Ecom/watch?v=$id",
            "https://evil.tld\\@youtu.be/$id",
            "https://www.youtube.com\\.evil.tld/watch?v=$id",
            "https://xn--yutube-wqf.com/watch?v=$id",
            "https://www.youtube.com.br/watch?v=$id",
            "https://youtube.com.evil.tld/shorts/$id",
            "https://www.youtu.be/$id",
            "https://m.youtu.be/$id",
            "https://wwwyoutube.com/watch?v=$id",
            "https://www-youtube.com/watch?v=$id",
            "https://127.0.0.1/watch?v=$id",
            "https://[::1]/watch?v=$id",
            "https://www.youtube.com:/watch?v=$id",
            "https://www.youtube.com:443/watch?v=$id",
            "https://youtu.be:80/$id",
            "https://www.youtube.com./watch?v=$id",
            "https://.youtube.com/watch?v=$id",
        )
        for (s in bad) assertNull("refused: $s", YouTubeLink.parse(s))
    }

    @Test fun unicodeAndInvisibleCharacters() {
        val bad = listOf(
            "https://www.youtube.com/watch?v=$id\u202E",
            "https://www.youtube\u3002com/watch?v=$id",
            "https://www.youtube.com\uFF0Fwatch?v=$id",
            "https://youtu.be/\u200B$id",
            "https://www.youtubé.com/watch?v=$id",
            "https://youtu.be/dQw4w9WgXc\u0051\u0301",
            "https://youtu.be/$id\u0085",
            "https://youtu.be/$id\u0007",
        )
        for (s in bad) assertNull("refused: ${s.map { "%04x".format(it.code) }}", YouTubeLink.parse(s))
        // Plain surrounding whitespace (incl. a no-break space from a chat app) is fine.
        assertEquals(id, YouTubeLink.parse("\u00A0\thttps://youtu.be/$id\n"))
    }

    @Test fun idsMustBeExactlyElevenSafeCharacters() {
        for (bad in listOf("", "a", "dQw4w9WgXc", "dQw4w9WgXcQQ", "dQw4w9WgXcQ".repeat(30), "dQw4w9WgX+Q", "dQw4w9WgX/Q", "dQw4w9WgX=Q", "dQw4w9Wg%41Q")) {
            assertNull(bad, YouTubeLink.parse("https://youtu.be/$bad"))
            assertNull(bad, YouTubeLink.parse("https://www.youtube.com/watch?v=$bad"))
            assertNull(bad, YouTubeLink.parse("https://www.youtube.com/shorts/$bad"))
        }
    }

    @Test fun playlistsAndTimestampsKeepOnlyTheVideo() {
        val ok = mapOf(
            "https://www.youtube.com/watch?v=$id&list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG&index=3" to id,
            "https://youtu.be/$id?list=PL123&t=95" to id,
            "https://www.youtube.com/watch?t=1h2m3s&v=$id" to id,
            "https://www.youtube.com/watch?app=desktop&v=$id&feature=youtu.be" to id,
            "https://www.youtube.com/watch?&v=$id" to id,
            "https://youtu.be/$id#t=30" to id,
            "https://www.youtube.com/shorts/$id#comments" to id,
            "hTtPs://YOUTU.BE/$id" to id,
            "m.youtube.com/watch?v=$id" to id,
            "https://www.youtube.com/watch/?v=$id" to id,
            "https://youtu.be/$id?v=aaaaaaaaaaa" to id,
        )
        for ((s, want) in ok) {
            assertEquals(s, want, YouTubeLink.parse(s))
            assertEquals("https://www.youtube.com/watch?v=$want", YouTubeLink.watchUrl(want))
        }
        for (s in listOf(
            "https://www.youtube.com/watch?list=PL123&index=3",
            "https://www.youtube.com/playlist?list=PL123",
            "https://www.youtube.com/watch?v=$id%26list=PL1",
            "https://www.youtube.com/watch?v=$id?t=10",
            "https://www.youtube.com/watch#?v=$id",
            "https://www.youtube.com/shorts/",
            "https://www.youtube.com/shorts",
        )) assertNull(s, YouTubeLink.parse(s))
    }

    @Test fun lengthLimitIsExact() {
        val base = "https://youtu.be/$id?x="
        val atLimit = base + "a".repeat(2048 - base.length)
        assertEquals(2048, atLimit.length)
        assertEquals(id, YouTubeLink.parse(atLimit))
        assertNull(YouTubeLink.parse(atLimit + "a"))
    }

    @Test fun anAcceptedIdIsAlwaysTakenFromTheInputAndRoundTrips() {
        val samples = listOf(
            "https://www.youtube.com/watch?v=$id", "https://youtu.be/a-b_c-d_e-f", "youtube.com/shorts/ABCDEFGHIJK/",
            "https://www.youtube.com/watch?x=1&v=___________&v=$id",
        )
        for (s in samples) {
            val got = YouTubeLink.parse(s)!!
            assertTrue("$s → $got", s.contains(got))
            assertEquals(got, YouTubeLink.parse(YouTubeLink.watchUrl(got)))
        }
        // watchUrl refuses anything but an id, so no stored junk can be opened.
        for (bad in listOf("", "javascript:alert(1)", "$id&list=PL", "../$id", "dQw4w9WgXc")) {
            assertTrue(bad, runCatching { YouTubeLink.watchUrl(bad) }.isFailure)
        }
    }

    @Ignore("BUG: youtube.com/live/<id> is refused (R5 lists /live/ and /embed/; past live yoga classes are shared as /live/ links)")
    @Test fun liveLinksAreAccepted() {
        assertEquals(id, YouTubeLink.parse("https://www.youtube.com/live/$id?si=abc"))
        assertEquals(id, YouTubeLink.parse("https://www.youtube.com/embed/$id"))
    }

    // ---------------------------------------------------------------- stored videos (settings, backups)

    @Test fun storedJunkIsDroppedAndGoodPairsSurvive() {
        val stored = listOf(
            "tree_pose=$id", "lunge=javascript:x", "../../x=$id", "BIG=$id", "=$id", "a=b=c", "squat=$id=extra",
            "plank= $id", "cobra_pose=$id", "cobra_pose=aaaaaaaaaaa", "x".repeat(65) + "=$id", "ok_1=$id,",
        ).joinToString(",")
        val got = FormVideos.decode(stored)
        assertEquals(mapOf("tree_pose" to id, "cobra_pose" to "aaaaaaaaaaa", "ok_1" to id), got)
        // Encoding is stable and decode(encode(x)) == x for valid maps.
        assertEquals(got, FormVideos.decode(FormVideos.encode(got)))
        assertEquals(FormVideos.encode(got), FormVideos.encode(FormVideos.decode(FormVideos.encode(got))))
    }

    @Test fun everyExerciseIdCanHoldAVideo() {
        // FormVideos.encode silently drops an id outside [a-z0-9_]{1,64}: every exercise must fit, or its link is lost on save.
        val ids = TestContent.repo.exercises.map { it.id }
        assertTrue(ids.size > 100)
        val lost = ids.filter { FormVideos.encode(mapOf(it to id)).isEmpty() }
        assertTrue("exercises whose video can't be saved: $lost", lost.isEmpty())
    }

    @Test fun manyVideosRoundTrip() {
        val all = TestContent.repo.exercises.associate { it.id to id }
        assertEquals(all, FormVideos.decode(FormVideos.encode(all)))
    }
}
