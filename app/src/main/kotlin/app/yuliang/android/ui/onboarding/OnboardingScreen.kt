package app.yuliang.android.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangPrimaryButton
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.AccountType
import app.yuliang.core.money.Money

@Composable
fun OnboardingScreen(
    onComplete: (
        timeZone: String,
        cycleStartDay: Int,
        monthlyBudgetMinor: Long,
        accountName: String,
        accountType: AccountType,
        openingBalanceMinor: Long,
        cardLast4: String?,
        institutionName: String?,
        seedDefaultCategories: Boolean,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onOpenLegacyMigration: () -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    var timeZone by remember { mutableStateOf(LedgerDate.DEFAULT_TIME_ZONE) }
    var cycleStartDay by remember { mutableIntStateOf(1) }
    var customStartDayText by remember { mutableStateOf("20") }
    var useCustomDay by remember { mutableStateOf(false) }

    var accountName by remember { mutableStateOf("银行卡") }
    var accountType by remember { mutableStateOf(AccountType.BANK) }
    var openingBalanceText by remember { mutableStateOf("0.00") }
    var cardLast4 by remember { mutableStateOf("") }
    var institutionName by remember { mutableStateOf("") }
    var monthlyBudgetText by remember { mutableStateOf("") }
    var seedCategories by remember { mutableStateOf(true) }

    var errorText by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = spacing.screenHorizontal, vertical = spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
            Text("欢迎使用余量", style = typography.pageTitle, color = colors.textPrimary)
            Text(
                "从真实账户余额与消费节奏开始，所有财务事实均本地离线保存。",
                style = typography.bodySecondary,
                color = colors.textSecondary,
            )
        }

        YuliangCard(emphasized = true) {
            Text("1. 账本周期与时区", style = typography.sectionTitle, color = colors.textPrimary)
            Spacer(Modifier.height(spacing.xs))
            Text("建账后时区将锁定，确保历史日期不随旅行漂移。", style = typography.caption, color = colors.textSecondary)
            Spacer(Modifier.height(spacing.sm))

            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                YuliangCapsule(
                    text = "Asia/Shanghai",
                    containerColor = if (timeZone == "Asia/Shanghai") colors.statusSafeSoft else colors.surfaceVariant,
                    contentColor = if (timeZone == "Asia/Shanghai") colors.statusSafe else colors.textSecondary,
                    borderColor = if (timeZone == "Asia/Shanghai") colors.statusSafeBorder else colors.outlineSubtle,
                    onClick = { timeZone = "Asia/Shanghai" },
                )
                YuliangCapsule(
                    text = "Asia/Hong_Kong",
                    containerColor = if (timeZone == "Asia/Hong_Kong") colors.statusSafeSoft else colors.surfaceVariant,
                    contentColor = if (timeZone == "Asia/Hong_Kong") colors.statusSafe else colors.textSecondary,
                    borderColor = if (timeZone == "Asia/Hong_Kong") colors.statusSafeBorder else colors.outlineSubtle,
                    onClick = { timeZone = "Asia/Hong_Kong" },
                )
            }

            Spacer(Modifier.height(spacing.sm))
            Text("每月预算起始日", style = typography.label, color = colors.textPrimary)
            Spacer(Modifier.height(spacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                YuliangCapsule(
                    text = "每月 1 日（自然月）",
                    containerColor = if (!useCustomDay && cycleStartDay == 1) colors.statusSafeSoft else colors.surfaceVariant,
                    contentColor = if (!useCustomDay && cycleStartDay == 1) colors.statusSafe else colors.textSecondary,
                    borderColor = if (!useCustomDay && cycleStartDay == 1) colors.statusSafeBorder else colors.outlineSubtle,
                    onClick = { useCustomDay = false; cycleStartDay = 1 },
                )
                YuliangCapsule(
                    text = "每月 20 日（生活费）",
                    containerColor = if (!useCustomDay && cycleStartDay == 20) colors.statusSafeSoft else colors.surfaceVariant,
                    contentColor = if (!useCustomDay && cycleStartDay == 20) colors.statusSafe else colors.textSecondary,
                    borderColor = if (!useCustomDay && cycleStartDay == 20) colors.statusSafeBorder else colors.outlineSubtle,
                    onClick = { useCustomDay = false; cycleStartDay = 20 },
                )
                YuliangCapsule(
                    text = "自定义",
                    containerColor = if (useCustomDay) colors.statusSafeSoft else colors.surfaceVariant,
                    contentColor = if (useCustomDay) colors.statusSafe else colors.textSecondary,
                    borderColor = if (useCustomDay) colors.statusSafeBorder else colors.outlineSubtle,
                    onClick = { useCustomDay = true },
                )
            }
            if (useCustomDay) {
                Spacer(Modifier.height(spacing.xs))
                OutlinedTextField(
                    value = customStartDayText,
                    onValueChange = { if (it.all { ch -> ch.isDigit() } && it.length <= 2) customStartDayText = it },
                    label = { Text("每月几号开始（1–30，0 代表月末）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(spacing.sm))
            OutlinedTextField(
                value = monthlyBudgetText,
                onValueChange = { monthlyBudgetText = it.trim() },
                label = { Text("本周期总预算（元，可先留空稍后设）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        YuliangCard {
            Text("2. 建立第一个真实账户", style = typography.sectionTitle, color = colors.textPrimary)
            Spacer(Modifier.height(spacing.sm))
            OutlinedTextField(
                value = accountName,
                onValueChange = { accountName = it },
                label = { Text("账户名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(spacing.xs))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                listOf(
                    AccountType.BANK to "银行卡",
                    AccountType.WALLET to "钱包",
                    AccountType.CASH to "现金",
                    AccountType.SAVINGS to "储蓄",
                    AccountType.FOREIGN_CARD to "境外卡",
                ).forEach { (type, label) ->
                    val selected = accountType == type
                    Surface(
                        shape = RoundedCornerShape(radius.sm),
                        color = if (selected) colors.statusSafeSoft else colors.surfaceVariant,
                        border = BorderStroke(
                            spacing.hairline,
                            if (selected) colors.statusSafeBorder else colors.outlineSubtle,
                        ),
                        modifier = Modifier.clickable { accountType = type },
                    ) {
                        Text(
                            text = label,
                            style = typography.numericCaption,
                            color = if (selected) colors.statusSafe else colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 12.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(spacing.xs))
            OutlinedTextField(
                value = openingBalanceText,
                onValueChange = { openingBalanceText = it.trim() },
                label = { Text("当前真实余额（元）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (accountType == AccountType.BANK || accountType == AccountType.FOREIGN_CARD) {
                Spacer(Modifier.height(spacing.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    OutlinedTextField(
                        value = institutionName,
                        onValueChange = { institutionName = it },
                        label = { Text("银行名（选填，用于账单匹配）") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f),
                    )
                    OutlinedTextField(
                        value = cardLast4,
                        onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 4) cardLast4 = it },
                        label = { Text("尾号4位") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(spacing.xs))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { seedCategories = !seedCategories },
            ) {
                Checkbox(checked = seedCategories, onCheckedChange = { seedCategories = it })
                Text(
                    "同时初始化常用收支分类（餐饮、交通、订阅、娱乐、购物、工资、生活费等）",
                    style = typography.bodySecondary,
                    color = colors.textPrimary,
                )
            }
        }

        if (errorText != null) {
            Text(errorText!!, style = typography.bodySecondary, color = colors.statusDanger)
        }

        YuliangPrimaryButton(
            text = if (isSubmitting) "正在建账…" else "开始使用余量",
            enabled = !isSubmitting,
            onClick = {
                val startDay = if (useCustomDay) {
                    customStartDayText.toIntOrNull()?.takeIf { it in 0..30 } ?: run {
                        errorText = "自定义起始日须为 1–30 或 0（月末）"
                        return@YuliangPrimaryButton
                    }
                } else {
                    cycleStartDay
                }
                val openingMinor = try {
                    Money.parseStrict(openingBalanceText.ifEmpty { "0" }, signed = true)
                } catch (_: Exception) {
                    errorText = "请输入有效的开户余额"
                    return@YuliangPrimaryButton
                }
                val budgetMinor = if (monthlyBudgetText.isBlank()) {
                    0L
                } else {
                    try {
                        Money.parseStrict(monthlyBudgetText, signed = false)
                    } catch (_: Exception) {
                        errorText = "请输入有效的预算金额"
                        return@YuliangPrimaryButton
                    }
                }
                if (accountName.isBlank()) {
                    errorText = "请填写账户名称"
                    return@YuliangPrimaryButton
                }
                if (cardLast4.isNotEmpty() && cardLast4.length != 4) {
                    errorText = "银行卡尾号须为 4 位数字"
                    return@YuliangPrimaryButton
                }
                errorText = null
                isSubmitting = true
                onComplete(
                    timeZone,
                    startDay,
                    budgetMinor,
                    accountName.trim(),
                    accountType,
                    openingMinor,
                    cardLast4.takeIf { it.isNotEmpty() },
                    institutionName.trim().takeIf { it.isNotEmpty() },
                    seedCategories,
                    { isSubmitting = false },
                    { err ->
                        isSubmitting = false
                        errorText = err
                    },
                )
            },
        )

        Spacer(Modifier.height(spacing.xs))
        TextButton(
            onClick = onOpenLegacyMigration,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("已有旧版余量备份？直接导入迁移", color = colors.statusInfo)
        }
    }
}
