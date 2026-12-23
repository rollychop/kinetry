package app.klabs.kinetry.diet.d2

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.SearchRow
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Plate
import app.klabs.kinetry.diet.data.user.PlateItem
import app.klabs.kinetry.diet.data.user.PlateWithItems
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.ChoiceRow
import app.klabs.kinetry.diet.ui.DietClock
import app.klabs.kinetry.diet.ui.DietFormat
import app.klabs.kinetry.diet.ui.DietUi
import app.klabs.kinetry.diet.ui.FoodActions
import app.klabs.kinetry.diet.ui.FoodScreen
import app.klabs.kinetry.diet.ui.FoodTab
import app.klabs.kinetry.diet.ui.FoodTodayCard
import app.klabs.kinetry.diet.ui.PlateSheet
import app.klabs.kinetry.diet.ui.ProfileScreen
import app.klabs.kinetry.diet.ui.SearchActions
import app.klabs.kinetry.diet.ui.SearchScreen
import app.klabs.kinetry.diet.ui.SearchTab
import app.klabs.kinetry.diet.ui.SearchUi
import app.klabs.kinetry.diet.ui.ServingContent
import app.klabs.kinetry.diet.ui.TargetsScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Every text, content description, field text and state description, in every root (sheets and dialogs too). */
fun ComposeContentTestRule.allTextEveryRoot(): List<String> {
    val out = mutableListOf<String>()
    fun walk(n: SemanticsNode) {
        n.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
        n.config.getOrNull(SemanticsProperties.ContentDescription)?.let { out += it }
        n.config.getOrNull(SemanticsProperties.EditableText)?.let { out += it.text }
        n.config.getOrNull(SemanticsProperties.StateDescription)?.let { out += it }
        n.children.forEach(::walk)
    }
    onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
    return out
}

/** Patterns for numbers the diet screens can show, built from the app's own strings (so Hindi is covered too). */
object NumberText {
    val kcal = Regex("kcal|किलो कैलोरी|\\d[\\d,]*\\s*कैलोरी|कैलोरी में से", RegexOption.IGNORE_CASE)

    fun pattern(id: Int): Regex {
        val s = RuntimeEnvironment.getApplication().getString(id, "\u0001")
        val i = s.indexOf('\u0001')
        val pre = s.substring(0, i).trim()
        val post = s.substring(i + 1).trim()
        return Regex("(?<![\\p{L}\\p{M}])" + Regex.escape(pre) + "\\s*[\\d.,]+\\s*" + Regex.escape(post), RegexOption.IGNORE_CASE)
    }

    /** Protein, carbs, fat and fibre amounts in grams (short and long forms). */
    fun macros(): List<Regex> = listOf(
        R.string.food_protein_short, R.string.food_carbs_short, R.string.food_fat_short, R.string.food_fibre_short,
        R.string.food_protein_g, R.string.food_fibre_g, R.string.food_carbs_g, R.string.food_fat_g,
    ).map(::pattern)
}

/**
 * Tester's checks that "no numbers" means no numbers (docs/diet-plan.md §2.10, §3.1): the under-18 diary shows no
 * kcal and no nutrient amounts on any screen it can reach; Hide calories removes the kcal figures themselves (not
 * only the word "kcal"); Just track shows no target; Hide weight never shows the weight.
 */
abstract class TesterHideNumbersBase {
    @get:Rule val rule = createComposeRule()

    private fun texts(content: @Composable () -> Unit): List<String> {
        rule.setContent { Themed(content) }
        rule.waitForIdle()
        return rule.allTextEveryRoot()
    }

    /** Several screens in one test (setContent runs once per test): each shown in turn, its texts by name. */
    private fun textsEach(screens: List<Pair<String, @Composable () -> Unit>>): Map<String, List<String>> {
        val index = mutableStateOf(0)
        rule.setContent { Themed { key(index.value) { screens[index.value].second() } } }
        val out = linkedMapOf<String, List<String>>()
        screens.forEachIndexed { i, (name, _) ->
            rule.runOnUiThread { index.value = i }
            rule.waitForIdle()
            out[name] = rule.allTextEveryRoot()
        }
        return out
    }

