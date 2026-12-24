package app.klabs.kinetry.audio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.BuildConfig
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.BreathSynth
import app.klabs.kinetry.core.cue.BreathTake
import app.klabs.kinetry.core.cue.BreathVoice
import app.klabs.kinetry.core.cue.RealBreath
import app.klabs.kinetry.core.cue.TakePcm
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Debug builds only: Settings → Developer → Sound lab (real-breath critique B5, "How Rohit picks takes by ear").
 * Every Real breath candidate (the shipped takes in assets/breath and the debug-only ones in
 * src/debug/assets/breath-candidates) as a row: play it alone or as a loop at a pace (4·6, 4·4, 5·5 or the
 * setting's own), A/B against Air, its stretch factor at that pace, a tick to keep it; "Eyes closed" plays one take
 * after another on a dark screen (tap or Volume down: next, Volume up: back, a Keep button); "Copy picks" puts
 * "breath-picks: …" on the clipboard to paste to us. The release APK has neither this screen nor the candidates.
 */
object SoundLab {
    /** One row: a take and where its file is. */
    data class LabTake(val take: BreathTake, val path: String, val shipped: Boolean, val note: String)

    /** The candidates (shipped ones first), from breath-candidates/candidates.json; empty in a release build. */
    fun candidates(context: Context): List<LabTake> {
        check(BuildConfig.DEBUG) { "The Sound lab is for debug builds" }
        val text = runCatching { context.assets.open("breath-candidates/candidates.json").use { it.readBytes().decodeToString() } }.getOrNull()
            ?: return emptyList()
        val arr = JSONObject(text).getJSONArray("takes")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val kind = when (o.getString("kind")) { "in" -> BreathTake.Kind.IN; "out" -> BreathTake.Kind.OUT; else -> BreathTake.Kind.EXERT }
            val voice = if (o.optString("voice") == "lighter") BreathVoice.LIGHTER else BreathVoice.DEEPER
            val shipped = o.optBoolean("shipped")
            val id = o.getString("id")
            LabTake(
                BreathTake(id, kind, voice, o.getLong("lengthMs"), o.optString("sha256")),
                if (shipped) "breath/$id.ogg" else "breath-candidates/$id.ogg", shipped, o.optString("note"),
            )
        }
    }

    /** "breath-picks: R1-in-00382, R1-out-00499" for the clipboard. */
    fun picksText(ids: List<String>): String = "breath-picks: " + ids.joinToString(", ")

    /** The stretch factor a take needs at [pace] ("×2.6"): the phase over the take. */
    fun factor(t: BreathTake, pace: BreathPace): Double {
        val phase = when (t.kind) { BreathTake.Kind.IN -> pace.inMs; BreathTake.Kind.OUT -> pace.outMs; BreathTake.Kind.EXERT -> t.lengthMs }
        return phase.toDouble() / t.lengthMs.coerceAtLeast(1)
    }
}

/** Plays one sound at a time on a static track (looped or once). Main thread calls; renders on a worker. */
private class LabPlayer(private val context: Context) {
    private val worker = Executors.newSingleThreadExecutor()
    private var track: AudioTrack? = null
    private val decoded = HashMap<String, TakePcm>()
    val rate = 48_000

    fun take(t: SoundLab.LabTake): TakePcm = synchronized(decoded) {
        decoded.getOrPut(t.take.id) { BreathTakes.decodeTake(context, t.take, t.path, pinned = t.shipped) }
    }

    /** Plays what [make] renders (16-bit mono at [rate]); [loop]: until stopped. */
    fun play(loop: Boolean, onError: (String) -> Unit, make: () -> ShortArray) {
        worker.execute {
            val pcm = runCatching(make).getOrElse { e -> onError(e.message ?: "failed"); return@execute }
            synchronized(this) {
                stopNow()
                val t = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                t.write(pcm, 0, pcm.size)
                if (loop) t.setLoopPoints(0, pcm.size, -1)
                t.play()
                track = t
            }
        }
    }

    private fun stopNow() {
        track?.let { runCatching { it.pause(); it.flush(); it.release() } }
        track = null
    }

    fun stop() = worker.execute { synchronized(this) { stopNow() } }

    fun close() {
        stop()
        worker.shutdown()
    }
}

