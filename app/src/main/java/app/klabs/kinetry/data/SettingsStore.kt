package app.klabs.kinetry.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.klabs.kinetry.camera.ProcessingChoice
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.BreathVoice
import app.klabs.kinetry.core.cue.Tempo
import app.klabs.kinetry.core.cue.VoiceDetail
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.cue.VoiceRules
import app.klabs.kinetry.core.video.FormVideos
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate

enum class ThemeChoice { SYSTEM, LIGHT, DARK }

enum class HapticsLevel { OFF, LIGHT, FULL }

/** First-run answer to "How much training have you done?". */
enum class Experience { NEW, SOME, REGULAR }

/** The plan the user started: its id, first day and training weekdays (bit 0 = Monday). */
data class ActivePlan(val programId: String, val start: LocalDate, val daysMask: Int)

/** Everything kept in DataStore. Defaults are what a fresh install shows. */
data class AppSettings(
    val unit: WeightUnit = WeightUnit.KG,
    /** In the user's unit. */
    val plateIncrement: Double = 2.5,
    val defaultRestSec: Int = 90,
    val haptics: HapticsLevel = HapticsLevel.FULL,
    val voiceCues: Boolean = true,
    /** Settings → Sound & voice → Sounds: the cue tones (countdown, go, set done…). Haptics are their own setting. */
    val cueSounds: Boolean = true,
    /** Settings → Sound & voice → Voice detail. */
    val voiceDetail: VoiceDetail = VoiceDetail.STANDARD,
    /** Settings → Sound & voice → Cue volume, 0 to 100, on top of the media volume. */
    val cueVolume: Int = 80,
    /** Settings → Sound & voice → More: no cue sounds or voice while the ringer is on silent or vibrate. Off by default. */
    val quietOnSilent: Boolean = false,
    /** True once the user picked a voice detail (with TalkBack on, an unpicked detail is Minimal: R19). */
    val voiceDetailPicked: Boolean = false,
    /** Settings → Sound & voice → More → Voice speed, 70 to 130 (% of the voice's pace for the session type). */
    val voiceRate: Int = 100,
    /**
     * Settings → Sound & voice → When a set is done (guided mode G-A): Auto starts holds and blocks by
     * themselves, Ask waits for Done, Manual is the player as before (the default: owner decision D1).
     */
    val setAdvance: SetAdvance = SetAdvance.MANUAL,
    /**
     * Settings → Sound & voice → Breath guide: Auto (Air on earphones, Air + tone on the speaker, until Rohit's D-B2 yes
     * makes it Real breath; Real breath is its own choice meanwhile) for new
     * installs; someone who had Guided before G-A gets Bell and everyone else from before G-A Off, so nothing
     * changes for them until they pick one (critique R13, code review F5).
     */
    val breathStyle: BreathStyle = BreathStyle.AUTO,
    /** Settings → Sound & voice → Breath guide → Pace ([BreathPace.encode]). */
    val breathPace: String = BreathPace.DEFAULT.encode(),
    /** Settings → Sound & voice → Breath guide → Real breath's voice (Deeper; Lighter once it ships: item 12). */
    val breathVoice: BreathVoice = BreathVoice.DEEPER,
    /** Settings → Sound & voice → Breath guide → Guide the first six breaths only, then quiet (off: guide the whole hold). */
    val breathFirstMinute: Boolean = false,
    /** Settings → Sound & voice → Breath guide → Breath on reps: an exhale on each lift of the tempo count (off). */
    val repBreath: Boolean = false,
    /** Settings → Sound & voice → More → Tempo count for rep sets without the camera (Full only). */
    val tempo: Tempo = Tempo.NORMAL,
    /**
     * Settings → Sound & voice → More → Earphone buttons: Done, pause and repeat from the earphones during a
     * workout. Off until the phone check (critique R7, owner decision D3).
     */
    val earphoneButtons: Boolean = false,
    /** The hands-free screen's mode, picked on its first use: FLOOR or POCKET; null: not picked yet (R16). */
    val handsFreeMode: String? = null,
    /** Settings → Sound & voice → More → Hands-free screen after 20 s without a touch (off: owner decision D6). */
    val handsFreeAutoOn: Boolean = false,
    /** The one-time "Try hands-free?" chip on the player was answered or dismissed (owner decision D1). */
    val guideChipSeen: Boolean = false,
    /** Settings → Form videos: the user's own YouTube links on exercise pages. Off by default (M-Y). */
    val formVideos: Boolean = false,
    /** Settings → Form videos → Ask before opening (what YouTube can see). On until "Don't ask again". */
    val videoAsk: Boolean = true,
    /** Exercise id → YouTube video id (only the 11-character id is kept; checked again when read). */
    val videos: Map<String, String> = emptyMap(),
    val cameraSkeleton: Boolean = true,
    val cameraMirror: Boolean = true,
    val cameraKeepOn: Boolean = true,
    /** Settings → Camera coach → Show performance: frames per second and detection time over the camera. */
    val cameraPerf: Boolean = false,
    /** The camera coach uses the front camera (the phone faces the user); false: the back camera. */
    val cameraFront: Boolean = true,
    /** Settings → Camera coach → Processing: Automatic, the phone's CPU or the graphics chip (GPU). */
    val cameraProcessing: ProcessingChoice = ProcessingChoice.AUTO,
    /** What Automatic chose on this phone (`phone|GPU`, see [app.klabs.kinetry.camera.ProcessorMemory]); null: not timed yet. */
    val cameraAutoProcessor: String? = null,
    /** True once the camera permission has been explained and asked for (the explainer shows only before). */
    val cameraAsked: Boolean = false,
    /**
     * Settings → Camera coach → Save motion replays: each camera set keeps its body points and angles (never a
     * picture) to watch again as a moving skeleton. Off by default.
     */
    val cameraReplays: Boolean = false,
    /** The motion replay explainer has been shown (it shows the first time the setting is turned on). */
    val cameraReplaysExplained: Boolean = false,
    /** The one-time line about motion replays on the camera summary was dismissed (or acted on). */
    val replayHintDismissed: Boolean = false,
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val reduceMotion: ReduceMotionChoice = ReduceMotionChoice.SYSTEM,
    val onboarded: Boolean = false,
    val disciplines: Set<Discipline> = emptySet(),
    val experience: Experience = Experience.NEW,
    /** Weekdays chosen in first run, used as the default for Start plan. 0 = not chosen. */
    val preferredDaysMask: Int = 0,
    val activePlan: ActivePlan? = null,
    /** Exercise ids added from the Library for the next session, in the order added. */
    val nextSession: List<String> = emptyList(),
    /** True once the rest-notification permission has been explained and asked for (Android 13+). */
    val notificationsAsked: Boolean = false,
    /** A short "Rest over" alert when a rest runs out while the app is in the background. */
    val restOverAlert: Boolean = true,
    /**
     * Settings → Health Connect: finished workouts are written to Health Connect as exercise sessions.
     * Off by default; writing also needs the permission on this phone (see HealthConnectSync).
     */
    val healthConnect: Boolean = false,
    /**
     * Settings → Food and body → Save weigh-ins to Health Connect (D3): each weigh-in is also written there. Off by
     * default, only offered with [healthConnect] on, and needs the write-weight permission. Never read back.
     */
    val healthConnectWeight: Boolean = false,
    /**
     * A copy of the diet module's Show Food tab (its own settings are the truth), so the bottom bar's first
     * frame already has the right number of tabs: the diet settings are read only after these (D2 N1).
     */
    val foodTabShown: Boolean = true,
)

