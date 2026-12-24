package app.klabs.kinetry.diet.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Where the Food tab's first open got to (§2.1). */
enum class SetupState { NONE, DONE, DIARY }

/** Length unit for height and waist (weight follows the app's kg/lb). */
enum class LengthUnit { CM, IN }

/**
 * Diet settings (DataStore file `diet_settings`, docs/diet-plan.md §6.1). Excluded from Google cloud backup with
 * diet.db (§6.4). No installed-pack records here: those are read from disk (§7).
 */
data class DietSettings(
    val showFoodTab: Boolean = true,
    val setupState: SetupState = SetupState.NONE,
    val hideCalories: Boolean = false,
    val hideWeight: Boolean = false,
    val hideBodyFat: Boolean = false,
    val justTrack: Boolean = false,
    val showEarlyTea: Boolean = false,
    val showLateNight: Boolean = false,
    val lengthUnit: LengthUnit = LengthUnit.CM,
    val wifiOnly: Boolean = true,
    /** "This is often called 'skinny fat'" was shown once (D3). */
    val akaShown: Boolean = false,
    /** With Hide weight: show nothing about the trend, not even its direction in words (§2.8 "user choice"). */
    val hideTrendWords: Boolean = false,
    val lastManifestCheck: Long = 0,
    /** Photo suggestions (Beta, D4b): off by default; the model is downloaded only on its own Download tap. */
    val photoBeta: Boolean = false,
) {
    /** The Today card shows only after setup finished or diary mode was chosen, and only with the tab on. */
    val todayCard: Boolean get() = showFoodTab && setupState != SetupState.NONE
}

private val Context.dietStore: DataStore<Preferences> by preferencesDataStore(name = DietSettingsStore.FILE)

class DietSettingsStore(private val store: DataStore<Preferences>) {
    /** The app's store: the process-wide `diet_settings` DataStore. */
    constructor(context: Context) : this(context.applicationContext.dietStore)

    val settings: Flow<DietSettings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { p ->
            DietSettings(
                showFoodTab = p[SHOW_TAB] ?: true,
                setupState = p[SETUP]?.let { v -> SetupState.entries.firstOrNull { it.name == v } } ?: SetupState.NONE,
                hideCalories = p[HIDE_KCAL] ?: false,
                hideWeight = p[HIDE_WEIGHT] ?: false,
                hideBodyFat = p[HIDE_BF] ?: false,
                justTrack = p[JUST_TRACK] ?: false,
                showEarlyTea = p[EARLY_TEA] ?: false,
                showLateNight = p[LATE_NIGHT] ?: false,
                lengthUnit = if (p[LENGTH] == LengthUnit.IN.name) LengthUnit.IN else LengthUnit.CM,
                wifiOnly = p[WIFI_ONLY] ?: true,
                akaShown = p[AKA] ?: false,
                hideTrendWords = p[TREND_WORDS_OFF] ?: false,
                lastManifestCheck = p[LAST_CHECK] ?: 0L,
                photoBeta = p[PHOTO_BETA] ?: false,
            )
        }

    suspend fun update(change: (DietSettings) -> DietSettings) {
        store.edit { p ->
            val old = DietSettings(
                showFoodTab = p[SHOW_TAB] ?: true,
                setupState = p[SETUP]?.let { v -> SetupState.entries.firstOrNull { it.name == v } } ?: SetupState.NONE,
                hideCalories = p[HIDE_KCAL] ?: false,
                hideWeight = p[HIDE_WEIGHT] ?: false,
                hideBodyFat = p[HIDE_BF] ?: false,
                justTrack = p[JUST_TRACK] ?: false,
                showEarlyTea = p[EARLY_TEA] ?: false,
                showLateNight = p[LATE_NIGHT] ?: false,
                lengthUnit = if (p[LENGTH] == LengthUnit.IN.name) LengthUnit.IN else LengthUnit.CM,
                wifiOnly = p[WIFI_ONLY] ?: true,
                akaShown = p[AKA] ?: false,
                hideTrendWords = p[TREND_WORDS_OFF] ?: false,
                lastManifestCheck = p[LAST_CHECK] ?: 0L,
                photoBeta = p[PHOTO_BETA] ?: false,
            )
            val n = change(old)
            p[SHOW_TAB] = n.showFoodTab
            p[SETUP] = n.setupState.name
            p[HIDE_KCAL] = n.hideCalories
            p[HIDE_WEIGHT] = n.hideWeight
            p[HIDE_BF] = n.hideBodyFat
            p[JUST_TRACK] = n.justTrack
            p[EARLY_TEA] = n.showEarlyTea
            p[LATE_NIGHT] = n.showLateNight
            p[LENGTH] = n.lengthUnit.name
            p[WIFI_ONLY] = n.wifiOnly
            p[AKA] = n.akaShown
            p[TREND_WORDS_OFF] = n.hideTrendWords
            p[LAST_CHECK] = n.lastManifestCheck
            p[PHOTO_BETA] = n.photoBeta
        }
    }

    /**
     * Delete diet data: back to a fresh Food tab (the tab stays as it was). "Often called 'skinny fat'" stays
     * shown-once: it appears at most once in the app's lifetime (D3 acceptance 1).
     */
    suspend fun reset() {
        store.edit { p ->
            val tab = p[SHOW_TAB] ?: true
            val aka = p[AKA] ?: false
            p.clear()
            p[SHOW_TAB] = tab
            if (aka) p[AKA] = true
        }
    }

    companion object {
        /** The DataStore file name; data_extraction_rules.xml excludes `datastore/diet_settings.preferences_pb`. */
        const val FILE = "diet_settings"
        private val SHOW_TAB = booleanPreferencesKey("show_food_tab")
        private val SETUP = stringPreferencesKey("setup_state")
        private val HIDE_KCAL = booleanPreferencesKey("hide_calories")
        private val HIDE_WEIGHT = booleanPreferencesKey("hide_weight")
        private val HIDE_BF = booleanPreferencesKey("hide_body_fat")
        private val JUST_TRACK = booleanPreferencesKey("just_track")
        private val EARLY_TEA = booleanPreferencesKey("show_early_tea")
        private val LATE_NIGHT = booleanPreferencesKey("show_late_night")
        private val LENGTH = stringPreferencesKey("length_unit")
        private val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        private val AKA = booleanPreferencesKey("aka_shown")
        private val TREND_WORDS_OFF = booleanPreferencesKey("hide_trend_words")
        private val LAST_CHECK = longPreferencesKey("last_manifest_check")
        private val PHOTO_BETA = booleanPreferencesKey("photo_beta")
    }
}
