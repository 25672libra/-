package app.yuliang.android.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.IncomeSourceEntity
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.ui.YuliangUiState
import app.yuliang.android.ui.components.CategoryIconRegistry
import app.yuliang.android.ui.components.MicroTag
import app.yuliang.android.ui.components.YuliangCapsule
import app.yuliang.android.ui.components.YuliangCard
import app.yuliang.android.ui.components.YuliangSegmentedControl
import app.yuliang.android.ui.components.YuliangTopBar
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.model.CategoryKind
import java.util.UUID

@Composable
fun CategorySourceScreen(
    state: YuliangUiState,
    onBack: () -> Unit,
    onSaveCategory: (LedgerRepository.SaveCategoryCommand, onDone: () -> Unit, onError: (String) -> Unit) -> Unit,
    onSaveSource: (LedgerRepository.SaveIncomeSourceCommand, onDone: () -> Unit, onError: (String) -> Unit) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing

    var activeTab by remember { mutableIntStateOf(0) } // 0=支出分类, 1=收入分类, 2=收入来源
    var editingCategory by remember { mutableStateOf<CategoryEntity?>(null) }
    var creatingCategoryKind by remember { mutableStateOf<CategoryKind?>(null) }
    var editingSource by remember { mutableStateOf<IncomeSourceEntity?>(null) }
    var creatingSource by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        YuliangTopBar(
            title = "分类与收入来源",
            onBack = onBack,
            actions = {
                YuliangCapsule(
                    text = if (activeTab == 2) "新增来源" else "新增分类",
                    leadingIcon = Icons.Rounded.Add,
                    containerColor = colors.primaryAction,
                    contentColor = colors.onPrimaryAction,
                    borderColor = colors.primaryAction,
                    onClick = {
                        when (activeTab) {
                            0 -> creatingCategoryKind = CategoryKind.EXPENSE
                            1 -> creatingCategoryKind = CategoryKind.INCOME
                            else -> creatingSource = true
                        }
                    },
                )
            },
        )

        YuliangSegmentedControl(
            items = listOf("支出分类", "收入分类", "收入来源"),
            selectedIndex = activeTab,
            onSelect = { activeTab = it; actionError = null },
            modifier = Modifier
                .padding(horizontal = spacing.screenHorizontal)
                .padding(bottom = spacing.xs),
        )

        if (actionError != null) {
            Text(
                text = actionError!!,
                style = typography.caption,
                color = colors.statusDanger,
                modifier = Modifier.padding(horizontal = spacing.screenHorizontal, vertical = spacing.xxs),
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = spacing.screenHorizontal, vertical = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            if (activeTab < 2) {
                val kind = if (activeTab == 0) CategoryKind.EXPENSE else CategoryKind.INCOME
                val itemsList = state.categories.filter { it.kind == kind }
                items(itemsList, key = { it.id }) { cat ->
                    YuliangCard(contentPadding = PaddingValues(horizontal = spacing.md, vertical = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(colors.surfaceVariant),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = CategoryIconRegistry.resolve(cat.iconKey, cat.name),
                                        contentDescription = null,
                                        tint = colors.textPrimary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Text(cat.name, style = typography.body, color = colors.textPrimary)
                                if (cat.isSystem) {
                                    MicroTag("系统保留", colors.surfaceVariant, colors.textSecondary)
                                }
                                if (cat.archivedAt != null) {
                                    MicroTag("已归档", colors.statusWarnSoft, colors.statusWarn)
                                }
                            }

                            if (!cat.isSystem) {
                                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                                    YuliangCapsule("编辑", onClick = { editingCategory = cat })
                                    YuliangCapsule(
                                        text = if (cat.archivedAt != null) "启用" else "归档",
                                        onClick = {
                                            actionError = null
                                            onSaveCategory(
                                                LedgerRepository.SaveCategoryCommand(
                                                    id = cat.id,
                                                    name = cat.name,
                                                    kind = cat.kind,
                                                    iconKey = cat.iconKey,
                                                    sortOrder = cat.sortOrder,
                                                    archive = cat.archivedAt == null,
                                                    expectedRevision = cat.revision,
                                                ),
                                                {},
                                                { err -> actionError = err },
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                items(state.incomeSources, key = { it.id }) { src ->
                    YuliangCard(contentPadding = PaddingValues(horizontal = spacing.md, vertical = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                            ) {
                                Text(src.name, style = typography.body, color = colors.textPrimary)
                                if (src.archivedAt != null) {
                                    MicroTag("已归档", colors.statusWarnSoft, colors.statusWarn)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                                YuliangCapsule("编辑", onClick = { editingSource = src })
                                YuliangCapsule(
                                    text = if (src.archivedAt != null) "启用" else "归档",
                                    onClick = {
                                        actionError = null
                                        onSaveSource(
                                            LedgerRepository.SaveIncomeSourceCommand(
                                                id = src.id,
                                                name = src.name,
                                                archive = src.archivedAt == null,
                                                expectedRevision = src.revision,
                                            ),
                                            {},
                                            { err -> actionError = err },
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (creatingCategoryKind != null || editingCategory != null) {
        val initial = editingCategory
        val kind = initial?.kind ?: creatingCategoryKind!!
        CategoryEditorDialog(
            initial = initial,
            kind = kind,
            onDismiss = {
                creatingCategoryKind = null
                editingCategory = null
            },
            onSave = { cmd, onErr ->
                onSaveCategory(
                    cmd,
                    {
                        creatingCategoryKind = null
                        editingCategory = null
                    },
                    onErr,
                )
            },
        )
    }

    if (creatingSource || editingSource != null) {
        val initial = editingSource
        var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { creatingSource = false; editingSource = null },
            title = { Text(if (initial == null) "新增收入来源" else "编辑收入来源", style = typography.sectionTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; err = null },
                        label = { Text("来源名称（如 生活费、工资、兼职）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (err != null) Text(err!!, style = typography.caption, color = colors.statusDanger)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveSource(
                            LedgerRepository.SaveIncomeSourceCommand(
                                id = initial?.id ?: UUID.randomUUID().toString(),
                                name = name,
                                archive = initial?.archivedAt != null,
                                expectedRevision = initial?.revision,
                            ),
                            { creatingSource = false; editingSource = null },
                            { e -> err = e },
                        )
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { creatingSource = false; editingSource = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CategoryEditorDialog(
    initial: CategoryEntity?,
    kind: CategoryKind,
    onDismiss: () -> Unit,
    onSave: (LedgerRepository.SaveCategoryCommand, onError: (String) -> Unit) -> Unit,
) {
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val spacing = YuliangTheme.spacing
    val radius = YuliangTheme.radius

    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var iconKey by remember(initial) { mutableStateOf(initial?.iconKey ?: "other") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = (if (initial == null) "新增" else "编辑") + if (kind == CategoryKind.EXPENSE) "支出分类" else "收入分类",
                style = typography.sectionTitle,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; err = null },
                    label = { Text("分类名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("选择语义图标", style = typography.label, color = colors.textSecondary)
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    CategoryIconRegistry.allOptions.chunked(4).forEach { rowOptions ->
                        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
                            rowOptions.forEach { opt ->
                                val selected = iconKey == opt.key
                                Surface(
                                    shape = RoundedCornerShape(radius.sm),
                                    color = if (selected) colors.statusSafeSoft else colors.surfaceVariant,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) colors.statusSafe else colors.outlineSubtle,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { iconKey = opt.key },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Icon(
                                            imageVector = opt.icon,
                                            contentDescription = opt.label,
                                            tint = if (selected) colors.statusSafe else colors.textSecondary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(opt.label, style = typography.micro, color = colors.textSecondary, maxLines = 1)
                                    }
                                }
                            }
                            repeat(4 - rowOptions.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                if (err != null) Text(err!!, style = typography.caption, color = colors.statusDanger)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        LedgerRepository.SaveCategoryCommand(
                            id = initial?.id ?: UUID.randomUUID().toString(),
                            name = name,
                            kind = kind,
                            iconKey = iconKey,
                            sortOrder = initial?.sortOrder ?: 50,
                            archive = initial?.archivedAt != null,
                            expectedRevision = initial?.revision,
                        ),
                    ) { e -> err = e }
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