/** [AppSettings.handsFreeMode] values. */
const val HANDS_FREE_FLOOR = "floor"
const val HANDS_FREE_POCKET = "pocket"

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * Answers kept on this phone only (in `no_backup/`), for settings whose truth is the phone's, not the
 * user's: a permission asked for on the old phone was never granted on the new one (N8).
 */
interface DeviceMarks {
    /** True when the notification permission was asked for on this phone. */
    var notificationsAsked: Boolean
}

/**
 * [DeviceMarks] as empty marker files in [dir] (the app's `noBackupFilesDir`). The file is looked at once
 * and then kept in memory (updated when written), so settings emissions never touch the disk.
 */
class FileDeviceMarks(private val dir: java.io.File) : DeviceMarks {
    private val notif get() = java.io.File(dir, "notifications_asked")

    @Volatile private var asked: Boolean? = null

    override var notificationsAsked: Boolean
        get() = asked ?: notif.exists().also { asked = it }
        set(v) {
            asked = v
            runCatching { if (v) { dir.mkdirs(); notif.createNewFile() } else notif.delete() }
        }
}

/**
 * Reads and writes [AppSettings]. With [marks], [AppSettings.notificationsAsked] is true only when it
 * was asked on this phone too: cloud backup restores DataStore to a new phone where the permission was
 * never granted, and the player should still ask there.
 */
