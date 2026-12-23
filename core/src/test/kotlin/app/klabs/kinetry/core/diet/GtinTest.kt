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

    @Test fun upcEAsTypedIsAcceptedAndSpelledBothWays() {
        // Code review D4a #7: the number printed under a UPC-E bar code fails the GTIN-8 check but is a real code.
        assertTrue(Gtin.isUpcE("04252614"))
        assertTrue(Gtin.accepts("04252614"))
        assertNull(Gtin.problem("04252614"))
        val c = Gtin.candidates("04252614")
        assertTrue("04252614" in c && "042100005264" in c && "0042100005264" in c, "$c")
        // A scanned UPC-A that can be zero-suppressed is also looked up under its UPC-E text.
        assertTrue("04252614" in Gtin.candidates("042100005264"))
        assertTrue("04252614" in Gtin.candidates("0042100005264"))
        // A wrong digit is still caught, and number systems other than 0 and 1 have no UPC-E.
        assertEquals(Gtin.Problem.CHECK_DIGIT, Gtin.problem("04252615"))
        assertFalse(Gtin.isUpcE("24252614"))
    }

    @Test fun upcAToUpcEIsTheInverseForEveryLastDigit() {
        for (e in listOf("01234505", "01234515", "01234525", "01234535", "01234545", "01234565", "04252614", "11234505")) {
            val body = e.dropLast(1)
            val probe = Gtin.upcEToUpcA(body + "0")!!
            val upcE = body + Gtin.checkDigit(probe.dropLast(1))
            val upcA = Gtin.upcEToUpcA(upcE)!!
            assertEquals(upcE, Gtin.upcAToUpcE(upcA), "UPC-A $upcA")
        }
        assertNull(Gtin.upcAToUpcE("012345678905"), "too few zeros")
        assertNull(Gtin.upcAToUpcE("212000003455"), "number system 2")
    }
}
