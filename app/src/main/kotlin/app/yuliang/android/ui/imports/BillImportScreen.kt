package app.yuliang.android.ui.imports

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuliang.android.ShareImportActivity
import app.yuliang.android.data.repository.ImportCommitResult
import app.yuliang.android.data.repository.ImportLinePreview
import app.yuliang.android.data.repository.ImportPreview
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.YuliangPrimaryButton
import app.yuliang.android.ui.components.YuliangTopBar
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.importer.AccountMatchConfidence
import app.yuliang.core.importer.BillPlatform
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 微信 XLSX / 支付宝 CSV 账单预览与防重导入页面：
 * 支持 SAF 选择与外部应用 ACTION_SEND 分享接管、默认账户分配、自动开户日前移及前 30 条结果预览。
 */
@Composable
fun BillImportScreen(
    state: YuliangUiState,
    pendingSharedImportPath: String?,
    onConsumeSharedImportPath: () -> Unit,
    onPreviewImport: (
        bytes: ByteArray,
        defaultAccountId: String,
        onSuccess: (ImportPreview) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onCommitImport: (
        preview: ImportPreview,
        adjustEmptyAccountOpeningDate: Boolean,
        onSuccess: (ImportCommitResult) -> Unit,
        onError: (String) -> Unit,
    ) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    val activeAccounts = remember(state.accounts) {
        state.accounts.filter { it.archivedAt == null }
    }
    var defaultAccountId by remember(activeAccounts) {
        mutableStateOf(activeAccounts.firstOrNull()?.id.orEmpty())
    }
    var adjustOpeningDate by remember { mutableStateOf(true) }
    var loadedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var loadedFileName by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ImportPreview?>(null) }
    var commitResult by remember { mutableStateOf<ImportCommitResult?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    fun triggerPreview(bytes: ByteArray, fileName: String) {
        if (defaultAccountId.isBlank()) {
            errorText = "请先创建至少一个可用账户后再导入账单"
            return
        }
        isBusy = true
        errorText = null
        commitResult = null
        loadedBytes = bytes
        loadedFileName = fileName
        onPreviewImport(
            bytes,
            defaultAccountId,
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

    LaunchedEffect(pendingSharedImportPath, defaultAccountId) {
        val path = pendingSharedImportPath ?: return@LaunchedEffect
        onConsumeSharedImportPath()
        val file = File(path)
        try {
            if (!file.exists()) {
                errorText = "分享的临时账单文件已失效，请重新分享或手动选择文件"
                return@LaunchedEffect
            }
            if (file.length() > ShareImportActivity.MAX_SHARED_BYTES) {
                errorText = "账单文件超过 20 MiB 上限"
                return@LaunchedEffect
            }
            val bytes = file.readBytes()
            triggerPreview(bytes, "外部分享账单 (${file.extension.uppercase().ifEmpty { "FILE" }})")
        } catch (err: Exception) {
            errorText = err.message ?: "读取分享账单失败"
        } finally {
            runCatching { file.delete() }
        }
    }

    val openFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > ShareImportActivity.MAX_SHARED_BYTES) {
                        throw IllegalArgumentException("账单文件超过 20 MiB 限制")
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            } ?: throw IllegalStateException("无法打开选中的账单文件")
        }.onSuccess { bytes ->
            val displayName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() }
            val name = displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "已选账单文件"
            triggerPreview(bytes, name)
        }.onFailure { err ->
            errorText = err.message ?: "读取文件失败"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        YuliangTopBar(
            title = "微信 / 支付宝账单导入",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = spacing.screenHorizontal, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
        ) {
            item {
                YuliangCard {
                    Text("1. 选择默认兜底账户", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "解析时将优先按卡尾号/机构名/支付方式自动匹配现有账户；未命中时统一落入下方选定的默认账户。",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(spacing.sm))
                    if (activeAccounts.isEmpty()) {
                        Text("暂无可用账户，请先去创建账户。", style = typography.caption, color = colors.statusDanger)
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        ) {
                            activeAccounts.forEach { acc ->
                                val selected = acc.id == defaultAccountId
                                YuliangCapsule(
                                    text = acc.name,
                                    containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                                    contentColor = if (selected) colors.onPrimaryAction else colors.textPrimary,
                                    onClick = {
                                        defaultAccountId = acc.id
                                        val bytes = loadedBytes
                                        if (bytes != null) {
                                            triggerPreview(bytes, loadedFileName ?: "已选账单文件")
                                        }
                                    },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(spacing.md))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.sm))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("空账户自动前移开户日", style = typography.body, color = colors.textPrimary)
                            Text(
                                text = "若目标账户尚无任何流水且账单日期更早，自动调整其开户日期以完整导入历史账单。",
                                style = typography.caption,
                                color = colors.textSecondary,
                            )
                        }
                        Spacer(Modifier.width(spacing.sm))
                        Switch(
                            checked = adjustOpeningDate,
                            onCheckedChange = { adjustOpeningDate = it },
                        )
                    }
                }
            }

            item {
                YuliangCard {
                    Text("2. 选择账单文件（微信 XLSX/CSV · 支付宝 CSV）", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(spacing.xs))
                    if (loadedFileName != null) {
                        Text(
                            text = "当前文件：$loadedFileName",
                            style = typography.caption,
                            color = colors.statusInfo,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(spacing.xs))
                    }
                    YuliangPrimaryButton(
                        text = if (isBusy) "解析处理中…" else "从文件管理器选择账单",
                        enabled = !isBusy && activeAccounts.isNotEmpty(),
                        onClick = {
                            openFileLauncher.launch(
                                arrayOf(
                                    "text/csv",
                                    "text/comma-separated-values",
                                    "text/plain",
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "application/vnd.ms-excel",
                                    "application/octet-stream",
                                ),
                            )
                        },
                    )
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

            if (commitResult != null) {
                val res = commitResult!!
                item {
                    YuliangCard(
                        containerColor = colors.statusSafeSoft,
                        borderColor = colors.statusSafeBorder,
                    ) {
                        Text("导入完成", style = typography.cardTitle, color = colors.statusSafe)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "新增入账 ${res.insertedCount} 笔 · 重复忽略 ${res.ignoredDuplicateCount} 笔 · 调整空账户开户日 ${res.adjustedAccountCount} 个",
                            style = typography.bodySecondary,
                            color = colors.textPrimary,
                        )
                    }
                }
            }

            if (preview != null) {
                val p = preview!!
                val effectiveImportableCount = p.effectiveImportableCount(adjustOpeningDate)
                val effectiveBlockedCount = p.effectiveBlockedOpeningCount(adjustOpeningDate)
                val unadjustedCount = p.unadjustedOpeningCount(adjustOpeningDate)
                val platformLabel = when (p.platform) {
                    BillPlatform.WECHAT -> "微信账单"
                    BillPlatform.ALIPAY -> "支付宝账单"
                }
                item {
                    YuliangCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("3. 解析预览汇总", style = typography.cardTitle, color = colors.textPrimary)
                            YuliangCapsule(
                                text = platformLabel,
                                containerColor = colors.statusInfoSoft,
                                contentColor = colors.statusInfo,
                                borderColor = colors.statusInfoBorder,
                            )
                        }
                        Spacer(Modifier.height(spacing.sm))
                        Text(
                            text = "共解析 ${p.totalParsedCount} 笔 · 可导入 ${effectiveImportableCount} 笔 · 已存在去重 ${p.duplicateCount} 笔 · 退款识别 ${p.refundRowCount} 笔",
                            style = typography.bodySecondary,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "过滤：非现金方式 ${p.skippedNonCashCount} · 非成交状态 ${p.skippedStatusCount} · 未来日期 ${p.futureDateCount} · 开户日阻断 ${effectiveBlockedCount} · 格式无效 ${p.invalidRowCount}",
                            style = typography.caption,
                            color = colors.textSecondary,
                        )
                        if (adjustOpeningDate && p.openingDateAdjustments.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "提交时将自动前移 ${p.openingDateAdjustments.size} 个空账户的开户日期以容纳历史账单。",
                                style = typography.caption,
                                color = colors.statusWarn,
                            )
                        } else if (!adjustOpeningDate && unadjustedCount > 0) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "已关闭自动前移开户日，${unadjustedCount} 笔早于空账户开户日的记录将被跳过。",
                                style = typography.caption,
                                color = colors.statusDanger,
                            )
                        }
                        Spacer(Modifier.height(spacing.md))
                        YuliangPrimaryButton(
                            text = if (isBusy) "写入账本中…" else "确认导入（${effectiveImportableCount} 笔）",
                            enabled = !isBusy && effectiveImportableCount > 0,
                            onClick = {
                                isBusy = true
                                errorText = null
                                onCommitImport(
                                    p,
                                    adjustOpeningDate,
                                    { res ->
                                        isBusy = false
                                        commitResult = res
                                        preview = null
                                    },
                                    { err ->
                                        isBusy = false
                                        errorText = err
                                    },
                                )
                            },
                        )
                    }
                }

                val sampleLines = p.lines.take(30)
                if (sampleLines.isNotEmpty()) {
                    item {
                        YuliangCard(contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("明细预览", style = typography.label, color = colors.textSecondary)
                                Text(
                                    text = if (p.lines.size > 30) "展示前 30 条 / 共 ${p.lines.size} 条" else "共 ${p.lines.size} 条",
                                    style = typography.numericCaption,
                                    color = colors.textMuted,
                                )
                            }
                            YuliangHairlineDivider()
                            sampleLines.forEachIndexed { idx, line ->
                                ImportPreviewLineItem(line = line, adjustOpeningDate = adjustOpeningDate)
                                if (idx < sampleLines.lastIndex) {
                                    YuliangHairlineDivider()
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(spacing.xl)) }
        }
    }
}