    private val minor: DietUi = DietSamples.ui(DietSettings(setupState = SetupState.DIARY, justTrack = true))
        .copy(profile = DietSamples.profile.copy(birthYear = 2012), safety = null, weightKg = null)

    private fun assertNoNumbers(name: String, content: @Composable () -> Unit) {
        assertTrue(minor.minor)
        val t = texts(content)
        val kcal = t.filter { NumberText.kcal.containsMatchIn(it) }
        val macros = t.filter { s -> NumberText.macros().any { it.containsMatchIn(s) } }
        assertTrue(kcal.isEmpty() && macros.isEmpty(), "$name shows numbers to an under-18: kcal $kcal, nutrients $macros")
    }

    private val search = DietSamples.search.copy(recent = listOf(ChoiceRow(DietSamples.dal, false)))

    // --- Under 18: diary without numbers ---

    @Test fun minorLog() = assertNoNumbers("Log") { FoodScreen(minor, object : FoodActions {}) }
    @Test fun minorToday() = assertNoNumbers("Today card") { FoodTodayCard(minor, {}, {}) }
    @Test fun minorPlate() = assertNoNumbers("Plate sheet") { PlateSheet(plate, MealSlot.LUNCH, minor.showKcal, {}, {}, {}, {}) }

    /** Search rows always print the per-portion protein ("P 9 G"); only kcal follows showKcal. */
    // @Ignore("BUG: under-18 search rows show nutrient amounts (P 8 G) in the per-portion line")
    @Test fun minorSearchRows() = assertNoNumbers("Search") { SearchScreen(search, true, 400_000, minor.showKcal, object : SearchActions {}) }

    /** The serving sheet's preview always shows P · C · F · fibre grams; only kcal follows showKcal. */
    // @Ignore("BUG: under-18 serving sheet shows P · C · F · fibre grams in the preview")
    @Test fun minorServingSheet() = assertNoNumbers("Serving sheet") {
        ServingContent(DietSamples.dal, DietSamples.dal.defaultServing(), MealSlot.LUNCH, minor.slots, minor.showKcal, { _, _ -> })
    }

    // --- Hide calories: the figures, not only the word ---

    private val hidden = DietSamples.ui(DietSettings(setupState = SetupState.DONE, hideCalories = true))

    /** Every kcal figure the sample day has: entries, slot totals and the day's total. */
    private fun kcalFigures(ui: DietUi): Set<String> {
        val s = ui.summary
        return (ui.entries.map { it.kcal } + s.bySlot.values.map { it.kcal } + s.totals.kcal + listOfNotNull(ui.targets?.kcal?.toDouble()))
            .map { DietFormat.int(it) }.toSet()
    }

    private fun assertNoFigures(name: String, ui: DietUi, content: @Composable () -> Unit) {
        val figures = kcalFigures(ui)
        val found = texts(content).filter { t -> figures.any { f -> Regex("(?<![\\d,])" + Regex.escape(f) + "(?![\\d,])").containsMatchIn(t) } }
        assertTrue(found.isEmpty(), "$name shows kcal figures $figures with Hide calories on: $found")
    }

    @Test fun hiddenLogHasNoKcalFigures() = assertNoFigures("Log", hidden) { FoodScreen(hidden, object : FoodActions {}) }
    @Test fun hiddenTodayHasNoKcalFigures() = assertNoFigures("Today card", hidden) { FoodTodayCard(hidden, {}, {}) }
    @Test fun hiddenBodyHasNoKcalFigures() = assertNoFigures("Body", hidden) { FoodScreen(hidden, object : FoodActions {}, initialTab = FoodTab.BODY) }
    @Test fun hiddenTargetsHasNoKcalFigures() = assertNoFigures("Targets", hidden) { TargetsScreen(hidden, {}, {}, {}) }

