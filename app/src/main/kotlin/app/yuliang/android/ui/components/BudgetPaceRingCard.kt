package app.yuliang.android.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.prefs.ThemeSkin
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.budget.BudgetPaceEngine
import app.yuliang.core.money.Money
import kotlin.math.roundToInt

/**
 * 首页双同心环预算节奏卡：
 * - 外环：本周期剩余预算比例（绿/黄/红动态语义预警色）
 * - 内环：本周期剩余天数比例（青蓝色时间基准线）
 * - 不包含任何硬编码装饰数值，未配置预算时展示引导卡片。
 */
@Composable
fun BudgetPaceRingCard(
    pace: BudgetPaceEngine.PaceSnapshot?,
    onConfigureBudget: () -> Unit,
    modifier: Modifier = Modifier,
    showCirnoCompanion: Boolean = false,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    if (pace == null) {
        YuliangCard(
            modifier = modifier,
            onClick = onConfigureBudget,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(colors.statusInfoSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = colors.statusInfo,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("设置本周期预算", style = typography.cardTitle, color = colors.textPrimary)
                        Text(
                            text = "配置月度或日均预算后，自动计算双环花销节奏与每日可用余量。",
                            style = typography.caption,
                            color = colors.textSecondary,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        return
    }

    val accentColor: Color
    val softColor: Color
    val borderColor: Color
    val statusText: String
    when (pace.paceLevel) {
        BudgetPaceEngine.PaceLevel.COMFORTABLE -> {
            accentColor = colors.statusSafe
            softColor = colors.statusSafeSoft
            borderColor = colors.statusSafeBorder
            statusText = "节奏充裕"
        }
        BudgetPaceEngine.PaceLevel.WATCH -> {
            accentColor = colors.statusWarn
            softColor = colors.statusWarnSoft
            borderColor = colors.statusWarnBorder
            statusText = "保持节奏"
        }
        BudgetPaceEngine.PaceLevel.TIGHT -> {
            accentColor = colors.statusDanger
            softColor = colors.statusDangerSoft
            borderColor = colors.statusDangerBorder
            statusText = "余量偏紧"
        }
        BudgetPaceEngine.PaceLevel.OVER_BUDGET -> {
            accentColor = colors.statusDanger
            softColor = colors.statusDangerSoft
            borderColor = colors.statusDangerBorder
            statusText = "已超预算"
        }
    }

    val remainingPct = (pace.remainingRatio * 100f).roundToInt().coerceIn(0, 999)
    val timeRemainingRatio = (pace.daysRemaining.toFloat() / pace.totalDays.coerceAtLeast(1).toFloat())
        .coerceIn(0f, 1f)
    val animationsEnabled = YuliangTheme.animationsEnabled
    var ringEntered by remember { mutableStateOf(!animationsEnabled) }
    LaunchedEffect(animationsEnabled) { ringEntered = true }
    val targetBudget = if (ringEntered) pace.remainingRatio.coerceIn(0f, 1f) else 0f
    val targetTime = if (ringEntered) timeRemainingRatio else 0f
    val animatedBudgetRatio by animateFloatAsState(
        targetValue = targetBudget,
        animationSpec = tween(
            durationMillis = if (animationsEnabled) 560 else 0,
            easing = YuliangDecelerateEasing,
        ),
        label = "budget_ring_progress",
    )
    val animatedTimeRatio by animateFloatAsState(
        targetValue = targetTime,
        animationSpec = tween(
            durationMillis = if (animationsEnabled) 560 else 0,
            easing = YuliangDecelerateEasing,
        ),
        label = "time_ring_progress",
    )

    val isCirnoSkin = YuliangTheme.skin == ThemeSkin.CIRNO
    val (cirnoMood, cirnoQuote) = when (pace.paceLevel) {
        BudgetPaceEngine.PaceLevel.COMFORTABLE -> CirnoMood.STRONG to "本小姐的预算管理果然是最强的！"
        BudgetPaceEngine.PaceLevel.WATCH -> CirnoMood.CALM to "稳住节奏，可别一不小心花超啦。"
        BudgetPaceEngine.PaceLevel.TIGHT -> CirnoMood.CALM to "稍微冷静一下，钱包快结霜了！"
        BudgetPaceEngine.PaceLevel.OVER_BUDGET -> CirnoMood.FROZEN to "⑨！本月预算已经被冻穿啦！"
    }

    Box(modifier = modifier.fillMaxWidth()) {
        YuliangCard(
            shape = RoundedCornerShape(radius.cardLarge),
            emphasized = true,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "周期预算余量",
                        style = typography.cardTitle,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    YuliangCapsule(
                        text = statusText,
                        leadingDotColor = accentColor,
                        containerColor = softColor,
                        contentColor = accentColor,
                        borderColor = borderColor,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(radius.xs))
                        .clickable(onClick = onConfigureBudget)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Text("调整", style = typography.caption, color = colors.textSecondary)
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "调整预算设置",
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Spacer(Modifier.height(spacing.md))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                Box(
                    modifier = Modifier.size(112.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val trackBudgetColor = colors.ringTrackBudget
                    val trackTimeColor = colors.ringTrackTime
                    val timeProgressColor = colors.statusInfo
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val outerStroke = 8.dp.toPx()
                        val innerStroke = 6.dp.toPx()
                        val ringGap = 5.dp.toPx()

                        val outerInset = outerStroke / 2f
                        val outerSize = Size(size.width - outerStroke, size.height - outerStroke)
                        drawArc(
                            color = trackBudgetColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(outerInset, outerInset),
                            size = outerSize,
                            style = Stroke(width = outerStroke, cap = StrokeCap.Round),
                        )
                        val budgetSweep = 360f * animatedBudgetRatio
                        if (budgetSweep > 0f) {
                            drawArc(
                                color = accentColor,
                                startAngle = -90f,
                                sweepAngle = budgetSweep,
                                useCenter = false,
                                topLeft = Offset(outerInset, outerInset),
                                size = outerSize,
                                style = Stroke(width = outerStroke, cap = StrokeCap.Round),
                            )
                            drawCircle(
                                color = colors.surface,
                                radius = outerStroke * 0.22f,
                                center = Offset(size.width / 2f, outerInset),
                            )
                        }

                        val innerInset = outerStroke + ringGap + innerStroke / 2f
                        val innerDiameter = (size.width - innerInset * 2f).coerceAtLeast(1f)
                        val innerSize = Size(innerDiameter, innerDiameter)
                        drawArc(
                            color = trackTimeColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(innerInset, innerInset),
                            size = innerSize,
                            style = Stroke(width = innerStroke, cap = StrokeCap.Round),
                        )
                        val timeSweep = 360f * animatedTimeRatio
                        if (timeSweep > 0f) {
                            drawArc(
                                color = timeProgressColor,
                                startAngle = -90f,
                                sweepAngle = timeSweep,
                                useCenter = false,
                                topLeft = Offset(innerInset, innerInset),
                                size = innerSize,
                                style = Stroke(width = innerStroke, cap = StrokeCap.Round),
                            )
                            drawCircle(
                                color = colors.surface,
                                radius = innerStroke * 0.22f,
                                center = Offset(size.width / 2f, innerInset),
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "$remainingPct%",
                            style = typography.amountMedium,
                            color = if (pace.remainingMinor < 0L) colors.statusDanger else colors.textPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = "余量",
                            style = typography.micro,
                            color = colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = Money.formatYuan(pace.remainingMinor, withSymbol = true),
                            style = typography.amountLarge,
                            color = if (pace.remainingMinor < 0L) colors.statusDanger else colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "已用 ${Money.formatYuan(pace.spentMinor, withSymbol = true)} / 预算 ${Money.formatYuan(pace.effectiveBudgetMinor, withSymbol = true)}",
                            style = typography.numericCaption,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(radius.innerCard),
                        color = softColor,
                        border = BorderStroke(spacing.hairline, borderColor),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = spacing.sm, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("本日可用余量", style = typography.caption, color = colors.textSecondary)
                                Text(
                                    text = Money.formatYuan(pace.todayRemainingMinor, withSymbol = true),
                                    style = typography.amountMedium,
                                    color = accentColor,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                text = "日均 ${Money.formatYuan(pace.suggestedDailyMinor, withSymbol = true)} · 今日已支 ${Money.formatYuan(pace.todaySpentMinor, withSymbol = true)}",
                                style = typography.numericCaption,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(spacing.sm))
            YuliangHairlineDivider()
            Spacer(Modifier.height(spacing.xs))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RingLegendItem(
                    dotColor = accentColor,
                    label = "外环 · 剩余预算 $remainingPct%",
                )
                Spacer(Modifier.width(spacing.xs))
                RingLegendItem(
                    dotColor = colors.statusInfo,
                    label = "内环 · 剩余 ${pace.daysRemaining}/${pace.totalDays} 天",
                )
            }

            if (showCirnoCompanion) {
                Spacer(Modifier.height(spacing.sm))
                CirnoCompanionBanner(
                    mood = cirnoMood,
                    message = cirnoQuote,
                    accentColor = accentColor,
                    softColor = softColor,
                    borderColor = borderColor,
                )
            }
        }

        if (isCirnoSkin) {
            CirnoIceCrystalWatermark(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = 10.dp),
            )
        }
    }
}

@Composable
private fun RingLegendItem(
    dotColor: Color,
    label: String,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = label,
            style = typography.numericCaption,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
