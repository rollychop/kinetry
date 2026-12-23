package app.klabs.kinetry.core.cue

/** A phone's audio for tests: a call can start, focus can be refused, and every request is counted. */
class FakePort(override var inCall: Boolean = false, var grant: Boolean = true, var quiet: Boolean = false) : AudioPort {
    var requests = 0
    var abandons = 0
    var held = false

    /** Each request and abandon, when set (golden timelines record them). */
    var onEvent: ((String) -> Unit)? = null

    override val quietForRinger: Boolean get() = quiet

    override fun requestFocus(): Boolean {
        requests++
        if (grant) held = true
        onEvent?.invoke(if (grant) "focus request" else "focus refused")
        return grant
    }

    override fun abandonFocus() {
        abandons++
        held = false
        onEvent?.invoke("focus abandon")
    }
}

/** Records what reached the speakers, the voice and the hands. */
class FakeSink(var ready: Boolean = true) : CueSink {
    val events = ArrayList<String>()
    val sounds get() = events.filter { it.startsWith("sound ") }.map { it.removePrefix("sound ") }
    val spoken get() = events.filter { it.startsWith("speak ") }.map { it.removePrefix("speak ") }
    val haptics get() = events.filter { it.startsWith("haptic ") }.map { it.removePrefix("haptic ") }
    var stops = 0

    override val voiceReady: Boolean get() = ready
    override fun play(sound: CueSound) { events += "sound ${sound.file}" }
    override fun speak(text: String) { events += "speak $text" }
    override fun stopSpeech() { stops++ }
    override fun haptic(haptic: CueHaptic) { events += "haptic ${haptic.name}" }
}
