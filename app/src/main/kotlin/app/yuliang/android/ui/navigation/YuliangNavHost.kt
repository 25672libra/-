package app.yuliang.android.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.ui.YuliangViewModel
import app.yuliang.android.ui.accounts.AccountManageScreen
import app.yuliang.android.ui.assets.AssetReportScreen
import app.yuliang.android.ui.capture.AutoCaptureSettingsScreen
import app.yuliang.android.ui.capture.PendingCaptureScreen
import app.yuliang.android.ui.components.QuickAddSheet
import app.yuliang.android.ui.components.YuliangDecelerateEasing
import app.yuliang.android.ui.components.YuliangHairlineDivider
import app.yuliang.android.ui.export.AiAnalysisExportScreen
import app.yuliang.android.ui.forecast.ForecastHubScreen
import app.yuliang.android.ui.forecast.ForecastHubSection
import app.yuliang.android.ui.home.HomeScreen
import app.yuliang.android.ui.imports.BillImportScreen
import app.yuliang.android.ui.ledger.LedgerDrillDownFilter
import app.yuliang.android.ui.ledger.LedgerScreen
import app.yuliang.android.ui.onboarding.OnboardingScreen
import app.yuliang.android.ui.settings.BackupMigrationScreen
import app.yuliang.android.ui.settings.CategorySourceScreen
import app.yuliang.android.ui.settings.ProfileScreen
import app.yuliang.android.ui.theme.YuliangTheme
import app.yuliang.core.ledger.AccountBalanceDelta
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import kotlinx.coroutines.launch
import java.time.YearMonth

private const val MAIN_ROUTE = "main"

private enum class TopTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    HOME("home", "余量", Icons.Rounded.AccountBalanceWallet),
    LEDGER("ledger", "账本", Icons.AutoMirrored.Rounded.ReceiptLong),
    ASSETS("assets", "资产", Icons.Rounded.PieChart),
    FORECAST("forecast", "预测", Icons.AutoMirrored.Rounded.TrendingUp),
    PROFILE("profile", "我的", Icons.Rounded.Person),
}

private object SecondaryRoute {
    const val ACCOUNTS = "accounts"
    const val CATEGORIES = "categories"
    const val BILL_IMPORT = "bill_import"
    const val BACKUP_MIGRATION = "backup_migration"
    const val AI_ANALYSIS_EXPORT = "ai_analysis_export"
    const val AUTO_CAPTURE_SETTINGS = "auto_capture_settings"
    const val PENDING_CAPTURE = "pending_capture"
}

