package app.klabs.kinetry.diet.data

import app.klabs.kinetry.core.diet.FoodGroup
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.diet.OilLevel
import app.klabs.kinetry.core.diet.Per100
import app.klabs.kinetry.core.diet.PortionResult
import app.klabs.kinetry.core.diet.Portions
import app.klabs.kinetry.core.diet.SizeTag
import app.klabs.kinetry.diet.data.pack.Food
import app.klabs.kinetry.diet.data.pack.Portion
import app.klabs.kinetry.diet.data.pack.Product
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.data.user.PlateItem
import java.util.UUID

/** A unit a food can be logged in, with its grams (per size where the portion table has sizes). */
data class UnitChoice(
    val unit: String,
    val labelEn: String,
    val labelHi: String,
    /** Grams of one unit (the M size, or the only row). */
    val grams: Double,
    /** Explicit grams per size (roti S 30 / M 40 / L 55), or null. */
    val sizes: Map<SizeTag, Double>? = null,
) {
    /** Size chips show for explicit sizes and for these units (0.7 / 1 / 1.4 ×, §6.3). */
    val hasSizes: Boolean get() = sizes != null || unit in FACTOR_SIZED

    fun gramsFor(size: SizeTag?): Double {
        val s = size ?: SizeTag.M
        sizes?.get(s)?.let { return it }
        return if (unit in FACTOR_SIZED) grams * s.factor else grams
    }

    companion object {
        val FACTOR_SIZED = setOf("katori", "piece", "bowl", "plate")
    }
}

/**
 * A food ready for the serving sheet, from a pack, a custom food or (when the pack is gone) the latest log
 * entry's copy. [per100] is null only for a per-serving custom food without a serving weight ([perServing]).
 */
