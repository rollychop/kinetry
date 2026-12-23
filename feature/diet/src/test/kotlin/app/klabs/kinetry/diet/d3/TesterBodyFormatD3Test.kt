package app.klabs.kinetry.diet.d3

import app.klabs.kinetry.core.diet.BmiCutoffs
import app.klabs.kinetry.core.diet.BodyComp
import app.klabs.kinetry.diet.ui.oneDecimal
import app.klabs.kinetry.diet.ui.twoDecimals
import org.junit.Ignore
import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals

/**
 * D3 tester: the number on the composition card and the band words next to it must agree. The card rounds BMI to
 * one decimal and waist-to-height to two, but classifies the unrounded value.
 */
class TesterBodyFormatD3Test {
    private fun <T> withLocale(l: Locale, block: () -> T): T {
        val old = Locale.getDefault()
        Locale.setDefault(l)
        try { return block() } finally { Locale.setDefault(old) }
    }

    /** 22.96 shows as "23.0" with "Typical range" while the Asian sheet says 23 is above it (same at 24.96 for WHO). */
    //PROBE @Ignore("BUG: BMI 22.96 shows \"23.0\" labelled Typical under Asian cut-offs (rounded number, unrounded class)")
    @Test fun theShownBmiAndItsRangeWordsAgree() = withLocale(Locale.US) {
        val wrong = mutableListOf<String>()
        for (set in BmiCutoffs.entries) {
            var b = 17.0
            while (b < 32.0) {
                val shown = oneDecimal(b).toDouble()
                if (BodyComp.bmiClass(b, set) != BodyComp.bmiClass(shown, set)) wrong += "$set $b → \"${oneDecimal(b)}\" ${BodyComp.bmiClass(b, set)}"
                b += 0.01
            }
        }
        assertEquals(emptyList(), wrong.take(8))
    }

    /** Waist 87.4 cm at 175 cm: "0.50" beside "Under half your height". */
    //PROBE @Ignore("BUG: WHtR 0.4994 shows \"0.50\" beside the under-half words (rounded number, unrounded band)")
    @Test fun theShownWaistToHeightAndItsWordsAgree() = withLocale(Locale.US) {
        val r = BodyComp.whtr(87.4, 175.0)
        assertEquals(BodyComp.whtrBand(twoDecimals(r).toDouble()), BodyComp.whtrBand(r), "\"${twoDecimals(r)}\" with ${BodyComp.whtrBand(r)}")
    }

    /** Hindi uses the same digits and a dot, so the figures read the same. */
    @Test fun hindiFormatsWithAsciiDigitsAndADot() = withLocale(Locale.forLanguageTag("hi-IN")) {
        assertEquals("22.9", oneDecimal(22.94))
        assertEquals("0.51", twoDecimals(0.512))
    }
}
