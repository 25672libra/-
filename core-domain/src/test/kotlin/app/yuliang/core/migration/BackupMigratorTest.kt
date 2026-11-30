package app.yuliang.core.migration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BackupMigratorTest {

    private val fixedClock = Clock.fixed(Instant.parse("2026-11-24T04:00:00Z"), ZoneOffset.UTC)

    @Test
    fun m1BackupUpgradesExplicitlyToV3WithEmptyPlanningTables() {
        val m1Json = """
            {
              "appId": "yuliang",
              "formatVersion": 1,
              "schemaVersion": 1,
              "scope": "m1",
              "exportedAt": "2026-11-20T08:00:00Z",
              "currency": "CNY",
              "timeZone": "Asia/Shanghai",
              "records": {
                "accounts": [
                  {
                    "id": "acc-1",
                    "revision": 0,
                    "createdAt": "2026-11-01T00:00:00Z",
                    "updatedAt": "2026-11-01T00:00:00Z",
                    "name": "银行卡",
                    "type": "bank",
                    "openingDate": "2026-11-01",
                    "openingBalanceMinor": 100000
                  }
                ],
                "categories": [
                  {
                    "id": "cat-food",
                    "revision": 0,
                    "createdAt": "2026-11-01T00:00:00Z",
                    "updatedAt": "2026-11-01T00:00:00Z",
                    "name": "餐饮",
                    "kind": "expense"
                  }
                ],
                "sources": [],
                "transactions": [
                  {
                    "id": "tx-1",
                    "revision": 0,
                    "createdAt": "2026-11-02T04:00:00Z",
                    "updatedAt": "2026-11-02T04:00:00Z",
                    "operationId": "op-1",
                    "type": "expense",
                    "date": "2026-11-02",
                    "amountMinor": 1800,
                    "accountId": "acc-1",
                    "categoryId": "cat-food",
                    "note": "午饭"
                  }
                ],
                "receipts": [
                  {
                    "operationId": "op-1",
                    "commandType": "saveTransaction",
                    "payloadKey": "k",
                    "resultRefs": ["tx-1"],
                    "committedAt": "2026-11-02T04:00:00Z"
                  }
                ],
                "settings": [
                  { "id": "settings", "currency": "CNY", "timeZone": "Asia/Shanghai" }
                ]
              }
            }
        """.trimIndent()

        val result = BackupCodecAndMigrator.parseAndValidate(m1Json, fixedClock)
        assertEquals(1, result.summary.sourceFormatVersion)
        assertTrue(result.summary.isLegacyUpgrade)
        assertEquals(98_200L, result.summary.totalBalanceMinor)
        assertEquals(0, result.summary.planCount)
        assertEquals(1, result.summary.transactionCount)
        assertEquals("2026-11-02", result.summary.firstDate)
    }

    @Test
    fun m2BackupWithGoalReservationAndGapPassesValidation() {
        // D06: 真实余额 1000，预留 1500（资金缺口）属于合法可展示缺口，不得误判损坏
        val m2Json = sampleM2Json(openingMinor = 100_000L, reserveMinor = 150_000L)
        val result = BackupCodecAndMigrator.parseAndValidate(m2Json, fixedClock)
        assertEquals(2, result.summary.sourceFormatVersion)
        assertTrue(result.summary.isLegacyUpgrade)
        assertEquals(100_000L, result.summary.totalBalanceMinor)
        assertEquals(150_000L, result.summary.totalReservedMinor)
        assertEquals(1, result.summary.planCount)
        assertEquals(1, result.summary.occurrenceCount)
        assertEquals(1, result.summary.goalCount)

        // 原生 v3 round-trip
        val v3Text = BackupCodecAndMigrator.encodeV3(result.backup)
        val roundTrip = BackupCodecAndMigrator.parseAndValidate(v3Text, fixedClock)
        assertEquals(3, roundTrip.summary.sourceFormatVersion)
        assertFalse(roundTrip.summary.isLegacyUpgrade)
        assertEquals(result.summary.totalBalanceMinor, roundTrip.summary.totalBalanceMinor)
        assertEquals(result.summary.totalReservedMinor, roundTrip.summary.totalReservedMinor)
    }

    @Test
    fun d05_invalidFutureVersionOrNegativeReservationOrOrphanRefIsRejected() {
        // 未来版本拒绝
        val futureJson = sampleM2Json().replace("\"formatVersion\": 2", "\"formatVersion\": 99")
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodecAndMigrator.parseAndValidate(futureJson, fixedClock)
        }

        // 负容器余额拒绝
        val negativeReserve = sampleM2Json(reserveMinor = -100L).replace("\"reason\": \"allocate\"", "\"reason\": \"release\"")
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodecAndMigrator.parseAndValidate(negativeReserve, fixedClock)
        }

        // 截断 JSON 拒绝
        assertThrows(Exception::class.java) {
            BackupCodecAndMigrator.parseAndValidate("{ \"appId\": \"yuliang\"", fixedClock)
        }
    }

    @Test
    fun d05_rejectsFutureSchemaDuplicateIdsOrphanRefsEarlyDateAndArchivedNonZero() {
        // 1. 未来 schemaVersion 拒绝
        val futureSchema = sampleM2Json().replace("\"schemaVersion\": 2", "\"schemaVersion\": 99")
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodecAndMigrator.parseAndValidate(futureSchema, fixedClock)
        }

        // 2. 重复账户 ID 拒绝
        val dupAcc = sampleM2Json().replace(
            "\"openingBalanceMinor\": 100000",
            "\"openingBalanceMinor\": 100000 }, { \"id\": \"acc-1\", \"revision\": 0, \"createdAt\": \"2026-11-01T00:00:00Z\", \"updatedAt\": \"2026-11-01T00:00:00Z\", \"name\": \"重复卡\", \"type\": \"bank\", \"openingDate\": \"2026-11-01\", \"openingBalanceMinor\": 0",
        )
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodecAndMigrator.parseAndValidate(dupAcc, fixedClock)
        }

        // 3. 孤儿账户引用拒绝
        val orphanTx = """
            {
              "id": "tx-orphan", "revision": 0,
              "createdAt": "2026-11-02T00:00:00Z", "updatedAt": "2026-11-02T00:00:00Z",
              "operationId": "op-orphan", "type": "expense", "date": "2026-11-02",
              "amountMinor": 100, "accountId": "acc-missing", "categoryId": "cat-bill", "note": "孤儿"
            }
        """.trimIndent()
        val orphanReceipt = """
            { "operationId": "op-orphan", "commandType": "saveTransaction", "payloadKey": "k", "resultRefs": ["tx-orphan"], "committedAt": "2026-11-02T00:00:00Z" }
        """.trimIndent()
        val withOrphan = sampleM2Json()
            .replace("\"transactions\": []", "\"transactions\": [$orphanTx]")
            .replace("\"receipts\": []", "\"receipts\": [$orphanReceipt]")
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodecAndMigrator.parseAndValidate(withOrphan, fixedClock)
        }

        // 4. 流水日期早于账户开户日拒绝
        val earlyTx = orphanTx.replace("acc-missing", "acc-1").replace("2026-11-02", "2026-10-31")
        val withEarlyDate = sampleM2Json()
            .replace("\"transactions\": []", "\"transactions\": [$earlyTx]")
            .replace("\"receipts\": []", "\"receipts\": [$orphanReceipt]")
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodecAndMigrator.parseAndValidate(withEarlyDate, fixedClock)
        }

        // 5. 已归档账户余额非零拒绝
        val archivedNonZero = sampleM2Json().replace(
            "\"openingBalanceMinor\": 100000",
            "\"openingBalanceMinor\": 100000, \"archivedAt\": \"2026-11-10T00:00:00Z\"",
        )
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodecAndMigrator.parseAndValidate(archivedNonZero, fixedClock)
        }
    }

    private fun sampleM2Json(
        openingMinor: Long = 100_000L,
        reserveMinor: Long = 35_000L,
    ): String = """
        {
          "appId": "yuliang",
          "formatVersion": 2,
          "schemaVersion": 2,
          "scope": "m2",
          "exportedAt": "2026-11-24T04:00:00Z",
          "currency": "CNY",
          "timeZone": "Asia/Shanghai",
          "records": {
            "accounts": [
              {
                "id": "acc-1",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "name": "银行卡",
                "type": "bank",
                "openingDate": "2026-11-01",
                "openingBalanceMinor": $openingMinor
              }
            ],
            "categories": [
              {
                "id": "cat-bill",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "name": "订阅",
                "kind": "expense"
              }
            ],
            "sources": [],
            "transactions": [],
            "receipts": [],
            "settings": [
              { "id": "settings", "currency": "CNY", "timeZone": "Asia/Shanghai" }
            ],
            "plans": [
              {
                "id": "plan-gpt",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "name": "GPT Plus",
                "kind": "bill",
                "amountMinor": 15100,
                "categoryId": "cat-bill",
                "accountId": "acc-1",
                "schedule": "monthly",
                "intervalMonths": 1,
                "anchorDate": "2026-11-15",
                "active": true,
                "changes": [],
                "retainedIds": []
              }
            ],
            "occurrences": [
              {
                "id": "occ-0",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "planId": "plan-gpt",
                "sequence": 0,
                "scheduledDate": "2026-11-15",
                "dueDate": "2026-11-15",
                "expectedAmountMinor": 15100,
                "kind": "bill",
                "nameSnapshot": "GPT Plus",
                "categoryId": "cat-bill",
                "accountId": "acc-1",
                "disposition": "open",
                "overrideFields": []
              }
            ],
            "budgets": [],
            "goals": [
              {
                "id": "goal-tv",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "name": "TradingView",
                "targetAmountMinor": 35000,
                "deadline": "2026-11-28",
                "status": "active"
              }
            ],
            "reservations": [
              {
                "id": "res-tv",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "name": "TradingView 专款",
                "targetType": "goal",
                "targetId": "goal-tv"
              }
            ],
            "reservationEntries": [
              {
                "id": "re-1",
                "revision": 0,
                "createdAt": "2026-11-01T00:00:00Z",
                "updatedAt": "2026-11-01T00:00:00Z",
                "operationId": "op-res-1",
                "reservationId": "res-tv",
                "date": "2026-11-01",
                "deltaMinor": $reserveMinor,
                "reason": "allocate"
              }
            ]
          }
        }
    """.trimIndent()
}
