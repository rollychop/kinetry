package app.klabs.kinetry.diet.d2

import android.content.Context
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.core.diet.OilLevel
import app.klabs.kinetry.diet.DietContainer
import app.klabs.kinetry.diet.Fixtures
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.Serving
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.data.user.DietDatabase
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.settings.SetupState
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.klabs.kinetry.diet.settings.DietSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** A container over an in-memory diet.db that counts download taps instead of starting work. */
class TestDietContainer(context: Context, packs: PackManager?) :
    DietContainer(context, DietDatabase.inMemory(context), packs) {
    /**
     * This container's own settings file and DataStore. The app's `preferencesDataStore` delegate is one per
     * process and keeps the files folder of the first Robolectric application, which Robolectric later deletes;
     * an edit on it then never finished (CI stalled 15 minutes in a setUp's reset()).
     */
    val settingsFile = java.io.File(context.cacheDir, "datastore-test/diet_settings_${System.nanoTime()}.preferences_pb")
    override val settings: DietSettingsStore = DietSettingsStore(
        PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + SupervisorJob())) { settingsFile },
    )
    var downloads = 0
    override fun progress(): Flow<PackProgress> = flowOf(PackProgress(PackProgress.State.IDLE))
    override fun metered(): Boolean = false
    override fun download(wifiOnly: Boolean, mobileDataOnce: Boolean) { downloads++ }
    override fun cancelDownload() {}
    var barcodeDownloads = 0
    override fun barcodeProgress(): Flow<PackProgress> = flowOf(PackProgress(PackProgress.State.IDLE))
    override fun downloadBarcode(wifiOnly: Boolean, mobileDataOnce: Boolean) { barcodeDownloads++ }
    override fun cancelBarcode() {}

    /** Fresh settings (DataStore outlives a Robolectric test), setup finished unless [state] says otherwise. */
    fun reset(state: SetupState = SetupState.DONE) = runBlocking {
        settings.reset()
        settings.update { it.copy(setupState = state, showFoodTab = true) }
        safety.clear()
    }

    /** An adult with a weight, so targets show (the safety answer saved as NONE). */
    fun adult(today: java.time.LocalDate) = runBlocking {
        repo.saveProfile(DietProfile(birthYear = today.year - 30, sexForEstimate = "M", heightCm = 175.0, activity = "MODERATE", goal = "MAINTAIN"))
        repo.addWeighIn(today.toEpochDay(), 70.0)
        safety.save(NoTargetsReason.NONE)
    }
}

object TestPacks {
    /** A pack manager with the fixture base pack installed. */
    fun withFixture(context: Context): PackManager = Fixtures.managerWithoutManifest(context).also {
        Fixtures.install(it, PackKind.FOOD_BASE, "fixture-base.db")
    }

    fun choice(packs: PackManager, id: String): FoodChoice = runBlocking {
        val dao = packs.foodDb()!!.foods()
        FoodChoice.fromPack(dao.food(id)!!, dao.portions(listOf(id)), 1)
    }
}

/** Shorthands. */
fun serving(unit: String, count: Double, oil: OilLevel = OilLevel.MEDIUM) = Serving(unit, count, null, oil)

val LUNCH = MealSlot.LUNCH

/** A ViewModel in its own store, so a test can clear it (cancelling its flows) before closing the databases. */
class VmHolder(c: DietContainer, clock: app.klabs.kinetry.diet.ui.DietClock) {
    private val store = androidx.lifecycle.ViewModelStore()
    val vm: app.klabs.kinetry.diet.ui.DietViewModel = androidx.lifecycle.ViewModelProvider(
        store,
        object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = app.klabs.kinetry.diet.ui.DietViewModel(c, clock) as T
        },
    )[app.klabs.kinetry.diet.ui.DietViewModel::class.java]

    fun clear() = store.clear()
}
