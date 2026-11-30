package app.yuliang.core.money

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MoneyTest {

    @Test
    fun l01_exactIntegerCentsWithoutFloatDrift() {
        val a = Money.parseStrict("0.10")
        val b = Money.parseStrict("0.20")
        assertEquals(30L, Money.safeSum(listOf(a, b)))
        assertEquals("0.30", Money.formatYuan(30L))
        assertEquals("¥12.05", Money.formatYuan(1205L, withSymbol = true))
        assertEquals("-¥12.05", Money.formatYuan(-1205L, withSymbol = true))
        assertEquals("+¥12.05", Money.formatYuan(1205L, withSymbol = true, showPlus = true))
    }

    @Test
    fun l01_l02_strictParserRejectsInvalidFormatsAndBounds() {
        val invalidUnsigned = listOf(
            "",
            " ",
            "-1",
            "+1.00",
            "1.234",
            "NaN",
            "Infinity",
            "1e2",
            "1,000.00",
            "90000000.01",
            "99999999999",
        )
        for (input in invalidUnsigned) {
            assertThrows("Expected rejection for '$input'", IllegalArgumentException::class.java) {
                Money.parseStrict(input, signed = false)
            }
        }
        assertEquals(Money.MAX_MINOR, Money.parseStrict("90000000.00"))
        assertEquals(-Money.MAX_MINOR, Money.parseStrict("-90000000.00", signed = true))
    }

    @Test
    fun flexibleParserSupportsBillStringsWithoutSilentRounding() {
        assertEquals(123456L, Money.parseFlexible("¥1,234.56"))
        assertEquals(5200L, Money.parseFlexible(" ￥ 52.00 "))
        assertEquals(-854L, Money.parseFlexible("-¥8.54"))
        assertEquals(500L, Money.parseFlexible("5"))
        assertNull(Money.parseFlexible("12.345"))
        assertNull(Money.parseFlexible("1,23.45"))
        assertNull(Money.parseFlexible("abc"))
        assertNull(Money.parseFlexible(""))
    }

    @Test
    fun safeSumDetectsLongOverflow() {
        assertThrows(IllegalArgumentException::class.java) {
            Money.safeSum(listOf(Long.MAX_VALUE, 1L))
        }
    }

    @Test
    fun l02_requirePositiveMinorRejectsZeroNegativeAndOverMax() {
        Money.requirePositiveMinor(1L)
        Money.requirePositiveMinor(Money.MAX_MINOR)
        for (invalid in listOf(0L, -1L, -100L, Money.MAX_MINOR + 1L)) {
            assertThrows("Expected rejection for $invalid", IllegalArgumentException::class.java) {
                Money.requirePositiveMinor(invalid)
            }
        }
    }
}