@Composable
private fun ImportPreviewLineItem(
    line: ImportLinePreview,
    adjustOpeningDate: Boolean,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val row = line.row

    val confidenceLabel = when (line.matchConfidence) {
        AccountMatchConfidence.CARD_LAST4 -> "尾号匹配"
        AccountMatchConfidence.INSTITUTION_AND_NAME -> "名称匹配"
        AccountMatchConfidence.CHANNEL_DEFAULT -> "渠道兜底"
        AccountMatchConfidence.FALLBACK_DEFAULT -> "默认账户"
    }

    val amountPrefix = if (row.type == TransactionType.INCOME) "+" else "-"
    val amountColor = if (row.type == TransactionType.INCOME) colors.income else colors.textPrimary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = row.note.ifBlank { row.counterparty.ifBlank { row.goods.ifBlank { line.targetCategoryName } } },
                style = typography.body,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${row.date} · ${line.targetCategoryName} · ${line.targetAccountName}",
                style = typography.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MicroTag(confidenceLabel, colors.statusInfoSoft, colors.statusInfo)
                when {
                    line.isDuplicate -> MicroTag("已存在去重", colors.surfaceVariant, colors.textMuted)
                    line.isFutureDate -> MicroTag("未来日期跳过", colors.statusWarnSoft, colors.statusWarn)
                    line.blockedByLockedAccountOpeningDate -> MicroTag("早于开户日", colors.statusDangerSoft, colors.statusDanger)
                    !adjustOpeningDate && line.needsOpeningDateAdjust ->
                        MicroTag("早于开户日（未前移）", colors.statusDangerSoft, colors.statusDanger)
                    adjustOpeningDate && line.needsOpeningDateAdjust -> {
                        MicroTag("可导入", colors.statusSafeSoft, colors.statusSafe)
                        MicroTag("将前移开户日", colors.statusWarnSoft, colors.statusWarn)
                    }
                    else -> MicroTag("可导入", colors.statusSafeSoft, colors.statusSafe)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "$amountPrefix${Money.formatYuan(row.amountMinor, withSymbol = true)}",
            style = typography.amountSmall,
            color = amountColor,
            maxLines = 1,
        )
    }
}
