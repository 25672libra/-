package app.yuliang.core.ledger

import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BalanceCalculatorTest {

    private val bank = AccountSnapshot("bank", "银行卡", AccountType.BANK, "2026-01-01", 100_000L)
    private val wallet = AccountSnapshot("wallet", "钱包", AccountType.WALLET, "2026-01-01", 10_000L)

    @Test
    fun l03_l04_l05_balancesAndTransferConservationAndAdjustment() {
        val txs = listOf(
            TransactionSnapshot("t1", TransactionType.INCOME, "2026-01-02", 150_000L, "bank", categoryId = "inc"),
            TransactionSnapshot("t2", TransactionType.EXPENSE, "2026-01-02", 1_800L, "bank", categoryId = "food"),
            TransactionSnapshot("t3", TransactionType.TRANSFER, "2026-01-03", 20_000L, "bank", toAccountId = "wallet"),
        )
        val bal = BalanceCalculator.computeAccountBalances(listOf(bank, wallet), txs)
        assertEquals(228_200L, bal["bank"])
        assertEquals(30_000L, bal["wallet"])
        assertEquals(258_200L, BalanceCalculator.computeTotalBalance(bal))

        val impact = BalanceCalculator.computeDeletionImpact(listOf(bank, wallet), txs, "t3")
        assertEquals(2, impact.size)
        val bankImpact = impact.first { it.accountId == "bank" }
        val walletImpact = impact.first { it.accountId == "wallet" }
        assertEquals(248_200L, bankImpact.afterMinor)
        assertEquals(10_000L, walletImpact.afterMinor)
        assertFalse(bankImpact.causesOrWorsensNegative)
        assertFalse(walletImpact.causesOrWorsensNegative)

        val withAdj = txs + TransactionSnapshot(
            "t4",
            TransactionType.ADJUSTMENT,
            "2026-01-04",
            1_000L,
            "bank",
            direction = AdjustmentDirection.DECREASE,
        )
        val balAfterAdj = BalanceCalculator.computeAccountBalances(listOf(bank, wallet), withAdj)
        assertEquals(227_200L, balAfterAdj["bank"])
        assertEquals(257_200L, BalanceCalculator.computeTotalBalance(balAfterAdj))
    }

    @Test
    fun deletionImpactDetectsNegativeBalanceRisk() {
        val emptyBank = AccountSnapshot("bank", "银行卡", AccountType.BANK, "2026-01-01", 0L)
        val txs = listOf(
            TransactionSnapshot("t1", TransactionType.INCOME, "2026-01-02", 5_000L, "bank", categoryId = "inc"),
            TransactionSnapshot("t2", TransactionType.EXPENSE, "2026-01-03", 3_000L, "bank", categoryId = "food"),
        )
        val impact = BalanceCalculator.computeDeletionImpact(listOf(emptyBank), txs, "t1")
        assertEquals(2_000L, impact.single().beforeMinor)
        assertEquals(-3_000L, impact.single().afterMinor)
        assertTrue(impact.single().causesOrWorsensNegative)
    }

    @Test
    fun transferEditSyncsBothAccountsAndPreservesTotalBalance() {
        val savings = AccountSnapshot("savings", "储蓄账户", AccountType.SAVINGS, "2026-01-01", 50_000L)
        val accounts = listOf(bank, wallet, savings)
        val initialTxs = listOf(
            TransactionSnapshot("t-xfer", TransactionType.TRANSFER, "2026-01-03", 20_000L, "bank", toAccountId = "wallet"),
        )
        val before = BalanceCalculator.computeAccountBalances(accounts, initialTxs)
        assertEquals(80_000L, before["bank"])
        assertEquals(30_000L, before["wallet"])
        assertEquals(50_000L, before["savings"])
        assertEquals(160_000L, BalanceCalculator.computeTotalBalance(before))

        val editedTxs = listOf(
            TransactionSnapshot("t-xfer", TransactionType.TRANSFER, "2026-01-03", 35_000L, "bank", toAccountId = "savings"),
        )
        val after = BalanceCalculator.computeAccountBalances(accounts, editedTxs)
        assertEquals(65_000L, after["bank"])
        assertEquals(10_000L, after["wallet"])
        assertEquals(85_000L, after["savings"])
        assertEquals(160_000L, BalanceCalculator.computeTotalBalance(after))
    }
}