    @Test fun hiddenRecentAndMyFoodsTabs() {
        val customs = listOf(CustomFood(id = 7, name = "Poha mix", basis = "PER_100G", kcal = 360.0, servingLabel = "1 bowl", servingG = 60.0, createdAt = 0, updatedAt = 0))
        val screens = listOf(SearchTab.RECENT, SearchTab.FAVOURITES, SearchTab.MINE).map { tab ->
            val state = SearchUi(tab = tab, recent = listOf(ChoiceRow(DietSamples.dal, false), ChoiceRow(DietSamples.roti, true)), favourites = listOf(ChoiceRow(DietSamples.roti, true)), customs = customs, plates = listOf(plate))
            tab.name to @Composable { SearchScreen(state, true, 400_000, hidden.showKcal, object : SearchActions {}) }
        }
        for ((tab, t) in textsEach(screens)) {
            val found = t.filter { NumberText.kcal.containsMatchIn(it) }
            assertTrue(found.isEmpty(), "$tab shows kcal with Hide calories on: $found")
            assertTrue(t.isNotEmpty())
        }
    }

    @Test fun hiddenPlateSheetAndPlateResult() {
        val sheet = texts { PlateSheet(plate, MealSlot.LUNCH, hidden.showKcal, {}, {}, {}, {}) }.filter { NumberText.kcal.containsMatchIn(it) }
        assertTrue(sheet.isEmpty(), "plate sheet: $sheet")
    }

    @Test fun hiddenSearchResultWithPlate() {
        val state = DietSamples.search.copy(results = listOf(SearchRow.PlateRow(plate)) + DietSamples.search.results)
        val found = texts { SearchScreen(state, true, 400_000, hidden.showKcal, object : SearchActions {}) }.filter { NumberText.kcal.containsMatchIn(it) }
        assertTrue(found.isEmpty(), "$found")
    }

    // --- Just track: totals, never a target ---

    private val tracking = DietSamples.ui(DietSettings(setupState = SetupState.DONE, justTrack = true))
    private val target: String = DietFormat.int(DietSamples.ui().targets!!.kcal!!.toDouble())

    private fun assertNoTarget(name: String, content: @Composable () -> Unit) {
        val t = texts(content)
        val of = NumberText.pattern(R.string.food_of_target)
        val found = t.filter { s -> Regex("(?<![\\d,])" + Regex.escape(target) + "(?![\\d,])").containsMatchIn(s) || of.containsMatchIn(s) }
        assertTrue(found.isEmpty(), "$name shows a target ($target) in Just track: $found")
    }

    @Test fun justTrackLog() = assertNoTarget("Log") { FoodScreen(tracking, object : FoodActions {}) }
    @Test fun justTrackToday() = assertNoTarget("Today card") { FoodTodayCard(tracking, {}, {}) }
    @Test fun justTrackBody() = assertNoTarget("Body") { FoodScreen(tracking, object : FoodActions {}, initialTab = FoodTab.BODY) }
    @Test fun justTrackTargets() = assertNoTarget("Targets") { TargetsScreen(tracking, {}, {}, {}) }

    // --- Hide weight ---

