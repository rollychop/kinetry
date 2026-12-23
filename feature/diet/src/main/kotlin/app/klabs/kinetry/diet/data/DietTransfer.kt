package app.klabs.kinetry.diet.data

import androidx.room.withTransaction
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DayStatus
import app.klabs.kinetry.diet.data.user.DietDatabase
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Favourite
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.data.user.Plate
import app.klabs.kinetry.diet.data.user.PlateItem
import app.klabs.kinetry.diet.data.user.Water
import app.klabs.kinetry.diet.data.user.WeighIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** A saved plate and its items, as exported. */
@Serializable
data class PlateExport(val plate: Plate, val items: List<PlateItem>)

/**
 * The `diet` section of Kinetry's export file (docs/diet-plan.md §6.1): profile, food log, day status, water,
 * weigh-ins, measurements, custom foods, favourites and plates. Never the safety answer (it isn't in diet.db),
 * never the settings, packs, target history or flags.
 */
@Serializable
data class DietExport(
    val version: Int = VERSION,
    val profile: DietProfile? = null,
    val weighIns: List<WeighIn> = emptyList(),
    val measurements: List<Measurement> = emptyList(),
    val foodLog: List<FoodLogEntry> = emptyList(),
    val dayStatus: List<DayStatus> = emptyList(),
    val water: List<Water> = emptyList(),
    val favourites: List<Favourite> = emptyList(),
    val customFoods: List<CustomFood> = emptyList(),
    val plates: List<PlateExport> = emptyList(),
) {
    val isEmpty: Boolean
        get() = profile == null && weighIns.isEmpty() && measurements.isEmpty() && foodLog.isEmpty() && dayStatus.isEmpty() &&
            water.isEmpty() && favourites.isEmpty() && customFoods.isEmpty() && plates.isEmpty()

    companion object {
        const val VERSION = 1
    }
}

/** What an import added. */
data class DietImportCount(val entries: Int, val weighIns: Int, val measurements: Int)

/**
 * Export and import of the diet data. Import merges by `uid` (food log) and by day (weigh-ins, water, day status);
 * Replace clears diet.db first. Custom foods get new ids here, and every `custom:<id>` reference (log, favourites,
 * plates) follows. Rows with values that can't be right are skipped, not imported.
 */
object DietTransfer {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    suspend fun export(db: DietDatabase): DietExport {
        val dao = db.diet()
        return DietExport(
            profile = dao.profileNow(),
            weighIns = dao.weighInsNow(),
            measurements = dao.measurementsNow(),
            foodLog = dao.allEntries(),
            dayStatus = dao.allDayStatus(),
            water = dao.allWater(),
            favourites = dao.allFavourites(),
            customFoods = dao.allCustom(),
            plates = dao.allPlates().map { PlateExport(it.plate, it.sorted) },
        )
    }

    /** The section for the export file, or null when there is no diet data. */
    suspend fun exportJson(db: DietDatabase): JsonObject? {
        val e = export(db)
        return if (e.isEmpty) null else json.encodeToJsonElement(DietExport.serializer(), e).jsonObject
    }

    /** Reads a file's section; null when it isn't one this version can read. */
    fun parse(obj: JsonObject): DietExport? = runCatching { json.decodeFromJsonElement(DietExport.serializer(), obj) }.getOrNull()
        ?.takeIf { it.version in 1..DietExport.VERSION }

    private fun ok(d: Double?) = d == null || d.isFinite()
    private fun okPart(d: Double?, max: Double) = d == null || (d.isFinite() && d in 0.0..max)
    private val slots = MealSlot.entries.map { it.name }.toSet()

    internal fun valid(e: FoodLogEntry): Boolean =
        e.uid.isNotBlank() && e.uid.length <= 64 && e.slot in slots && e.name.length <= 200 && e.epochDay in 0..200_000 &&
            okPart(e.kcal, 20_000.0) && okPart(e.proteinG, 2_000.0) && okPart(e.carbsG, 3_000.0) && okPart(e.fatG, 2_000.0) &&
            okPart(e.fibreG, 1_000.0) && ok(e.grams) && ok(e.unitCount) && ok(e.kcal100) && (e.foodRef?.length ?: 0) <= 120

