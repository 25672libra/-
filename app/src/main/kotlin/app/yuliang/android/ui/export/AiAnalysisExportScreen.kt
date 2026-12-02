package app.yuliang.android.ui.export

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.components.YuliangPrimaryButton
import app.yuliang.android.ui.components.YuliangSectionHeader
import app.yuliang.android.ui.components.YuliangTopBar
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.export.AiAnalysisBundle
import app.yuliang.core.export.AiAnalysisExportOptions
import app.yuliang.core.export.AiAnalysisRange
import app.yuliang.core.export.AiPromptPreset

/**
 * 纯本地「导出给 AI 分析（支持主流 AI）」页面：
 * - 零联网权限，在本地将余量、预算节奏、分类收支、固定账单、30/90 天预测及明细打包；
 * - 支持手机端系统分享（文本 / .md + .csv 附件）、一键复制以及电脑/网页端 SAF 保存 .md / .csv；
 * - 支持隐私脱敏开关与发送前全文预览。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAnalysisExportScreen(
    state: YuliangUiState,
    onGenerateBundle: suspend (AiAnalysisExportOptions) -> AiAnalysisBundle,
    onNotifyMessage: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    var options by remember { mutableStateOf(AiAnalysisExportOptions()) }
    var bundle by remember { mutableStateOf<AiAnalysisBundle?>(null) }
    var isGenerating by remember { mutableStateOf(true) }
    var generateError by remember { mutableStateOf<String?>(null) }
    var showPreview by remember { mutableStateOf(false) }

    LaunchedEffect(options, state.localMeta?.changeVersion, state.todayIso) {
        isGenerating = true
        generateError = null
        runCatching { onGenerateBundle(options) }
            .onSuccess {
                bundle = it
                isGenerating = false
            }
            .onFailure { err ->
                isGenerating = false
                generateError = err.message ?: "生成 AI 分析包失败"
            }
    }

    val saveMdLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val current = bundle ?: return@rememberLauncherForActivityResult
        val stream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
        if (stream == null) {
            onNotifyMessage("无法打开目标文件写入流")
            return@rememberLauncherForActivityResult
        }
        AiAnalysisShareHelper.writeUtf8ToStream(stream, current.markdownReport)
            .onSuccess { bytes ->
                onNotifyMessage("已保存 .md 分析报告（${(bytes / 1024).coerceAtLeast(1)} KB）")
            }
            .onFailure { err ->
                onNotifyMessage(err.message ?: "保存 .md 文件失败")
            }
    }

    val saveCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val current = bundle ?: return@rememberLauncherForActivityResult
        val stream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
        if (stream == null) {
            onNotifyMessage("无法打开目标文件写入流")
            return@rememberLauncherForActivityResult
        }
        AiAnalysisShareHelper.writeUtf8ToStream(stream, current.csvTransactions)
            .onSuccess { bytes ->
                onNotifyMessage("已保存 .csv 流水明细（${current.transactionCountInRange} 笔，${(bytes / 1024).coerceAtLeast(1)} KB）")
            }
            .onFailure { err ->
                onNotifyMessage(err.message ?: "保存 .csv 文件失败")
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        YuliangTopBar(
            title = "导出给 AI 分析",
            subtitle = "纯本地生成 · 适配 ChatGPT / Claude / Gemini / DeepSeek",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = spacing.xs,
                bottom = spacing.xl,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap),
        ) {
            // 离线隐私声明卡
            item {
                YuliangCard(
                    containerColor = colors.statusInfoSoft,
                    borderColor = colors.statusInfoBorder,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = colors.statusInfo,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "本地打包，由你决定交给谁分析",
                            style = typography.cardTitle,
                            color = colors.textPrimary,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "余量不联网、不上传任何账本数据。此功能只在本地整理财务全景与提示词，方便你通过分享、复制或文件导出交给 ChatGPT、Claude、Gemini、DeepSeek 等主流 AI 助手分析。",
                        style = typography.caption,
                        color = colors.textSecondary,
                    )
                }
            }

            // 分析范围与提示词配置卡
            item {
                YuliangSectionHeader(title = "分析包配置")
            }
            item {
                YuliangCard(emphasized = true) {
                    Text("统计区间", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(spacing.xs))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        AiAnalysisRange.entries.forEach { range ->
                            val selected = options.range == range
                            YuliangCapsule(
                                text = range.label,
                                containerColor = if (selected) colors.statusSafeSoft else colors.surfaceVariant,
                                contentColor = if (selected) colors.statusSafe else colors.textSecondary,
                                borderColor = if (selected) colors.statusSafeBorder else colors.outlineSubtle,
                                onClick = { options = options.copy(range = range) },
                            )
                        }
                    }

                    val currentBundle = bundle
                    if (currentBundle != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${currentBundle.startIso} ~ ${currentBundle.endIso} · 区间流水 ${currentBundle.transactionCountInRange} 笔",
                            style = typography.numericCaption,
                            color = colors.textSecondary,
                        )
                    }

                    Spacer(Modifier.height(spacing.md))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.md))

                    Text("提问视角（附带提示词）", style = typography.cardTitle, color = colors.textPrimary)
                    Spacer(Modifier.height(spacing.xs))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        AiPromptPreset.entries.forEach { preset ->
                            val selected = options.promptPreset == preset
                            YuliangCapsule(
                                text = preset.label,
                                containerColor = if (selected) colors.primaryAction else colors.surfaceVariant,
                                contentColor = if (selected) colors.onPrimaryAction else colors.textSecondary,
                                borderColor = if (selected) colors.primaryAction else colors.outlineSubtle,
                                onClick = { options = options.copy(promptPreset = preset) },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = options.promptPreset.subtitle,
                        style = typography.caption,
                        color = colors.textSecondary,
                    )

                    Spacer(Modifier.height(spacing.md))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.xs))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text("隐私脱敏", style = typography.body, color = colors.textPrimary)
                            Text(
                                text = "隐藏账户名称、交易对方与备注，仅保留类型、分类与金额",
                                style = typography.caption,
                                color = colors.textSecondary,
                            )
                        }
                        Switch(
                            checked = options.anonymizeSensitiveFields,
                            onCheckedChange = { options = options.copy(anonymizeSensitiveFields = it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.onPrimaryAction,
                                checkedTrackColor = colors.statusSafe,
                                uncheckedThumbColor = colors.textMuted,
                                uncheckedTrackColor = colors.surfaceVariant,
                            ),
                        )
                    }

                    Spacer(Modifier.height(spacing.xs))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.xs))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text("报告内附带逐笔流水明细", style = typography.body, color = colors.textPrimary)
                            Text(
                                text = "关闭时报告更精简；CSV 文件始终包含区间内完整流水",
                                style = typography.caption,
                                color = colors.textSecondary,
                            )
                        }
                        Switch(
                            checked = options.includeTransactionsInMarkdown,
                            onCheckedChange = { options = options.copy(includeTransactionsInMarkdown = it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.onPrimaryAction,
                                checkedTrackColor = colors.statusSafe,
                                uncheckedThumbColor = colors.textMuted,
                                uncheckedTrackColor = colors.surfaceVariant,
                            ),
                        )
                    }
                }
            }

            if (generateError != null) {
                item {
                    YuliangCard(
                        containerColor = colors.statusDangerSoft,
                        borderColor = colors.statusDangerBorder,
                    ) {
                        Text(generateError!!, style = typography.bodySecondary, color = colors.statusDanger)
                    }
                }
            }

            // 交接操作卡
            item {
                YuliangSectionHeader(title = "发送到主流 AI 助手")
            }
            item {
                val readyBundle = bundle
                val enabled = readyBundle != null && !isGenerating
                YuliangCard {
                    YuliangPrimaryButton(
                        text = if (isGenerating) "正在整理财务分析包…" else "分享给 AI 助手（文本）",
                        enabled = enabled,
                        onClick = {
                            val target = readyBundle ?: return@YuliangPrimaryButton
                            AiAnalysisShareHelper.shareTextToAi(context, target)
                                .onSuccess { sentAsText ->
                                    if (!sentAsText) {
                                        onNotifyMessage("报告篇幅较长，已自动切换为 .md 文件分享")
                                    }
                                }
                                .onFailure { err ->
                                    onNotifyMessage(err.message ?: "调起系统分享失败")
                                }
                        },
                    )

                    Spacer(Modifier.height(spacing.sm))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val target = readyBundle ?: return@OutlinedButton
                                AiAnalysisShareHelper.copyMarkdownToClipboard(context, target)
                                    .onSuccess {
                                        onNotifyMessage("已复制分析包（${target.markdownCharCount} 字），可直接粘贴给 ChatGPT / Claude / Gemini / DeepSeek")
                                    }
                                    .onFailure { err ->
                                        onNotifyMessage(err.message ?: "复制失败")
                                    }
                            },
                            enabled = enabled,
                            shape = RoundedCornerShape(radius.md),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("一键复制全文", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        OutlinedButton(
                            onClick = {
                                val target = readyBundle ?: return@OutlinedButton
                                AiAnalysisShareHelper.shareBundleFiles(context, target)
                                    .onFailure { err ->
                                        onNotifyMessage(err.message ?: "分享附件失败")
                                    }
                            },
                            enabled = enabled,
                            shape = RoundedCornerShape(radius.md),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("分享 .md + .csv", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Spacer(Modifier.height(spacing.sm))
                    YuliangHairlineDivider()
                    Spacer(Modifier.height(spacing.sm))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "保存到本地（适合电脑或网页版主流 AI 上传）",
                            style = typography.caption,
                            color = colors.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(spacing.xs))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val target = readyBundle ?: return@OutlinedButton
                                saveMdLauncher.launch(target.suggestedMdFileName)
                            },
                            enabled = enabled,
                            shape = RoundedCornerShape(radius.md),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Description,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("保存 .md 报告", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        OutlinedButton(
                            onClick = {
                                val target = readyBundle ?: return@OutlinedButton
                                saveCsvLauncher.launch(target.suggestedCsvFileName)
                            },
                            enabled = enabled,
                            shape = RoundedCornerShape(radius.md),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.TableChart,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("保存 .csv 明细", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            // 发送前预览卡
            if (bundle != null) {
                val readyBundle = bundle!!
                item {
                    YuliangCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showPreview = !showPreview },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text("导出内容预览", style = typography.cardTitle, color = colors.textPrimary)
                                    MicroTag(
                                        text = "${readyBundle.markdownCharCount} 字",
                                        containerColor = colors.surfaceVariant,
                                        contentColor = colors.textSecondary,
                                    )
                                }
                                Text(
                                    text = if (showPreview) "点击收起正文预览" else "点击展开核对即将发送给 AI 的 Markdown 内容",
                                    style = typography.caption,
                                    color = colors.textSecondary,
                                )
                            }
                            Icon(
                                imageVector = if (showPreview) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (showPreview) "收起预览" else "展开预览",
                                tint = colors.textMuted,
                            )
                        }

                        AnimatedVisibility(visible = showPreview) {
                            Column {
                                Spacer(Modifier.height(spacing.sm))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(radius.sm))
                                        .background(colors.surfaceVariant)
                                        .border(spacing.hairline, colors.outlineSubtle, RoundedCornerShape(radius.sm))
                                        .padding(spacing.sm),
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = readyBundle.markdownReport,
                                            style = typography.caption,
                                            color = colors.textPrimary,
                                        )
                                    }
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
