package app.yuliang.android.ui.forecast

import app.yuliang.core.money.Money
import java.util.Locale
import kotlin.math.roundToInt

enum class PurchaseVerdictLevel {
    DONT_BUY,
    WAIT,
    CONSIDER,
    BUY,
}

data class PurchaseEvaluationInput(
    val itemName: String,
    val amountMinor: Long,
    val necessity: Int,
    val frequency: Int,
    val hasSimilarAtHome: Boolean,
    val currentFreeMinor: Long,
    val baselineLowFreeMinor: Long,
    val simulatedLowFreeMinor: Long,
    val gapAmountMinor: Long,
    val nextIncomeHint: String? = null,
    val cirnoCompanionEnabled: Boolean = false,
)

data class PurchaseEvaluationResult(
    val level: PurchaseVerdictLevel,
    val title: String,
    val score: Int,
    val tagline: String,
    val reasons: List<String>,
    val cirnoComment: String?,
    val estimatedUnitCostMinor: Long,
)

/**
 * 本地「买之前」理性消费决策评分与评语引擎（纯 UI 沙盒计算，不触碰账本库与核心财务口径）。
 */
object PurchaseDecisionEvaluator {

    private fun estimatedAnnualUses(frequency: Int): Long = when (frequency.coerceIn(1, 5)) {
        1 -> 4L
        2 -> 12L
        3 -> 36L
        4 -> 120L
        else -> 300L
    }

    fun evaluate(input: PurchaseEvaluationInput): PurchaseEvaluationResult {
        val amount = input.amountMinor.coerceAtLeast(0L)
        val necessity = input.necessity.coerceIn(1, 5)
        val frequency = input.frequency.coerceIn(1, 5)

        val annualUses = estimatedAnnualUses(frequency)
        val unitCostMinor = if (amount <= 0L) 0L else ((amount + annualUses / 2L) / annualUses).coerceAtLeast(1L)

        val hasDeficit = input.gapAmountMinor > 0L || input.simulatedLowFreeMinor < 0L
        val freeSharePct = if (input.currentFreeMinor > 0L) {
            (amount.toDouble() / input.currentFreeMinor.toDouble()) * 100.0
        } else {
            null
        }

        val necessityPts = ((necessity - 1) / 4.0) * 45.0
        val frequencyPts = ((frequency - 1) / 4.0) * 30.0
        val affordabilityPts = when {
            hasDeficit -> -28.0
            freeSharePct == null -> 0.0
            freeSharePct <= 15.0 -> 25.0
            freeSharePct <= 30.0 -> 18.0
            freeSharePct <= 50.0 -> 10.0
            else -> 4.0
        }
        val duplicatePenalty = if (input.hasSimilarAtHome) 25.0 else 0.0

        val score = (necessityPts + frequencyPts + affordabilityPts - duplicatePenalty)
            .roundToInt()
            .coerceIn(0, 100)

        val level = when {
            hasDeficit && necessity <= 3 -> PurchaseVerdictLevel.DONT_BUY
            hasDeficit -> PurchaseVerdictLevel.WAIT
            score < 35 -> PurchaseVerdictLevel.DONT_BUY
            score < 60 -> PurchaseVerdictLevel.WAIT
            score < 80 -> PurchaseVerdictLevel.CONSIDER
            else -> PurchaseVerdictLevel.BUY
        }

        val title = when (level) {
            PurchaseVerdictLevel.DONT_BUY -> "先别买"
            PurchaseVerdictLevel.WAIT -> "缓一缓"
            PurchaseVerdictLevel.CONSIDER -> "可以考虑"
            PurchaseVerdictLevel.BUY -> "放心入手"
        }

        val tagline = when {
            hasDeficit && level == PurchaseVerdictLevel.DONT_BUY -> "会击穿现金流安全水位"
            hasDeficit && level == PurchaseVerdictLevel.WAIT -> "刚需但会造成现金缺口，建议错峰购买"
            level == PurchaseVerdictLevel.DONT_BUY -> "更接近冲动消费"
            level == PurchaseVerdictLevel.WAIT -> "建议先冷静 48 小时再决定"
            level == PurchaseVerdictLevel.CONSIDER -> "需求较明确，仍在预算可控区间"
            else -> "高实用高性价比，余量充裕"
        }

        val reasons = buildList {
            if (hasDeficit) {
                val deficitMinor = if (input.gapAmountMinor > 0L) {
                    input.gapAmountMinor
                } else {
                    kotlin.math.abs(input.simulatedLowFreeMinor)
                }
                val suffix = input.nextIncomeHint?.let { "，建议等 $it 后再买" }.orEmpty()
                add("将击穿安全水位，产生 ${Money.formatYuan(deficitMinor, withSymbol = true)} 缺口$suffix")
            } else if (freeSharePct != null) {
                val pctStr = String.format(Locale.US, "%.1f", freeSharePct)
                add("占当前可用自由余量（${Money.formatYuan(input.currentFreeMinor, withSymbol = true)}）的 $pctStr%")
            } else {
                add("当前自由余量已不足，新增支出压力较大")
            }

            when (necessity) {
                1, 2 -> add("必要性不高，更偏「想要」")
                3 -> add("必要性适中，可结合本月支出节奏权衡")
                else -> add("必要性较高，偏向刚需支出")
            }

            val unitText = Money.formatYuan(unitCostMinor, withSymbol = true)
            when (frequency) {
                1, 2 -> add("使用频率偏低，单次成本约 $unitText，容易闲置")
                3 -> add("使用频率适中，按年估单次成本约 $unitText")
                else -> add("会用得频繁，单次成本约 $unitText")
            }

            if (input.hasSimilarAtHome) {
                add("家里已有类似物品，容易造成重复购置")
            }
        }

        val cirnoComment = if (input.cirnoCompanionEnabled) {
            when (level) {
                PurchaseVerdictLevel.DONT_BUY -> "❄️ ⑨ 评语：冷静一下！再买钱包就要被冻成冰棍啦"
                PurchaseVerdictLevel.WAIT -> "❄️ ⑨ 评语：先丢进雾之湖冷静两天，不急这一时"
                PurchaseVerdictLevel.CONSIDER -> "❄️ ⑨ 评语：算得挺明白嘛，按节奏拿下没问题"
                PurchaseVerdictLevel.BUY -> "❄️ ⑨ 评语：余量稳如最强冰精，放心拿下！"
            }
        } else {
            null
        }

        return PurchaseEvaluationResult(
            level = level,
            title = title,
            score = score,
            tagline = tagline,
            reasons = reasons,
            cirnoComment = cirnoComment,
            estimatedUnitCostMinor = unitCostMinor,
        )
    }
}
