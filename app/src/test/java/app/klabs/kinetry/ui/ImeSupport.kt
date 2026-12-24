package app.klabs.kinetry.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.io.FileOutputStream

/**
 * A software keyboard for Robolectric, which has none: the window insets a phone sends when the keyboard is up
 * (status bar 24dp, gesture bar 24dp, keyboard 320dp counted from the screen's bottom, its gesture bar included),
 * dispatched to every Compose view of every window (the app's and a bottom sheet's own), as the system does.
 */
object Ime {
    const val STATUS_DP = 24
    const val NAV_DP = 24
    const val KEYBOARD_DP = 320

    /** The Compose views of all windows (Robolectric registers each window with WindowManagerGlobal). */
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

    private fun insets(density: Float, keyboard: Boolean): WindowInsetsCompat {
        fun px(dp: Int) = (dp * density).toInt()
        return WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, px(STATUS_DP), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, px(NAV_DP)))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, if (keyboard) px(KEYBOARD_DP) else 0))
            .setVisible(WindowInsetsCompat.Type.ime(), keyboard)
            .build()
    }

    /** Sends the keyboard's insets (or, with [keyboard] false, only the bars) to every Compose view. */
    fun dispatch(rule: ComposeContentTestRule, keyboard: Boolean = true) {
        rule.runOnUiThread {
            val views = composeViews()
            check(views.isNotEmpty()) { "no Compose view to send insets to" }
            views.forEach { v -> ViewCompat.dispatchApplyWindowInsets(v, insets(v.resources.displayMetrics.density, keyboard)) }
        }
    }

    /** The keyboard's height in px at [density]. */
    fun keyboardPx(density: Float): Float = KEYBOARD_DP * density

    /**
     * Draws a stand-in keyboard over the bottom [KEYBOARD_DP] of a saved screenshot (Robolectric draws none), so a
     * picture shows what a phone would: the plate with a few key rows, and "KEYBOARD" on it.
     */
    fun paintKeyboard(png: String, density: Float, keyboardDp: Int = KEYBOARD_DP) {
        val f = File(png)
        val src = BitmapFactory.decodeFile(f.path) ?: return
        val img = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(img)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val h = keyboardDp * density
        val top = img.height - h
        paint.color = 0xFFE3E5E8.toInt()
        canvas.drawRect(0f, top, img.width.toFloat(), img.height.toFloat(), paint)
        paint.color = 0xFFC4C7CC.toInt()
        paint.strokeWidth = density
        canvas.drawLine(0f, top, img.width.toFloat(), top, paint)
        val rowH = 44 * density
        val gap = 8 * density
        listOf(10, 9, 9, 5).forEachIndexed { r, n ->
            val y = top + gap * 2 + r * (rowH + gap)
            val w = (img.width - gap * (n + 1)) / n
            paint.color = 0xFFFFFFFF.toInt()
            for (i in 0 until n) {
                val x = gap + i * (w + gap)
                canvas.drawRoundRect(RectF(x, y, x + w, y + rowH), 6 * density, 6 * density, paint)
            }
        }
        paint.color = 0xFF5F6368.toInt()
        paint.textSize = 12 * density
        paint.isFakeBoldText = true
        val label = "KEYBOARD (${KEYBOARD_DP}dp)"
        canvas.drawText(label, (img.width - paint.measureText(label)) / 2, img.height - 14 * density, paint)
        FileOutputStream(f).use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Gives the node focus, as a tap would. */
fun SemanticsNodeInteraction.focus(): SemanticsNodeInteraction = apply { performSemanticsAction(SemanticsActions.RequestFocus) }

/** The root (window) a node is drawn in. */
fun SemanticsNode.rootNode(): SemanticsNode {
    var n = this
    while (true) n = n.parent ?: return n
}

/** The focused node of any window, and its bounds in that window. */
fun ComposeContentTestRule.focusedBounds(): Pair<SemanticsNode, Rect> {
    val n = onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().single()
    return n to n.boundsInWindow
}
