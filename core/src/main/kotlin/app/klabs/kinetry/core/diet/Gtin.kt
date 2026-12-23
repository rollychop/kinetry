package app.klabs.kinetry.core.diet

/**
 * Retail barcode numbers (GTIN-8, UPC-A / GTIN-12, EAN-13 / GTIN-13, GTIN-14) for the barcode scan and the
 * "Type the number" fallback (docs/diet-plan.md §2.6, §9.5). Pure: no camera, no database.
 *
 * Open Food Facts stores a product under the number as printed, so one product can be filed as `012345678905`
 * (UPC-A) or `0012345678905` (EAN-13 of the same item). [candidates] lists every spelling of one number, and a
 * lookup asks for all of them at once.
 */
object Gtin {
    /** The lengths a retail barcode number can have. */
    val LENGTHS = setOf(8, 12, 13, 14)

    /** Digits only: spaces and dashes typed or printed between groups are dropped; anything else is kept (and fails [isValid]). */
    fun clean(typed: String): String = typed.filterNot { it == ' ' || it == '-' || it == '\u00A0' }

    /** True when [code] is 8, 12, 13 or 14 digits and its last digit is the GS1 check digit of the others. */
    fun isValid(code: String): Boolean {
        if (code.length !in LENGTHS || !code.all { it in '0'..'9' }) return false
        return checkDigit(code.dropLast(1)) == code.last() - '0'
    }

    /**
     * True when [code] is a UPC-E number as printed under a zero-suppressed bar code: 8 digits, number system 0 or
     * 1, and a check digit that is its UPC-A's. An 8-digit number that is also a valid GTIN-8 is taken as the
     * GTIN-8 (its own check digit says so), so one number never stands for two products.
     */
    fun isUpcE(code: String): Boolean = !isValid(code) && upcEToUpcA(code)?.let { isValid(it) } == true

    /** A number that can be looked up and saved: a valid GTIN ([isValid]) or a UPC-E as printed ([isUpcE]). */
    fun accepts(code: String): Boolean = isValid(code) || isUpcE(code)

    /** Why a typed number can't be looked up, or null when it can. */
    fun problem(typed: String): Problem? {
        val code = clean(typed)
        return when {
            code.isEmpty() -> Problem.EMPTY
            !code.all { it in '0'..'9' } -> Problem.NOT_DIGITS
            code.length !in LENGTHS -> Problem.LENGTH
            !accepts(code) -> Problem.CHECK_DIGIT
            else -> null
        }
    }

    enum class Problem { EMPTY, NOT_DIGITS, LENGTH, CHECK_DIGIT }

    /**
     * The GS1 check digit for [body] (the number without its last digit): weights 3, 1, 3, … from the right,
     * then the amount that brings the sum up to a multiple of 10.
     */
    fun checkDigit(body: String): Int {
        require(body.all { it in '0'..'9' }) { "digits only" }
        var sum = 0
        for ((i, ch) in body.reversed().withIndex()) sum += (ch - '0') * if (i % 2 == 0) 3 else 1
        return (10 - sum % 10) % 10
    }

    /** [code] left-padded with zeros to 14 digits (the GTIN-14 form every length maps to). */
    fun gtin14(code: String): String = code.padStart(14, '0')

    /**
     * Every way [code] can be written: the same number padded or unpadded to 8, 12, 13 and 14 digits, where the
     * dropped digits are zeros. `012345678905` gives `012345678905`, `0012345678905` and `00012345678905`.
     * A UPC-E as printed (`04252614`) also gives its UPC-A's spellings, and a UPC-A that can be zero-suppressed
     * also gives its UPC-E. Empty for a number that can't be looked up.
     */
    fun candidates(code: String): List<String> {
        val c = clean(code)
        val out = LinkedHashSet<String>()
        if (isValid(c)) out += spellings(c)
        // A UPC-E as printed is looked up as its UPC-A too; a UPC-A that can be zero-suppressed, as its UPC-E too
        // (Open Food Facts and the user's own foods may hold either text).
        if (isUpcE(c)) {
            out += c
            out += spellings(upcEToUpcA(c)!!)
        }
        for (s in out.toList()) {
            if (s.length >= 12) upcAToUpcE(s.takeLast(12).takeIf { s.dropLast(12).all { it == '0' } } ?: continue)?.takeIf { isUpcE(it) }?.let { out += it }
        }
        return out.toList()
    }

    /** [c] (a valid GTIN) padded or unpadded to 8, 12, 13 and 14 digits, where the dropped digits are zeros. */
    private fun spellings(c: String): List<String> {
        val full = gtin14(c)
        val out = LinkedHashSet<String>()
        out += c
        for (len in listOf(13, 12, 14, 8)) {
            val drop = 14 - len
            if (full.take(drop).all { it == '0' }) out += full.takeLast(len)
        }
        return out.toList()
    }

    /**
     * The UPC-E (zero-suppressed, 8 digits) form of the UPC-A number [upcA], or null when it can't be suppressed
     * (number system other than 0 or 1, or not enough zeros in the right places). The inverse of [upcEToUpcA].
     */
    fun upcAToUpcE(upcA: String): String? {
        if (upcA.length != 12 || !upcA.all { it in '0'..'9' }) return null
        val ns = upcA[0]
        if (ns != '0' && ns != '1') return null
        val m = upcA.substring(1, 6)
        val p = upcA.substring(6, 11)
        val tries = listOf(
            "${m[0]}${m[1]}${p[2]}${p[3]}${p[4]}${m[2]}",
            "${m[0]}${m[1]}${m[2]}${p[3]}${p[4]}3",
            "${m[0]}${m[1]}${m[2]}${m[3]}${p[4]}4",
            "${m[0]}${m[1]}${m[2]}${m[3]}${m[4]}${p[4]}",
        )
        return tries.map { "$ns$it${upcA[11]}" }.firstOrNull { upcEToUpcA(it) == upcA }
    }

    /**
     * The UPC-A number for a UPC-E (zero-suppressed) code of 8 digits: number system, six digits, check digit.
     * Null when [upcE] isn't a UPC-E code (number system other than 0 or 1, or not 8 digits).
     */
    fun upcEToUpcA(upcE: String): String? {
        if (upcE.length != 8 || !upcE.all { it in '0'..'9' }) return null
        val ns = upcE[0]
        if (ns != '0' && ns != '1') return null
        val d = upcE.substring(1, 7)
        val check = upcE[7]
        val body = when (d[5]) {
            '0', '1', '2' -> "${d[0]}${d[1]}${d[5]}0000${d[2]}${d[3]}${d[4]}"
            '3' -> "${d[0]}${d[1]}${d[2]}00000${d[3]}${d[4]}"
            '4' -> "${d[0]}${d[1]}${d[2]}${d[3]}00000${d[4]}"
            else -> "${d[0]}${d[1]}${d[2]}${d[3]}${d[4]}0000${d[5]}"
        }
        return "$ns$body$check"
    }
}