@Composable
fun YuliangRootApp(viewModel: YuliangViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val planningState by viewModel.planningState.collectAsStateWithLifecycle()
    val forecastState by viewModel.forecastState.collectAsStateWithLifecycle()
    val statsState by viewModel.statsState.collectAsStateWithLifecycle()
    val assetReportState by viewModel.assetReportState.collectAsStateWithLifecycle()
    val captureState by viewModel.captureState.collectAsStateWithLifecycle()
    val reminderSettings by viewModel.reminderSettings.collectAsStateWithLifecycle()
    val openPlanningBillsTrigger by viewModel.openPlanningBillsTrigger.collectAsStateWithLifecycle()
    val pendingSharedImportPath by viewModel.pendingSharedImportPath.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val colors = YuliangTheme.colors
    val typography = YuliangTheme.typography
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    YuliangTheme(
        themeMode = state.themeMode,
        themeSkin = state.appearance.themeSkin,
        animationsEnabled = state.appearance.animationsEnabled,
    ) {
        if (!state.isReady) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在打开本地账本…", style = typography.bodySecondary, color = YuliangTheme.colors.textSecondary)
            }
            return@YuliangTheme
        }

        if (state.needsOnboarding) {
            var showOnboardingMigration by remember { mutableStateOf(false) }
            Scaffold(
                containerColor = YuliangTheme.colors.background,
                snackbarHost = { SnackbarHost(snackbarHostState) },
            ) { onboardingPadding ->
                Box(modifier = Modifier.fillMaxSize().padding(onboardingPadding)) {
                    if (showOnboardingMigration) {
                        BackupMigrationScreen(
                            state = state,
                            onExportBackup = viewModel::exportBackupToStream,
                            onPreviewBackup = viewModel::previewBackupFromStream,
                            onRestoreBackup = viewModel::restoreBackupFromPreview,
                            onBack = { showOnboardingMigration = false },
                        )
                    } else {
                        OnboardingScreen(
                            onComplete = viewModel::completeOnboarding,
                            onOpenLegacyMigration = { showOnboardingMigration = true },
                        )
                    }
                }
            }
            return@YuliangTheme
        }

        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route
        val isTopTab = currentRoute == MAIN_ROUTE || currentRoute == null

        var activeTab by rememberSaveable { mutableStateOf(TopTab.HOME) }
        var hasSwitchedTab by remember { mutableStateOf(false) }
        val showFab = isTopTab && (activeTab == TopTab.HOME || activeTab == TopTab.LEDGER)

        fun switchToTab(target: TopTab) {
            if (currentRoute != MAIN_ROUTE) {
                navController.popBackStack(MAIN_ROUTE, inclusive = false)
            }
            if (activeTab != target) {
                hasSwitchedTab = true
                activeTab = target
            }
        }

        BackHandler(enabled = isTopTab && activeTab != TopTab.HOME) {
            switchToTab(TopTab.HOME)
        }

        var ledgerSearchNonce by remember { mutableIntStateOf(0) }
        var drillDownFilter by remember { mutableStateOf<LedgerDrillDownFilter?>(null) }
        var forecastSectionJump by remember { mutableStateOf<Pair<Int, Int>?>(null) }
        var showQuickAdd by remember { mutableStateOf(false) }
        var editingTx by remember { mutableStateOf<TransactionEntity?>(null) }
        var deleteConfirmPair by remember { mutableStateOf<Pair<TransactionEntity, List<AccountBalanceDelta>>?>(null) }

        LaunchedEffect(pendingSharedImportPath) {
            if (pendingSharedImportPath != null) {
                navController.navigate(SecondaryRoute.BILL_IMPORT) {
                    launchSingleTop = true
                }
            }
        }

        LaunchedEffect(captureState.openCaptureQueueTrigger?.first) {
            if (captureState.openCaptureQueueTrigger != null) {
                viewModel.consumeCaptureQueueTrigger()
                navController.navigate(SecondaryRoute.PENDING_CAPTURE) {
                    launchSingleTop = true
                }
            }
        }

        LaunchedEffect(openPlanningBillsTrigger) {
            if (openPlanningBillsTrigger > 0) {
                viewModel.consumePlanningBillsTrigger()
                val nextNonce = (forecastSectionJump?.first ?: 0) + 1
                forecastSectionJump = nextNonce to ForecastHubSection.PLANNING.index
                switchToTab(TopTab.FORECAST)
            }
        }

        Scaffold(
            containerColor = YuliangTheme.colors.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (isTopTab) {
                    val activeColors = YuliangTheme.colors
                    Column {
                        YuliangHairlineDivider()
                        NavigationBar(
                            containerColor = activeColors.surface,
                            tonalElevation = 0.dp,
                        ) {
                            TopTab.entries.forEach { tab ->
                                val selected = activeTab == tab
                                val animOn = YuliangTheme.animationsEnabled
                                val iconLift by animateDpAsState(
                                    targetValue = if (selected) (-2).dp else 0.dp,
                                    animationSpec = tween(
                                        durationMillis = if (animOn) 180 else 0,
                                        easing = YuliangDecelerateEasing,
                                    ),
                                    label = "nav_lift_${tab.route}",
                                )
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { switchToTab(tab) },
                                    icon = {
                                        Icon(
                                            imageVector = tab.icon,
                                            contentDescription = tab.label,
                                            modifier = Modifier.offset(y = iconLift),
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = tab.label,
                                            style = YuliangTheme.typography.micro,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = activeColors.statusSafe,
                                        selectedTextColor = activeColors.statusSafe,
                                        unselectedIconColor = activeColors.textMuted,
                                        unselectedTextColor = activeColors.textMuted,
                                        indicatorColor = activeColors.statusSafeSoft,
                                    ),
                                )
                            }
                        }
                    }
                }
            },
            floatingActionButton = {
                AnimatedVisibility(
                    visible = showFab,
                    enter = fadeIn(tween(160)) + scaleIn(tween(180), initialScale = 0.85f),
                    exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.85f),
                ) {
                    val activeColors = YuliangTheme.colors
                    androidx.compose.material3.Surface(
                        shape = CircleShape,
                        color = activeColors.primaryAction,
                        border = BorderStroke(1.dp, if (activeColors.isDark) activeColors.statusSafeBorder else activeColors.outlineStrong),
                        shadowElevation = if (activeColors.isDark) 6.dp else 4.dp,
                    ) {
                        FloatingActionButton(
                            onClick = {
                                editingTx = null
                                showQuickAdd = true
                            },
                            shape = CircleShape,
                            containerColor = activeColors.primaryAction,
                            contentColor = activeColors.onPrimaryAction,
                            elevation = FloatingActionButtonDefaults.elevation(
                                defaultElevation = 0.dp,
                                pressedElevation = 0.dp,
                            ),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "记一笔")
                        }
                    }
                }
            },
        ) { innerPadding ->
            val tabStateHolder = rememberSaveableStateHolder()
            val animationsEnabled = YuliangTheme.animationsEnabled
            NavHost(
                navController = navController,
                startDestination = MAIN_ROUTE,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                enterTransition = {
                    if (animationsEnabled) {
                        slideInHorizontally(
                            tween(240, delayMillis = 120, easing = YuliangDecelerateEasing),
                        ) { it / 16 } + fadeIn(tween(220, delayMillis = 120, easing = YuliangDecelerateEasing))
                    } else {
                        EnterTransition.None
                    }
                },
                exitTransition = {
                    if (animationsEnabled) fadeOut(tween(120)) else ExitTransition.None
                },
                popEnterTransition = {
                    if (animationsEnabled) {
                        fadeIn(tween(200, delayMillis = 110, easing = YuliangDecelerateEasing))
                    } else {
                        EnterTransition.None
                    }
                },
                popExitTransition = {
                    if (animationsEnabled) {
                        fadeOut(tween(110)) + slideOutHorizontally(tween(140)) { it / 20 }
                    } else {
                        ExitTransition.None
                    }
                },
            ) {
                composable(MAIN_ROUTE) {
                    val pageIn = remember(activeTab) {
                        Animatable(if (hasSwitchedTab && animationsEnabled) 0f else 1f)
                    }
                    LaunchedEffect(activeTab, animationsEnabled) {
                        if (!animationsEnabled) {
                            pageIn.snapTo(1f)
                        } else if (hasSwitchedTab && pageIn.value < 1f) {
                            pageIn.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 220, easing = YuliangDecelerateEasing),
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationY = (1f - pageIn.value) * 10.dp.toPx()
                            },
                    ) {
                        tabStateHolder.SaveableStateProvider(activeTab.route) {
                            when (activeTab) {
                                TopTab.HOME -> {
                                    HomeScreen(
                                        state = state,
                                        pendingOccurrences = planningState.pendingOccurrences,
                                        unresolvedCaptureCount = captureState.unresolvedCount,
                                        onOpenPendingCapture = { navController.navigate(SecondaryRoute.PENDING_CAPTURE) },
                                        onOpenLedger = { switchToTab(TopTab.LEDGER) },
                                        onOpenLedgerSearch = {
                                            ledgerSearchNonce++
                                            switchToTab(TopTab.LEDGER)
                                        },
                                        onOpenAccounts = { navController.navigate(SecondaryRoute.ACCOUNTS) },
                                        onOpenBudgetSettings = { switchToTab(TopTab.PROFILE) },
                                        onOpenForecastSection = { sectionIndex ->
                                            val nextNonce = (forecastSectionJump?.first ?: 0) + 1
                                            forecastSectionJump = nextNonce to sectionIndex
                                            switchToTab(TopTab.FORECAST)
                                        },
                                        onEditTransaction = { tx ->
                                            editingTx = tx
                                            showQuickAdd = true
                                        },
                                        onQuickAdd = {
                                            editingTx = null
                                            showQuickAdd = true
                                        },
                                    )
                                }

                                TopTab.LEDGER -> {
                                    LedgerScreen(
                                        state = state,
                                        searchTriggerNonce = ledgerSearchNonce,
                                        drillDownFilter = drillDownFilter,
                                        unresolvedCaptureCount = captureState.unresolvedCount,
                                        onOpenPendingCapture = { navController.navigate(SecondaryRoute.PENDING_CAPTURE) },
                                        onUnlockCirnoEgg = viewModel::unlockCirnoEgg,
                                        onEditTransaction = { tx ->
                                            editingTx = tx
                                            showQuickAdd = true
                                        },
                                    )
                                }

                                TopTab.ASSETS -> {
                                    AssetReportScreen(
                                        state = assetReportState,
                                        onSelectScope = viewModel::selectAssetScope,
                                        onSelectPreset = viewModel::selectAssetPreset,
                                        onSelectCustomRange = viewModel::selectAssetCustomRange,
                                        onSelectCalendarMonth = viewModel::selectAssetCalendarMonth,
                                        onNotifyMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                                        onOpenAiAnalysisExport = { navController.navigate(SecondaryRoute.AI_ANALYSIS_EXPORT) },
                                    )
                                }

                                TopTab.FORECAST -> {
                                    ForecastHubScreen(
                                        uiState = state,
                                        planningState = planningState,
                                        forecastState = forecastState,
                                        statsState = statsState,
                                        sectionJumpRequest = forecastSectionJump,
                                        onSyncPlans = { viewModel.syncPlans() },
                                        onUpdateForecastOptions = viewModel::updateForecastOptions,
                                        onSetPurchaseSimulation = viewModel::setPurchaseSimulation,
                                        onClearPurchaseSimulation = viewModel::clearPurchaseSimulation,
                                        onConvertTodaySimulationToExpense = viewModel::convertTodaySimulationToExpense,
                                        onCreatePlan = viewModel::createPlan,
                                        onRenamePlan = viewModel::renamePlan,
                                        onChangePlanTerms = viewModel::changePlanTerms,
                                        onStopPlan = viewModel::stopPlan,
                                        onCreateSuccessorPlan = viewModel::createSuccessorPlan,
                                        onEditOccurrence = viewModel::editOccurrence,
                                        onSetOccurrenceDisposition = viewModel::setOccurrenceDisposition,
                                        onSettleOccurrence = viewModel::settleOccurrence,
                                        onDetachTransaction = viewModel::detachTransaction,
                                        onDeleteSettledTransaction = { tx, onDone, onError ->
                                            viewModel.previewDeletionImpact(
                                                txId = tx.id,
                                                onReady = { impacts ->
                                                    val causesNegative = impacts.any { it.causesOrWorsensNegative }
                                                    if (causesNegative) {
                                                        deleteConfirmPair = tx to impacts
                                                        onDone()
                                                    } else {
                                                        viewModel.deleteTransaction(
                                                            tx = tx,
                                                            allowNegative = false,
                                                            onDeleted = onDone,
                                                            onError = onError,
                                                        )
                                                    }
                                                },
                                                onError = onError,
                                            )
                                        },
                                        onSaveBudget = viewModel::saveBudget,
                                        onDeleteBudget = viewModel::deleteBudget,
                                        onSaveGoal = viewModel::saveGoal,
                                        onDeleteGoal = viewModel::deleteGoal,
                                        onCreateReservation = viewModel::createReservation,
                                        onAdjustReservation = viewModel::adjustReservation,
                                        onMoveReservation = viewModel::moveReservation,
                                        onConsumeReservation = viewModel::consumeReservation,
                                        onArchiveReservation = viewModel::archiveReservation,
                                        onUnarchiveReservation = viewModel::unarchiveReservation,
                                        onDeleteReservation = viewModel::deleteReservation,
                                        onSelectStatsMonth = viewModel::selectStatsMonth,
                                        onSetStatsUseAccountingCycle = viewModel::setStatsUseAccountingCycle,
                                        onDrillDownCategoryToLedger = { month, startIso, endIso, kind, categoryId ->
                                            val nextNonce = (drillDownFilter?.nonce ?: 0) + 1
                                            val ym = runCatching { YearMonth.parse(month) }.getOrElse { state.currentPeriod.anchorMonth }
                                            val txType = if (kind == CategoryKind.INCOME) TransactionType.INCOME else TransactionType.EXPENSE
                                            drillDownFilter = LedgerDrillDownFilter(
                                                nonce = nextNonce,
                                                anchorMonth = ym,
                                                customRange = startIso to endIso,
                                                type = txType,
                                                categoryId = categoryId,
                                            )
                                            switchToTab(TopTab.LEDGER)
                                        },
                                        onOpenAccounts = { navController.navigate(SecondaryRoute.ACCOUNTS) },
                                    )
                                }

                                TopTab.PROFILE -> {
                                    ProfileScreen(
                                        state = state,
                                        captureState = captureState,
                                        reminderSettings = reminderSettings,
                                        onThemeModeChange = viewModel::setThemeMode,
                                        onThemeSkinChange = viewModel::setThemeSkin,
                                        onCirnoCompanionChange = viewModel::setCirnoCompanionEnabled,
                                        onAnimationsEnabledChange = viewModel::setAnimationsEnabled,
                                        onUnlockCirnoEgg = viewModel::unlockCirnoEgg,
                                        onConfigureLedger = viewModel::configureLedger,
                                        onBillReminderEnabledChange = { enabled ->
                                            viewModel.setBillReminderEnabled(context, enabled)
                                        },
                                        onBillReminderLeadDaysChange = viewModel::setBillReminderLeadDays,
                                        onBillReminderHourChange = viewModel::setBillReminderHour,
                                        onRunBillReminderNow = { viewModel.runBillReminderCheckNow(context) },
                                        onOpenAccounts = { navController.navigate(SecondaryRoute.ACCOUNTS) },
                                        onOpenCategories = { navController.navigate(SecondaryRoute.CATEGORIES) },
                                        onOpenBillImport = { navController.navigate(SecondaryRoute.BILL_IMPORT) },
                                        onOpenBackupMigration = { navController.navigate(SecondaryRoute.BACKUP_MIGRATION) },
                                        onOpenAiAnalysisExport = { navController.navigate(SecondaryRoute.AI_ANALYSIS_EXPORT) },
                                        onOpenAutoCaptureSettings = { navController.navigate(SecondaryRoute.AUTO_CAPTURE_SETTINGS) },
                                        onOpenPendingCapture = { navController.navigate(SecondaryRoute.PENDING_CAPTURE) },
                                    )
                                }
                            }
                        }
                    }
                }

                composable(SecondaryRoute.ACCOUNTS) {
                    AccountManageScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                        onSaveAccount = viewModel::saveAccount,
                        onReconcileAccount = viewModel::reconcileAccount,
                        onDeleteAccount = viewModel::deleteAccount,
                    )
                }

                composable(SecondaryRoute.CATEGORIES) {
                    CategorySourceScreen(
                        state = state,
                        onBack = { navController.popBackStack() },
                        onSaveCategory = viewModel::saveCategory,
                        onSaveSource = viewModel::saveIncomeSource,
                    )
                }

                composable(SecondaryRoute.BILL_IMPORT) {
                    BillImportScreen(
                        state = state,
                        pendingSharedImportPath = pendingSharedImportPath,
                        onConsumeSharedImportPath = viewModel::consumeSharedImportPath,
                        onPreviewImport = viewModel::previewBillImport,
                        onCommitImport = viewModel::commitBillImport,
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(SecondaryRoute.BACKUP_MIGRATION) {
                    BackupMigrationScreen(
                        state = state,
                        onExportBackup = viewModel::exportBackupToStream,
                        onPreviewBackup = viewModel::previewBackupFromStream,
                        onRestoreBackup = viewModel::restoreBackupFromPreview,
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(SecondaryRoute.AI_ANALYSIS_EXPORT) {
                    AiAnalysisExportScreen(
                        state = state,
                        onGenerateBundle = viewModel::generateAiAnalysisBundle,
                        onNotifyMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(SecondaryRoute.AUTO_CAPTURE_SETTINGS) {
                    AutoCaptureSettingsScreen(
                        uiState = state,
                        captureState = captureState,
                        onCaptureEnabledChange = viewModel::setCaptureEnabled,
                        onAutoPostEnabledChange = viewModel::setCaptureAutoPostEnabled,
                        onDefaultAccountChange = viewModel::setDefaultCaptureAccountId,
                        onLocalBannerEnabledChange = viewModel::setCaptureLocalBannerEnabled,
                        onRecordRawEventsChange = viewModel::setCaptureRecordRawEvents,
                        onRecordTracesChange = viewModel::setCaptureRecordTraces,
                        onAccessibilityCaptureEnabledChange = viewModel::setCaptureAccessibilityEnabled,
                        onSmsCaptureEnabledChange = viewModel::setCaptureSmsEnabled,
                        onFloatingCardEnabledChange = viewModel::setCaptureFloatingCardEnabled,
                        onFloatingCardAutoConfirmSecondsChange = viewModel::setCaptureFloatingCardAutoConfirmSeconds,
                        onDeleteMerchantRule = viewModel::deleteMerchantRule,
                        onClearCapturedEvents = viewModel::clearCapturedEvents,
                        onClearCaptureTraces = viewModel::clearCaptureTraces,
                        onOpenPendingQueue = { navController.navigate(SecondaryRoute.PENDING_CAPTURE) },
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(SecondaryRoute.PENDING_CAPTURE) {
                    PendingCaptureScreen(
                        uiState = state,
                        captureState = captureState,
                        onUpdatePendingDraft = { pendingId, type, amountMinor, counterparty, note, categoryId, accountId, onDone, onError ->
                            viewModel.updatePendingDraft(
                                pendingId = pendingId,
                                type = type,
                                amountMinor = amountMinor,
                                counterparty = counterparty,
                                note = note,
                                suggestedCategoryId = categoryId,
                                suggestedAccountId = accountId,
                                onDone = onDone,
                                onError = onError,
                            )
                        },
                        onConfirmPending = { pendingId, accountId, categoryId, counterparty, note, amountMinor, onDone, onError ->
                            viewModel.confirmPending(
                                pendingId = pendingId,
                                accountId = accountId,
                                categoryId = categoryId,
                                counterparty = counterparty,
                                note = note,
                                amountMinor = amountMinor,
                                onDone = onDone,
                                onError = onError,
                            )
                        },
                        onBatchConfirmPending = { onDone, onError ->
                            viewModel.batchConfirmPending(onDone = onDone, onError = onError)
                        },
                        onFindRefundCandidates = { pendingId, onReady, onError ->
                            viewModel.findRefundCandidates(pendingId, onReady, onError)
                        },
                        onPairRefundPending = { pendingId, origTxId, accountId, note, onDone, onError ->
                            viewModel.pairRefundPending(pendingId, origTxId, accountId, note, onDone, onError)
                        },
                        onConfirmRefundStandalone = { pendingId, accountId, note, onDone, onError ->
                            viewModel.confirmRefundAsStandaloneIncome(pendingId, accountId, note, onDone, onError)
                        },
                        onDiscardPending = { pendingId, onDone, onError ->
                            viewModel.discardPending(pendingId, onDone, onError)
                        },
                        onUndoAutoCaptured = { pendingId, onDone, onError ->
                            viewModel.undoAutoCaptured(pendingId, onDone = onDone, onError = onError)
                        },
                        onOpenSettings = { navController.navigate(SecondaryRoute.AUTO_CAPTURE_SETTINGS) },
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }

        if (showQuickAdd) {
            QuickAddSheet(
                accounts = state.accounts,
                categories = state.categories,
                sources = state.incomeSources,
                todayIso = state.todayIso,
                editingTransaction = editingTx,
                allTransactions = state.transactions,
                onDismiss = {
                    showQuickAdd = false
                    editingTx = null
                },
                onSave = viewModel::saveTransaction,
                onDeleteRequest = { tx ->
                    viewModel.previewDeletionImpact(
                        txId = tx.id,
                        onReady = { impacts ->
                            showQuickAdd = false
                            deleteConfirmPair = tx to impacts
                        },
                        onError = { err ->
                            scope.launch { snackbarHostState.showSnackbar(err) }
                        },
                    )
                },
            )
        }

        if (deleteConfirmPair != null) {
            val (tx, impacts) = deleteConfirmPair!!
            val causesNegative = impacts.any { it.causesOrWorsensNegative }
            val activeColors = YuliangTheme.colors
            AlertDialog(
                onDismissRequest = { deleteConfirmPair = null },
                title = { Text("确认删除这笔流水？", style = YuliangTheme.typography.sectionTitle) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        impacts.forEach { delta ->
                            Text(
                                text = "${delta.accountName}：${Money.formatYuan(delta.beforeMinor, withSymbol = true)} → ${Money.formatYuan(delta.afterMinor, withSymbol = true)}",
                                style = YuliangTheme.typography.bodySecondary,
                            )
                        }
                        if (causesNegative) {
                            Text(
                                text = "注意：删除后将导致或加重账户负余额。",
                                style = YuliangTheme.typography.caption,
                                color = activeColors.statusDanger,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.deleteTransaction(
                                tx = tx,
                                allowNegative = causesNegative,
                                onDeleted = { deleteConfirmPair = null },
                                onError = { err ->
                                    deleteConfirmPair = null
                                    scope.launch { snackbarHostState.showSnackbar(err) }
                                },
                            )
                        },
                    ) { Text("确认删除", color = activeColors.statusDanger) }
                },
                dismissButton = {
                    TextButton(onClick = { deleteConfirmPair = null }) { Text("取消") }
                },
            )
        }
    }
}
