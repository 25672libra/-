package app.yuliang.core.ledger

import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money

data class AccountBalanceDelta(
    val accountId: String,
    val accountName: String,
    val beforeMinor: Long,
    val afterMinor: Long,
) {
    val causesOrWorsensNegative: Boolean
        get() = afterMinor < 0L && afterMinor < beforeMinor
}

/**
 * 账面现金余额推导器：
 * - 单账户余额 = openingBalance + 收入 - 支出 + 转入 - 转出 + 增加校正 - 减少校正
 * - 始终使用账面全额 amountMinor，不受 AA、不计入预算或退款标记影响
 * - 转账在全账本总额上的净影响恒为 0
 */
object BalanceCalculator {

    fun computeAccountBalances(
        accounts: List<AccountSnapshot>,
        transactions: List<TransactionSnapshot>,
    ): Map<String, Long> {
        val result = LinkedHashMap<String, Long>(accounts.size)
        for (account in accounts) {
            result[account.id] = account.openingBalanceMinor
        }
        for (tx in transactions) {
            when (tx.type) {
                TransactionType.INCOME -> {
                    addToAccount(result, tx.accountId, tx.amountMinor)
                }
                TransactionType.EXPENSE -> {
                    addToAccount(result, tx.accountId, -tx.amountMinor)
                }
                TransactionType.TRANSFER -> {
                    addToAccount(result, tx.accountId, -tx.amountMinor)
                    val target = requireNotNull(tx.toAccountId) { "转账缺少转入账户: ${tx.id}" }
                    addToAccount(result, target, tx.amountMinor)
                }
                TransactionType.ADJUSTMENT -> {
                    val delta = when (tx.direction) {
                        AdjustmentDirection.INCREASE -> tx.amountMinor
                        AdjustmentDirection.DECREASE -> -tx.amountMinor
                        null -> throw IllegalArgumentException("校正缺少方向: ${tx.id}")
                    }
                    addToAccount(result, tx.accountId, delta)
                }
            }
        }
        return result
    }

    fun computeTotalBalance(balances: Map<String, Long>): Long = Money.safeSum(balances.values)

    /** 预测删除指定流水对受影响账户的余额变化 */
    fun computeDeletionImpact(
        accounts: List<AccountSnapshot>,
        transactions: List<TransactionSnapshot>,
        targetTxId: String,
    ): List<AccountBalanceDelta> {
        val target = transactions.find { it.id == targetTxId }
            ?: throw IllegalArgumentException("流水不存在: $targetTxId")
        val before = computeAccountBalances(accounts, transactions)
        val after = computeAccountBalances(accounts, transactions.filterNot { it.id == targetTxId })
        return accounts
            .filter { it.id == target.accountId || it.id == target.toAccountId }
            .map { account ->
                AccountBalanceDelta(
                    accountId = account.id,
                    accountName = account.name,
                    beforeMinor = before.getValue(account.id),
                    afterMinor = after.getValue(account.id),
                )
            }
    }

    private fun addToAccount(map: MutableMap<String, Long>, accountId: String, delta: Long) {
        val current = map[accountId] ?: throw IllegalArgumentException("账户不存在: $accountId")
        map[accountId] = Money.safeAdd(current, delta)
    }
}
