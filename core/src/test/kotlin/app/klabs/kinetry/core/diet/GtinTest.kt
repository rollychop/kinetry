package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GtinTest {
    @Test fun checkDigits() {
        assertEquals(0, Gtin.checkDigit("890105800029")) // Parle-G style Indian EAN-13 (890 prefix)
        assertEquals(5, Gtin.checkDigit("01234567890"))
        assertEquals(0, Gtin.checkDigit("1234567"))
        assertTrue(Gtin.isValid("8901058000290"))
        assertTrue(Gtin.isValid("012345678905"))
        assertTrue(Gtin.isValid("12345670"))
        assertTrue(Gtin.isValid("00012345678905"))
        assertFalse(Gtin.isValid("8901058000291"))
        assertFalse(Gtin.isValid("890105800029"))
        assertFalse(Gtin.isValid("12345"))
        assertFalse(Gtin.isValid("89010580002a0"))
    }

    @Test fun problems() {
        assertEquals(Gtin.Problem.EMPTY, Gtin.problem("  "))
        assertEquals(Gtin.Problem.NOT_DIGITS, Gtin.problem("8901O58000290"))
        assertEquals(Gtin.Problem.LENGTH, Gtin.problem("123456"))
        assertEquals(Gtin.Problem.CHECK_DIGIT, Gtin.problem("8901058000291"))
        assertNull(Gtin.problem("890 1058 000290"))
        assertNull(Gtin.problem("8901-0580-00290"))
        assertEquals("8901058000290", Gtin.clean(" 890 1058-000290 "))
    }

    @Test fun candidatesCoverEverySpelling() {
        assertEquals(listOf("012345678905", "0012345678905", "00012345678905"), Gtin.candidates("012345678905"))
        assertEquals(listOf("0012345678905", "012345678905", "00012345678905"), Gtin.candidates("0012345678905"))
        assertEquals(listOf("8901058000290", "08901058000290"), Gtin.candidates("8901058000290"))
        assertEquals(setOf("12345670", "0000012345670", "000012345670", "00000012345670"), Gtin.candidates("12345670").toSet())
        assertEquals(emptyList(), Gtin.candidates("8901058000291"))
    }

    @Test fun upcE() {
        // Examples from the GS1 UPC-E rules, one per last-digit case.
        assertEquals("012000003455", Gtin.upcEToUpcA("01234505"))
        assertEquals("012300000455", Gtin.upcEToUpcA("01234535"))
        assertEquals("042100005264", Gtin.upcEToUpcA("04252614"))
        assertNull(Gtin.upcEToUpcA("21234505"))
        assertNull(Gtin.upcEToUpcA("0123450"))
        // The UPC-A from a real UPC-E keeps a valid check digit.
        assertTrue(Gtin.isValid(Gtin.upcEToUpcA("04252614")!!))
    }
}