class SettingsStore(private val store: DataStore<Preferences>, private val marks: DeviceMarks? = null) {
    constructor(context: Context) : this(
        context.applicationContext.dataStore,
        FileDeviceMarks(context.applicationContext.noBackupFilesDir),
    )

    private object K {
        val unit = stringPreferencesKey("unit")
        val plate = floatPreferencesKey("plate_increment")
        val rest = intPreferencesKey("default_rest_sec")
        val haptics = stringPreferencesKey("haptics")
        val voice = booleanPreferencesKey("voice_cues")
        val sounds = booleanPreferencesKey("cue_sounds")
        val detail = stringPreferencesKey("voice_detail")
        val cueVolume = intPreferencesKey("cue_volume")
        val quietOnSilent = booleanPreferencesKey("quiet_on_silent")
        val detailPicked = booleanPreferencesKey("voice_detail_picked")
        val voiceRate = intPreferencesKey("voice_rate")
        val setAdvance = stringPreferencesKey("set_advance")
        val breathStyle = stringPreferencesKey("breath_style")
        val breathPace = stringPreferencesKey("breath_pace")
        val breathVoice = stringPreferencesKey("breath_voice")
        val breathFirstMinute = booleanPreferencesKey("breath_first_minute")
        val repBreath = booleanPreferencesKey("rep_breath")
        val tempo = stringPreferencesKey("tempo")
        val earphoneButtons = booleanPreferencesKey("earphone_buttons")
        val handsFreeMode = stringPreferencesKey("hands_free_mode")
        val handsFreeAutoOn = booleanPreferencesKey("hands_free_auto_on")
        val guideChip = booleanPreferencesKey("guide_chip_seen")
        val formVideos = booleanPreferencesKey("form_videos")
        val videoAsk = booleanPreferencesKey("video_ask")
        val videos = stringPreferencesKey("form_video_ids")
        val skeleton = booleanPreferencesKey("camera_skeleton")
        val mirror = booleanPreferencesKey("camera_mirror")
        val keepOn = booleanPreferencesKey("camera_keep_on")
        val perf = booleanPreferencesKey("camera_perf")
        val front = booleanPreferencesKey("camera_front")
        val processing = stringPreferencesKey("camera_processing")
        val autoProcessor = stringPreferencesKey("camera_auto_processor")
        val camAsked = booleanPreferencesKey("camera_asked")
        val replays = booleanPreferencesKey("camera_replays")
        val replaysExplained = booleanPreferencesKey("camera_replays_explained")
        val replayHint = booleanPreferencesKey("camera_replays_hint_dismissed")
        val theme = stringPreferencesKey("theme")
        val motion = stringPreferencesKey("reduce_motion")
        val onboarded = booleanPreferencesKey("onboarded")
        val disciplines = stringPreferencesKey("disciplines")
        val experience = stringPreferencesKey("experience")
        val days = intPreferencesKey("preferred_days")
        val planId = stringPreferencesKey("plan_id")
        val planStart = longPreferencesKey("plan_start_epoch_day")
        val planDays = intPreferencesKey("plan_days")
        val next = stringPreferencesKey("next_session")
        val notifAsked = booleanPreferencesKey("notifications_asked")
        val restOver = booleanPreferencesKey("rest_over_alert")
        val healthConnect = booleanPreferencesKey("health_connect")
        val healthConnectWeight = booleanPreferencesKey("health_connect_weight")
        val foodTab = booleanPreferencesKey("food_tab_shown")
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

    val settings: Flow<AppSettings> = store.data.map { settingsFrom(it) }

