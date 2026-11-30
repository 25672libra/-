package app.yuliang.core.calendar

import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit

/**
 * 账本固定时区下的业务日期工具（YYYY-MM-DD）。
 * 历史业务日期绑定账本时区，不随设备旅行时区漂移。
 */
object LedgerDate {
    val SUPPORTED_TIME_ZONES: Set<String> = setOf("Asia/Shanghai", "Asia/Hong_Kong")
    const val DEFAULT_TIME_ZONE: String = "Asia/Shanghai"

    private val MIN_DATE = LocalDate.of(1900, 1, 1)
    private val MAX_DATE = LocalDate.of(9999, 12, 31)
    private val ISO_PATTERN = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val STRICT_FORMATTER = DateTimeFormatter.ofPattern("uuuu-MM-dd")
        .withResolverStyle(ResolverStyle.STRICT)

    fun requireSupportedTimeZone(timeZone: String): ZoneId {
        require(timeZone in SUPPORTED_TIME_ZONES) { "不支持的账本时区: $timeZone" }
        return ZoneId.of(timeZone)
    }

    fun isValid(isoDate: String): Boolean {
        if (!ISO_PATTERN.matches(isoDate)) return false
        return try {
            val parsed = LocalDate.parse(isoDate, STRICT_FORMATTER)
            !parsed.isBefore(MIN_DATE) && !parsed.isAfter(MAX_DATE)
        } catch (_: DateTimeParseException) {
            false
        }
    }

    fun parse(isoDate: String): LocalDate {
        require(isValid(isoDate)) { "无效日期: $isoDate" }
        return LocalDate.parse(isoDate, STRICT_FORMATTER)
    }

    fun format(date: LocalDate): String {
        require(!date.isBefore(MIN_DATE) && !date.isAfter(MAX_DATE)) { "日期超出范围: $date" }
        return date.format(STRICT_FORMATTER)
    }

    fun today(timeZone: String = DEFAULT_TIME_ZONE, clock: Clock = Clock.systemUTC()): LocalDate {
        val zone = requireSupportedTimeZone(timeZone)
        return clock.instant().atZone(zone).toLocalDate()
    }

    fun todayIso(timeZone: String = DEFAULT_TIME_ZONE, clock: Clock = Clock.systemUTC()): String =
        format(today(timeZone, clock))

    fun addDays(isoDate: String, days: Long): String = format(parse(isoDate).plusDays(days))

    /** 自然月闭区间 [月初, 月末] */
    fun monthWindow(isoDate: String): Pair<String, String> {
        val date = parse(isoDate)
        val ym = YearMonth.from(date)
        return format(ym.atDay(1)) to format(ym.atEndOfMonth())
    }
}

/**
 * 周期计划的锚点日历计算（短月末与闰年不漂移）。
 * 规则：从 anchorDate 的日历年月累加 sequence * intervalMonths，再将日夹取到目标月最后一天。
 */
object OccurrenceCalendar {
    const val MIN_INTERVAL_MONTHS = 1
    const val MAX_INTERVAL_MONTHS = 120

    fun occurrenceDate(anchorIso: String, intervalMonths: Int, sequence: Int): String {
        val anchor = LedgerDate.parse(anchorIso)
        require(intervalMonths in MIN_INTERVAL_MONTHS..MAX_INTERVAL_MONTHS) {
            "无效周期月数: $intervalMonths"
        }
        require(sequence >= 0) { "无效期次序号: $sequence" }
        val targetMonth = YearMonth.of(anchor.year, anchor.monthValue)
            .plusMonths(intervalMonths.toLong() * sequence.toLong())
        val clampedDay = minOf(anchor.dayOfMonth, targetMonth.lengthOfMonth())
        return LedgerDate.format(targetMonth.atDay(clampedDay))
    }
}

/**
 * 自定义会计月周期（支持每月 1..30 日或 0 = 月末，默认 1 = 自然月）。
 */
object AccountingPeriod {
    const val MONTH_END_START_DAY = 0

    data class Window(
        val anchorMonth: YearMonth,
        val startInclusive: LocalDate,
        val endInclusive: LocalDate,
    ) {
        val totalDays: Int
            get() = (ChronoUnit.DAYS.between(startInclusive, endInclusive) + 1L).toInt()

        val startIso: String get() = LedgerDate.format(startInclusive)
        val endIso: String get() = LedgerDate.format(endInclusive)

        /** 含今天在内的本期剩余天数（最少返回 1） */
        fun daysRemainingInclusive(today: LocalDate): Int = when {
            today.isBefore(startInclusive) -> totalDays
            today.isAfter(endInclusive) -> 1
            else -> (ChronoUnit.DAYS.between(today, endInclusive) + 1L).toInt().coerceAtLeast(1)
        }

        /** 含今天在内的本期已过天数（夹取在 1..totalDays） */
        fun daysElapsedInclusive(today: LocalDate): Int = when {
            today.isBefore(startInclusive) -> 1
            today.isAfter(endInclusive) -> totalDays
            else -> (ChronoUnit.DAYS.between(startInclusive, today) + 1L).toInt().coerceIn(1, totalDays)
        }
    }

    fun requireValidStartDay(startDay: Int) {
        require(startDay in 0..30) { "会计月首日须为 1..30 或 0（月末）" }
    }

    fun effectiveStartDate(month: YearMonth, startDay: Int): LocalDate {
        requireValidStartDay(startDay)
        val day = if (startDay == MONTH_END_START_DAY) {
            month.lengthOfMonth()
        } else {
            minOf(startDay, month.lengthOfMonth())
        }
        return month.atDay(day)
    }

    /** 计算指定日期所属的会计月闭区间 [startInclusive, endInclusive] */
    fun forDate(date: LocalDate, startDay: Int = 1): Window {
        requireValidStartDay(startDay)
        val currentMonth = YearMonth.from(date)
        val currentMonthStart = effectiveStartDate(currentMonth, startDay)
        val anchorMonth = if (!date.isBefore(currentMonthStart)) {
            currentMonth
        } else {
            currentMonth.minusMonths(1)
        }
        return forAnchorMonth(anchorMonth, startDay)
    }

    fun forAnchorMonth(anchorMonth: YearMonth, startDay: Int = 1): Window {
        val start = effectiveStartDate(anchorMonth, startDay)
        val nextStart = effectiveStartDate(anchorMonth.plusMonths(1), startDay)
        return Window(
            anchorMonth = anchorMonth,
            startInclusive = start,
            endInclusive = nextStart.minusDays(1),
        )
    }
}
