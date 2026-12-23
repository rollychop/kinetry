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

/**
 * What an import added. [skipped]: rows left out because a value can't be right (or a duplicate in the file);
 * [profileSkipped]: the file's profile had a value outside what setup accepts, so it was left out.
 */
data class DietImportCount(
    val entries: Int,
    val weighIns: Int,
    val measurements: Int,
    val skipped: Int = 0,
    val profileSkipped: Boolean = false,
)

/**
 * Export and import of the diet data. Import merges by `uid` (food log) and by day (weigh-ins, water, day status);
 * Replace clears the user's diet rows first, inside the same transaction, so a failed import changes nothing.
 * Custom foods get new ids here, and every `custom:<id>` reference (log, favourites, plates) follows. The whole
 * file is checked before anything is written: rows with values that can't be right are skipped, and a profile
 * outside setup's ranges is left out (the rest still imports).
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

    /** The app's own weight range (setup and the weigh-in screen: 25–350 kg). */
    internal fun valid(w: WeighIn): Boolean = w.kg.isFinite() && w.kg in 25.0..350.0 && w.epochDay in 0..200_000

    internal fun valid(m: Measurement): Boolean =
        okPart(m.waistCm, 300.0) && okPart(m.neckCm, 150.0) && okPart(m.hipCm, 300.0) && okPart(m.deviceBfPct, 80.0) &&
            (m.deviceLabel?.length ?: 0) <= 80 && m.epochDay in 0..200_000

    private val goals = app.klabs.kinetry.core.diet.Goal.entries.map { it.name }.toSet()
    private val activities = app.klabs.kinetry.core.diet.Activity.entries.map { it.name }.toSet()
    private val sexes = app.klabs.kinetry.core.diet.EstimateSex.entries.map { it.name }.toSet()
    private val prefs = setOf("VEG", "EGG", "NONVEG", "ANY")
    private val cutoffSets = app.klabs.kinetry.core.diet.BmiCutoffs.entries.map { it.name }.toSet()

    /** Longest name kept from a file (the food log's cap; a huge one would break every read of its table). */
    const val MAX_NAME = 200
    const val MAX_REF = 120
    const val MAX_PLATE_ITEMS = 100

    /** Setup's ranges (D3 review #7): a profile outside them is left out of an import, not saved as it is. */
    internal fun valid(p: DietProfile, thisYear: Int = java.time.LocalDate.now().year): Boolean =
        (p.birthYear == null || p.birthYear in app.klabs.kinetry.core.diet.Safety.MIN_BIRTH_YEAR..thisYear) &&
            p.sexForEstimate in sexes && (p.heightCm == null || (p.heightCm.isFinite() && p.heightCm in 120.0..220.0)) &&
            p.activity in activities && p.goal in goals && p.ratePctPerWeek.isFinite() && p.ratePctPerWeek in 0.0..1.0 &&
            p.gainPct.isFinite() && p.gainPct in 0.0..15.0 &&
            (p.goalWeightKg == null || (p.goalWeightKg.isFinite() && p.goalWeightKg in 25.0..350.0)) &&
            p.dietPref in prefs && p.bmiCutoffs in cutoffSets && p.goalStartedEpochDay in 0..200_000 &&
            (p.customKcal == null || p.customKcal in 0..20_000)

    internal fun valid(f: CustomFood): Boolean =
        f.name.isNotBlank() && f.name.length <= 200 && (f.nameHi?.length ?: 0) <= 200 && (f.basis == "PER_100G" || f.basis == "PER_SERVING") &&
            okPart(f.kcal, 20_000.0) && okPart(f.servingG, 5_000.0) && (f.barcode?.length ?: 0) <= 32

    /**
     * Imports [data]. [replace]: the user's diet rows are cleared first (the caller has asked the user), in the same
     * transaction, so nothing is lost if the import fails; the error is thrown to the caller, which says so.
     * Returns what was added. The safety answer is untouched: a profile from a file asks the optional question again
     * before any target.
     */
    suspend fun import(repo: DietRepository, db: DietDatabase, data: DietExport, replace: Boolean): DietImportCount {
        // 1. Check the whole file before writing anything.
        val profile = data.profile?.takeIf { valid(it) }
        val profileSkipped = data.profile != null && profile == null
        var skipped = 0
        fun <T> keep(list: List<T>, ok: (T) -> Boolean): List<T> = list.filter(ok).also { skipped += list.size - it.size }
        // Custom foods: one per barcode within the file (the table's barcode is unique).
        val customs = keep(data.customFoods, ::valid)
        val log = keep(data.foodLog, ::valid).distinctBy { it.uid }
        val weighIns = keep(data.weighIns, ::valid).distinctBy { it.epochDay }.map { it.copy(source = WeighIn.SOURCE_IMPORT) }
        val dayStatus = keep(data.dayStatus) { it.epochDay in 0..200_000 }
        val water = keep(data.water) { it.ml in 0..20_000 && it.epochDay in 0..200_000 }
        val favourites = keep(data.favourites) { it.foodRef.length <= MAX_REF && it.name.length <= MAX_NAME }
        fun mKey(m: Measurement) = listOf(m.epochDay, m.waistCm, m.neckCm, m.hipCm, m.deviceBfPct)
        val measurements = keep(data.measurements, ::valid).distinctBy(::mKey)
        val plates = keep(data.plates) { p ->
            p.plate.name.isNotBlank() && p.plate.name.length <= MAX_NAME && p.items.size <= MAX_PLATE_ITEMS &&
                p.items.all { it.name.length <= MAX_NAME && (it.nameHi?.length ?: 0) <= MAX_NAME && (it.foodRef?.length ?: 0) <= MAX_REF && (it.unit?.length ?: 0) <= 40 }
        }.distinctBy { it.plate.name }

        // 2. Write it all in one transaction.
        val dao = db.diet()
        return db.withTransaction {
            if (replace) dao.clearForReplace()
            profile?.let { p -> if (replace || dao.profileNow() == null) dao.saveProfile(p.copy(id = 1)) }

            // Custom foods first: new ids here, and a map from the file's ids. Kept up to date as foods go in, so
            // two foods in the file with one barcode map to the same row.
            val idMap = HashMap<Long, Long>()
            val existing = dao.allCustom().toMutableList()
            for (f in customs) {
                val same = existing.firstOrNull { it.barcode != null && it.barcode == f.barcode }
                    ?: existing.firstOrNull { it.name == f.name && it.basis == f.basis && it.kcal == f.kcal && it.servingLabel == f.servingLabel }
                if (same != null) {
                    idMap[f.id] = same.id
                    if (f.barcode != null && same.barcode != f.barcode) skipped++
                } else {
                    val id = dao.insertCustom(f.copy(id = 0))
                    idMap[f.id] = id
                    existing += f.copy(id = id)
                }
            }
            fun ref(r: String?): String? {
                if (r == null || !r.startsWith("custom:")) return r
                val old = r.removePrefix("custom:").toLongOrNull() ?: return null
                return idMap[old]?.let { "custom:$it" }
            }

            val here = dao.allUids().toSet()
            val entries = log.filter { it.uid !in here }.map { it.copy(id = 0, foodRef = ref(it.foodRef)) }
            dao.insertEntriesIgnore(entries)

            val beforeW = dao.weighInsNow().map { it.epochDay }.toSet()
            dao.insertWeighInsIgnore(weighIns)
            dao.insertDayStatusIgnore(dayStatus)
            dao.insertWaterIgnore(water)
            dao.insertFavouritesIgnore(favourites.mapNotNull { f -> ref(f.foodRef)?.let { f.copy(foodRef = it) } })

            val oldM = dao.measurementsNow().map(::mKey).toSet()
            val newM = measurements.filter { mKey(it) !in oldM }
            if (newM.isNotEmpty()) dao.insertMeasurements(newM.map { it.copy(id = 0) })

            val names = dao.allPlates().map { it.plate.name }.toSet()
            for (p in plates) {
                if (p.plate.name in names) continue
                val items = p.items.sortedBy { it.position }.filter { okPart(it.kcal, 20_000.0) }.map { it.copy(foodRef = ref(it.foodRef)) }
                if (items.isNotEmpty()) dao.savePlate(p.plate.name, items, p.plate.createdAt)
            }
            DietImportCount(entries.size, weighIns.count { it.epochDay !in beforeW }, newM.size, skipped, profileSkipped)
        }
    }
}
