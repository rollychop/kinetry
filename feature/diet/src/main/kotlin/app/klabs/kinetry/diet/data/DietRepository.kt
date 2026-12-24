package app.klabs.kinetry.diet.data

import app.klabs.kinetry.core.diet.DayIntake
import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.core.diet.FlagRecord
import app.klabs.kinetry.core.diet.Gtin
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.text.HindiFold
import app.klabs.kinetry.diet.data.pack.FoodHit
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.diet.data.search.FoodSearch
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DayStatus
import app.klabs.kinetry.diet.data.user.DietDatabase
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Favourite
import app.klabs.kinetry.diet.data.user.FlagShown
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.data.user.PlateWithItems
import app.klabs.kinetry.diet.data.user.TargetEdit
import app.klabs.kinetry.diet.data.user.TargetSnapshot
import app.klabs.kinetry.diet.data.user.Water
import app.klabs.kinetry.diet.data.user.WeighIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** One search result: a saved plate, or a food (with whether it was logged before and is a favourite). */
sealed interface SearchRow {
    data class PlateRow(val plate: PlateWithItems) : SearchRow
    data class FoodRow(val choice: FoodChoice, val loggedBefore: Boolean = false) : SearchRow
}

/** What a barcode lookup found (§2.6). */
sealed interface BarcodeLookup {
    /** A product of the barcode pack, or the user's own food saved with the number. */
    data class Found(val choice: FoodChoice) : BarcodeLookup

    /** Not in the offline data; [packInstalled] false means the India barcode data isn't downloaded yet. */
    data class NotFound(val code: String, val packInstalled: Boolean) : BarcodeLookup

    /** Not a barcode number (wrong length or check digit); scans never give one, typing can. */
    data class Invalid(val typed: String) : BarcodeLookup
}

/**
 * The diet module's data: the user's diary in [db] and the read-only packs through [packs]. Pack foods are
 * referred to as "base:<id>", custom foods as "custom:<id>".
 */
