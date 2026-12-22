package app.klabs.kinetry.ui

import androidx.compose.ui.unit.sp
import app.klabs.kinetry.ui.kit.annotationStyleFor
import app.klabs.kinetry.ui.theme.KtTypography
import app.klabs.kinetry.ui.theme.forScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Hindi annotations are set at 13sp at least, theme-wide; English keeps the 12sp annotation size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScriptStyleTest {
    private val a = KtTypography.annotation

    @Test
    fun devanagariAnnotationsGrowTo13sp() {
        val st = a.forScript("घुटना 92°")
        assertEquals(13.sp, st.fontSize)
        assertTrue(st.lineHeight.value >= 19f)
        assertEquals(0f, st.letterSpacing.value, 0f)
        assertEquals(13.sp, annotationStyleFor("सेट 2/4", a).fontSize)
    }

    @Test
    fun latinAnnotationsAndLargerStylesAreUnchanged() {
        assertEquals(a, a.forScript("KNEE 92°"))
        assertEquals(a, annotationStyleFor("SET 2/4", a))
        val body = KtTypography.body
        assertEquals(body, body.forScript("घुटना"))
    }
}
