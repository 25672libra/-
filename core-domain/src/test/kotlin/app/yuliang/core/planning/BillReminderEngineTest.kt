package app.yuliang.core.planning

import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.PlanKind
import app.yuliang.core.model.ReservationEntryReason
import app.yuliang.core.model.ReservationTargetType
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillReminderEngineTest {

    private fun billOcc(
        id: String,
        title: String,
        dueDate: String,
        amountMinor: Long,
        kind: PlanKind = PlanKind.BILL,
        disposition: OccurrenceDisposition = OccurrenceDisposition.OPEN,
    ): OccurrenceSnapshot = OccurrenceSnapshot(
        id = id,
        planId = "plan-$id",
        sequence = 0,
        scheduledDate = dueDate,
        dueDate = dueDate,
        expectedAmountMinor = amountMinor,
        kind = kind,
        nameSnapshot = title,
        categoryId = if (kind == PlanKind.BILL) "cat-bill" else "cat-inc",
        disposition = disposition,
    )

    private fun buildSnapshot(
        occurrences: List<OccurrenceSnapshot>,
        transactions: List<TransactionSnapshot> = emptyList(),
        reservations: List<ReservationSnapshot> = emptyList(),
        entries: List<ReservationEntrySnapshot> = emptyList(),
    ): LedgerPlanningSnapshot = LedgerPlanningSnapshot(
        timeZone = "Asia/Shanghai",
        accountingCycleStartDay = 1,
        accounts = listOf(
            AccountSnapshot("acc-1", "招行卡", AccountType.BANK, "2026-10-01", 500_000L),
        ),
        categories = listOf(
            CategorySnapshot("cat-bill", "账单", CategoryKind.EXPENSE),
            CategorySnapshot("cat-inc", "工资", CategoryKind.INCOME),
        ),
        sources = emptyList(),
        transactions = transactions,
        plans = emptyList(),
        occurrences = occurrences,
        budgets = emptyList(),
        goals = emptyList(),
        reservations = reservations,
        reservationEntries = entries,
    )

    @Test
    fun evaluateFiltersWindowDispositionKindAndSettled() {
        val snapshot = buildSnapshot(
            occurrences = listOf(
                billOcc("occ-overdue", "宽带费", "2026-11-22", 12_000L),
                billOcc("occ-today", "会员订阅", "2026-11-24", 3_000L),
                billOcc("occ-upcoming", "房租", "2026-11-27", 250_000L),
                billOcc("occ-too-far", "下月水电", "2026-11-28", 20_000L),
                billOcc("occ-settled", "已缴物业费", "2026-11-25", 30_000L),
                billOcc("occ-skipped", "已跳过健身卡", "2026-11-25", 15_000L, disposition = OccurrenceDisposition.SKIPPED),
                billOcc("occ-income", "发薪日", "2026-11-25", 800_000L, kind = PlanKind.INCOME),
            ),
            transactions = listOf(
                TransactionSnapshot(
                    id = "tx-settled",
                    type = TransactionType.EXPENSE,
                    date = "2026-11-23",
                    amountMinor = 30_000L,
                    accountId = "acc-1",
                    categoryId = "cat-bill",
                    occurrenceId = "occ-settled",
                ),
            ),
        )

        val digest = BillReminderEngine.evaluate(
            snapshot = snapshot,
            todayIso = "2026-11-24",
            leadDays = 3,
        )

        assertEquals(listOf("occ-overdue", "occ-today", "occ-upcoming"), digest.items.map { it.occurrenceId })
        assertEquals(BillReminderUrgency.OVERDUE, digest.items[0].urgency)
        assertEquals(-2, digest.items[0].daysUntilDue)
        assertEquals(BillReminderUrgency.DUE_TODAY, digest.items[1].urgency)
        assertEquals(0, digest.items[1].daysUntilDue)
        assertEquals(BillReminderUrgency.UPCOMING, digest.items[2].urgency)
        assertEquals(3, digest.items[2].daysUntilDue)
        assertEquals(265_000L, digest.totalExpectedMinor)
        assertEquals(265_000L, digest.totalUncoveredMinor)
    }

    @Test
    fun evaluateComputesReservationCoverAndUncoveredMinor() {
        val occ = billOcc("occ-rent", "房租", "2026-11-26", 200_000L)
        val res = ReservationSnapshot("res-rent", "房租专款", ReservationTargetType.OCCURRENCE, "occ-rent")
        val entry = ReservationEntrySnapshot(
            id = "re-1",
            operationId = "op-re-1",
            reservationId = "res-rent",
            date = "2026-11-20",
            deltaMinor = 150_000L,
            reason = ReservationEntryReason.ALLOCATE,
        )

        val digest = BillReminderEngine.evaluate(
            snapshot = buildSnapshot(occurrences = listOf(occ), reservations = listOf(res), entries = listOf(entry)),
            todayIso = "2026-11-24",
            leadDays = 3,
        )

        assertEquals(1, digest.items.size)
        assertEquals(150_000L, digest.items.first().reservedCoverMinor)
        assertEquals(50_000L, digest.items.first().uncoveredMinor)
        assertEquals(50_000L, digest.totalUncoveredMinor)
    }

    @Test
    fun evaluateAppliesDailyDedupAndResumesNextDay() {
        val occ = billOcc("occ-sub", "云盘会员", "2026-11-26", 2_500L)
        val snapshot = buildSnapshot(occurrences = listOf(occ))

        val day1 = BillReminderEngine.evaluate(snapshot, todayIso = "2026-11-24", leadDays = 3)
        assertEquals(1, day1.items.size)
        val keysAfterDay1 = day1.items.map { it.dedupKey }.toSet()

        val day1Repeat = BillReminderEngine.evaluate(
            snapshot = snapshot,
            todayIso = "2026-11-24",
            leadDays = 3,
            alreadyRemindedKeys = keysAfterDay1,
        )
        assertTrue(day1Repeat.items.isEmpty())

        val day2 = BillReminderEngine.evaluate(
            snapshot = snapshot,
            todayIso = "2026-11-25",
            leadDays = 3,
            alreadyRemindedKeys = keysAfterDay1,
        )
        assertEquals(1, day2.items.size)
        assertEquals("2026-11-25|occ-sub", day2.items.first().dedupKey)
    }

    @Test
    fun evaluateSortsByDaysUntilDueThenUncoveredMinor() {
        val occLater = billOcc("occ-a", "A", "2026-11-25", 50_000L)
        val occTodaySmall = billOcc("occ-b", "B", "2026-11-24", 10_000L)
        val occTodayLarge = billOcc("occ-c", "C", "2026-11-24", 30_000L)

        val digest = BillReminderEngine.evaluate(
            snapshot = buildSnapshot(listOf(occLater, occTodaySmall, occTodayLarge)),
            todayIso = "2026-11-24",
            leadDays = 3,
        )

        assertEquals(listOf("occ-c", "occ-b", "occ-a"), digest.items.map { it.occurrenceId })
    }

    @Test
    fun formatNotificationRendersSingleAndMultiDigest() {
        val empty = BillReminderEngine.evaluate(buildSnapshot(emptyList()), "2026-11-24", 3)
        assertNull(BillReminderEngine.formatNotification(empty))

        val single = BillReminderEngine.evaluate(
            snapshot = buildSnapshot(listOf(billOcc("occ-1", "iCloud", "2026-11-24", 2_100L))),
            todayIso = "2026-11-24",
            leadDays = 3,
        )
        val singleContent = BillReminderEngine.formatNotification(single)
        assertNotNull(singleContent)
        assertTrue(singleContent!!.title.contains("iCloud"))
        assertTrue(singleContent.title.contains("¥21.00"))
        assertTrue(singleContent.shortBody.contains("今日到期"))

        val manyOccs = (1..7).map { idx ->
            billOcc("occ-$idx", "订阅$idx", "2026-11-25", 1_000L * idx)
        }
        val multi = BillReminderEngine.evaluate(buildSnapshot(manyOccs), "2026-11-24", 3)
        val multiContent = BillReminderEngine.formatNotification(multi)
        assertNotNull(multiContent)
        assertTrue(multiContent!!.title.contains("7 笔固定账单/订阅待处理"))
        assertTrue(multiContent.shortBody.contains("即将到期 7 笔"))
        assertTrue(multiContent.expandedBody.contains("等共 7 笔待处理账单"))
    }

    @Test
    fun pruneRemindedKeysDropsExpiredAndInvalidKeys() {
        val keys = setOf(
            "2026-11-16|occ-old",
            "2026-11-17|occ-boundary",
            "2026-11-24|occ-today",
            "invalid-key",
        )
        val pruned = BillReminderEngine.pruneRemindedKeys(keys, todayIso = "2026-11-24", keepDays = 7)

        assertEquals(setOf("2026-11-17|occ-boundary", "2026-11-24|occ-today"), pruned)
    }
}
