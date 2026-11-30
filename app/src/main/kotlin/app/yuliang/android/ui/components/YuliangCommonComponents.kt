package app.yuliang.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.model.AdjustmentDirection
import app.yuliang.core.model.RefundMark
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun YuliangCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(YuliangTheme.radius.card),
    containerColor: Color = YuliangTheme.colors.surface,
    borderColor: Color? = null,
    emphasized: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(YuliangTheme.spacing.cardPadding),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = YuliangTheme.colors
    val resolvedBorderColor = borderColor ?: if (emphasized) colors.outlineStrong else colors.outlineSubtle
    val elevation = when {
        colors.isDark -> 0.dp
        emphasized -> 2.dp
        else -> 1.dp
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = containerColor,
        shadowElevation = elevation,
        border = BorderStroke(YuliangTheme.spacing.hairline, resolvedBorderColor),
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/**
 * 统一顶栏：用于主 Tab 固定标题栏与二级页面返回栏，保证高度、留白和视觉锚点一致。
 */
@Composable
fun YuliangTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    showDivider: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (onBack != null) spacing.xs else spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = spacing.xs,
                    bottom = spacing.xs,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = colors.textPrimary,
                    )
                }
                Spacer(Modifier.width(2.dp))
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    style = typography.sectionTitle,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = typography.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                content = actions,
            )
        }
        if (showDivider) {
            YuliangHairlineDivider()
        }
    }
}

/**
 * 统一分段切换控件：平滑切换背景与文字色，配合 1.dp 细描边保持克制质感。
 */
