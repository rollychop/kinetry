package app.klabs.kinetry.human3d

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Which body the 3D view shows (O2: Female preselected, changeable on the 3D card and in Settings). */
enum class Body(val sex: String) {
    FEMALE("f"), MALE("m");

    companion object {
        /** The body the app preselects (O2), and downloads by itself on a new install (D2). */
        val DEFAULT = FEMALE
    }
}

/** Settings → 3D view → Quality. Auto picks by the phone's memory ([app.klabs.kinetry.core.render3d.RenderTier.auto]). */
enum class Quality { AUTO, HIGH, SAVER }

/**
 * The 3D view's settings (DataStore file `human3d_settings`). [body] is null on a new install; with [autoDownload] on
 * the preselected body is chosen on the first app open and downloads by itself (D2, [ContentSync.firstBody]). The 3D
 * files then download and update by themselves while [autoDownload] is on (P1).
 */
data class Human3dSettings(
    val body: Body? = null,
    /**
     * A body was chosen at some point (by the user or by D2): after a Delete in Settings ([body] null again) nothing
     * downloads by itself until the next open of a 3D view.
     */
    val bodyChosenOnce: Boolean = false,
    /** 0..3: Light, Medium, Brown, Deep ([app.klabs.kinetry.core.render3d.HumanRenderer.SKIN_TONES]). */
    val skinTone: Int = 0,
    val quality: Quality = Quality.AUTO,
    /**
     * Downloads wait for Wi-Fi. Off by default (Rohit, P1); Android's Data Saver also makes automatic downloads wait
     * for Wi-Fi whatever this says.
     */
    val wifiOnly: Boolean = false,
    /** The 3D files download and update by themselves (P1); off: no automatic connection at all, taps still work. */
    val autoDownload: Boolean = true,
    /** The detail screen last showed the 3D view (not the drawing). */
    val prefer3d: Boolean = true,
)

private val Context.h3dStore: DataStore<Preferences> by preferencesDataStore(name = Human3dSettingsStore.FILE)

/** The settings as the screens see them; tests pass a fake. */
interface H3dSettingsSource {
    val settings: Flow<Human3dSettings>
    suspend fun update(change: (Human3dSettings) -> Human3dSettings)
}

/** Screenshot and UI tests: what the 3D screens use instead of the real files, store and GL check (null in the app). */
object Human3dTestHooks {
    @Volatile var source: BodyPackSource? = null
    @Volatile var settings: H3dSettingsSource? = null
    @Volatile var gles3: Boolean? = null
}

class Human3dSettingsStore(private val store: DataStore<Preferences>) : H3dSettingsSource {
    constructor(context: Context) : this(context.applicationContext.h3dStore)

    override val settings: Flow<Human3dSettings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(::read)

    override suspend fun update(change: (Human3dSettings) -> Human3dSettings) {
        store.edit { p ->
            val old = read(p)
            val n = change(old)
            if (n.body == null) p.remove(BODY) else p[BODY] = n.body.name
            // once set, kept (a Delete clears the body, not this)
            if (n.body != null || n.bodyChosenOnce) p[BODY_ONCE] = true
            p[TONE] = n.skinTone.coerceIn(0, 3)
            p[QUALITY] = n.quality.name
            // the two download switches are written only when they change, so a stored value is always a real
            // choice and a later change of default reaches everyone who never touched them (plan §6.3)
            if (n.wifiOnly != old.wifiOnly) p[WIFI_CHOICE] = n.wifiOnly
            if (n.autoDownload != old.autoDownload) p[AUTO] = n.autoDownload
            p[PREFER_3D] = n.prefer3d
        }
    }

    private fun read(p: Preferences) = Human3dSettings(
        body = p[BODY]?.let { v -> Body.entries.firstOrNull { it.name == v } },
        // a body stored before this key (release-17..22) was chosen
        bodyChosenOnce = p[BODY_ONCE] ?: (p[BODY] != null),
        skinTone = (p[TONE] ?: 0).coerceIn(0, 3),
        quality = p[QUALITY]?.let { v -> Quality.entries.firstOrNull { it.name == v } } ?: Quality.AUTO,
        wifiOnly = wifiOnlyOf(p),
        autoDownload = p[AUTO] ?: true,
        prefer3d = p[PREFER_3D] ?: true,
    )

    companion object {
        const val FILE = "human3d_settings"
        private val BODY = stringPreferencesKey("body")
        private val BODY_ONCE = booleanPreferencesKey("body_chosen_once")
        private val TONE = intPreferencesKey("skin_tone")
        private val QUALITY = stringPreferencesKey("quality")
        // Release-17..21 kept "wifi_only", written on every save (body, tone, quality), so its stored true can't be
        // told from the old default (true): it isn't read. Its stored false was a real choice and equals the new
        // default, so every old user starts with Wi-Fi only off (plan §6.3); the old key is left alone.
        /** P1's key: written only when the Wi-Fi only switch itself changes. */
        private val WIFI_CHOICE = booleanPreferencesKey("wifi_only_choice")
        private val AUTO = booleanPreferencesKey("auto_download")

        /** Wi-Fi only: the switch's own choice, else off (an old stored true isn't carried over, plan §6.3). */
        internal fun wifiOnlyOf(p: Preferences): Boolean = p[WIFI_CHOICE] ?: false
        private val PREFER_3D = booleanPreferencesKey("prefer_3d")

        @Volatile private var instance: Human3dSettingsStore? = null
        fun get(context: Context): Human3dSettingsStore =
            instance ?: synchronized(this) { instance ?: Human3dSettingsStore(context).also { instance = it } }

        /** Tests: replace the instance. */
        fun setForTest(s: Human3dSettingsStore?) { instance = s }
    }
}