    suspend fun update(change: (AppSettings) -> AppSettings) {
        store.edit { p ->
            val old = settingsFrom(p)
            val s = change(old)
            p[K.unit] = s.unit.name
            p[K.plate] = s.plateIncrement.toFloat()
            p[K.rest] = s.defaultRestSec
            p[K.haptics] = s.haptics.name
            p[K.voice] = s.voiceCues
            p[K.sounds] = s.cueSounds
            p[K.detail] = s.voiceDetail.name
            p[K.cueVolume] = s.cueVolume.coerceIn(0, 100)
            p[K.quietOnSilent] = s.quietOnSilent
            p[K.detailPicked] = s.voiceDetailPicked
            p[K.voiceRate] = s.voiceRate.coerceIn(VoiceRules.MIN_RATE, VoiceRules.MAX_RATE)
            p[K.setAdvance] = s.setAdvance.wire
            p[K.breathStyle] = s.breathStyle.name
            p[K.breathPace] = BreathPace.decode(s.breathPace).encode()
            p[K.breathVoice] = s.breathVoice.name
            p[K.breathFirstMinute] = s.breathFirstMinute
            p[K.repBreath] = s.repBreath
            p[K.tempo] = s.tempo.name
            p[K.earphoneButtons] = s.earphoneButtons
            val hf = s.handsFreeMode
            if (hf == null) p.remove(K.handsFreeMode) else p[K.handsFreeMode] = hf
            p[K.handsFreeAutoOn] = s.handsFreeAutoOn
            p[K.guideChip] = s.guideChipSeen
            p[K.formVideos] = s.formVideos
            p[K.videoAsk] = s.videoAsk
            val vids = FormVideos.encode(s.videos)
            if (vids.isEmpty()) p.remove(K.videos) else p[K.videos] = vids
            p[K.skeleton] = s.cameraSkeleton
            p[K.mirror] = s.cameraMirror
            p[K.keepOn] = s.cameraKeepOn
            p[K.perf] = s.cameraPerf
            p[K.front] = s.cameraFront
            p[K.processing] = s.cameraProcessing.name
            val auto = s.cameraAutoProcessor
            if (auto == null) p.remove(K.autoProcessor) else p[K.autoProcessor] = auto
            p[K.camAsked] = s.cameraAsked
            p[K.replays] = s.cameraReplays
            p[K.replaysExplained] = s.cameraReplaysExplained
            p[K.replayHint] = s.replayHintDismissed
            p[K.theme] = s.theme.name
            p[K.motion] = s.reduceMotion.name
            p[K.onboarded] = s.onboarded
            p[K.disciplines] = s.disciplines.joinToString(",") { it.name }
            p[K.experience] = s.experience.name
            p[K.days] = s.preferredDaysMask
            p[K.next] = s.nextSession.joinToString(",")
            p[K.notifAsked] = s.notificationsAsked
            if (s.notificationsAsked != old.notificationsAsked) marks?.notificationsAsked = s.notificationsAsked
            p[K.healthConnect] = s.healthConnect
            p[K.healthConnectWeight] = s.healthConnectWeight
            p[K.foodTab] = s.foodTabShown
            p[K.restOver] = s.restOverAlert
            val plan = s.activePlan
            if (plan == null) {
                p.remove(K.planId); p.remove(K.planStart); p.remove(K.planDays)
            } else {
                p[K.planId] = plan.programId
                p[K.planStart] = plan.start.toEpochDay()
                p[K.planDays] = plan.daysMask
            }
        }
    }