class DietRepository(
    private val db: DietDatabase,
    private val packs: PackManager?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.diet()
    private val search = packs?.let { FoodSearch(it) }

    val profile: Flow<DietProfile?> = dao.profile()
    val recent: Flow<List<FoodLogEntry>> = dao.recent()
    val favourites: Flow<List<Favourite>> = dao.favourites()
    val customFoods: Flow<List<CustomFood>> = dao.customFoods()
    val plates: Flow<List<PlateWithItems>> = dao.plates()
    val latestWeighIn: Flow<WeighIn?> = dao.latestWeighIn()
    val weighIns: Flow<List<WeighIn>> = dao.weighIns()
    val measurements: Flow<List<Measurement>> = dao.measurements()
    val latestSnapshot: Flow<TargetSnapshot?> = dao.latestSnapshot()

    fun entries(day: Long): Flow<List<FoodLogEntry>> = dao.entries(day)
    fun waterMl(day: Long): Flow<Int> = dao.water(day).map { it?.ml ?: 0 }
    fun dayStatus(day: Long): Flow<DayStatus?> = dao.dayStatus(day)

    suspend fun saveProfile(p: DietProfile) = dao.saveProfile(p.copy(updatedAt = clock()))
    suspend fun profileNow(): DietProfile? = dao.profileNow()

    suspend fun addWeighIn(day: Long, kg: Double) = dao.saveWeighIn(WeighIn(day, kg, clock()))
    suspend fun deleteWeighIn(day: Long) = dao.deleteWeighIn(day)
    suspend fun weighInsNow(): List<WeighIn> = dao.weighInsNow()

    /** A measurement for [day]: the averaged readings (null where a site wasn't measured). */
    suspend fun addMeasurement(m: Measurement): Long = dao.insertMeasurement(m.copy(id = 0, createdAt = clock()))
    suspend fun deleteMeasurement(id: Long) = dao.deleteMeasurement(id)

    /**
     * Each day's logged energy from [from] to [to] with whether it was marked complete. Days with nothing logged are
     * left out: an unlogged day is never a zero (BN §1.5).
     */
    suspend fun intakes(from: Long, to: Long): List<DayIntake> {
        val complete = dao.dayStatuses(from, to).filter { it.complete == true }.map { it.epochDay }.toSet()
        return dao.kcalByDay(from, to).map { DayIntake(it.epochDay, it.kcal, it.epochDay in complete) }
    }

    suspend fun latestSnapshotNow(): TargetSnapshot? = dao.latestSnapshotNow()
    suspend fun saveSnapshot(s: TargetSnapshot) = dao.saveSnapshot(s)
    suspend fun lastActivityChange(): Long? = dao.lastActivityChange()

    suspend fun flagRecords(): Map<FlagKind, FlagRecord> = dao.flagsNow().mapNotNull { f ->
        FlagKind.entries.firstOrNull { it.name == f.kind }?.let { it to FlagRecord(f.lastShownAt, f.dismissedAt) }
    }.toMap()

    /** A new showing of [kind] starts now (not dismissed). */
    suspend fun flagShown(kind: FlagKind) = dao.saveFlag(FlagShown(kind.name, clock(), null))

    suspend fun dismissFlag(kind: FlagKind) {
        val old = dao.flag(kind.name) ?: FlagShown(kind.name, clock(), null)
        dao.saveFlag(old.copy(dismissedAt = clock()))
    }

    /** A typed custom target (kept only when under the floor: the raw attempt for the flag). */
    suspend fun recordTargetEdit(typed: Int, floor: Int) {
        if (typed < floor) dao.insertTargetEdit(TargetEdit(at = clock(), typedKcal = typed, floorKcal = floor))
    }

    suspend fun belowFloorEditsSince(since: Long): Int = dao.belowFloorEditsSince(since)

    suspend fun log(e: FoodLogEntry): Long = dao.insert(e)
    suspend fun logAll(e: List<FoodLogEntry>) = dao.insertAll(e)
    suspend fun update(e: FoodLogEntry) = dao.update(e)
    suspend fun delete(id: Long) = dao.delete(id)

    /** Undo after a delete: puts the same row back. */
    suspend fun restore(e: FoodLogEntry) = dao.insertIgnore(e)

    suspend fun entry(id: Long): FoodLogEntry? = dao.entry(id)

    suspend fun setWater(day: Long, ml: Int) = dao.saveWater(Water(day, ml.coerceAtLeast(0)))

    suspend fun setComplete(day: Long, complete: Boolean?) {
        val old = dao.dayStatusNow(day) ?: DayStatus(day)
        dao.saveDayStatus(old.copy(complete = complete))
    }

    suspend fun setOccasion(day: Long, on: Boolean) {
        val old = dao.dayStatusNow(day) ?: DayStatus(day)
        dao.saveDayStatus(old.copy(occasion = on))
    }

    /** Repeat from yesterday: copies that slot's entries to [day] as new entries (method REPEAT). Returns how many. */
    suspend fun repeatYesterday(day: Long, slot: MealSlot): Int {
        val now = clock()
        val copies = dao.slotEntries(day - 1, slot.name).mapIndexed { i, e ->
            e.copy(id = 0, uid = java.util.UUID.randomUUID().toString(), epochDay = day, loggedAt = now + i, method = "REPEAT")
        }
        if (copies.isNotEmpty()) dao.insertAll(copies)
        return copies.size
    }

    suspend fun toggleFavourite(ref: String, name: String, on: Boolean) {
        if (on) dao.saveFavourite(Favourite(ref, name, clock())) else dao.deleteFavourite(ref)
    }

    /**
     * Saves a custom food. A barcode is stored as typed or scanned when it is a valid GTIN or a UPC-E as printed (else dropped), and it
     * moves to this food from any other custom food with the same number, so one scan always finds one food.
     */
    suspend fun saveCustom(f: CustomFood): Long {
        val now = clock()
        val code = f.barcode?.let { Gtin.clean(it) }?.takeIf { Gtin.accepts(it) }
        val row = f.copy(updatedAt = now, createdAt = if (f.id == 0L) now else f.createdAt, barcode = code)
        val id = dao.saveCustomMovingBarcode(row, code?.let { Gtin.candidates(it) }.orEmpty())
        return if (f.id != 0L) f.id else id
    }

    /**
     * What a scanned or typed barcode is (§2.6, §9.5): the user's own food saved with that number first (it is
     * their correction, or a product the pack doesn't have), then the India barcode pack. Every spelling of the
     * number is tried ([Gtin.candidates]). Offline: diet.db and the pack file only.
     */
    suspend fun lookupBarcode(code: String): BarcodeLookup {
        val codes = Gtin.candidates(code)
        if (codes.isEmpty()) return BarcodeLookup.Invalid(code)
        dao.customByBarcode(codes)?.let { return BarcodeLookup.Found(FoodChoice.fromCustom(it)) }
        val pack = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { barcodePackInstalled() }
        val product = if (!pack) null else orNull { packs?.withBarcodeDb { it.products().productAny(codes) } }
        if (product != null) return BarcodeLookup.Found(FoodChoice.fromProduct(product, barcodePackVersion()))
        return BarcodeLookup.NotFound(Gtin.clean(code), packInstalled = pack)
    }

    /**
     * The name of another of the user's foods already saved with [code] (any spelling), other than [exceptId]:
     * saving moves the number to the food being edited, and the form says so first.
     */
    suspend fun barcodeOwner(code: String, exceptId: Long): String? {
        val codes = Gtin.candidates(code)
        if (codes.isEmpty()) return null
        return dao.customByBarcodeExcept(codes, exceptId)?.name
    }

    /** [block]'s result, or null when the pack can't be read; a cancelled lookup stays cancelled. */
    private suspend fun <T> orNull(block: suspend () -> T?): T? = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun barcodePackVersion(): Int? = packs?.installed?.entry(PackKind.BARCODE_IN.id)?.version

    fun barcodePackInstalled(): Boolean = packs?.isInstalled(PackKind.BARCODE_IN) == true

    suspend fun deleteCustom(id: Long) = dao.deleteCustom(id)
    suspend fun customFood(id: Long): CustomFood? = dao.customFood(id)

    /** Save as plate: the slot's entries under [name]. */
    suspend fun savePlate(name: String, entries: List<FoodLogEntry>): Long =
        dao.savePlate(name, entries.mapIndexed { i, e -> e.asPlateItem(i) }, clock())

    suspend fun renamePlate(p: PlateWithItems, name: String) = dao.updatePlate(p.plate.copy(name = name, updatedAt = clock()))
    suspend fun deletePlate(id: Long) = dao.deletePlate(id)

    /** One tap on a plate's +: every item becomes its own entry in [slot]. */
    suspend fun logPlate(plate: PlateWithItems, day: Long, slot: MealSlot): Int {
        val now = clock()
        val entries = plate.sorted.mapIndexed { i, item -> item.asEntry(day, slot, now + i) }
        dao.insertAll(entries)
        return entries.size
    }

    suspend fun quickAdd(name: String, n: Nutrients, slot: MealSlot, day: Long, estimate: Boolean = false): Long =
        dao.insert(quickAddEntry(name, n, slot, day, clock(), estimate))

    /** A food by its ref: the pack when it is installed, the custom food, else the latest log entry's copy. */
    suspend fun choice(ref: String): FoodChoice? {
        when {
            ref.startsWith("base:") -> {
                val id = ref.removePrefix("base:")
                // A pack removed or swapped mid-read falls back to the log's copy instead of failing.
                val fromPack = runCatching {
                    packs?.withFoodDb { db ->
                        val pack = db.foods()
                        pack.food(id)?.let { food -> FoodChoice.fromPack(food, pack.portions(listOf(id)), packVersion()) }
                    }
                }.getOrNull()
                if (fromPack != null) return fromPack
            }
            ref.startsWith("custom:") -> {
                ref.removePrefix("custom:").toLongOrNull()?.let { dao.customFood(it) }?.let { return FoodChoice.fromCustom(it) }
            }
            ref.startsWith("off:") -> {
                val code = ref.removePrefix("off:")
                val p = orNull { packs?.withBarcodeDb { it.products().product(code) } }
                if (p != null) return FoodChoice.fromProduct(p, barcodePackVersion())
            }
        }
        return dao.latestOf(ref)?.let { FoodChoice.fromEntry(it) }
    }

    /**
     * [choice] for many refs at once (Recent, Favourites): the pack's foods and portions come from one
     * `IN (…)` query each instead of two per row (D2 N2). Refs that can't be resolved are left out; order is
     * the caller's.
     */
    suspend fun choices(refs: List<String>): Map<String, FoodChoice> {
        val out = HashMap<String, FoodChoice>(refs.size)
        val baseIds = refs.filter { it.startsWith("base:") }.map { it.removePrefix("base:") }.distinct()
        if (baseIds.isNotEmpty()) {
            try {
                packs?.withFoodDb { db ->
                    val dao = db.foods()
                    val foods = dao.foods(baseIds)
                    val portions = if (foods.isEmpty()) emptyMap() else dao.portions(foods.map { it.id }).groupBy { it.foodId }
                    val version = packVersion()
                    for (f in foods) out["base:" + f.id] = FoodChoice.fromPack(f, portions[f.id].orEmpty(), version)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // A pack removed or damaged mid-read: the log's copies below.
            }
        }
        for (ref in refs.distinct()) {
            if (ref in out) continue
            val c = if (ref.startsWith("custom:")) ref.removePrefix("custom:").toLongOrNull()?.let { dao.customFood(it) }?.let { FoodChoice.fromCustom(it) } else null
            (c ?: dao.latestOf(ref)?.let { FoodChoice.fromEntry(it) })?.let { out[ref] = it }
        }
        return out
    }

    private fun packVersion(): Int? = packs?.installed?.entry(PackKind.FOOD_BASE.id)?.version

    fun packInstalled(): Boolean = packs?.isInstalled(PackKind.FOOD_BASE) == true

    /**
     * Search (§2.3): saved plates and custom foods first (LIKE on diet.db), then the base pack (FTS prefix match,
     * popularity). Foods matching the diet preference rank first; nothing is hidden.
     */
    suspend fun search(typed: String, dietPref: String): List<SearchRow> {
        val q = typed.trim()
        if (q.isEmpty()) return emptyList()
        val like = "%${q.replace("%", "").replace("_", "")}%"
        val plates = dao.searchPlates(like).map { SearchRow.PlateRow(it) }
        val customs = dao.searchCustom(like).map { SearchRow.FoodRow(FoodChoice.fromCustom(it)) }
        val hits: List<FoodHit> = runCatching { search?.search(q) }.getOrNull() ?: emptyList()
        val version = packVersion()
        val foods = hits.map { FoodChoice.fromPack(it.food, it.portions, version) }
        val ranked = foods.withIndex().sortedWith(compareBy({ prefRank(it.value.dietTag, dietPref) }, { it.index })).map { it.value }
        val logged = if (ranked.isEmpty()) emptySet() else dao.loggedRefs(ranked.mapNotNull { it.ref }).toSet()
        return plates + customs + ranked.map { SearchRow.FoodRow(it, it.ref in logged) }
    }

    /** Folded text for highlighting or matching, shared with the pack search. */
    fun fold(text: String): String = HindiFold.fold(text)

    /**
     * Delete diet data. clearAllTables checkpoints and vacuums, but the reused write-ahead log keeps old frames (the
     * deleted rows' text) after the vacuum's pages until the database closes; TRUNCATE empties the -wal file now.
     */
    suspend fun deleteAll() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        db.clearAllTables()
        // The checkpoint answers busy (column 0 = 1) without throwing when a reader still holds a snapshot, for
        // example a Flow re-querying right after clearAllTables: try again a few times after a short wait (N6).
        repeat(3) {
            val busy = db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { c -> c.moveToFirst() && c.getInt(0) == 1 }
            if (!busy) return@withContext
            kotlinx.coroutines.delay(100)
        }
    }

    companion object {
        /** 0 when the food fits the preference (VEG: veg; EGG: veg or egg), else 1; ANY and NONVEG don't reorder. */
        fun prefRank(tag: String?, pref: String): Int = when (pref) {
            "VEG" -> if (tag == "VEG") 0 else 1
            "EGG" -> if (tag == "VEG" || tag == "EGG") 0 else 1
            else -> 0
        }
    }
}