@Composable
fun YuliangSegmentedControl(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val radius = YuliangTheme.radius

    Surface(
        shape = RoundedCornerShape(radius.md),
        color = colors.surfaceVariant,
        border = BorderStroke(YuliangTheme.spacing.hairline, colors.outlineSubtle),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val tabBg by animateColorAsState(
                    targetValue = if (selected) colors.surface else colors.surfaceVariant,
                    animationSpec = tween(180),
                    label = "seg_bg_$index",
                )
                val tabTextColor by animateColorAsState(
                    targetValue = if (selected) colors.textPrimary else colors.textSecondary,
                    animationSpec = tween(180),
                    label = "seg_text_$index",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(radius.sm))
                        .background(tabBg)
                        .then(
                            if (selected) {
                                Modifier.border(
                                    width = YuliangTheme.spacing.hairline,
                                    color = colors.outlineSubtle,
                                    shape = RoundedCornerShape(radius.sm),
                                )
                            } else {
                                Modifier
                            },
                        )
                        .clickable { onSelect(index) }
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = typography.label,
                        color = tabTextColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 统一区块头：左侧分组标题 + 可选右侧操作文案。
 */
@Composable
fun YuliangSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = typography.sectionEyebrow,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Text(
                text = actionLabel,
                style = typography.label,
                color = colors.statusInfo,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(RoundedCornerShape(YuliangTheme.radius.xs))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/**
 * 统一空状态占位组件：柔和圆形图标底块 + 主副说明 + 可选胶囊按钮。
 */
@Composable
fun YuliangEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = spacing.lg, horizontal = spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(colors.surfaceVariant)
                .border(spacing.hairline, colors.outlineSubtle, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = typography.body,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = subtitle,
                style = typography.caption,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Spacer(Modifier.height(2.dp))
            YuliangCapsule(
                text = actionLabel,
                containerColor = colors.primaryAction,
                contentColor = colors.onPrimaryAction,
                borderColor = colors.primaryAction,
                onClick = onAction,
            )
        }
    }
}

/**
 * 单行防溢出胶囊组件：强制 maxLines = 1, softWrap = false，避免设计稿中的文字折行溢出。
 */
@Composable
fun YuliangCapsule(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = YuliangTheme.colors.surfaceVariant,
    contentColor: Color = YuliangTheme.colors.textPrimary,
    borderColor: Color = YuliangTheme.colors.outlineSubtle,
    leadingIcon: ImageVector? = null,
    leadingDotColor: Color? = null,
    trailingIcon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
) {
    val shape = CircleShape
    val spacing = YuliangTheme.spacing
    Surface(
        modifier = modifier
            .wrapContentWidth()
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = containerColor,
        border = BorderStroke(spacing.hairline, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = spacing.sm, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(leadingDotColor),
                )
            }
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = text,
                style = YuliangTheme.typography.numericCaption,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
fun YuliangPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = YuliangTheme.colors.primaryAction,
    contentColor: Color = YuliangTheme.colors.onPrimaryAction,
    height: Dp = 50.dp,
    content: (@Composable RowScope.() -> Unit)? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        shape = RoundedCornerShape(YuliangTheme.radius.md),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = YuliangTheme.colors.surfaceVariant,
            disabledContentColor = YuliangTheme.colors.textMuted,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
    ) {
        if (content != null) {
            content()
        } else {
            Text(
                text = text,
                style = YuliangTheme.typography.cardTitle,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun YuliangHairlineDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = YuliangTheme.spacing.hairline,
        color = YuliangTheme.colors.outlineSubtle,
    )
}

@Composable
fun TransactionRowItem(
    transaction: TransactionEntity,
    categoryName: String,
    categoryIconKey: String,
    accountName: String,
    toAccountName: String?,
    timeZone: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    val (icon, iconTint, iconBg) = when (transaction.type) {
        TransactionType.TRANSFER -> Triple(
            CategoryIconRegistry.transferIcon(),
            colors.transfer,
            colors.statusInfoSoft,
        )
        TransactionType.ADJUSTMENT -> Triple(
            CategoryIconRegistry.adjustmentIcon(),
            colors.adjustment,
            colors.surfaceVariant,
        )
        TransactionType.INCOME -> Triple(
            CategoryIconRegistry.resolve(categoryIconKey, categoryName),
            colors.statusSafe,
            colors.statusSafeSoft,
        )
        TransactionType.EXPENSE -> Triple(
            CategoryIconRegistry.resolve(categoryIconKey, categoryName),
            colors.textPrimary,
            colors.surfaceVariant,
        )
    }

    val titleText = when (transaction.type) {
        TransactionType.TRANSFER -> "转账 · $accountName → ${toAccountName ?: ""}"
        TransactionType.ADJUSTMENT -> transaction.reason?.takeIf { it.isNotBlank() } ?: "余额校正"
        else -> transaction.counterparty.ifBlank { transaction.note.ifBlank { categoryName } }
    }

    val timeStr = runCatching {
        Instant.ofEpochMilli(transaction.occurredAt)
            .atZone(ZoneId.of(timeZone))
            .format(TIME_FORMATTER)
    }.getOrDefault("")

    val subtitleParts = buildList {
        if (timeStr.isNotEmpty()) add(timeStr)
        when (transaction.type) {
            TransactionType.TRANSFER -> add("账户间流转")
            TransactionType.ADJUSTMENT -> add(accountName)
            else -> {
                add(categoryName)
                add(accountName)
            }
        }
    }.joinToString(" · ")

    val (amountText, amountColor) = when (transaction.type) {
        TransactionType.INCOME -> "+${Money.formatYuan(transaction.amountMinor, withSymbol = true)}" to colors.income
        TransactionType.EXPENSE -> "-${Money.formatYuan(transaction.amountMinor, withSymbol = true)}" to colors.expense
        TransactionType.TRANSFER -> Money.formatYuan(transaction.amountMinor, withSymbol = true) to colors.transfer
        TransactionType.ADJUSTMENT -> {
            val signed = if (transaction.direction == AdjustmentDirection.INCREASE) {
                "+${Money.formatYuan(transaction.amountMinor, withSymbol = true)}"
            } else {
                "-${Money.formatYuan(transaction.amountMinor, withSymbol = true)}"
            }
            signed to colors.adjustment
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(YuliangTheme.radius.sm))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(iconBg)
                .border(YuliangTheme.spacing.hairline, colors.outlineSubtle, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = titleText,
                    style = typography.body,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (transaction.aaShares >= 2) {
                    MicroTag(
                        text = "AA 1/${transaction.aaShares}",
                        containerColor = colors.statusInfoSoft,
                        contentColor = colors.statusInfo,
                    )
                }
                if (transaction.budgetExcluded) {
                    MicroTag(
                        text = "不计预算",
                        containerColor = colors.statusWarnSoft,
                        contentColor = colors.statusWarn,
                    )
                }
                if (transaction.refundMark == RefundMark.REFUNDED_EXPENSE) {
                    MicroTag(
                        text = "已退款",
                        containerColor = colors.statusSafeSoft,
                        contentColor = colors.statusSafe,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitleParts,
                style = typography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(spacing.xs))
        Text(
            text = amountText,
            style = typography.amountSmall,
            color = amountColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
fun MicroTag(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(containerColor)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = YuliangTheme.typography.micro,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
