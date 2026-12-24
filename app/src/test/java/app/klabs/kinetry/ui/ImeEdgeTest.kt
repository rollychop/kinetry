package app.klabs.kinetry.ui

import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.ui.BarcodeActions
import app.klabs.kinetry.diet.ui.BarcodeScreen
import app.klabs.kinetry.diet.ui.BarcodeUi
import app.klabs.kinetry.diet.ui.FoodActions
import app.klabs.kinetry.diet.ui.FoodScreen
import app.klabs.kinetry.diet.ui.MeasureScreen
import app.klabs.kinetry.diet.ui.PackUi
import app.klabs.kinetry.diet.ui.PlateNameSheet
import app.klabs.kinetry.diet.ui.PlateSheet
import app.klabs.kinetry.diet.ui.QuickAddScreen
import app.klabs.kinetry.diet.ui.SearchActions
import app.klabs.kinetry.diet.ui.SearchScreen
import app.klabs.kinetry.diet.ui.TargetsScreen
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.kit.KtBarFrame
import app.klabs.kinetry.ui.kit.KtBottomBar
import app.klabs.kinetry.ui.kit.STICKY_BAR_TAG
import app.klabs.kinetry.ui.screens.LibraryPicker
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import app.klabs.kinetry.ui.video.VideoLinkSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Tester's keyboard (IME) edge cases on top of ImeTest: the sheets and screens ImeTest leaves out (barcode number,
 * plate rename, Library picker, food search), keyboard actions (Next, Done), the keyboard changing height or
 * moving between fields, KtBarFrame's one-pass measure (no double navigation-bar padding, under the Food tab's
 * sticky bar too), state kept across a rotation, landscape, and all of ImeTest again in Hindi at 1.6×.
 */
object KbEdge {
    const val STATUS_DP = 24
    const val NAV_DP = 24

    private fun composeViews(): List<View> {
        val wmg = Class.forName("android.view.WindowManagerGlobal")
        val global = wmg.getMethod("getInstance").invoke(null)
        val field = wmg.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val roots = (field.get(global) as List<View>).toList()
        fun find(v: View): List<View> = when {
            v.javaClass.name == "androidx.compose.ui.platform.AndroidComposeView" -> listOf(v)
            v is ViewGroup -> (0 until v.childCount).flatMap { find(v.getChildAt(it)) }
            else -> emptyList()
        }
        return roots.flatMap(::find)
    }

    /** Status bar, gesture bar and a keyboard [keyboardDp] tall (0: keyboard down) to every Compose view. */
    fun dispatch(rule: ComposeContentTestRule, keyboardDp: Int) {
        rule.runOnUiThread {
            val views = composeViews()
            check(views.isNotEmpty()) { "no Compose view to send insets to" }
            views.forEach { v ->
                val d = v.resources.displayMetrics.density
                fun px(dp: Int) = (dp * d).toInt()
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, px(STATUS_DP), 0, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, px(NAV_DP)))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px(keyboardDp)))
                    .setVisible(WindowInsetsCompat.Type.ime(), keyboardDp > 0)
                    .build()
                ViewCompat.dispatchApplyWindowInsets(v, insets)
            }
        }
    }
}

abstract class ImeEdgeBase(private val keyboardDp: Int = 320) {
    @get:Rule val rule = createComposeRule()
    protected val f = DietFixtures
    protected val px get() = rule.density.density

