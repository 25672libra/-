package app.yuliang.android.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.backup.BackupPreview
import app.yuliang.android.data.backup.ExportOutcome
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.YuliangPrimaryButton
import app.yuliang.android.ui.components.YuliangTopBar
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.money.Money
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val EXPORT_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * 原生 SAF 备份导出（Schema v3）与旧版余量（v1 / v2）无损迁移恢复页。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupMigrationScreen(
    state: YuliangUiState,
    onExportBackup: (
        outputStream: OutputStream,
        onSuccess: (ExportOutcome) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onPreviewBackup: (
        inputStream: InputStream,
        onSuccess: (BackupPreview) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onRestoreBackup: (
        preview: BackupPreview,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    var preview by remember { mutableStateOf<BackupPreview?>(null) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val stream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
        if (stream == null) {
            errorText = "无法创建导出文件输出流"
            return@rememberLauncherForActivityResult
        }
        isBusy = true
        errorText = null
        statusText = null
        onExportBackup(
            stream,
            { outcome ->
                isBusy = false
                statusText = "备份已导出（${outcome.bytesWritten / 1024} KB）"
            },
            { err ->
                isBusy = false
                errorText = err
            },
        )
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
        if (stream == null) {
            errorText = "无法打开选中的备份文件"
            return@rememberLauncherForActivityResult
        }
        isBusy = true
        errorText = null
        statusText = null
        onPreviewBackup(
            stream,
            { result ->
                isBusy = false
                preview = result
            },
            { err ->
                isBusy = false
                preview = null
                errorText = err
            },
        )
    }

    val lastExportedLabel = remember(state.settings.lastExportedAt, state.settings.timeZone) {
        val ts = state.settings.lastExportedAt
        if (ts == null) {
            "尚未导出过备份"
        } else {
            val zdt = Instant.ofEpochMilli(ts).atZone(ZoneId.of(state.settings.timeZone))
            "上次导出：${EXPORT_TIME_FMT.format(zdt)}"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        YuliangTopBar(
            title = "数据备份与旧版迁移",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = spacing.screenHorizontal, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
        ) {
            item {
                YuliangCard {
                    Text("导出原生备份（Schema v3 JSON）", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "包含全部账户、分类、流水、计划、预算、专款及导入规则，全离线保存在您指定的本地位置。",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(lastExportedLabel, style = typography.numericCaption, color = colors.textMuted)
                    Spacer(Modifier.height(spacing.md))
                    YuliangPrimaryButton(
                        text = if (isBusy) "处理中…" else "导出 JSON 备份文件",
                        enabled = !isBusy,
                        onClick = { exportLauncher.launch("yuliang-backup-${state.todayIso}.json") },
                    )
                }
            }

            item {
                YuliangCard {
                    Text("导入恢复 / 旧版余量 v1-v2 迁移", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "支持导入原生 v3 备份及旧版余量 v1/v2 JSON 备份。选择文件后会先解析并展示 12 张核心数据表校验摘要，确认后再覆盖本地账本。",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(spacing.md))
                    OutlinedButton(
                        onClick = {
                            importLauncher.launch(
                                arrayOf(
                                    "application/json",
                                    "text/plain",
                                    "application/octet-stream",
                                ),
                            )
                        },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("选择备份文件并校验预览")
                    }
                }
            }

            if (errorText != null) {
                item {
                    YuliangCard(
                        containerColor = colors.statusDangerSoft,
                        borderColor = colors.statusDangerBorder,
                    ) {
                        Text(errorText!!, style = typography.bodySecondary, color = colors.statusDanger)
                    }
                }
            }

            if (statusText != null) {
                item {
                    YuliangCard(
                        containerColor = colors.statusSafeSoft,
                        borderColor = colors.statusSafeBorder,
                    ) {
                        Text(statusText!!, style = typography.bodySecondary, color = colors.statusSafe)
                    }
                }
            }

            if (preview != null) {
                val p = preview!!
                val s = p.summary
                item {
                    YuliangCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("备份校验摘要", style = typography.cardTitle, color = colors.textPrimary)
                            YuliangCapsule(
                                text = if (s.isLegacyUpgrade) "旧版 v${s.sourceFormatVersion} → v3" else "原生 v${s.sourceFormatVersion}",
                                containerColor = colors.statusInfoSoft,
                                contentColor = colors.statusInfo,
                                borderColor = colors.statusInfoBorder,
                            )
                        }
                        Spacer(Modifier.height(spacing.xs))
                        Text(
                            text = "导出时间：${s.exportedAt} · 时区：${s.timeZone}",
                            style = typography.caption,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = "流水日期范围：${s.firstDate ?: "-"} 至 ${s.lastDate ?: "-"}",
                            style = typography.caption,
                            color = colors.textSecondary,
                        )
                        Spacer(Modifier.height(spacing.sm))
                        YuliangHairlineDivider()
                        Spacer(Modifier.height(spacing.sm))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("迁移后净总余额", style = typography.body, color = colors.textSecondary)
                            Text(
                                text = Money.formatYuan(s.totalBalanceMinor, withSymbol = true),
                                style = typography.amountMedium,
                                color = if (s.totalBalanceMinor < 0L) colors.statusDanger else colors.textPrimary,
                            )
                        }
                        if (s.totalReservedMinor != 0L) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("专款冻结余额", style = typography.caption, color = colors.textSecondary)
                                Text(
                                    text = Money.formatYuan(s.totalReservedMinor, withSymbol = true),
                                    style = typography.amountSmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }

                        Spacer(Modifier.height(spacing.sm))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                "账户 ${s.accountCount}",
                                "分类 ${s.categoryCount}",
                                "来源 ${s.sourceCount}",
                                "流水 ${s.transactionCount}",
                                "回执 ${s.receiptCount}",
                                "计划 ${s.planCount}",
                                "待定项 ${s.occurrenceCount}",
                                "预算 ${s.budgetCount}",
                                "目标 ${s.goalCount}",
                                "专款 ${s.reservationCount}",
                                "专款明细 ${s.reservationEntryCount}",
                                "商户规则 ${s.merchantRuleCount}",
                            ).forEach { badge ->
                                YuliangCapsule(text = badge)
                            }
                        }

                        Spacer(Modifier.height(spacing.md))
                        YuliangPrimaryButton(
                            text = if (isBusy) "恢复写入中…" else "确认恢复并覆盖当前账本",
                            enabled = !isBusy,
                            onClick = { showRestoreConfirm = true },
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(spacing.xl)) }
        }
    }

    if (showRestoreConfirm && preview != null) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            title = { Text("确认覆盖本地账本？", style = typography.sectionTitle) },
            text = {
                Text(
                    text = "此操作会在单事务中清空当前本地数据并写入备份中的 ${preview!!.summary.accountCount} 个账户与 ${preview!!.summary.transactionCount} 笔流水，操作不可撤销。",
                    style = typography.bodySecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = preview ?: return@TextButton
                        showRestoreConfirm = false
                        isBusy = true
                        errorText = null
                        onRestoreBackup(
                            target,
                            {
                                isBusy = false
                                preview = null
                                statusText = "账本已完整恢复并刷新"
                            },
                            { err ->
                                isBusy = false
                                errorText = err
                            },
                        )
                    },
                ) {
                    Text("确认覆盖恢复", color = colors.statusDanger)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }) { Text("取消") }
            },
        )
    }
}
