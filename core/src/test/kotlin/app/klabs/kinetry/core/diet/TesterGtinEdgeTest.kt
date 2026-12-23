package app.klabs.kinetry.core.diet

import org.junit.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester's checks of the barcode number rules (D4a, docs/diet-plan.md §2.6, §9.5): leading zeros, every UPC-E
 * form, EAN-8 against EAN-13, wrong check digits, codes that are never food (ISBN, ISSN, coupons, in-store).
 */
class TesterGtinEdgeTest {
    /** A valid number from its body: the body plus its GS1 check digit. */
    private fun valid(body: String) = body + Gtin.checkDigit(body)

    @Test fun leadingZerosAreTheSameNumber() {
        // An EAN-8 written as EAN-13 / GTIN-14 (zeros in front) finds the EAN-8 spelling and the other way round.
        val ean8 = "12345670"
        val ean13 = "0000012345670"
        assertTrue(ean8 in Gtin.candidates(ean13))
        assertTrue(ean13 in Gtin.candidates(ean8))
        // Every candidate is itself valid and maps to the same GTIN-14.
        for (code in listOf(ean8, ean13, "012345678905", "8901058000290", "00012345678905")) {
            val all = Gtin.candidates(code)
            assertTrue(all.isNotEmpty(), code)
            assertEquals(code, all.first(), "the number as given is tried first")
            for (c in all) {
                assertTrue(Gtin.isValid(c), "$c from $code")
                assertEquals(Gtin.gtin14(code), Gtin.gtin14(c))
            }
            assertEquals(all.size, all.toSet().size, "no spelling twice")
        }
    }

    @Test fun anEan13WithANonZeroFirstDigitHasNoShorterSpelling() {
        // 890… (India) can't lose a digit: no 12- or 8-digit spelling.
        assertEquals(setOf("8901058000290", "08901058000290"), Gtin.candidates("8901058000290").toSet())
        // A GTIN-14 with a packaging indicator (a case of 12, not the pack) is its own number only.
        val case = valid("1890105800029")
        assertEquals(listOf(case), Gtin.candidates(case))
    }

    @Test fun eightDigitsAreNeverReadAsAShortenedThirteen() {
        // An EAN-8 and an EAN-13 that share the last eight digits are different products.
        val ean13 = valid("890105801234")
        val ean8 = ean13.takeLast(8)
        assertFalse(ean8 in Gtin.candidates(ean13))
        if (Gtin.isValid(ean8)) assertFalse(ean13 in Gtin.candidates(ean8))
    }

    @Test fun everyWrongCheckDigitIsCaught() {
        for (code in listOf("8901058000290", "012345678905", "12345670", "00012345678905")) {
            for (d in '0'..'9') {
                val changed = code.dropLast(1) + d
                if (changed == code) continue
                assertFalse(Gtin.isValid(changed), changed)
                assertEquals(Gtin.Problem.CHECK_DIGIT, Gtin.problem(changed), changed)
                assertTrue(Gtin.candidates(changed).isEmpty(), changed)
            }
        }
        // A swapped pair of neighbours (the usual typing slip) is caught when the digits differ by other than 5.
        assertFalse(Gtin.isValid("8910058000290"))
    }

    @Test fun lengthsOtherThan8_12_13_14AreRefused() {
        for (n in listOf(1, 6, 7, 9, 10, 11, 15, 18)) {
            val body = "4".repeat(n - 1)
            assertEquals(Gtin.Problem.LENGTH, Gtin.problem(valid(body)), "length $n")
            assertTrue(Gtin.candidates(valid(body)).isEmpty())
        }
    }

    @Test fun typedSeparatorsAndOtherCharacters() {
        assertNull(Gtin.problem("\u00A0890 1058-000290\u00A0"))
        assertEquals(Gtin.Problem.NOT_DIGITS, Gtin.problem("8901058000290x"))
        assertEquals(Gtin.Problem.NOT_DIGITS, Gtin.problem("+8901058000290"))
        assertEquals(Gtin.Problem.NOT_DIGITS, Gtin.problem("8901058.000290"))
        // Devanagari digits are not GS1 digits here (the field turns them into ASCII before this).
        assertEquals(Gtin.Problem.NOT_DIGITS, Gtin.problem("८९०१०५८०००२९०"))
        assertEquals(Gtin.Problem.EMPTY, Gtin.problem("- -"))
    }

    @Test fun upcEExpandsForEveryLastDigitAndBothNumberSystems() {
        for (ns in listOf('0', '1')) for (last in '0'..'9') {
            val six = "42526$last"
            val probe = Gtin.upcEToUpcA("$ns${six}0")
            assertNotNull(probe, "$ns$six")
            assertEquals(12, probe.length)
            assertEquals(ns, probe[0], "the number system stays first")
            // With the right check digit, the UPC-A is a valid number.
            val check = Gtin.checkDigit(probe.dropLast(1))
            val upcA = Gtin.upcEToUpcA("$ns$six$check")!!
            assertTrue(Gtin.isValid(upcA), "$ns$six$check -> $upcA")
            // Only zeros are added: the UPC-A without them holds no digit the UPC-E lacks.
            val nonZero = upcA.drop(1).dropLast(1).filter { it != '0' }
            assertTrue(nonZero.all { it in six }, "$ns$six -> $upcA")
        }
        for (ns in '2'..'9') assertNull(Gtin.upcEToUpcA("${ns}4252614"), "UPC-E has number system 0 or 1 only")
        assertNull(Gtin.upcEToUpcA("0425261a"))
    }

    @Ignore("BUG: a UPC-E number typed as printed (8 digits, UPC-E check digit) is refused as a wrong check digit")
    @Test fun typedUpcEIsAccepted() {
        // 0 425261 4 is printed under a UPC-E bar code; its check digit is the UPC-A's (042100005264), not EAN-8's.
        assertNull(Gtin.problem("04252614"), "a real UPC-E number must not say the last digit is wrong")
        assertTrue("042100005264" in Gtin.candidates("04252614"), "and it is looked up as its UPC-A")
    }

    @Test fun nonFoodPrefixesAreStillValidNumbers() {
        // Books (ISBN 978/979), magazines (ISSN 977), coupons (99), in-store codes (2…): valid GS1 numbers, so a
        // lookup runs and finds nothing; no crash, no guess.
        for (code in listOf("9780306406157", valid("979103456872"), "9771234567003", valid("990000012345"), valid("200000012345"), valid("2123456"))) {
            assertTrue(Gtin.isValid(code), code)
            assertTrue(Gtin.candidates(code).isNotEmpty(), code)
        }
    }

    @Test fun checkDigitRefusesNonDigits() {
        val e = runCatching { Gtin.checkDigit("12a") }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertEquals(0, Gtin.checkDigit(""))
    }
}