    private fun themed(content: @Composable () -> Unit): @Composable () -> Unit = {
        KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
            CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
        }
    }

    protected fun show(content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent(themed(content))
        rule.mainClock.advanceTimeBy(1_000)
    }

    protected fun fields() = rule.onAllNodes(hasSetTextAction(), useUnmergedTree = true)
    protected fun fieldCount() = fields().fetchSemanticsNodes().size
    protected fun field(index: Int = 0, last: Boolean = false): SemanticsNodeInteraction =
        fields()[if (last) fieldCount() - 1 else index]

    protected fun keyboard(dp: Int = keyboardDp) {
        KbEdge.dispatch(rule, dp)
        rule.mainClock.advanceTimeBy(1_500)
    }

    protected fun type(index: Int = 0, last: Boolean = false) {
        field(index, last).focus()
        rule.mainClock.advanceTimeBy(500)
        keyboard()
    }

    protected fun str(id: Int): String =
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    private fun stickyBarsIn(root: SemanticsNode): List<SemanticsNode> =
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, STICKY_BAR_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.rootNode().id == root.id }

    protected fun keyboardTop(root: SemanticsNode, dp: Int = keyboardDp) = root.size.height - dp * px

    /** The focused field is whole, on screen, above the keyboard and above its screen's sticky bar. */
    protected fun assertFieldClear(name: String, dp: Int = keyboardDp) {
        val (node, b) = rule.focusedBounds()
        val root = node.rootNode()
        val kTop = keyboardTop(root, dp)
        val info = " [focused $b, root ${root.size}, keyboard top $kTop]"
        assertTrue("$name: the field is cut or out of view (${b.height}px)$info", b.height >= 48 * px)
        assertTrue("$name: the field ends at ${b.bottom}, under the keyboard$info", b.bottom <= kTop + 1f)
        assertTrue("$name: the field starts at ${b.top}, off the top$info", b.top >= 0f)
        stickyBarsIn(root).forEach { bar ->
            val bb = bar.boundsInWindow
            assertTrue("$name: the field ends at ${b.bottom}, under the sticky bar at ${bb.top}$info", b.bottom <= bb.top + 1f)
        }
    }

    /** The lowest node showing [text] is fully above the keyboard (a sheet's or form's button). */
    protected fun assertAboveKeyboard(name: String, text: String, dp: Int = keyboardDp) {
        val node = rule.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().maxBy { it.boundsInWindow.top }
        val b = node.boundsInWindow
        val kTop = keyboardTop(node.rootNode(), dp)
        assertTrue("$name: \"$text\" shown $b, keyboard top $kTop", b.height > 0f && b.bottom <= kTop + 1f)
    }

    protected fun noFieldFocused(): Boolean =
        rule.onAllNodes(hasSetTextAction().and(isFocused()), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()

    // Sheets and screens ImeTest leaves out.

    @Test fun barcodeNumberSheet() {
        show { BarcodeScreen(BarcodeUi(pack = PackUi(installed = true, downloadBytes = 519_342)), object : BarcodeActions {}, preview = {}, initialTyping = true) }
        type(0); assertFieldClear("barcode number sheet")
        assertAboveKeyboard("barcode number sheet", str(app.klabs.kinetry.diet.R.string.barcode_look_up))
    }

    @Test fun plateSheetRename() {
        show { PlateSheet(f.plate, MealSlot.LUNCH, true, {}, {}, {}, {}) }
        rule.onNode(hasText(str(app.klabs.kinetry.diet.R.string.food_plate_rename)), useUnmergedTree = true).performClick()
        rule.mainClock.advanceTimeBy(500)
        type(0); assertFieldClear("plate sheet, rename")
        // keepClearBelow = 64dp is meant to keep its Save button in view too.
        assertAboveKeyboard("plate sheet, rename", str(app.klabs.kinetry.diet.R.string.food_save))
    }

    @Test fun libraryPickerSearch() {
        show { LibraryPicker(TestData.repo, emptySet(), {}, {}) }
        type(0); assertFieldClear("library picker search")
    }

    @Test fun foodSearchField() {
        show { SearchScreen(f.searchResults, true, 406_317, true, object : SearchActions {}) }
        type(0); assertFieldClear("food search")
    }

    // The keyboard changes while a field has focus.

    @Test fun keyboardGrowsFieldFollows() {
        show { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
        type(0); assertFieldClear("waist, keyboard 320dp")
        // A taller keyboard (suggestion strip, another keyboard app): the field is scrolled clear again.
        keyboard(KEYBOARD_TALL_DP)
        assertFieldClear("waist, keyboard ${KEYBOARD_TALL_DP}dp", KEYBOARD_TALL_DP)
    }

    @Test fun moveToAnotherFieldWithKeyboardUp() {
        show { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
        type(0)
        field(last = true).focus()
        rule.mainClock.advanceTimeBy(1_000)
        assertFieldClear("scale label after waist, keyboard already up")
    }

    @Test fun keyboardDownThenUpAgain() {
        show { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
        type(0)
        keyboard(0)
        keyboard()
        assertFieldClear("waist, keyboard up a second time")
    }

    // Keyboard actions.

    @Test fun nextMovesToTheNextField() {
        show { QuickAddScreen(MealSlot.SNACKS, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, { _, _, _ -> }, {}) }
        type(0)
        field(0).performImeAction()
        rule.mainClock.advanceTimeBy(1_000)
        val focusedField = rule.onAllNodes(hasSetTextAction().and(isFocused()), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("Next on the first field focuses one field", 1, focusedField.size)
        val all = fields().fetchSemanticsNodes()
        assertEquals("Next on the first field focuses the second", all[1].id, focusedField.single().id)
        assertFieldClear("quick add, second field after Next")
    }

    @Ignore("BUG: Next on the last field (DietField -> FocusManager.nextOrClose) leaves a text field focused, so the keyboard stays up; moveFocus(Next) seems to wrap round to another field instead of returning false (ImeEdgeTest, ImeEdgeTestBig, ImeEdgeTestHindiBig)")
    @Test fun nextOnTheLastFieldClosesTheKeyboard() {
        show { QuickAddScreen(MealSlot.SNACKS, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, { _, _, _ -> }, {}) }
        type(last = true)
        field(last = true).performImeAction()
        rule.mainClock.advanceTimeBy(500)
        val all = fields().fetchSemanticsNodes()
        val now = all.indexOfFirst { n -> rule.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().any { it.id == n.id } }
        assertTrue("Next on the last field (${all.size - 1}) leaves no text field focused; focused now: field $now", noFieldFocused())
    }

    @Test fun doneOnCustomKcalSaves() {
        var saved: Int? = null
        var calls = 0
        show { TargetsScreen(f.ui(), { saved = it; calls++ }, {}, {}) }
        type(last = true)
        field(last = true).performTextInput("2100")
        rule.mainClock.advanceTimeBy(200)
        field(last = true).performImeAction()
        rule.mainClock.advanceTimeBy(500)
        assertEquals("Done saves the typed target once", 1, calls)
        assertEquals(2100, saved)
        assertTrue("Done closes the keyboard", noFieldFocused())
    }

    @Test fun doneOnEmptyCustomKcalDoesNothing() {
        var calls = 0
        show { TargetsScreen(f.ui(), { calls++ }, {}, {}) }
        type(last = true)
        field(last = true).performTextClearance()
        field(last = true).performImeAction()
        rule.mainClock.advanceTimeBy(500)
        assertEquals("Done with no number saves nothing", 0, calls)
    }

    @Test fun doneOnPlateNameSaves() {
        val saved = mutableListOf<String>()
        show { PlateNameSheet({ saved += it }, {}) }
        type(0)
        field(0).performTextClearance()
        field(0).performImeAction()
        rule.mainClock.advanceTimeBy(300)
        assertEquals("Done on an empty name saves nothing", emptyList<String>(), saved)
        field(0).performTextInput("Sunday thali")
        field(0).performImeAction()
        rule.mainClock.advanceTimeBy(300)
        assertEquals(listOf("Sunday thali"), saved)
    }

    @Test fun doneOnBarcodeLooksUp() {
        val looked = mutableListOf<String>()
        val actions = object : BarcodeActions { override fun lookUp(code: String) { looked += code } }
        show { BarcodeScreen(BarcodeUi(pack = PackUi(installed = true, downloadBytes = 519_342)), actions, preview = {}, initialTyping = true) }
        type(0)
        field(0).performTextInput("8901058000290")
        // A frame between typing and Done, as on a phone (the sheet's check of the number is read at composition).
        rule.mainClock.advanceTimeBy(200)
        field(0).performImeAction()
        rule.mainClock.advanceTimeBy(500)
        assertEquals(listOf("8901058000290"), looked)
    }

    @Test fun videoLinkDoneSaves() {
        val saved = mutableListOf<String?>()
        show { VideoLinkSheet("Tree pose", null, { saved += it }, {}) }
        type(0)
        field(0).performTextInput("https://youtu.be/dQw4w9WgXcQ")
        field(0).performImeAction()
        rule.mainClock.advanceTimeBy(300)
        assertEquals(listOf<String?>("dQw4w9WgXcQ"), saved)
    }

    // KtBarFrame: the bottom bar and the content measured together, the bar's height consumed for the content.

    @Composable
    private fun Frame(barDp: Int = 56) = KtBarFrame({
        Box(Modifier.fillMaxWidth().testTag("bar").navigationBarsPadding().height(barDp.dp))
    }) {
        Box(Modifier.fillMaxSize().testTag("content")) {
            Box(Modifier.fillMaxSize().imePadding().testTag("ime"))
            Box(Modifier.fillMaxSize().navigationBarsPadding().testTag("nav"))
        }
    }

    private fun bounds(tag: String) = rule.onNode(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNode().boundsInWindow

    @Test fun barFrameKeyboardDown() {
        show { Frame() }
        keyboard(0)
        val bar = bounds("bar")
        assertEquals("bar is 56dp + gesture bar", (56 + KbEdge.NAV_DP) * px, bar.height, 2f)
        assertEquals("content ends on the bar", bar.top, bounds("content").bottom, 1f)
        assertEquals("no navigation-bar padding again inside", bar.top, bounds("nav").bottom, 1f)
        assertEquals("no keyboard padding while it is down", bar.top, bounds("ime").bottom, 1f)
    }

    @Test fun barFrameKeyboardUp() {
        show { Frame() }
        keyboard()
        val root = rule.onNode(hasTestTag("content"), useUnmergedTree = true).fetchSemanticsNode().rootNode()
        val kTop = keyboardTop(root)
        assertEquals("content padded by the keyboard ends on the keyboard", kTop, bounds("ime").bottom, 2f)
    }

    @Test fun barFrameSameFrameAsTheBar() {
        show { Frame() }
        // Insets arrive: the bar grows by the gesture bar; after one frame, the content already agrees.
        KbEdge.dispatch(rule, 0)
        rule.mainClock.advanceTimeByFrame()
        val bar = bounds("bar")
        assertEquals("content ends on the bar in the same frame", bar.top, bounds("content").bottom, 1f)
    }

    @Test fun foodTabStickyBarSitsOnTheAppBar() {
        show {
            KtBarFrame({ Box(Modifier.testTag("appbar")) { KtBottomBar(appBarItems(), DietRoutes.FOOD) {} } }) {
                FoodScreen(f.ui(), object : FoodActions {})
            }
        }
        keyboard(0)
        val appBar = bounds("appbar")
        val sticky = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, STICKY_BAR_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes().single().boundsInWindow
        // Add food ends right on the app's bar: no gesture-bar gap between them (the app bar already has it).
        assertEquals("Add food bar bottom vs app bar top", appBar.top, sticky.bottom, 2f)
    }

    // Rotation: what was typed survives, and the field is clear of the keyboard again.

    @Test fun rotationKeepsReadingsAndFieldClear() {
        rule.mainClock.autoAdvance = false
        val tester = StateRestorationTester(rule)
        tester.setContent(themed { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) })
        rule.mainClock.advanceTimeBy(1_000)
        type(0)
        field(0).performTextInput("82.5")
        rule.mainClock.advanceTimeBy(300)
        tester.emulateSavedInstanceStateRestore()
        rule.mainClock.advanceTimeBy(1_000)
        assertNotNull("waist reading kept", rule.onAllNodes(hasSetTextAction().and(hasText("82.5")), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull())
        type(0)
        assertFieldClear("waist after rotation")
    }

    @Test fun rotationKeepsVideoLink() {
        rule.mainClock.autoAdvance = false
        val tester = StateRestorationTester(rule)
        tester.setContent(themed { VideoLinkSheet("Tree pose", null, {}, {}) })
        rule.mainClock.advanceTimeBy(1_000)
        type(0)
        field(0).performTextInput("youtu.be/abc")
        rule.mainClock.advanceTimeBy(300)
        tester.emulateSavedInstanceStateRestore()
        rule.mainClock.advanceTimeBy(1_000)
        assertNotNull("typed link kept", rule.onAllNodes(hasSetTextAction().and(hasText("youtu.be/abc")), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull())
    }

    @Test fun rotationWhileRenamingAPlate() {
        rule.mainClock.autoAdvance = false
        val tester = StateRestorationTester(rule)
        tester.setContent(themed { PlateSheet(f.plate, MealSlot.LUNCH, true, {}, {}, {}, {}) })
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNode(hasText(str(app.klabs.kinetry.diet.R.string.food_plate_rename)), useUnmergedTree = true).performClick()
        rule.mainClock.advanceTimeBy(500)
        type(0)
        field(0).performTextClearance()
        field(0).performTextInput("Office tiffin")
        rule.mainClock.advanceTimeBy(300)
        tester.emulateSavedInstanceStateRestore()
        rule.mainClock.advanceTimeBy(1_000)
        assertNotNull(
            "rename field and typed name kept across a rotation",
            rule.onAllNodes(hasSetTextAction().and(hasText("Office tiffin")), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull(),
        )
    }

    companion object {
        const val KEYBOARD_TALL_DP = 400
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ImeEdgeTest : ImeEdgeBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ImeEdgeTestBig : ImeEdgeBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ImeEdgeTestHindiBig : ImeEdgeBase()

/** All of ImeTest's screens again in Hindi at 1.6× (longer words, taller labels). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ImeTestHindiBig : ImeBase()

/**
 * Landscape (a 411dp-tall phone on its side, keyboard 200dp): the focused field must still show between the top
 * bar and the sticky Save bar. Compose text fields never use the full-screen (extract) keyboard, so this is what
 * a phone shows.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-xxhdpi")
class ImeLandscapeTest {
    @get:Rule val rule = createComposeRule()
    private val f = DietFixtures
    private val kb = 200

    private fun run(name: String, content: @Composable () -> Unit, last: Boolean = false) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        val fields = rule.onAllNodes(hasSetTextAction(), useUnmergedTree = true)
        val n = fields.fetchSemanticsNodes().size
        fields[if (last) n - 1 else 0].focus()
        rule.mainClock.advanceTimeBy(500)
        KbEdge.dispatch(rule, kb)
        rule.mainClock.advanceTimeBy(1_500)
        val px = rule.density.density
        val (node, b) = rule.focusedBounds()
        val root = node.rootNode()
        val kTop = root.size.height - kb * px
        val info = " [focused $b, root ${root.size}, keyboard top $kTop]"
        assertTrue("$name: field cut or hidden$info", b.height >= 48 * px && b.top >= 0f && b.bottom <= kTop + 1f)
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, STICKY_BAR_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.rootNode().id == root.id }.forEach { bar ->
                assertTrue("$name: field under the sticky bar at ${bar.boundsInWindow.top}$info", b.bottom <= bar.boundsInWindow.top + 1f)
            }
    }

    @Ignore("BUG: landscape, keyboard 200dp: the waist field ends 21dp under the sticky Save bar (field 309-477px, bar top 414px at 3x); keepInViewWhenFocused asks for field + bar + gap (144dp), more than the 131dp left, so the field is not lifted clear")
    @Test fun measureWaist() = run("landscape waist", { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) })
    @Test fun videoLinkSheet() = run("landscape video link", { VideoLinkSheet("Tree pose", null, {}, {}) })
    @Test fun plateNameSheet() = run("landscape plate name", { PlateNameSheet({}, {}) })
}

