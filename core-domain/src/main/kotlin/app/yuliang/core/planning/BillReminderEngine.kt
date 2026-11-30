package app.yuliang.core.planning

import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.money.Money
import java.time.temporal.ChronoUnit

enum class BillReminderUrgency {
    OVERDUE,
    DUE_TODAY,
    UPCOMING,
}

data class BillReminderItem(
    val occurrenceId: String,
    val planId: String,
    val title: String,
    val dueDate: String,
    val daysUntilDue: Int,
    val urgency: BillReminderUrgency,
    val expectedAmountMinor: Long,
    val reservedCoverMinor: Long,
    val uncoveredMinor: Long,
    val dedupKey: String,
)

data class BillReminderDigest(
    val todayIso: String,
    val leadDays: Int,
    val items: List<BillReminderItem>,
    val totalExpectedMinor: Long,
    val totalUncoveredMinor: Long,
)

data class BillReminderNotificationContent(
    val title: String,
    val shortBody: String,
    val expandedBody: String,
)

/**
 * 固定账单 / 周期订阅到期本地提醒筛选引擎（纯 JVM、无副作用）：
 * - 筛选待处理（OPEN 且未结清）且到期日在 todayIso + leadDays 内的 BILL 实例；
 * - 复用 OCCURRENCE 专款余额计算实际未覆盖金额；
 * - 支持按 "$todayIso|$occurrenceId" 同日幂等去重与过期键裁剪。
 */
object BillReminderEngine {

    const val MAX_LEAD_DAYS: Int = 14
    private const val MAX_EXPANDED_ITEMS: Int = 6

    fun evaluate(
        snapshot: LedgerPlanningSnapshot,
        todayIso: String,
        leadDays: Int = 3,
        alreadyRemindedKeys: Set<String> = emptySet(),
    ): BillReminderDigest {
        val safeLeadDays = leadDays.coerceIn(0, MAX_LEAD_DAYS)
        val today = LedgerDate.parse(todayIso)
        val windowEndIso = LedgerDate.format(today.plusDays(safeLeadDays.toLong()))

        val settledIds = PlanningEngine.settledOccurrenceIds(snapshot.transactions)
        val balancesByRes = PlanningEngine.allReservationBalances(snapshot.reservationEntries)
        val billResByOccId = snapshot.reservations
            .filter { it.targetType == ReservationTargetType.OCCURRENCE && it.targetId != null }
            .associate { it.targetId!! to balancesByRes.getOrDefault(it.id, 0L) }

        val items = ArrayList<BillReminderItem>()
        for (occ in snapshot.occurrences) {
            if (occ.kind != PlanKind.BILL) continue
            if (!PlanningEngine.isPending(occ, settledIds)) continue
            if (occ.dueDate > windowEndIso) continue

            val dedupKey = "$todayIso|${occ.id}"
            if (dedupKey in alreadyRemindedKeys) continue

            val due = LedgerDate.parse(occ.dueDate)
            val daysUntilDue = ChronoUnit.DAYS.between(today, due).toInt()
            val urgency = when {
                daysUntilDue < 0 -> BillReminderUrgency.OVERDUE
                daysUntilDue == 0 -> BillReminderUrgency.DUE_TODAY
                else -> BillReminderUrgency.UPCOMING
            }

            val reservedCover = billResByOccId.getOrDefault(occ.id, 0L).coerceAtLeast(0L)
            val uncovered = (occ.expectedAmountMinor - reservedCover).coerceAtLeast(0L)

            items += BillReminderItem(
                occurrenceId = occ.id,
                planId = occ.planId,
                title = occ.nameSnapshot,
                dueDate = occ.dueDate,
                daysUntilDue = daysUntilDue,
                urgency = urgency,
                expectedAmountMinor = occ.expectedAmountMinor,
                reservedCoverMinor = reservedCover,
                uncoveredMinor = uncovered,
                dedupKey = dedupKey,
            )
        }

        val sorted = items.sortedWith(
            compareBy<BillReminderItem>(
                { it.daysUntilDue },
                { -it.uncoveredMinor },
                { -it.expectedAmountMinor },
                { it.occurrenceId },
            ),
        )

        var totalExpected = 0L
        var totalUncovered = 0L
        for (item in sorted) {
            totalExpected = Money.safeAdd(totalExpected, item.expectedAmountMinor)
            totalUncovered = Money.safeAdd(totalUncovered, item.uncoveredMinor)
        }

        return BillReminderDigest(
            todayIso = todayIso,
            leadDays = safeLeadDays,
            items = sorted,
            totalExpectedMinor = totalExpected,
            totalUncoveredMinor = totalUncovered,
        )
    }