    private fun settingsFrom(p: Preferences): AppSettings {
        val d = AppSettings()
        val planId = p[K.planId]
        val planStart = p[K.planStart]
        val planDays = p[K.planDays]
        return AppSettings(
            unit = enumOr(p[K.unit], d.unit),
            plateIncrement = p[K.plate]?.toDouble() ?: d.plateIncrement,
            defaultRestSec = p[K.rest] ?: d.defaultRestSec,
            haptics = enumOr(p[K.haptics], d.haptics),
            voiceCues = p[K.voice] ?: d.voiceCues,
            // Saved before M-S (no cue_sounds yet): someone who had turned the voice off chose a quiet coach,
            // so the new tones start off for them too; everyone else gets the default (on).
            cueSounds = p[K.sounds] ?: p[K.voice] ?: d.cueSounds,
            voiceDetail = enumOr(p[K.detail], d.voiceDetail),
            cueVolume = (p[K.cueVolume] ?: d.cueVolume).coerceIn(0, 100),
            quietOnSilent = p[K.quietOnSilent] ?: d.quietOnSilent,
            voiceDetailPicked = p[K.detailPicked] ?: d.voiceDetailPicked,
            voiceRate = (p[K.voiceRate] ?: d.voiceRate).coerceIn(VoiceRules.MIN_RATE, VoiceRules.MAX_RATE),
            setAdvance = SetAdvance.of(p[K.setAdvance]),
            // Saved before G-A (settings saved, no breath_style yet: every save writes it): Guided had the bowl
            // tones, so it keeps them (critique R13); everyone else had no breath sound, so it stays off until
            // they pick one (code review F5). Only a fresh install (nothing saved yet) starts on Auto.
            breathStyle = p[K.breathStyle]?.let { enumOr(it, d.breathStyle) }
                ?: when {
                    p[K.detail] == VoiceDetail.GUIDED.name -> BreathStyle.BELL
                    p.asMap().isNotEmpty() -> BreathStyle.OFF
                    else -> d.breathStyle
                },
            breathPace = BreathPace.decode(p[K.breathPace]).encode(),
            breathVoice = enumOr(p[K.breathVoice], d.breathVoice),
            breathFirstMinute = p[K.breathFirstMinute] ?: d.breathFirstMinute,
            repBreath = p[K.repBreath] ?: d.repBreath,
            tempo = enumOr(p[K.tempo], d.tempo),
            earphoneButtons = p[K.earphoneButtons] ?: d.earphoneButtons,
            handsFreeMode = p[K.handsFreeMode]?.takeIf { it == HANDS_FREE_FLOOR || it == HANDS_FREE_POCKET },
            handsFreeAutoOn = p[K.handsFreeAutoOn] ?: d.handsFreeAutoOn,
            guideChipSeen = p[K.guideChip] ?: d.guideChipSeen,
            formVideos = p[K.formVideos] ?: d.formVideos,
            videoAsk = p[K.videoAsk] ?: d.videoAsk,
            // Read through the link checks again: a restored or edited file never opens a bad id.
            videos = FormVideos.decode(p[K.videos]),
            cameraSkeleton = p[K.skeleton] ?: d.cameraSkeleton,
            cameraMirror = p[K.mirror] ?: d.cameraMirror,
            cameraKeepOn = p[K.keepOn] ?: d.cameraKeepOn,
            cameraPerf = p[K.perf] ?: d.cameraPerf,
            cameraFront = p[K.front] ?: d.cameraFront,
            cameraProcessing = enumOr(p[K.processing], d.cameraProcessing),
            cameraAutoProcessor = p[K.autoProcessor],
            cameraAsked = p[K.camAsked] ?: d.cameraAsked,
            cameraReplays = p[K.replays] ?: d.cameraReplays,
            cameraReplaysExplained = p[K.replaysExplained] ?: d.cameraReplaysExplained,
            replayHintDismissed = p[K.replayHint] ?: d.replayHintDismissed,
            theme = enumOr(p[K.theme], d.theme),
            reduceMotion = enumOr(p[K.motion], d.reduceMotion),
            onboarded = p[K.onboarded] ?: d.onboarded,
            disciplines = p[K.disciplines].orEmpty().split(',').mapNotNull { n -> Discipline.entries.firstOrNull { it.name == n } }.toSet(),
            experience = enumOr(p[K.experience], d.experience),
            preferredDaysMask = p[K.days] ?: d.preferredDaysMask,
            activePlan = if (planId != null && planStart != null && planDays != null && planDays in 1..0x7F) {
                ActivePlan(planId, LocalDate.ofEpochDay(planStart), planDays)
            } else null,
            nextSession = p[K.next].orEmpty().split(',').filter { it.isNotBlank() },
            notificationsAsked = (p[K.notifAsked] ?: d.notificationsAsked) && (marks?.notificationsAsked ?: true),
            healthConnect = p[K.healthConnect] ?: d.healthConnect,
            healthConnectWeight = p[K.healthConnectWeight] ?: d.healthConnectWeight,
            foodTabShown = p[K.foodTab] ?: d.foodTabShown,
            restOverAlert = p[K.restOver] ?: d.restOverAlert,
        )
    }
}
