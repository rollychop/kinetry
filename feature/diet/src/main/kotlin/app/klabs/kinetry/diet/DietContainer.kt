package app.klabs.kinetry.diet

import android.content.Context
import android.net.ConnectivityManager
import app.klabs.kinetry.diet.data.DietRepository
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.data.user.DietDatabase
import app.klabs.kinetry.diet.data.user.SafetyStore
import app.klabs.kinetry.diet.settings.DietSettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import java.io.File

/** Another store on the phone that weigh-ins are copied to (Health Connect), provided by the app. */
interface WeightSink {
    /** The weigh-in of [epochDay] is now [kg]. Must not throw. */
    suspend fun written(epochDay: Long, kg: Double)

    /** The weigh-in of [epochDay] was deleted in Kinetry. Must not throw. */
    suspend fun deleted(epochDay: Long)
}

/**
 * The diet module's singletons. Nothing here touches the network: packs are read from disk and the manifest is
 * the one bundled in the APK (docs/diet-plan.md §7). Downloads start only from [download], called from a tap.
 */
open class DietContainer(context: Context, val db: DietDatabase, val packs: PackManager?) {
    internal val app: Context = context.applicationContext
    /** Open so tests can give each container its own DataStore (the app's is one per process). */
    open val settings: DietSettingsStore = DietSettingsStore(app)
    val safety = SafetyStore(File(app.noBackupFilesDir, SafetyStore.PATH))
    val repo = DietRepository(db, packs)

    /** The base pack's download size from the bundled manifest (bytes), or null before data is published. */
    open fun downloadBytes(): Long? = packs?.entry(PackKind.FOOD_BASE)?.size

    open fun packInstalled(): Boolean = packs?.isInstalled(PackKind.FOOD_BASE) == true

    /** The download's progress (WorkManager). Reading it makes no network request. */
    open fun progress(): Flow<PackProgress> =
        runCatching { DietPacks.progress(app, PackKind.FOOD_BASE) }.getOrElse { flowOf(PackProgress(PackProgress.State.IDLE)) }
            .catch { emit(PackProgress(PackProgress.State.IDLE)) }

    /** True on a metered network (mobile data): the data card offers "Use mobile data this time". */
    open fun metered(): Boolean = runCatching {
        (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
    }.getOrDefault(false)

    /** Starts the base pack download. Only ever called from a tap on a button that shows the size. */
    open fun download(wifiOnly: Boolean, mobileDataOnce: Boolean) =
        DietPacks.download(app, PackKind.FOOD_BASE, wifiOnly, mobileDataOnce)

    open fun cancelDownload() = DietPacks.cancel(app, PackKind.FOOD_BASE)

    open suspend fun removePack() = DietPacks.remove(app, PackKind.FOOD_BASE)

    /** Installed size on disk of the base pack, for Settings → Downloads. */
    open fun installedBytes(): Long? = packs?.installed?.entry(PackKind.FOOD_BASE.id)?.size

    open fun installedVersion(): Int? = packs?.installed?.entry(PackKind.FOOD_BASE.id)?.version

    /** The newest base pack version the bundled manifest knows (an app update brings newer data). */
    open fun latestVersion(): Int? = packs?.entry(PackKind.FOOD_BASE)?.version

    // The India barcode pack (D4): the same rules as the base pack. Nothing here starts a download but [downloadBarcode].

    open fun barcodeDownloadBytes(): Long? = packs?.entry(PackKind.BARCODE_IN)?.size

    open fun barcodeInstalled(): Boolean = packs?.isInstalled(PackKind.BARCODE_IN) == true

    open fun barcodeProgress(): Flow<PackProgress> =
        runCatching { DietPacks.progress(app, PackKind.BARCODE_IN) }.getOrElse { flowOf(PackProgress(PackProgress.State.IDLE)) }
            .catch { emit(PackProgress(PackProgress.State.IDLE)) }

    /** Starts the barcode pack download. Only ever called from a tap on a button that shows the size. */
    open fun downloadBarcode(wifiOnly: Boolean, mobileDataOnce: Boolean) =
        DietPacks.download(app, PackKind.BARCODE_IN, wifiOnly, mobileDataOnce)

    open fun cancelBarcode() = DietPacks.cancel(app, PackKind.BARCODE_IN)

    open suspend fun removeBarcode() = DietPacks.remove(app, PackKind.BARCODE_IN)

    open fun barcodeInstalledBytes(): Long? = packs?.installed?.entry(PackKind.BARCODE_IN.id)?.size

    open fun barcodeVersion(): Int? = packs?.installed?.entry(PackKind.BARCODE_IN.id)?.version

    open fun barcodeLatestVersion(): Int? = packs?.entry(PackKind.BARCODE_IN)?.version

    companion object {
        @Volatile private var instance: DietContainer? = null

        /**
         * Where weigh-ins are also written, set by the app: Health Connect, only when the user turned it on there and
         * chose "Save weigh-ins to Health Connect" (off by default). Null writes nowhere. Kinetry never reads it.
         */
        @Volatile var weightSink: WeightSink? = null

        /** The container for this process (rebuilt if the application changed, as between Robolectric tests). */
        fun get(context: Context): DietContainer {
            val appContext = context.applicationContext
            instance?.takeIf { it.app === appContext }?.let { return it }
            return synchronized(this) {
                instance?.takeIf { it.app === appContext }
                    ?: DietContainer(appContext, DietDatabase.build(appContext), DietPacks.manager(appContext)).also { instance = it }
            }
        }

        /** Tests: replace the container. */
        fun setForTest(c: DietContainer?) { instance = c }
    }
}