    fun formatNotification(digest: BillReminderDigest): BillReminderNotificationContent? {
        val items = digest.items
        if (items.isEmpty()) return null

        if (items.size == 1) {
            val item = items.first()
            val dueLabel = formatDueLabel(item.daysUntilDue)
            val expectedStr = Money.formatYuan(item.expectedAmountMinor, withSymbol = true)
            val coverDesc = when {
                item.uncoveredMinor == 0L -> "已由专款全额覆盖"
                item.reservedCoverMinor > 0L ->
                    "专款已覆盖 ${Money.formatYuan(item.reservedCoverMinor, withSymbol = true)}，仍需预留 ${Money.formatYuan(item.uncoveredMinor, withSymbol = true)}"
                else -> "尚无专款覆盖，待付 ${Money.formatYuan(item.uncoveredMinor, withSymbol = true)}"
            }
            val title = "固定账单到期：${item.title} $expectedStr"
            val body = "$dueLabel（${item.dueDate}）· $coverDesc"
            return BillReminderNotificationContent(
                title = title,
                shortBody = body,
                expandedBody = body,
            )
        }

        val totalStr = Money.formatYuan(digest.totalExpectedMinor, withSymbol = true)
        val title = "${items.size} 笔固定账单/订阅待处理（共 $totalStr）"
        val overdueCount = items.count { it.urgency == BillReminderUrgency.OVERDUE }
        val dueTodayCount = items.count { it.urgency == BillReminderUrgency.DUE_TODAY }
        val upcomingCount = items.count { it.urgency == BillReminderUrgency.UPCOMING }
        val countParts = listOfNotNull(
            overdueCount.takeIf { it > 0 }?.let { "逾期 $it 笔" },
            dueTodayCount.takeIf { it > 0 }?.let { "今日 $it 笔" },
            upcomingCount.takeIf { it > 0 }?.let { "即将到期 $it 笔" },
        ).joinToString(" · ")
        val uncoveredText = if (digest.totalUncoveredMinor > 0L) {
            "仍需预留 ${Money.formatYuan(digest.totalUncoveredMinor, withSymbol = true)}"
        } else {
            "已由专款全额覆盖"
        }
        val shortBody = listOfNotNull(countParts.takeIf { it.isNotEmpty() }, uncoveredText).joinToString(" · ")

        val lines = ArrayList<String>()
        items.take(MAX_EXPANDED_ITEMS).forEach { item ->
            lines += "• ${item.title} ${Money.formatYuan(item.expectedAmountMinor, withSymbol = true)}（${formatDueLabel(item.daysUntilDue)}）"
        }
        if (items.size > MAX_EXPANDED_ITEMS) {
            lines += "等共 ${items.size} 笔待处理账单（$uncoveredText）"
        } else {
            lines += uncoveredText
        }

        return BillReminderNotificationContent(
            title = title,
            shortBody = shortBody,
            expandedBody = lines.joinToString("\n"),
        )
    }

    fun pruneRemindedKeys(
        keys: Set<String>,
        todayIso: String,
        keepDays: Int = 7,
    ): Set<String> {
        val safeKeepDays = keepDays.coerceAtLeast(0)
        val cutoffIso = LedgerDate.format(LedgerDate.parse(todayIso).minusDays(safeKeepDays.toLong()))
        return keys.filterTo(LinkedHashSet()) { key ->
            val datePrefix = key.substringBefore('|', "")
            LedgerDate.isValid(datePrefix) && datePrefix >= cutoffIso
        }
    }

    private fun formatDueLabel(daysUntilDue: Int): String = when {
        daysUntilDue < 0 -> "已逾期 ${-daysUntilDue} 天"
        daysUntilDue == 0 -> "今日到期"
        else -> "$daysUntilDue 天后到期"
    }
}