    internal fun valid(w: WeighIn): Boolean = w.kg.isFinite() && w.kg in 20.0..400.0 && w.epochDay in 0..200_000

    internal fun valid(m: Measurement): Boolean =
        okPart(m.waistCm, 300.0) && okPart(m.neckCm, 150.0) && okPart(m.hipCm, 300.0) && okPart(m.deviceBfPct, 80.0) &&
            (m.deviceLabel?.length ?: 0) <= 80 && m.epochDay in 0..200_000

    internal fun valid(f: CustomFood): Boolean =
        f.name.isNotBlank() && f.name.length <= 200 && (f.basis == "PER_100G" || f.basis == "PER_SERVING") &&
            okPart(f.kcal, 20_000.0) && okPart(f.servingG, 5_000.0) && (f.barcode?.length ?: 0) <= 32

    /**
     * Imports [data]. [replace]: diet.db is cleared first (the caller has asked the user). Returns what was added.
     * The safety answer is untouched: a profile from a file asks the optional question again before any target.
     */
    suspend fun import(repo: DietRepository, db: DietDatabase, data: DietExport, replace: Boolean): DietImportCount {
        if (replace) repo.deleteAll()
        val dao = db.diet()
        return db.withTransaction {
            data.profile?.let { p -> if (replace || dao.profileNow() == null) dao.saveProfile(p.copy(id = 1)) }

            // Custom foods first: new ids here, and a map from the file's ids.
            val idMap = HashMap<Long, Long>()
            val existing = dao.allCustom()
            for (f in data.customFoods.filter(::valid)) {
                val same = existing.firstOrNull { it.barcode != null && it.barcode == f.barcode }
                    ?: existing.firstOrNull { it.name == f.name && it.basis == f.basis && it.kcal == f.kcal && it.servingLabel == f.servingLabel }
                idMap[f.id] = same?.id ?: dao.insertCustom(f.copy(id = 0))
            }
            fun ref(r: String?): String? {
                if (r == null || !r.startsWith("custom:")) return r
                val old = r.removePrefix("custom:").toLongOrNull() ?: return null
                return idMap[old]?.let { "custom:$it" }
            }

            val here = dao.allUids().toSet()
            val entries = data.foodLog.filter { valid(it) && it.uid !in here }.distinctBy { it.uid }.map { it.copy(id = 0, foodRef = ref(it.foodRef)) }
            dao.insertEntriesIgnore(entries)

            val weighIns = data.weighIns.filter(::valid).map { it.copy(source = WeighIn.SOURCE_IMPORT) }
            val beforeW = dao.weighInsNow().map { it.epochDay }.toSet()
            dao.insertWeighInsIgnore(weighIns)
            dao.insertDayStatusIgnore(data.dayStatus.filter { it.epochDay in 0..200_000 })
            dao.insertWaterIgnore(data.water.filter { it.ml in 0..20_000 })
            dao.insertFavouritesIgnore(data.favourites.mapNotNull { f -> ref(f.foodRef)?.let { f.copy(foodRef = it) } })

            val oldM = dao.measurementsNow().map { listOf(it.epochDay, it.waistCm, it.neckCm, it.hipCm, it.deviceBfPct) }.toSet()
            val newM = data.measurements.filter { valid(it) && listOf(it.epochDay, it.waistCm, it.neckCm, it.hipCm, it.deviceBfPct) !in oldM }
            if (newM.isNotEmpty()) dao.insertMeasurements(newM.map { it.copy(id = 0) })

            val names = dao.allPlates().map { it.plate.name }.toSet()
            for (p in data.plates) {
                if (p.plate.name.isBlank() || p.plate.name in names) continue
                val items = p.items.sortedBy { it.position }.filter { okPart(it.kcal, 20_000.0) }.map { it.copy(foodRef = ref(it.foodRef)) }
                if (items.isNotEmpty()) dao.savePlate(p.plate.name, items, p.plate.createdAt)
            }
            DietImportCount(entries.size, weighIns.count { it.epochDay !in beforeW }, newM.size)
        }
    }
}
