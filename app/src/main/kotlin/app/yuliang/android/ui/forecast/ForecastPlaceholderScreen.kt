package app.yuliang.android.ui.forecast

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.LedgerDate

/**
 * 计划与现金流预测占位页（Phase 2 完整接入）：
 * - 顶栏去掉重复绿色头像，左上角单行账期胶囊
 * - 严禁写死假曲线或模拟数字，清晰说明 Phase 2 交付内容
 */
@Composable
fun ForecastPlaceholderScreen(state: YuliangUiState) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    val period = state.currentPeriod
    val todayDate = LedgerDate.parse(state.todayIso)
    val daysRemaining = period.daysRemainingInclusive(todayDate)
    val periodLabel = "${period.startIso.substring(5).replace('-', '/')} - ${period.endIso.substring(5).replace('-', '/')} · 距期末 $daysRemaining 天"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(horizontal = spacing.screenHorizontal),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            YuliangCapsule(
                text = periodLabel,
                leadingIcon = Icons.Rounded.CalendarToday,
                containerColor = colors.surface,
                contentColor = colors.textPrimary,
                borderColor = colors.outlineSubtle,
            )
        }

        Text("计划与现金流预测", style = typography.pageTitle, color = colors.textPrimary)
        Spacer(Modifier.height(spacing.xxs))
        Text("Phase 2 核心金融引擎接入位", style = typography.bodySecondary, color = colors.textSecondary)

        Spacer(Modifier.height(spacing.lg))

        YuliangCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(colors.statusSafeSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ShowChart,
                        contentDescription = null,
                        tint = colors.statusSafe,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Text("即将上线：未来 30 / 90 天现金流推演", style = typography.sectionTitle, color = colors.textPrimary)
                Text(
                    "Room Schema v1 已就绪（plans / occurrences / goals / reservations）。Phase 2 将接入周期订阅、专款预留、承诺后余量计算及买前模拟双曲线图表。",
                    style = typography.bodySecondary,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