data class FoodChoice(
    val ref: String?,
    val name: String,
    val nameHi: String?,
    /** kin | usda | cofid | fndds | off | custom | log. */
    val source: String,
    val dietTag: String?,
    val group: FoodGroup,
    val per100: Per100?,
    val perServing: Nutrients? = null,
    val units: List<UnitChoice>,
    val defaultUnit: Int = 0,
    val isDish: Boolean = false,
    val isEstimate: Boolean = true,
    val packVersion: Int? = null,
    /** The barcode it was found by (a scanned product or a custom food saved with one); copied into the log entry. */
    val barcode: String? = null,
) {
    val unitDefault: UnitChoice? get() = units.getOrNull(defaultUnit) ?: units.firstOrNull()
    val hasOil: Boolean get() = per100?.oilG != null

    /** The default serving: one default unit, size M, medium oil. */
    fun defaultServing(): Serving = Serving(unitDefault?.unit ?: "g", if (unitDefault?.unit == "g") 100.0 else 1.0)

    fun unit(name: String): UnitChoice? = units.firstOrNull { it.unit == name }

    /** Grams for [s], or null for a per-serving food logged in servings. */
    fun grams(s: Serving): Double? {
        if (s.unit == "g" || s.unit == "ml") return s.count
        if (per100 == null) return null
        val u = unit(s.unit) ?: return null
        return u.gramsFor(s.size) * s.count
    }

    fun result(s: Serving): PortionResult {
        val g = grams(s)
        if (per100 != null && g != null) return Portions.compute(per100, g, s.oil)
        val serving = perServing ?: Nutrients.ZERO
        return PortionResult(Portions.perServing(serving, s.count), null, null)
    }

    /** A log entry for [s]: totals and the per-100 g values copied in. */
    fun toEntry(s: Serving, slot: MealSlot, epochDay: Long, now: Long, method: String): FoodLogEntry {
        val r = result(s)
        val g = grams(s)
        val u = unit(s.unit)
        return FoodLogEntry(
            uid = UUID.randomUUID().toString(),
            epochDay = epochDay,
            slot = slot.name,
            loggedAt = now,
            foodRef = ref,
            packVersion = packVersion,
            method = method,
            name = name,
            nameHi = nameHi,
            unit = s.unit,
            unitCount = s.count,
            sizeTag = s.size?.name?.takeIf { u?.hasSizes == true },
            grams = g,
            oilLevel = s.oil.name.takeIf { hasOil },
            kcal100 = per100?.nutrients?.kcal,
            protein100 = per100?.nutrients?.protein,
            carbs100 = per100?.nutrients?.carbs,
            fat100 = per100?.nutrients?.fat,
            fibre100 = per100?.nutrients?.fibre,
            oilGPer100g = per100?.oilG,
            // A per-serving food without a serving weight has no grams per unit (not 1 g).
            gramsPerUnit = if (per100 == null && s.unit != "g") null else u?.gramsFor(SizeTag.M) ?: if (s.unit == "g") 1.0 else null,
            kcal = r.totals.kcal,
            proteinG = r.totals.protein,
            carbsG = r.totals.carbs,
            fatG = r.totals.fat,
            fibreG = r.totals.fibre,
            kcalLow = r.kcalLow,
            kcalHigh = r.kcalHigh,
            foodGroup = group.name,
            isEstimate = isEstimate,
            barcode = barcode,
            kcalLow100 = per100?.kcalLow,
            kcalHigh100 = per100?.kcalHigh,
        )
    }

    companion object {
        fun gramsUnit(): UnitChoice = UnitChoice("g", "g", "ग्राम", 1.0)

        /** From a pack food and its portions; the food's default portion comes first in the default index. */
        fun fromPack(food: Food, portions: List<Portion>, packVersion: Int? = null): FoodChoice {
            val byUnit = portions.groupBy { it.unit }
            val units = byUnit.map { (unit, rows) ->
                val sized = rows.filter { it.sizeTag != null }
                val m = rows.firstOrNull { it.sizeTag == null || it.sizeTag == "M" } ?: rows.first()
                UnitChoice(
                    unit = unit,
                    labelEn = m.labelEn,
                    labelHi = m.labelHi,
                    grams = m.grams,
                    sizes = if (sized.size >= 2) sized.mapNotNull { r -> SizeTag.entries.firstOrNull { it.name == r.sizeTag }?.let { it to r.grams } }.toMap() else null,
                )
            }.sortedBy { u -> Portions.UNIT_ORDER.indexOf(u.unit).let { if (it < 0) 99 else it } } + gramsUnit()
            val defaultUnit = portions.firstOrNull { it.id == food.defaultPortionId }?.unit
            return FoodChoice(
                ref = "base:${food.id}",
                name = food.nameEn,
                nameHi = food.nameHi,
                source = food.source,
                dietTag = food.dietTag.takeIf { it != "UNKNOWN" },
                group = FoodGroup.of(food.foodGroup),
                per100 = Per100(
                    Nutrients(food.kcal, food.proteinG, food.carbsG, food.fatG, food.fibreG),
                    oilG = food.oilGPer100g,
                    kcalLow = food.kcalLow,
                    kcalHigh = food.kcalHigh,
                ),
                units = units,
                defaultUnit = units.indexOfFirst { it.unit == defaultUnit }.coerceAtLeast(0),
                isDish = food.isDish == 1,
                isEstimate = food.isDish == 1 || food.source == "kin",
                packVersion = packVersion,
            )
        }

        fun fromCustom(f: CustomFood): FoodChoice {
            val values = Nutrients(f.kcal, f.proteinG, f.carbsG, f.fatG, f.fibreG)
            val basis = if (f.basis == Portions.Basis.PER_SERVING.name) Portions.Basis.PER_SERVING else Portions.Basis.PER_100G
            val per100 = Portions.customPer100(basis, values, f.servingG)
            val servingG = f.servingG ?: if (basis == Portions.Basis.PER_100G) 100.0 else null
            val serving = UnitChoice("serving", f.servingLabel, f.servingLabel, servingG ?: 1.0)
            return FoodChoice(
                ref = "custom:${f.id}",
                name = f.name,
                nameHi = f.nameHi,
                source = "custom",
                dietTag = null,
                group = FoodGroup.OTHER,
                per100 = per100,
                perServing = if (per100 == null) values else null,
                units = if (per100 != null) listOf(serving, gramsUnit()) else listOf(serving),
                isEstimate = false,
                barcode = f.barcode,
            )
        }

        /**
         * From a product of the India barcode pack (Open Food Facts, ODbL): label values per 100 g, its serving
         * when the label gives one (else grams), the brand after the name. Ref `off:<code>`.
         */
        fun fromProduct(p: Product, packVersion: Int? = null): FoodChoice {
            val name = p.brand?.takeIf { b -> b.isNotBlank() && !p.name.contains(b, ignoreCase = true) }?.let { "${p.name}, $it" } ?: p.name
            // A blank label: the serving sheet names it "serving" in the app's language.
            val serving = p.servingG?.takeIf { it > 0 }?.let { g -> UnitChoice("serving", "", "", g) }
            return FoodChoice(
                ref = "off:${p.code}",
                name = name,
                nameHi = null,
                source = "off",
                dietTag = p.dietTag.takeIf { it == "VEG" || it == "EGG" || it == "NONVEG" },
                group = FoodGroup.OTHER,
                per100 = Per100(Nutrients(p.kcal, p.proteinG, p.carbsG, p.fatG, p.fibreG ?: 0.0)),
                units = listOfNotNull(serving, gramsUnit()),
                isEstimate = false,
                packVersion = packVersion,
                barcode = p.code,
            )
        }

        /** From a log entry's own copy: edits work after the pack is removed. */
        fun fromEntry(e: FoodLogEntry): FoodChoice {
            val per100 = e.kcal100?.let {
                Per100(Nutrients(it, e.protein100 ?: 0.0, e.carbs100 ?: 0.0, e.fat100 ?: 0.0, e.fibre100 ?: 0.0), e.oilGPer100g, e.kcalLow100, e.kcalHigh100)
            }
            val unit = e.unit
            val units = buildList {
                if (unit != null && unit != "g" && unit != "ml") {
                    // Grams of one unit as logged (its size included), so an edit that keeps the serving keeps the totals.
                    val per = e.grams?.let { g -> e.unitCount?.takeIf { it > 0 }?.let { g / it } } ?: e.gramsPerUnit ?: 1.0
                    val tag = e.sizeTag?.let { t -> SizeTag.entries.firstOrNull { it.name == t } }
                    val sizes = tag?.let { t -> SizeTag.entries.associateWith { per * it.factor / t.factor } }
                    add(UnitChoice(unit, unit, unit, sizes?.get(SizeTag.M) ?: per, sizes))
                }
                if (per100 != null) add(gramsUnit())
            }
            val totals = Nutrients(e.kcal, e.proteinG, e.carbsG, e.fatG, e.fibreG)
            // No per-100 g copy: per serving from the totals. A quick add (copied by Repeat or a plate too) has no
            // count either, so its totals are one serving and an edit that keeps the serving keeps them.
            val perServing = when {
                per100 != null -> null
                e.unitCount != null && e.unitCount > 0 -> totals * (1.0 / e.unitCount)
                else -> totals
            }
            return FoodChoice(
                ref = e.foodRef,
                name = e.name,
                nameHi = e.nameHi,
                // A scanned product keeps its Open Food Facts attribution after the pack is gone.
                source = if (e.foodRef?.startsWith("off:") == true) "off" else "log",
                dietTag = null,
                group = FoodGroup.of(e.foodGroup),
                per100 = per100,
                perServing = perServing,
                units = units.ifEmpty { listOf(UnitChoice("serving", "serving", "सर्विंग", 1.0)) },
                isEstimate = e.isEstimate,
                packVersion = e.packVersion,
                barcode = e.barcode,
            )
        }

        fun fromPlateItem(i: PlateItem): FoodChoice = fromEntry(i.asEntry(0, MealSlot.LUNCH, 0, "PLATE"))
    }
}