    @Test fun hideWeightNeverShowsTheWeight() {
        val ui = DietSamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true))
        val weight = Regex("(?<![\\d.,])72(?![\\d])")
        val screens = listOf<Pair<String, @Composable () -> Unit>>(
            "Profile" to @Composable { ProfileScreen(ui, true, { _, _ -> }, {}, {}) },
            "Body" to @Composable { FoodScreen(ui, object : FoodActions {}, initialTab = FoodTab.BODY) },
            "Log" to @Composable { FoodScreen(ui, object : FoodActions {}) },
            "Today" to @Composable { FoodTodayCard(ui, {}, {}) },
        )
        for ((name, t) in textsEach(screens)) {
            val found = t.filter { weight.containsMatchIn(it) }
            assertTrue(found.isEmpty(), "$name shows the 72 kg weight with Hide weight on: $found")
            assertTrue(t.isNotEmpty(), name)
        }
    }

    private val plate: PlateWithItems by lazy {
        val day = DietSamples.today.toEpochDay()
        val items = DietSamples.ui().entries.mapIndexed { i, e ->
            PlateItem(
                id = i + 1L, plateId = 1, position = i, foodRef = e.foodRef, name = e.name, nameHi = e.nameHi, unit = e.unit, unitCount = e.unitCount,
                grams = e.grams, kcal100 = e.kcal100, protein100 = e.protein100, carbs100 = e.carbs100, fat100 = e.fat100, fibre100 = e.fibre100,
                kcal = e.kcal, proteinG = e.proteinG, carbsG = e.carbsG, fatG = e.fatG, fibreG = e.fibreG, foodGroup = e.foodGroup,
            )
        }
        check(day > 0)
        PlateWithItems(Plate(1, "Usual lunch", 0, 0), items)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class TesterHideNumbersTest : TesterHideNumbersBase()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class TesterHideNumbersHindiTest : TesterHideNumbersBase()

/**
 * The quick add screen through the real navigation graph: it has no "show kcal" input, so it echoes kcal with Hide
 * calories on and asks an under-18 for kcal.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class TesterQuickAddNumbersTest {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 22)
    private val c = TestDietContainer(context, TestPacks.withFixture(context))
    private val holder = VmHolder(c, DietClock(today = { today }, hour = { 13 }, now = { System.currentTimeMillis() }))

    @After fun tearDown() = runBlocking {
        holder.clear()
        rule.waitForIdle()
        Thread.sleep(200)
        c.packs?.close(PackKind.FOOD_BASE)
        c.db.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    private fun open(route: String) {
        var nav: NavHostController? = null
        rule.setContent { DietHarness(holder.vm, onNav = { nav = it }) }
        awaitTrue { holder.vm.ui.value.loaded && holder.vm.ui.value.profile != null }
        rule.waitForIdle()
        rule.runOnUiThread { assertNotNull(nav).navigate(route) }
        rule.waitForIdle()
    }

    // @Ignore("BUG: editing a quick add with Hide calories on shows its kcal in the field (QuickAddScreen has no showKcal)")
    @Test fun hideCaloriesQuickAddEditShowsNoKcal() {
        c.reset()
        c.adult(today)
        runBlocking { c.settings.update { it.copy(hideCalories = true) } }
        val id = runBlocking { c.repo.quickAdd("Canteen thali", Nutrients(653.0, 18.0), MealSlot.LUNCH, today.toEpochDay()) }
        open(DietRoutes.quick(id))
        awaitTrue { rule.allTextEveryRoot().any { it.contains("Canteen thali") } }
        val found = rule.allTextEveryRoot().filter { it.contains("653") }
        assertTrue(found.isEmpty(), "the saved kcal shows with Hide calories on: $found")
    }

    // @Ignore("BUG: quick add asks an under-18 for kcal (\"Energy (kcal)\" is required) in the diary without numbers")
    @Test fun underEighteenQuickAddAsksForNoKcal() {
        c.reset(SetupState.DIARY)
        runBlocking {
            c.settings.update { it.copy(justTrack = true) }
            c.repo.saveProfile(DietProfile(birthYear = today.year - 14))
        }
        open(DietRoutes.quick())
        awaitTrue { rule.allTextEveryRoot().any { it.contains(context.getString(R.string.food_quick_add)) } }
        val found = rule.allTextEveryRoot().filter { NumberText.kcal.containsMatchIn(it) }
        assertTrue(found.isEmpty(), "quick add shows kcal to an under-18: $found")
    }

    @Test fun hideCaloriesNewQuickAddIsReachable() {
        c.reset()
        c.adult(today)
        runBlocking { c.settings.update { it.copy(hideCalories = true) } }
        open(DietRoutes.quick())
        awaitTrue { rule.allTextEveryRoot().any { it.contains(context.getString(R.string.food_quick_add)) } }
    }
}