/** The Sound lab screen (debug builds only). [takes]: the rows (tests pass them; null loads the candidates). */
@Composable
fun SoundLabScreen(onBack: () -> Unit, pace0: BreathPace = BreathPace.DEFAULT, takes: List<SoundLab.LabTake>? = null) {
    val context = LocalContext.current
    val margin = screenMargin()
    val rows = remember { takes ?: SoundLab.candidates(context) }
    val player = remember { LabPlayer(context) }
    DisposableEffect(player) { onDispose { player.close() } }
    val keep = remember { mutableStateListOf<String>().apply { addAll(rows.filter { it.shipped }.map { it.take.id }) } }
    var pace by remember { mutableStateOf(pace0) }
    var selected by remember { mutableStateOf(rows.firstOrNull()?.take?.id) }
    var status by remember { mutableStateOf("") }
    var eyesClosed by remember { mutableStateOf(false) }
    val shippedIns = rows.filter { it.shipped && it.take.kind == BreathTake.Kind.IN }
    val shippedOuts = rows.filter { it.shipped && it.take.kind == BreathTake.Kind.OUT }

    fun playLoop(row: SoundLab.LabTake) {
        status = "Loop ${row.take.id} at ${pace.label()}"
        player.play(loop = true, onError = { status = "Can't play ${row.take.id}: $it" }) {
            val t = player.take(row)
            when (row.take.kind) {
                // An inhale candidate with the shipped exhales, an exhale candidate with the shipped inhales.
                BreathTake.Kind.IN -> RealBreath.render(pace, listOf(t), shippedOuts.map(player::take), player.rate, cycles = 2)
                BreathTake.Kind.OUT -> RealBreath.render(pace, shippedIns.map(player::take), listOf(t), player.rate, cycles = 2)
                BreathTake.Kind.EXERT -> RealBreath.oneShot(t, player.rate).let { s -> s + ShortArray(player.rate) }
            }
        }
    }

    fun playAlone(row: SoundLab.LabTake) {
        status = "Alone ${row.take.id}"
        player.play(loop = false, onError = { status = "Can't play ${row.take.id}: $it" }) { RealBreath.oneShot(player.take(row), player.rate) }
    }

    fun playAir() {
        status = "Air at ${pace.label()}"
        player.play(loop = true, onError = { status = it }) { BreathSynth.render(pace, BreathStyle.AIR_TONE, player.rate) }
    }

    if (eyesClosed && rows.isNotEmpty()) {
        EyesClosed(rows, selected, keep, onPick = { id -> selected = id; rows.firstOrNull { it.take.id == id }?.let(::playLoop) }, onExit = {
            eyesClosed = false
            player.stop()
        })
        return
    }
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { Headline("Sound lab", Modifier.padding(start = margin, end = margin, bottom = 4.dp)) }
            item {
                Text(
                    "Debug builds only. Real breath takes: play, loop at a pace, compare with Air, tick the ones to keep." +
                        if (status.isNotEmpty()) "\n$status" else "",
                    style = Kt.type.bodyS, color = Kt.colors.inkMuted, modifier = Modifier.padding(horizontal = margin, vertical = 8.dp),
                )
            }
            item {
                FlowRow(Modifier.padding(horizontal = margin), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val paces = (BreathPace.PRESETS + pace0).distinct()
                    for (p in paces) KtChip(p.label(), { pace = p }, selected = pace == p)
                }
            }
            item {
                FlowRow(Modifier.padding(horizontal = margin, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KtButton("A/B: Air", { playAir() }, style = KtButtonStyle.Outlined)
                    KtButton("Stop", { player.stop(); status = "" }, style = KtButtonStyle.Outlined)
                    KtButton("Eyes closed", {
                        eyesClosed = true
                        rows.firstOrNull { it.take.id == selected }?.let(::playLoop)
                    }, style = KtButtonStyle.Outlined)
                    KtButton("Copy picks", {
                        val text = SoundLab.picksText(rows.map { it.take.id }.filter { it in keep })
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("breath-picks", text))
                        status = "Copied: $text"
                    })
                }
            }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    rows.forEachIndexed { i, row ->
                        if (i > 0) RowDivider()
                        val t = row.take
                        val f = SoundLab.factor(t, pace)
                        val sub = "${t.kind.name.lowercase()} · ${t.lengthMs} ms · ×${"%.1f".format(f)} at ${pace.label()}" +
                            (if (row.shipped) " · shipped" else "") + (if (row.note.isNotEmpty()) " · ${row.note}" else "")
                        KtRow(
                            t.id, subtitle = sub, checked = t.id in keep,
                            onCheckedChange = { on -> if (on) keep.add(t.id) else keep.remove(t.id) },
                            onClick = { selected = t.id; playLoop(row) },
                        )
                        if (selected == t.id) {
                            Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                KtButton("Alone", { playAlone(row) }, style = KtButtonStyle.Ghost)
                                KtButton("Loop", { playLoop(row) }, style = KtButtonStyle.Ghost)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A dark screen: one take at a time. Tap or Volume down: next; Volume up: back; Keep or Drop. */
@Composable
private fun EyesClosed(
    rows: List<SoundLab.LabTake>, selected: String?, keep: MutableList<String>, onPick: (String) -> Unit, onExit: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    var index by remember { mutableStateOf(rows.indexOfFirst { it.take.id == selected }.coerceAtLeast(0)) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun go(d: Int) {
        index = Math.floorMod(index + d, rows.size)
        onPick(rows[index].take.id)
    }
    val id = rows[index].take.id
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.VolumeDown -> { go(1); true }
                    Key.VolumeUp -> { go(-1); true }
                    else -> false
                }
            }
            .clickable { go(1) }
            .semantics { contentDescription = "Eyes closed. Tap or volume down for the next take." },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${index + 1} of ${rows.size}\n$id" + if (id in keep) "\nkept" else "", color = Color(0xFF555555), textAlign = TextAlign.Center, style = Kt.type.titleS)
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KtButton(if (id in keep) "Drop" else "Keep", { if (id in keep) keep.remove(id) else keep.add(id) }, style = KtButtonStyle.Ghost)
                KtButton("Exit", onExit, style = KtButtonStyle.Ghost)
            }
        }
    }
}