/** What the serving sheet has chosen. [count] is grams when [unit] is "g". */
data class Serving(
    val unit: String,
    val count: Double,
    val size: SizeTag? = null,
    val oil: OilLevel = OilLevel.MEDIUM,
)

/** The serving an existing entry was logged with; a quick add (no unit, no per-100 g copy) is one serving. */
fun FoodLogEntry.serving(): Serving = if (unit == null && kcal100 == null) Serving("serving", 1.0) else Serving(
    unit = unit ?: "g",
    count = unitCount ?: grams ?: 1.0,
    size = sizeTag?.let { t -> SizeTag.entries.firstOrNull { it.name == t } },
    oil = oilLevel?.let { o -> OilLevel.entries.firstOrNull { it.name == o } } ?: OilLevel.MEDIUM,
)

/** An edit of [this] entry with serving [s], recomputed from the entry's own per-100 g copy (never by scaling). */
fun FoodLogEntry.recomputed(s: Serving, slot: MealSlot = MealSlot.valueOf(this.slot)): FoodLogEntry {
    val fresh = FoodChoice.fromEntry(this).toEntry(s, slot, epochDay, loggedAt, method)
    return fresh.copy(id = id, uid = uid, foodRef = foodRef, packVersion = packVersion, barcode = barcode, isEstimate = isEstimate)
}

