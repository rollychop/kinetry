package app.klabs.kinetry.audio

import android.content.Context
import android.media.session.MediaSession
import android.media.session.PlaybackState

/**
 * Earphone buttons during a guided workout (guided-mode critique R7–R9): a framework [MediaSession] (no
 * Media3, 0 bytes), active only while the player is on screen with the setting on, and released when the
 * workout ends or the screen goes. Next is Done, play/pause pauses or resumes, previous repeats the last line.
 * Best-effort until the phone check: whichever app played sound last gets the buttons, so with music playing
 * they may go to the music app (the setting says so). Opt-in (owner decision D3).
 */
class EarphoneButtons(context: Context) {
    private val app = context.applicationContext
    private var session: MediaSession? = null

    var onDone: () -> Unit = {}
    var onToggle: () -> Unit = {}
    var onRepeat: () -> Unit = {}

    val active: Boolean get() = session?.isActive == true

    /** What each button does (internal for tests: Robolectric's session doesn't dispatch transport controls). */
    internal val callback = object : MediaSession.Callback() {
        override fun onSkipToNext() = onDone()
        override fun onPlay() = onToggle()
        override fun onPause() = onToggle()
        override fun onSkipToPrevious() = onRepeat()
    }

    fun start(title: String) {
        if (session != null) return
        val s = runCatching { MediaSession(app, "kinetry-guide") }.getOrNull() ?: return
        s.setCallback(callback)
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS,
                )
                .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .build(),
        )
        s.setMetadata(
            android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE, title).build(),
        )
        s.isActive = true
        session = s
    }

    fun stop() {
        val s = session ?: return
        session = null
        runCatching {
            s.isActive = false
            s.release()
        }
    }
}
