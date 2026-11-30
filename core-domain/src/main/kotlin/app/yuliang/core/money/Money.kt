package app.yuliang.core.money

import java.math.BigDecimal

/**
 * 人民币整数分核心运算。
 * 所有持久化与聚合均以 Long 分值为事实，禁止使用 Double/Float 参与账本加减。
 */
object Money {
    const val MAX_MINOR: Long = 9_000_000_000L

    private val STRICT_UNSIGNED = Regex("^\\d+(?:\\.\\d{1,2})?$")
    private val STRICT_SIGNED = Regex("^-?\\d+(?:\\.\\d{1,2})?$")
    private val FLEXIBLE_PATTERN = Regex("^(-?)(\\d{1,3}(?:,\\d{3})*|\\d+)(?:\\.(\\d{1,2}))?$")

    /**
     * 表单与备份严格解析：仅接受最多两位小数的十进制数，拒绝空值、科学计数法、三位小数与超上限金额。
     */
    fun parseStrict(raw: String, signed: Boolean = false): Long {
        val pattern = if (signed) STRICT_SIGNED else STRICT_UNSIGNED
        require(pattern.matches(raw)) { "金额须为最多两位小数的数字" }
        val negative = raw.startsWith('-')
        val unsigned = if (negative) raw.substring(1) else raw
        val parts = unsigned.split('.')
        val whole = parts[0].toLongOrNull() ?: throw IllegalArgumentException("金额超过上限")
        val fraction = if (parts.size == 2) parts[1].padEnd(2, '0').toLong() else 0L
        if (whole > MAX_MINOR / 100L) throw IllegalArgumentException("金额超过上限")
        val minor = whole * 100L + fraction
        if (minor > MAX_MINOR) throw IllegalArgumentException("金额超过上限")
        return if (negative) -minor else minor
    }

    /**
     * 外部账单宽松解析：允许前后空白、人民币符号 ¥/￥ 与标准千分位逗号；
     * 仍拒绝超过两位小数（不静默四舍五入）与超上限金额，非法输入返回 null。
     */
    fun parseFlexible(raw: String): Long? {
        val cleaned = raw
            .trim()
            .replace("¥", "")
            .replace("￥", "")
            .replace(" ", "")
        if (cleaned.isEmpty()) return null
        val match = FLEXIBLE_PATTERN.matchEntire(cleaned) ?: return null
        val negative = match.groupValues[1] == "-"
        val wholeStr = match.groupValues[2].replace(",", "")
        val fracStr = match.groupValues[3]
        return try {
            val bd = BigDecimal(if (fracStr.isEmpty()) wholeStr else "$wholeStr.$fracStr")
            val scaled = bd.movePointRight(2).longValueExact()
            if (scaled > MAX_MINOR) return null
            if (negative) -scaled else scaled
        } catch (_: ArithmeticException) {
            null
        }
    }

    fun requirePositiveMinor(minor: Long) {
        require(minor in 1L..MAX_MINOR) { "流水金额须在 0.01 至 ${formatYuan(MAX_MINOR)} 元之间" }
    }

    fun requireSignedMinor(minor: Long) {
        require(minor in -MAX_MINOR..MAX_MINOR) { "金额超出允许范围" }
    }

    fun safeAdd(a: Long, b: Long): Long = try {
        Math.addExact(a, b)
    } catch (_: ArithmeticException) {
        throw IllegalArgumentException("合计超出安全范围")
    }

    fun safeSum(values: Iterable<Long>): Long {
        var acc = 0L
        for (value in values) {
            acc = safeAdd(acc, value)
        }
        return acc
    }

    fun formatYuan(
        minor: Long,
        withSymbol: Boolean = false,
        showPlus: Boolean = false,
    ): String {
        val negative = minor < 0L
        val absVal = if (minor == Long.MIN_VALUE) {
            throw IllegalArgumentException("金额超出安全范围")
        } else {
            kotlin.math.abs(minor)
        }
        val whole = absVal / 100L
        val cents = absVal % 100L
        val sign = when {
            negative -> "-"
            showPlus && minor > 0L -> "+"
            else -> ""
        }
        val prefix = if (withSymbol) "¥" else ""
        return "$sign$prefix$whole.${cents.toString().padStart(2, '0')}"
    }
}