/** A plate item from a log entry ("Save as plate"). */
fun FoodLogEntry.asPlateItem(position: Int): PlateItem = PlateItem(
    plateId = 0, position = position, foodRef = foodRef, name = name, nameHi = nameHi, unit = unit, unitCount = unitCount,
    sizeTag = sizeTag, grams = grams, oilLevel = oilLevel, kcal100 = kcal100, protein100 = protein100, carbs100 = carbs100,
    fat100 = fat100, fibre100 = fibre100, oilGPer100g = oilGPer100g, gramsPerUnit = gramsPerUnit, kcal = kcal,
    proteinG = proteinG, carbsG = carbsG, fatG = fatG, fibreG = fibreG, foodGroup = foodGroup,
    kcalLow100 = kcalLow100, kcalHigh100 = kcalHigh100,
)

/** A log entry from a plate item (one tap on a plate's + logs every item as its own entry, method PLATE). */
fun PlateItem.asEntry(epochDay: Long, slot: MealSlot, now: Long, method: String = "PLATE"): FoodLogEntry = FoodLogEntry(
    uid = UUID.randomUUID().toString(), epochDay = epochDay, slot = slot.name, loggedAt = now, foodRef = foodRef,
    method = method, name = name, nameHi = nameHi, unit = unit, unitCount = unitCount, sizeTag = sizeTag, grams = grams,
    oilLevel = oilLevel, kcal100 = kcal100, protein100 = protein100, carbs100 = carbs100, fat100 = fat100, fibre100 = fibre100,
    oilGPer100g = oilGPer100g, gramsPerUnit = gramsPerUnit, kcal = kcal, proteinG = proteinG, carbsG = carbsG, fatG = fatG,
    fibreG = fibreG, foodGroup = foodGroup, kcalLow100 = kcalLow100, kcalHigh100 = kcalHigh100,
    kcalLow = null, kcalHigh = null,
)

/** A quick add: totals only, no grams, no per-100 g values (edited as totals). */
fun quickAddEntry(name: String, n: Nutrients, slot: MealSlot, epochDay: Long, now: Long, isEstimate: Boolean = false): FoodLogEntry = FoodLogEntry(
    uid = UUID.randomUUID().toString(), epochDay = epochDay, slot = slot.name, loggedAt = now, foodRef = null,
    method = "QUICK", name = name, kcal = n.kcal, proteinG = n.protein, carbsG = n.carbs, fatG = n.fat, fibreG = n.fibre,
    isEstimate = isEstimate,
)

/** What the Log opens for an entry: totals with no per-100 g copy and no count (a quick add, also when Repeat or a plate copied it) edit as a quick add. */
fun FoodLogEntry.editsAsQuickAdd(): Boolean = kcal100 == null && unitCount == null
