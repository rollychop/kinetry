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

/** Which body the 3D view shows (O2: asked on first open, Female preselected; changeable in Settings). */
enum class Body(val sex: String) { FEMALE("f"), MALE("m") }

/** Settings → 3D view → Quality. Auto picks by the phone's memory ([app.klabs.kinetry.core.render3d.RenderTier.auto]). */
enum class Quality { AUTO, HIGH, SAVER }

/**
 * The 3D view's settings (DataStore file `human3d_settings`). [body] is null until the user picks one on the first
 * open (the setup card preselects Female). Nothing is downloaded until a Download tap.
 */
data class Human3dSettings(
    val body: Body? = null,
    /** 0..3: Light, Medium, Brown, Deep ([app.klabs.kinetry.core.render3d.HumanRenderer.SKIN_TONES]). */
    val skinTone: Int = 0,
    val quality: Quality = Quality.AUTO,
    /** Downloads wait for Wi-Fi (on by default, as for the photo model). */
    val wifiOnly: Boolean = true,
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
            val n = change(read(p))
            if (n.body == null) p.remove(BODY) else p[BODY] = n.body.name
            p[TONE] = n.skinTone.coerceIn(0, 3)
            p[QUALITY] = n.quality.name
            p[WIFI] = n.wifiOnly
            p[PREFER_3D] = n.prefer3d
        }
    }

    private fun read(p: Preferences) = Human3dSettings(
        body = p[BODY]?.let { v -> Body.entries.firstOrNull { it.name == v } },
        skinTone = (p[TONE] ?: 0).coerceIn(0, 3),
        quality = p[QUALITY]?.let { v -> Quality.entries.firstOrNull { it.name == v } } ?: Quality.AUTO,
        wifiOnly = p[WIFI] ?: true,
        prefer3d = p[PREFER_3D] ?: true,
    )

    companion object {
        const val FILE = "human3d_settings"
        private val BODY = stringPreferencesKey("body")
        private val TONE = intPreferencesKey("skin_tone")
        private val QUALITY = stringPreferencesKey("quality")
        private val WIFI = booleanPreferencesKey("wifi_only")
        private val PREFER_3D = booleanPreferencesKey("prefer_3d")

        @Volatile private var instance: Human3dSettingsStore? = null
        fun get(context: Context): Human3dSettingsStore =
            instance ?: synchronized(this) { instance ?: Human3dSettingsStore(context).also { instance = it } }

        /** Tests: replace the instance. */
        fun setForTest(s: Human3dSettingsStore?) { instance = s }
    }
}
