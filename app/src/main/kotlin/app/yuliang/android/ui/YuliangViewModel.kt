package app.yuliang.android.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.yuliang.android.YuliangApp
import app.yuliang.android.data.backup.BackupPreview
import app.yuliang.android.data.backup.BackupRepository
import app.yuliang.android.data.backup.ExportOutcome
import app.yuliang.android.data.db.dao.AccountBalanceRow
import app.yuliang.android.data.db.dao.ReservationBalanceRow
import app.yuliang.android.data.db.entity.AccountEntity
import app.yuliang.android.data.db.entity.BudgetEntity
import app.yuliang.android.data.db.entity.CaptureTraceEntity
import app.yuliang.android.data.db.entity.CapturedEventEntity
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.GoalEntity
import app.yuliang.android.data.db.entity.IncomeSourceEntity
import app.yuliang.android.data.db.entity.LedgerSettingsEntity
import app.yuliang.android.data.db.entity.LocalMetaEntity
import app.yuliang.android.data.db.entity.MerchantRuleEntity
import app.yuliang.android.data.db.entity.OccurrenceEntity
import app.yuliang.android.data.db.entity.PendingTransactionEntity
import app.yuliang.android.data.db.entity.PlanEntity
import app.yuliang.android.data.db.entity.ReservationEntity
import app.yuliang.android.data.db.entity.ReservationEntryEntity
import app.yuliang.android.data.db.entity.TransactionEntity
import app.yuliang.android.data.prefs.CapturePreferences
import app.yuliang.android.data.prefs.CaptureSettings
import app.yuliang.android.data.prefs.ReminderPreferences
import app.yuliang.android.data.prefs.ReminderSettings
import app.yuliang.android.data.prefs.ThemeMode
import app.yuliang.android.data.prefs.ThemePreferences
import app.yuliang.android.data.prefs.ThemeSkin
import app.yuliang.android.data.prefs.UiAppearanceSettings
import app.yuliang.android.reminder.BillReminderRunner
import app.yuliang.android.reminder.BillReminderScheduler
import app.yuliang.android.data.repository.BatchConfirmResult
import app.yuliang.android.data.repository.CaptureRepository
import app.yuliang.android.data.repository.ImportCommitResult
import app.yuliang.android.data.repository.ImportPreview
import app.yuliang.android.data.repository.ImportRepository
import app.yuliang.android.data.repository.LedgerRepository
import app.yuliang.android.data.repository.PlanningRepository
import app.yuliang.core.budget.BudgetPaceEngine
import app.yuliang.core.budget.BudgetShare
import app.yuliang.core.calendar.AccountingPeriod
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.export.AiAnalysisBundle
import app.yuliang.core.export.AiAnalysisExportEngine
import app.yuliang.core.export.AiAnalysisExportInput
import app.yuliang.core.export.AiAnalysisExportOptions
import app.yuliang.core.export.AiExportTransactionMeta
import app.yuliang.core.forecast.BudgetImpact
import app.yuliang.core.forecast.ForecastEngine
import app.yuliang.core.forecast.ForecastOptions
import app.yuliang.core.forecast.ForecastResult
import app.yuliang.core.forecast.PurchaseSimulation
import app.yuliang.core.ledger.AccountBalanceDelta
import app.yuliang.core.model.AccountSnapshot
import app.yuliang.core.model.AccountType
import app.yuliang.core.model.BudgetMode
import app.yuliang.core.model.CategoryKind
import app.yuliang.core.model.CategorySnapshot
import app.yuliang.core.model.IncomeSourceSnapshot
import app.yuliang.core.model.OccurrenceDisposition
import app.yuliang.core.model.TransactionSnapshot
import app.yuliang.core.model.TransactionType
import app.yuliang.core.money.Money
import app.yuliang.core.planning.BudgetSnapshot
import app.yuliang.core.planning.CommitmentsSummary
import app.yuliang.core.planning.GoalSnapshot
import app.yuliang.core.planning.LedgerPlanningSnapshot
import app.yuliang.core.planning.OccurrenceSnapshot
import app.yuliang.core.planning.PlanSnapshot
import app.yuliang.core.planning.PlanTermsChange
import app.yuliang.core.planning.PlanningEngine
import app.yuliang.core.planning.ReservationEntrySnapshot
import app.yuliang.core.planning.ReservationSnapshot
import app.yuliang.core.stats.AssetRangePreset
import app.yuliang.core.stats.AssetReport
import app.yuliang.core.stats.AssetReportEngine
import app.yuliang.core.stats.AssetScope
import app.yuliang.core.stats.StatisticsEngine
import app.yuliang.core.stats.StatisticsReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.time.LocalDate
import java.util.UUID

data class YuliangUiState(
    val isReady: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val appearance: UiAppearanceSettings = UiAppearanceSettings(),
    val settings: LedgerSettingsEntity = LedgerSettingsEntity(),
    val localMeta: LocalMetaEntity? = null,
    val accounts: List<AccountEntity> = emptyList(),
    val accountBalances: Map<String, Long> = emptyMap(),
    val totalBalanceMinor: Long = 0L,
    val categories: List<CategoryEntity> = emptyList(),
    val incomeSources: List<IncomeSourceEntity> = emptyList(),
    val transactions: List<TransactionEntity> = emptyList(),
    val todayIso: String = LedgerDate.todayIso(),
    val currentPeriod: AccountingPeriod.Window = AccountingPeriod.forDate(LocalDate.now(), 1),
    val currentPeriodIncomeMinor: Long = 0L,
    val currentPeriodExpenseMinor: Long = 0L,
    val currentPeriodPersonalExpenseMinor: Long = 0L,
    val todayTransactions: List<TransactionEntity> = emptyList(),
    val todayExpenseMinor: Long = 0L,
    val budgetPace: BudgetPaceEngine.PaceSnapshot? = null,
    val totalReservedMinor: Long = 0L,
    val commitments30: CommitmentsSummary? = null,
    val pendingOccurrenceCount: Int = 0,
) {
    val needsOnboarding: Boolean
        get() = isReady && accounts.isEmpty()

    val currentEpoch: String
        get() = localMeta?.epoch.orEmpty()
}

data class PlanningUiState(
    val isReady: Boolean = false,
    val todayIso: String = LedgerDate.todayIso(),
    val plans: List<PlanEntity> = emptyList(),
    val occurrences: List<OccurrenceEntity> = emptyList(),
    val pendingOccurrences: List<OccurrenceEntity> = emptyList(),
    val budgets: List<BudgetEntity> = emptyList(),
    val goals: List<GoalEntity> = emptyList(),
    val reservations: List<ReservationEntity> = emptyList(),
    val reservationEntries: List<ReservationEntryEntity> = emptyList(),
    val reservationBalances: Map<String, Long> = emptyMap(),
    val totalReservedMinor: Long = 0L,
    val totalCashMinor: Long = 0L,
    val freeCashMinor: Long = 0L,
    val commitments30: CommitmentsSummary? = null,
    val commitments90: CommitmentsSummary? = null,
)

data class ForecastUiState(
    val isReady: Boolean = false,
    val todayIso: String = LedgerDate.todayIso(),
    val options: ForecastOptions = ForecastOptions(),
    val purchaseDraft: PurchaseSimulation? = null,
    val baseline: ForecastResult? = null,
    val simulated: ForecastResult? = null,
    val budgetImpacts: List<BudgetImpact> = emptyList(),
    val simulationError: String? = null,
    val canConvertTodayPurchase: Boolean = false,
)

data class StatsUiState(
    val isReady: Boolean = false,
    val selectedMonth: String = LedgerDate.todayIso().substring(0, 7),
    val useAccountingCycle: Boolean = false,
    val report: StatisticsReport? = null,
)

data class AssetReportUiState(
    val isReady: Boolean = false,
    val todayIso: String = LedgerDate.todayIso(),
    val scope: AssetScope = AssetScope.All,
    val preset: AssetRangePreset = AssetRangePreset.DAYS_30,
    val customStartIso: String? = null,
    val customEndIso: String? = null,
    val calendarMonth: String = LedgerDate.todayIso().substring(0, 7),
    val report: AssetReport? = null,
)

data class CaptureUiState(
    val settings: CaptureSettings = CaptureSettings(),
    val activePending: List<PendingTransactionEntity> = emptyList(),
    val unresolvedCount: Int = 0,
    val recentAutoCaptured: List<PendingTransactionEntity> = emptyList(),
    val recentCapturedEvents: List<CapturedEventEntity> = emptyList(),
    val recentCaptureTraces: List<CaptureTraceEntity> = emptyList(),
    val merchantRules: List<MerchantRuleEntity> = emptyList(),
    val openCaptureQueueTrigger: Pair<Int, Long?>? = null,
)

private data class CoreLedgerBundle(
    val settings: LedgerSettingsEntity?,
    val meta: LocalMetaEntity?,
    val accounts: List<AccountEntity>,
    val balances: List<AccountBalanceRow>,
)

private data class RefDataBundle(
    val categories: List<CategoryEntity>,
    val sources: List<IncomeSourceEntity>,
    val transactions: List<TransactionEntity>,
    val appearance: UiAppearanceSettings,
)

private data class PlanningRawBundle(
    val plans: List<PlanEntity>,
    val occurrences: List<OccurrenceEntity>,
    val pendingOccurrences: List<OccurrenceEntity>,
    val budgets: List<BudgetEntity>,
    val goals: List<GoalEntity>,
)

private data class ReservationRawBundle(
    val reservations: List<ReservationEntity>,
    val entries: List<ReservationEntryEntity>,
    val balances: List<ReservationBalanceRow>,
)

class YuliangViewModel(
    private val ledgerRepository: LedgerRepository,
    private val planningRepository: PlanningRepository,
    private val backupRepository: BackupRepository,
    private val importRepository: ImportRepository,
    private val captureRepository: CaptureRepository,
    private val capturePreferences: CapturePreferences,
    private val themePreferences: ThemePreferences,
    private val reminderPreferences: ReminderPreferences? = null,
) : ViewModel() {

    private val planningJson = Json { ignoreUnknownKeys = true }
    private val _initialized = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _pendingSharedImportPath = MutableStateFlow<String?>(null)
    val pendingSharedImportPath: StateFlow<String?> = _pendingSharedImportPath.asStateFlow()

    private val _openCaptureQueueTrigger = MutableStateFlow<Pair<Int, Long?>?>(null)
    private var captureTriggerNonce = 0

    private val _openPlanningBillsTrigger = MutableStateFlow(0)
    val openPlanningBillsTrigger: StateFlow<Int> = _openPlanningBillsTrigger.asStateFlow()

    val reminderSettings: StateFlow<ReminderSettings> = (reminderPreferences?.settings ?: flowOf(ReminderSettings()))
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ReminderSettings(),
        )

    private val _forecastOptions = MutableStateFlow(ForecastOptions())
    private val _purchaseSimulation = MutableStateFlow<Pair<Long, PurchaseSimulation>?>(null)
    private val _statsMonth = MutableStateFlow(LedgerDate.todayIso().substring(0, 7))
    private val _statsUseAccountingCycle = MutableStateFlow(false)
    private val _assetScope = MutableStateFlow<AssetScope>(AssetScope.All)
    private val _assetPreset = MutableStateFlow(AssetRangePreset.DAYS_30)
    private val _assetCustomRange = MutableStateFlow<Pair<String, String>?>(null)
    private val _assetCalendarMonth = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            runCatching {
                val meta = ledgerRepository.ensureInitialized()
                planningRepository.syncOccurrences(meta.epoch)
            }
                .onSuccess { _initialized.value = true }
                .onFailure { _messages.tryEmit("初始化账本失败：${it.message}") }
        }
    }

    private val coreFlow = combine(
        ledgerRepository.observeSettings(),
        ledgerRepository.observeLocalMeta(),
        ledgerRepository.observeAccounts(),
        ledgerRepository.observeAccountBalances(),
    ) { settings, meta, accounts, balances ->
        CoreLedgerBundle(settings, meta, accounts, balances)
    }

    private val refFlow = combine(
        ledgerRepository.observeCategories(),
        ledgerRepository.observeIncomeSources(),
        ledgerRepository.observeAllTransactions(),
        themePreferences.appearance,
    ) { categories, sources, transactions, appearance ->
        RefDataBundle(categories, sources, transactions, appearance)
    }

    private val planningRawFlow = combine(
        planningRepository.observePlans(),
        planningRepository.observeOccurrences(),
        planningRepository.observePendingOccurrences(),
        planningRepository.observeBudgets(),
        planningRepository.observeGoals(),
    ) { plans, occs, pendingOccs, budgets, goals ->
        PlanningRawBundle(plans, occs, pendingOccs, budgets, goals)
    }

    private val reservationRawFlow = combine(
        planningRepository.observeReservations(),
        planningRepository.observeReservationEntries(),
        planningRepository.observeReservationBalances(),
    ) { reservations, entries, balances ->
        ReservationRawBundle(reservations, entries, balances)
    }

    private val planningBundleFlow = combine(
        planningRawFlow,
        reservationRawFlow,
    ) { p, r -> p to r }

    private val snapshotFlow = combine(
        _initialized,
        coreFlow,
        refFlow,
        planningBundleFlow,
    ) { initialized, core, ref, (planRaw, resRaw) ->
        val settings = core.settings ?: LedgerSettingsEntity()
        val today = LedgerDate.today(settings.timeZone)
        val todayIso = LedgerDate.format(today)
        val snapshot = buildPlanningSnapshot(settings, core.accounts, ref, planRaw, resRaw)
        QuadSnapshot(initialized, core, ref, planRaw, resRaw, snapshot, today, todayIso)
    }
        .flowOn(Dispatchers.Default)
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            replay = 1,
        )

    val uiState: StateFlow<YuliangUiState> = snapshotFlow.combine(_forecastOptions) { q, _ ->
        val settings = q.core.settings ?: LedgerSettingsEntity()
        val period = AccountingPeriod.forDate(q.today, settings.accountingCycleStartDay)
        val balanceMap = q.core.balances.associate { it.accountId to it.balanceMinor }
        val totalBalance = runCatching { Money.safeSum(balanceMap.values) }.getOrDefault(0L)

        val periodTxs = q.ref.transactions.filter { it.date >= period.startIso && it.date <= period.endIso }
        val periodIncome = periodTxs.filter { it.type == TransactionType.INCOME }.sumOf { it.amountMinor }

        val periodSnapshots = q.snapshot.transactions.filter { it.date >= period.startIso && it.date <= period.endIso }
        val periodExpenseSummary = BudgetShare.summarizeExpenses(periodSnapshots)

        val todayTxs = q.ref.transactions.filter { it.date == q.todayIso }
        val todayExpenseSummary = BudgetShare.summarizeExpenses(
            q.snapshot.transactions.filter { it.date == q.todayIso },
        )

        val pace = BudgetPaceEngine.compute(
            mode = settings.budgetMode,
            monthlyBudgetMinor = settings.monthlyBudgetMinor,
            dailyBudgetMinor = settings.dailyBudgetMinor,
            periodSpentMinor = periodExpenseSummary.budgetExpenseMinor,
            todaySpentMinor = todayExpenseSummary.budgetExpenseMinor,
            today = q.today,
            period = period,
        )

        val resTotal = q.resRaw.balances.sumOf { it.balanceMinor }
        val commitments30 = runCatching {
            PlanningEngine.computeCommitments(
                snapshot = q.snapshot,
                totalBalanceMinor = totalBalance,
                startIso = q.todayIso,
                endIso = LedgerDate.addDays(q.todayIso, 29L),
            )
        }.getOrNull()

        YuliangUiState(
            isReady = q.initialized && q.core.meta != null,
            themeMode = q.ref.appearance.themeMode,
            appearance = q.ref.appearance,
            settings = settings,
            localMeta = q.core.meta,
            accounts = q.core.accounts,
            accountBalances = balanceMap,
            totalBalanceMinor = totalBalance,
            categories = q.ref.categories,
            incomeSources = q.ref.sources,
            transactions = q.ref.transactions,
            todayIso = q.todayIso,
            currentPeriod = period,
            currentPeriodIncomeMinor = periodIncome,
            currentPeriodExpenseMinor = periodExpenseSummary.faceExpenseMinor,
            currentPeriodPersonalExpenseMinor = periodExpenseSummary.personalExpenseMinor,
            todayTransactions = todayTxs,
            todayExpenseMinor = todayExpenseSummary.faceExpenseMinor,
            budgetPace = pace,
            totalReservedMinor = resTotal,
            commitments30 = commitments30,
            pendingOccurrenceCount = q.planRaw.pendingOccurrences.size,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = YuliangUiState(),
        )

    val planningState: StateFlow<PlanningUiState> = snapshotFlow.combine(_forecastOptions) { q, _ ->
        val balanceMap = q.core.balances.associate { it.accountId to it.balanceMinor }
        val totalCash = runCatching { Money.safeSum(balanceMap.values) }.getOrDefault(0L)
        val resBalances = q.resRaw.balances.associate { it.reservationId to it.balanceMinor }
        val totalReserved = runCatching { Money.safeSum(resBalances.values) }.getOrDefault(0L)
        val commitments30 = runCatching {
            PlanningEngine.computeCommitments(q.snapshot, totalCash, q.todayIso, LedgerDate.addDays(q.todayIso, 29L))
        }.getOrNull()
        val commitments90 = runCatching {
            PlanningEngine.computeCommitments(q.snapshot, totalCash, q.todayIso, LedgerDate.addDays(q.todayIso, 89L))
        }.getOrNull()

        PlanningUiState(
            isReady = q.initialized && q.core.meta != null,
            todayIso = q.todayIso,
            plans = q.planRaw.plans,
            occurrences = q.planRaw.occurrences,
            pendingOccurrences = q.planRaw.pendingOccurrences,
            budgets = q.planRaw.budgets,
            goals = q.planRaw.goals,
            reservations = q.resRaw.reservations,
            reservationEntries = q.resRaw.entries,
            reservationBalances = resBalances,
            totalReservedMinor = totalReserved,
            totalCashMinor = totalCash,
            freeCashMinor = Money.safeAdd(totalCash, -totalReserved),
            commitments30 = commitments30,
            commitments90 = commitments90,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = PlanningUiState(),
        )

    val forecastState: StateFlow<ForecastUiState> = combine(
        snapshotFlow,
        _forecastOptions,
        _purchaseSimulation,
    ) { q, options, purchasePair ->
        if (!q.initialized || q.core.meta == null) {
            return@combine ForecastUiState(options = options)
        }
        val currentVersion = q.core.meta.changeVersion
        val activeDraft = purchasePair?.takeIf { it.first == currentVersion }?.second

        val baseline = runCatching {
            ForecastEngine.forecast(q.snapshot, options, purchase = null, startIso = q.todayIso)
        }.getOrNull()

        var simError: String? = null
        val simulated = if (activeDraft != null && baseline != null) {
            runCatching {
                ForecastEngine.forecast(q.snapshot, options, purchase = activeDraft, startIso = q.todayIso)
            }.onFailure { simError = it.message }.getOrNull()
        } else {
            null
        }

        val impacts = if (baseline != null) {
            runCatching {
                val targetSim = simulated ?: baseline
                val pDate = activeDraft?.date ?: q.todayIso
                ForecastEngine.computeBudgetImpacts(q.snapshot, baseline, targetSim, pDate)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        ForecastUiState(
            isReady = true,
            todayIso = q.todayIso,
            options = options,
            purchaseDraft = activeDraft,
            baseline = baseline,
            simulated = simulated,
            budgetImpacts = impacts,
            simulationError = simError,
            canConvertTodayPurchase = ForecastEngine.canConvertPurchaseToRealExpense(activeDraft, q.todayIso),
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ForecastUiState(),
        )

    val statsState: StateFlow<StatsUiState> = combine(
        snapshotFlow,
        _statsMonth,
        _statsUseAccountingCycle,
    ) { q, month, useCycle ->
        if (!q.initialized || q.core.meta == null) {
            return@combine StatsUiState(selectedMonth = month, useAccountingCycle = useCycle)
        }
        val report = runCatching {
            StatisticsEngine.compute(
                snapshot = q.snapshot,
                month = month,
                useAccountingCycle = useCycle,
                todayIso = q.todayIso,
            )
        }.getOrNull()
        StatsUiState(
            isReady = true,
            selectedMonth = month,
            useAccountingCycle = useCycle,
            report = report,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = StatsUiState(),
        )

    val assetReportState: StateFlow<AssetReportUiState> = combine(
        snapshotFlow,
        _assetScope,
        _assetPreset,
        _assetCustomRange,
        _assetCalendarMonth,
    ) { q, scope, preset, customRange, calMonth ->
        if (!q.initialized || q.core.meta == null) {
            return@combine AssetReportUiState(
                scope = scope,
                preset = preset,
                customStartIso = customRange?.first,
                customEndIso = customRange?.second,
                calendarMonth = calMonth ?: q.todayIso.substring(0, 7),
            )
        }
        val report = runCatching {
            AssetReportEngine.compute(
                snapshot = q.snapshot,
                scope = scope,
                preset = preset,
                todayIso = q.todayIso,
                customStartIso = customRange?.first,
                customEndIso = customRange?.second,
                calendarMonth = calMonth,
            )
        }.getOrNull()
        AssetReportUiState(
            isReady = true,
            todayIso = q.todayIso,
            scope = scope,
            preset = preset,
            customStartIso = customRange?.first,
            customEndIso = customRange?.second,
            calendarMonth = report?.calendarMonth?.yearMonth ?: calMonth ?: q.todayIso.substring(0, 7),
            report = report,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AssetReportUiState(),
        )

    private data class QuadSnapshot(
        val initialized: Boolean,
        val core: CoreLedgerBundle,
        val ref: RefDataBundle,
        val planRaw: PlanningRawBundle,
        val resRaw: ReservationRawBundle,
        val snapshot: LedgerPlanningSnapshot,
        val today: LocalDate,
        val todayIso: String,
    )

    private fun buildPlanningSnapshot(
        settings: LedgerSettingsEntity,
        accounts: List<AccountEntity>,
        ref: RefDataBundle,
        planRaw: PlanningRawBundle,
        resRaw: ReservationRawBundle,
    ): LedgerPlanningSnapshot = LedgerPlanningSnapshot(
        timeZone = settings.timeZone,
        accountingCycleStartDay = settings.accountingCycleStartDay,
        accounts = accounts.map { a ->
            AccountSnapshot(a.id, a.name, a.type, a.openingDate, a.openingBalanceMinor, a.archivedAt)
        },
        categories = ref.categories.map { c ->
            CategorySnapshot(c.id, c.name, c.kind, c.archivedAt)
        },
        sources = ref.sources.map { s ->
            IncomeSourceSnapshot(s.id, s.name, s.archivedAt)
        },
        transactions = ref.transactions.map { t ->
            TransactionSnapshot(
                id = t.id,
                type = t.type,
                date = t.date,
                amountMinor = t.amountMinor,
                accountId = t.accountId,
                toAccountId = t.toAccountId,
                categoryId = t.categoryId,
                sourceId = t.sourceId,
                direction = t.direction,
                refundMark = t.refundMark,
                refundOfTxId = t.refundOfTxId,
                budgetExcluded = t.budgetExcluded,
                aaShares = t.aaShares,
                occurrenceId = t.occurrenceId,
                goalId = t.goalId,
            )
        },
        plans = planRaw.plans.map { p ->
            PlanSnapshot(
                id = p.id,
                name = p.name,
                kind = p.kind,
                amountMinor = p.amountMinor,
                categoryId = p.categoryId,
                sourceId = p.sourceId,
                accountId = p.accountId,
                schedule = p.schedule,
                intervalMonths = p.intervalMonths,
                anchorDate = p.anchorDate,
                endDate = p.endDate,
                active = p.active,
                successorOfPlanId = p.successorOfPlanId,
                changes = runCatching {
                    planningJson.decodeFromString<List<PlanTermsChange>>(p.changesJson)
                }.getOrDefault(emptyList()),
                retainedIds = runCatching {
                    planningJson.decodeFromString<List<String>>(p.retainedIdsJson)
                }.getOrDefault(emptyList()),
            )
        },
        occurrences = planRaw.occurrences.map { o ->
            OccurrenceSnapshot(
                id = o.id,
                planId = o.planId,
                sequence = o.sequence,
                scheduledDate = o.scheduledDate,
                dueDate = o.dueDate,
                expectedAmountMinor = o.expectedAmountMinor,
                kind = o.kind,
                nameSnapshot = o.nameSnapshot,
                categoryId = o.categoryId,
                sourceId = o.sourceId,
                accountId = o.accountId,
                disposition = o.disposition,
                overrideFields = runCatching {
                    planningJson.decodeFromString<List<String>>(o.overrideFieldsJson).toSet()
                }.getOrDefault(emptySet()),
            )
        },
        budgets = planRaw.budgets.map { b ->
            BudgetSnapshot(b.id, b.period, b.scope, b.categoryId, b.amountMinor, b.ratioBps, b.effectiveFrom, b.effectiveTo)
        },
        goals = planRaw.goals.map { g ->
            GoalSnapshot(g.id, g.name, g.targetAmountMinor, g.deadline, g.status)
        },
        reservations = resRaw.reservations.map { r ->
            ReservationSnapshot(r.id, r.name, r.targetType, r.targetId, r.archivedAt)
        },
        reservationEntries = resRaw.entries.map { e ->
            ReservationEntrySnapshot(e.id, e.operationId, e.reservationId, e.date, e.deltaMinor, e.reason, e.transactionId)
        },
    )

    suspend fun generateAiAnalysisBundle(options: AiAnalysisExportOptions): AiAnalysisBundle =
        withContext(Dispatchers.Default) {
            val q = snapshotFlow.first()
            val settings = q.core.settings ?: LedgerSettingsEntity()
            val txMeta = q.ref.transactions.associate { tx ->
                tx.id to AiExportTransactionMeta(
                    id = tx.id,
                    counterparty = tx.counterparty,
                    note = tx.note,
                )
            }
            AiAnalysisExportEngine.build(
                input = AiAnalysisExportInput(
                    snapshot = q.snapshot,
                    budgetMode = settings.budgetMode,
                    monthlyBudgetMinor = settings.monthlyBudgetMinor,
                    dailyBudgetMinor = settings.dailyBudgetMinor,
                    todayIso = q.todayIso,
                    txMetaById = txMeta,
                ),
                options = options,
            )
        }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            themePreferences.setThemeMode(mode)
        }
    }

    fun unlockCirnoEgg() {
        viewModelScope.launch {
            val alreadyUnlocked = uiState.value.appearance.cirnoEggUnlocked
            themePreferences.unlockCirnoEggAndEnable()
            val msg = if (alreadyUnlocked) {
                "❄️ 已切换回「雾之湖·琪露诺」主题与最强状态看板"
            } else {
                "❄️ 雾之湖的冰精发现了你的账本！已解锁「琪露诺主题」与「最强状态看板」"
            }
            _messages.tryEmit(msg)
        }
    }

    fun setThemeSkin(skin: ThemeSkin) {
        viewModelScope.launch {
            themePreferences.setThemeSkin(skin)
        }
    }

    fun setCirnoCompanionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            themePreferences.setCirnoCompanionEnabled(enabled)
        }
    }

    fun setAnimationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            themePreferences.setAnimationsEnabled(enabled)
        }
    }

    fun completeOnboarding(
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
    ) {
        viewModelScope.launch {
            runCatching {
                val meta = ledgerRepository.ensureInitialized()
                val epoch = meta.epoch
                val todayIso = LedgerDate.todayIso(timeZone)
                ledgerRepository.configureLedger(
                    LedgerRepository.LedgerConfigCommand(
                        timeZone = timeZone,
                        accountingCycleStartDay = cycleStartDay,
                        budgetMode = BudgetMode.MONTHLY,
                        monthlyBudgetMinor = monthlyBudgetMinor,
                        dailyBudgetMinor = 0L,
                    ),
                    epoch,
                    UUID.randomUUID().toString(),
                )
                ledgerRepository.saveAccount(
                    LedgerRepository.SaveAccountCommand(
                        id = UUID.randomUUID().toString(),
                        name = accountName,
                        type = accountType,
                        openingDate = todayIso,
                        openingBalanceMinor = openingBalanceMinor,
                        cardLast4 = cardLast4,
                        institutionName = institutionName,
                        sortOrder = 0,
                    ),
                    epoch,
                    UUID.randomUUID().toString(),
                )
                if (seedDefaultCategories) {
                    val existingNames = uiState.value.categories.map { it.kind to it.name }.toSet()
                    val defaults = listOf(
                        Triple("餐饮", CategoryKind.EXPENSE, "restaurant"),
                        Triple("交通", CategoryKind.EXPENSE, "transport"),
                        Triple("订阅", CategoryKind.EXPENSE, "subscription"),
                        Triple("娱乐", CategoryKind.EXPENSE, "entertainment"),
                        Triple("购物", CategoryKind.EXPENSE, "shopping"),
                        Triple("日用", CategoryKind.EXPENSE, "grocery"),
                        Triple("医疗", CategoryKind.EXPENSE, "medical"),
                        Triple("工资", CategoryKind.INCOME, "salary"),
                        Triple("生活费", CategoryKind.INCOME, "savings"),
                    )
                    defaults.forEachIndexed { idx, (name, kind, iconKey) ->
                        if ((kind to name) !in existingNames) {
                            ledgerRepository.saveCategory(
                                LedgerRepository.SaveCategoryCommand(
                                    id = UUID.randomUUID().toString(),
                                    name = name,
                                    kind = kind,
                                    iconKey = iconKey,
                                    sortOrder = idx,
                                ),
                                epoch,
                                UUID.randomUUID().toString(),
                            )
                        }
                    }
                }
            }.onSuccess {
                _messages.tryEmit("建账完成，欢迎使用余量")
                onDone()
            }.onFailure {
                onError(it.message ?: "建账失败")
            }
        }
    }

    fun saveAccount(
        command: LedgerRepository.SaveAccountCommand,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                ledgerRepository.saveAccount(command, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("账户已保存")
                onDone()
            }.onFailure {
                onError(it.message ?: "保存账户失败")
            }
        }
    }

    fun deleteAccount(
        accountId: String,
        expectedRevision: Int,
        deleteTransactions: Boolean = false,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                ledgerRepository.deleteAccount(
                    accountId = accountId,
                    expectedRevision = expectedRevision,
                    expectedEpoch = epoch,
                    operationId = UUID.randomUUID().toString(),
                    deleteTransactions = deleteTransactions,
                )
            }.onSuccess {
                if (captureState.value.settings.defaultCaptureAccountId == accountId) {
                    runCatching { capturePreferences.setDefaultCaptureAccountId(null) }
                }
                _messages.tryEmit(if (deleteTransactions) "已删除账户及其名下流水" else "已删除账户")
                onDone()
            }.onFailure {
                onError(it.message ?: "删除账户失败")
            }
        }
    }

    fun reconcileAccount(
        accountId: String,
        actualBalanceMinor: Long,
        expectedBalanceMinor: Long,
        reason: String,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                ledgerRepository.reconcileAccount(
                    accountId = accountId,
                    actualBalanceMinor = actualBalanceMinor,
                    expectedBalanceMinor = expectedBalanceMinor,
                    reason = reason,
                    expectedEpoch = epoch,
                    operationId = UUID.randomUUID().toString(),
                )
            }.onSuccess {
                _messages.tryEmit("已生成余额校正记录")
                onDone()
            }.onFailure {
                onError(it.message ?: "核对余额失败")
            }
        }
    }

    fun saveCategory(
        command: LedgerRepository.SaveCategoryCommand,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                ledgerRepository.saveCategory(command, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("分类已保存")
                onDone()
            }.onFailure {
                onError(it.message ?: "保存分类失败")
            }
        }
    }

    fun saveIncomeSource(
        command: LedgerRepository.SaveIncomeSourceCommand,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                ledgerRepository.saveIncomeSource(command, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("收入来源已保存")
                onDone()
            }.onFailure {
                onError(it.message ?: "保存来源失败")
            }
        }
    }

    fun saveTransaction(
        command: LedgerRepository.SaveTransactionCommand,
        operationId: String,
        onSaved: () -> Unit,
        onNeedNegativeConfirm: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                ledgerRepository.saveTransaction(command, epoch, operationId)
            }.onSuccess { affectedIds ->
                val batchCount = (affectedIds.size - 1).coerceAtLeast(0)
                val msg = if (batchCount > 0) {
                    "已保存，并同步归类其余 $batchCount 笔同名流水"
                } else {
                    "已保存"
                }
                _messages.tryEmit(msg)
                onSaved()
            }.onFailure { err ->
                val msg = err.message ?: "保存失败"
                if (msg.contains("余额不足") && !command.allowNegative) {
                    onNeedNegativeConfirm(msg)
                } else {
                    onError(msg)
                }
            }
        }
    }

    fun previewDeletionImpact(
        txId: String,
        onReady: (List<AccountBalanceDelta>) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            runCatching { ledgerRepository.previewDeletionImpact(txId) }
                .onSuccess(onReady)
                .onFailure { onError(it.message ?: "无法计算删除影响") }
        }
    }

    fun deleteTransaction(
        tx: TransactionEntity,
        allowNegative: Boolean,
        onDeleted: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val state = uiState.value
            runCatching {
                ledgerRepository.deleteTransaction(
                    txId = tx.id,
                    expectedRevision = tx.revision,
                    expectedChangeVersion = state.localMeta?.changeVersion,
                    allowNegative = allowNegative,
                    expectedEpoch = state.currentEpoch,
                    operationId = UUID.randomUUID().toString(),
                )
            }.onSuccess {
                _messages.tryEmit("流水已删除")
                onDeleted()
            }.onFailure {
                onError(it.message ?: "删除失败")
            }
        }
    }

    fun configureLedger(
        command: LedgerRepository.LedgerConfigCommand,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                ledgerRepository.configureLedger(command, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("账本设置已更新")
                onDone()
            }.onFailure {
                onError(it.message ?: "更新设置失败")
            }
        }
    }

    fun onSharedImportReceived(path: String?, error: String? = null) {
        if (!error.isNullOrBlank()) {
            _messages.tryEmit(error)
        }
        if (!path.isNullOrBlank()) {
            _pendingSharedImportPath.value = path
        }
    }

    fun consumeSharedImportPath() {
        _pendingSharedImportPath.value = null
    }

    fun previewBillImport(
        bytes: ByteArray,
        defaultAccountId: String,
        onSuccess: (ImportPreview) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    importRepository.previewImport(bytes, defaultAccountId)
                }
            }.onSuccess(onSuccess)
                .onFailure { onError(it.message ?: "解析账单失败") }
        }
    }

    fun commitBillImport(
        preview: ImportPreview,
        adjustEmptyAccountOpeningDate: Boolean,
        onSuccess: (ImportCommitResult) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                withContext(Dispatchers.IO) {
                    importRepository.commitImport(
                        preview = preview,
                        adjustEmptyAccountOpeningDate = adjustEmptyAccountOpeningDate,
                        expectedEpoch = epoch,
                        operationId = UUID.randomUUID().toString(),
                    )
                }
            }.onSuccess { res ->
                _messages.tryEmit("账单导入完成：新增 ${res.insertedCount} 笔")
                onSuccess(res)
            }.onFailure { onError(it.message ?: "导入账单失败") }
        }
    }

    fun exportBackupToStream(
        outputStream: OutputStream,
        onSuccess: (ExportOutcome) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    outputStream.use { stream ->
                        backupRepository.exportToStream(stream)
                    }
                }
            }.onSuccess { outcome ->
                _messages.tryEmit("备份已导出")
                onSuccess(outcome)
            }.onFailure { onError(it.message ?: "导出备份失败") }
        }
    }

    fun previewBackupFromStream(
        inputStream: InputStream,
        onSuccess: (BackupPreview) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    inputStream.use { stream ->
                        backupRepository.previewFromStream(stream)
                    }
                }
            }.onSuccess(onSuccess)
                .onFailure { onError(it.message ?: "解析备份失败") }
        }
    }

    fun restoreBackupFromPreview(
        preview: BackupPreview,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    backupRepository.restoreFromPreview(preview)
                }
            }.onSuccess {
                _messages.tryEmit("备份恢复成功")
                onSuccess()
            }.onFailure { onError(it.message ?: "恢复备份失败") }
        }
    }

    // ==================== Phase 2: 计划 / 预算 / 目标 / 专款 / 预测 / 统计契约 ====================

    fun syncPlans(onDone: (Boolean) -> Unit = {}, onError: (String) -> Unit = { _messages.tryEmit(it) }) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching { planningRepository.syncOccurrences(epoch) }
                .onSuccess(onDone)
                .onFailure { onError(it.message ?: "同步计划失败") }
        }
    }

    fun createPlan(
        command: PlanningRepository.CreatePlanCommand,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching { planningRepository.createPlan(command, epoch, UUID.randomUUID().toString()) }
                .onSuccess {
                    _messages.tryEmit("计划已创建")
                    onDone()
                }
                .onFailure { onError(it.message ?: "创建计划失败") }
        }
    }

    fun renamePlan(
        planId: String,
        expectedRevision: Int,
        newName: String,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.renamePlan(planId, expectedRevision, newName, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("计划名称已更新")
                onDone()
            }.onFailure { onError(it.message ?: "重命名失败") }
        }
    }

    fun changePlanTerms(
        planId: String,
        expectedRevision: Int,
        change: PlanTermsChange,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.changePlanTerms(planId, expectedRevision, change, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("计划条款已更新")
                onDone()
            }.onFailure { onError(it.message ?: "修改条款失败") }
        }
    }

    fun stopPlan(
        planId: String,
        expectedRevision: Int,
        effectiveFrom: String,
        keepIds: List<String>,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.stopPlan(planId, expectedRevision, effectiveFrom, keepIds, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("计划已停止")
                onDone()
            }.onFailure { onError(it.message ?: "停止计划失败") }
        }
    }

    fun createSuccessorPlan(
        oldPlanId: String,
        expectedRevision: Int,
        effectiveFrom: String,
        successor: PlanningRepository.CreatePlanCommand,
        keepIds: List<String>,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.createSuccessorPlan(
                    oldPlanId, expectedRevision, effectiveFrom, successor, keepIds, epoch, UUID.randomUUID().toString(),
                )
            }.onSuccess {
                _messages.tryEmit("后继计划已创建")
                onDone()
            }.onFailure { onError(it.message ?: "创建后继计划失败") }
        }
    }

    fun editOccurrence(
        occurrenceId: String,
        expectedRevision: Int,
        patch: PlanningRepository.EditOccurrencePatch,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.editOccurrence(occurrenceId, expectedRevision, patch, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("当期账单已调整")
                onDone()
            }.onFailure { onError(it.message ?: "调整当期失败") }
        }
    }

    fun setOccurrenceDisposition(
        occurrenceId: String,
        expectedRevision: Int,
        disposition: OccurrenceDisposition,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.setOccurrenceDisposition(
                    occurrenceId, expectedRevision, disposition, epoch, UUID.randomUUID().toString(),
                )
            }.onSuccess {
                _messages.tryEmit("实例状态已更新")
                onDone()
            }.onFailure { onError(it.message ?: "更新状态失败") }
        }
    }

    fun settleOccurrence(
        command: PlanningRepository.SettleOccurrenceCommand,
        operationId: String = UUID.randomUUID().toString(),
        onSettled: () -> Unit = {},
        onNeedNegativeConfirm: (String) -> Unit = { _messages.tryEmit(it) },
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching { planningRepository.settleOccurrence(command, epoch, operationId) }
                .onSuccess {
                    _messages.tryEmit("已结清")
                    onSettled()
                }
                .onFailure { err ->
                    val msg = err.message ?: "结清失败"
                    if (msg.contains("余额不足") && !command.allowNegative) {
                        onNeedNegativeConfirm(msg)
                    } else {
                        onError(msg)
                    }
                }
        }
    }

    fun detachTransaction(
        transactionId: String,
        expectedRevision: Int,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.detachTransaction(transactionId, expectedRevision, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("已解除关联并保留流水")
                onDone()
            }.onFailure { onError(it.message ?: "解除关联失败") }
        }
    }

    fun saveBudget(
        command: PlanningRepository.SaveBudgetCommand,
        expectedRevision: Int? = null,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.saveBudget(command, expectedRevision, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("预算规则已保存")
                onDone()
            }.onFailure { onError(it.message ?: "保存预算失败") }
        }
    }

    fun deleteBudget(
        budgetId: String,
        expectedRevision: Int,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.deleteBudget(budgetId, expectedRevision, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("预算规则已删除")
                onDone()
            }.onFailure { onError(it.message ?: "删除预算失败") }
        }
    }

    fun saveGoal(
        command: PlanningRepository.SaveGoalCommand,
        expectedRevision: Int? = null,
        releaseRemaining: Boolean = false,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.saveGoal(command, expectedRevision, releaseRemaining, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("目标已保存")
                onDone()
            }.onFailure { onError(it.message ?: "保存目标失败") }
        }
    }

    fun createReservation(
        command: PlanningRepository.CreateReservationCommand,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching { planningRepository.createReservation(command, epoch, UUID.randomUUID().toString()) }
                .onSuccess {
                    _messages.tryEmit("专款容器已创建")
                    onDone()
                }
                .onFailure { onError(it.message ?: "创建专款失败") }
        }
    }

    fun adjustReservation(
        reservationId: String,
        expectedRevision: Int,
        deltaMinor: Long,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.adjustReservation(
                    reservationId, expectedRevision, deltaMinor, epoch, UUID.randomUUID().toString(),
                )
            }.onSuccess {
                _messages.tryEmit(if (deltaMinor > 0L) "专款预留已增加" else "专款已释放")
                onDone()
            }.onFailure { onError(it.message ?: "调整专款失败") }
        }
    }

    fun moveReservation(
        fromReservationId: String,
        toReservationId: String,
        amountMinor: Long,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.moveReservation(
                    fromReservationId, toReservationId, amountMinor, epoch, UUID.randomUUID().toString(),
                )
            }.onSuccess {
                _messages.tryEmit("专款已重分配")
                onDone()
            }.onFailure { onError(it.message ?: "重分配失败") }
        }
    }

    fun consumeReservation(
        command: PlanningRepository.ConsumeReservationCommand,
        operationId: String = UUID.randomUUID().toString(),
        onDone: () -> Unit = {},
        onNeedNegativeConfirm: (String) -> Unit = { _messages.tryEmit(it) },
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching { planningRepository.consumeReservation(command, epoch, operationId) }
                .onSuccess {
                    _messages.tryEmit("专款消费已入账")
                    onDone()
                }
                .onFailure { err ->
                    val msg = err.message ?: "消费失败"
                    if (msg.contains("余额不足") && !command.allowNegative) {
                        onNeedNegativeConfirm(msg)
                    } else {
                        onError(msg)
                    }
                }
        }
    }

    fun archiveReservation(
        reservationId: String,
        expectedRevision: Int,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.archiveReservation(reservationId, expectedRevision, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("专款容器已归档")
                onDone()
            }.onFailure { onError(it.message ?: "归档失败") }
        }
    }

    fun unarchiveReservation(
        reservationId: String,
        expectedRevision: Int,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.unarchiveReservation(reservationId, expectedRevision, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("已取消归档")
                onDone()
            }.onFailure { onError(it.message ?: "取消归档失败") }
        }
    }

    fun deleteReservation(
        reservationId: String,
        expectedRevision: Int,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.deleteReservation(reservationId, expectedRevision, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("专款容器已删除")
                onDone()
            }.onFailure { onError(it.message ?: "删除专款失败") }
        }
    }

    fun deleteGoal(
        goalId: String,
        expectedRevision: Int,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.deleteGoal(goalId, expectedRevision, epoch, UUID.randomUUID().toString())
            }.onSuccess {
                _messages.tryEmit("储蓄目标已删除")
                onDone()
            }.onFailure { onError(it.message ?: "删除目标失败") }
        }
    }

    fun updateForecastOptions(options: ForecastOptions) {
        _forecastOptions.value = options
    }

    fun setPurchaseSimulation(purchase: PurchaseSimulation) {
        val version = uiState.value.localMeta?.changeVersion ?: 0L
        _purchaseSimulation.value = version to purchase
    }

    fun clearPurchaseSimulation() {
        _purchaseSimulation.value = null
    }

    fun convertTodaySimulationToExpense(
        categoryId: String,
        note: String = "模拟购买转真实支出",
        allowNegative: Boolean = false,
        operationId: String = UUID.randomUUID().toString(),
        draftOverride: PurchaseSimulation? = null,
        onDone: () -> Unit = {},
        onNeedNegativeConfirm: (String) -> Unit = { _messages.tryEmit(it) },
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        val draft = draftOverride ?: forecastState.value.purchaseDraft
        if (draft == null) {
            onError("当前没有模拟购买")
            return
        }
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                planningRepository.convertTodaySimulationToExpense(
                    accountId = draft.accountId,
                    date = draft.date,
                    amountMinor = draft.amountMinor,
                    categoryId = categoryId,
                    note = note,
                    reservationId = draft.reservationId,
                    usedMinor = draft.usedMinor,
                    allowNegative = allowNegative,
                    expectedEpoch = epoch,
                    operationId = operationId,
                )
            }.onSuccess {
                _purchaseSimulation.value = null
                _messages.tryEmit("已转为真实支出")
                onDone()
            }.onFailure { err ->
                val msg = err.message ?: "记账失败"
                if (msg.contains("余额不足") && !allowNegative) {
                    onNeedNegativeConfirm(msg)
                } else {
                    onError(msg)
                }
            }
        }
    }

    fun selectStatsMonth(month: String) {
        _statsMonth.value = month
    }

    fun setStatsUseAccountingCycle(useCycle: Boolean) {
        _statsUseAccountingCycle.value = useCycle
    }

    fun selectAssetScope(scope: AssetScope) {
        _assetScope.value = scope
    }

    fun selectAssetPreset(preset: AssetRangePreset) {
        _assetPreset.value = preset
    }

    fun selectAssetCustomRange(startIso: String, endIso: String) {
        _assetCustomRange.value = startIso to endIso
        _assetPreset.value = AssetRangePreset.CUSTOM
    }

    fun selectAssetCalendarMonth(yearMonth: String) {
        _assetCalendarMonth.value = yearMonth
    }

    // ==================== Phase 3A-1: 自动记账捕获队列、设置与规则契约 ====================

    private val captureQueueFlow = combine(
        capturePreferences.settings,
        captureRepository.observeActivePending(),
        captureRepository.observeUnresolvedCount(),
        captureRepository.observeRecentAutoPending(),
    ) { settings, activePending, unresolvedCount, recentAuto ->
        CaptureQueueBundle(settings, activePending, unresolvedCount, recentAuto)
    }

    private val captureLogFlow = combine(
        captureRepository.observeRecentCapturedEvents(),
        captureRepository.observeRecentCaptureTraces(),
        captureRepository.observeMerchantRules(),
        _openCaptureQueueTrigger,
    ) { events, traces, rules, trigger ->
        CaptureLogBundle(events, traces, rules, trigger)
    }

    val captureState: StateFlow<CaptureUiState> = combine(
        captureQueueFlow,
        captureLogFlow,
    ) { queue, logs ->
        CaptureUiState(
            settings = queue.settings,
            activePending = queue.activePending,
            unresolvedCount = queue.unresolvedCount,
            recentAutoCaptured = queue.recentAuto,
            recentCapturedEvents = logs.events,
            recentCaptureTraces = logs.traces,
            merchantRules = logs.rules,
            openCaptureQueueTrigger = logs.trigger,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CaptureUiState(),
    )

    private data class CaptureQueueBundle(
        val settings: CaptureSettings,
        val activePending: List<PendingTransactionEntity>,
        val unresolvedCount: Int,
        val recentAuto: List<PendingTransactionEntity>,
    )

    private data class CaptureLogBundle(
        val events: List<CapturedEventEntity>,
        val traces: List<CaptureTraceEntity>,
        val rules: List<MerchantRuleEntity>,
        val trigger: Pair<Int, Long?>?,
    )

    fun onCaptureQueueEntryRequested(pendingId: Long? = null) {
        captureTriggerNonce++
        _openCaptureQueueTrigger.value = captureTriggerNonce to pendingId
    }

    fun consumeCaptureQueueTrigger() {
        _openCaptureQueueTrigger.value = null
    }

    fun onPlanningBillsEntryRequested() {
        _openPlanningBillsTrigger.value += 1
    }

    fun consumePlanningBillsTrigger() {
        _openPlanningBillsTrigger.value = 0
    }

    fun setBillReminderEnabled(context: Context, enabled: Boolean) {
        val prefs = reminderPreferences ?: return
        viewModelScope.launch {
            prefs.setBillReminderEnabled(enabled)
            BillReminderScheduler.syncSchedule(context.applicationContext, enabled)
            _messages.tryEmit(if (enabled) "已开启固定账单与订阅提醒" else "已关闭固定账单与订阅提醒")
        }
    }

    fun setBillReminderLeadDays(days: Int) {
        val prefs = reminderPreferences ?: return
        viewModelScope.launch {
            prefs.setLeadDays(days)
        }
    }

    fun setBillReminderHour(hour: Int) {
        val prefs = reminderPreferences ?: return
        viewModelScope.launch {
            prefs.setReminderHour(hour)
        }
    }

    fun runBillReminderCheckNow(context: Context) {
        val app = context.applicationContext as? YuliangApp ?: return
        val prefs = reminderPreferences ?: app.reminderPreferences
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                BillReminderRunner.runIfDue(
                    context = app,
                    db = app.database,
                    planningRepository = app.planningRepository,
                    reminderPreferences = prefs,
                    force = true,
                )
            }.getOrNull()
            val msg = when {
                result == null -> "检查固定账单提醒失败"
                result.dueCount == 0 -> "当前提醒窗口内无待处理固定账单"
                result.notified -> "已发送 ${result.dueCount} 笔账单到期提醒通知"
                else -> "发现 ${result.dueCount} 笔到期账单，请确认系统通知权限已开启"
            }
            _messages.tryEmit(msg)
        }
    }

    fun setCaptureEnabled(enabled: Boolean) {
        viewModelScope.launch { capturePreferences.setCaptureEnabled(enabled) }
    }

    fun setCaptureAutoPostEnabled(enabled: Boolean) {
        viewModelScope.launch { capturePreferences.setAutoPostEnabled(enabled) }
    }

    fun setCaptureRecordRawEvents(enabled: Boolean) {
        viewModelScope.launch { capturePreferences.setRecordRawEvents(enabled) }
    }

    fun setCaptureRecordTraces(enabled: Boolean) {
        viewModelScope.launch { capturePreferences.setRecordTraces(enabled) }
    }

    fun setCaptureLocalBannerEnabled(enabled: Boolean) {
        viewModelScope.launch { capturePreferences.setLocalBannerEnabled(enabled) }
    }

    fun setDefaultCaptureAccountId(accountId: String?) {
        viewModelScope.launch { capturePreferences.setDefaultCaptureAccountId(accountId) }
    }

    fun setCaptureAccessibilityEnabled(enabled: Boolean) {
        viewModelScope.launch { capturePreferences.setAccessibilityCaptureEnabled(enabled) }
    }

    fun setCaptureSmsEnabled(enabled: Boolean) {
        viewModelScope.launch { capturePreferences.setSmsCaptureEnabled(enabled) }
    }

    fun setCaptureFloatingCardEnabled(enabled: Boolean) {
        viewModelScope.launch { capturePreferences.setFloatingCardEnabled(enabled) }
    }

    fun setCaptureFloatingCardAutoConfirmSeconds(seconds: Int) {
        viewModelScope.launch { capturePreferences.setFloatingCardAutoConfirmSeconds(seconds) }
    }

    fun updatePendingDraft(
        pendingId: Long,
        type: TransactionType? = null,
        amountMinor: Long? = null,
        counterparty: String? = null,
        note: String? = null,
        suggestedCategoryId: String? = null,
        suggestedAccountId: String? = null,
        onDone: (PendingTransactionEntity) -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            runCatching {
                captureRepository.updatePendingDraft(
                    pendingId = pendingId,
                    type = type,
                    amountMinor = amountMinor,
                    counterparty = counterparty,
                    note = note,
                    suggestedCategoryId = suggestedCategoryId,
                    suggestedAccountId = suggestedAccountId,
                )
            }.onSuccess(onDone)
                .onFailure { onError(it.message ?: "更新待确认记录失败") }
        }
    }

    fun confirmPending(
        pendingId: Long,
        accountId: String? = null,
        categoryId: String? = null,
        counterparty: String? = null,
        note: String? = null,
        amountMinor: Long? = null,
        dateOverride: String? = null,
        budgetExcluded: Boolean = false,
        aaShares: Int = 0,
        allowNegative: Boolean = true,
        onDone: (String) -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                captureRepository.confirmPending(
                    pendingId = pendingId,
                    accountId = accountId,
                    categoryId = categoryId,
                    counterparty = counterparty,
                    note = note,
                    amountMinor = amountMinor,
                    dateOverride = dateOverride,
                    budgetExcluded = budgetExcluded,
                    aaShares = aaShares,
                    allowNegative = allowNegative,
                    expectedEpoch = epoch,
                    operationId = UUID.randomUUID().toString(),
                )
            }.onSuccess { txId ->
                _messages.tryEmit("已确认入账")
                onDone(txId)
            }.onFailure { onError(it.message ?: "确认入账失败") }
        }
    }

    fun batchConfirmPending(
        defaultAccountId: String? = null,
        allowNegative: Boolean = true,
        onDone: (BatchConfirmResult) -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                captureRepository.batchConfirmPending(
                    expectedEpoch = epoch,
                    operationId = UUID.randomUUID().toString(),
                    defaultAccountId = defaultAccountId ?: captureState.value.settings.defaultCaptureAccountId,
                    allowNegative = allowNegative,
                )
            }.onSuccess { res ->
                _messages.tryEmit("已确认 ${res.confirmedCount} 笔待处理记账")
                onDone(res)
            }.onFailure { onError(it.message ?: "批量确认失败") }
        }
    }

    fun pairRefundPending(
        pendingId: Long,
        originalExpenseTxId: String,
        accountId: String? = null,
        note: String? = null,
        onDone: (String) -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                captureRepository.pairRefundPending(
                    pendingId = pendingId,
                    originalExpenseTxId = originalExpenseTxId,
                    accountId = accountId,
                    note = note,
                    expectedEpoch = epoch,
                    operationId = UUID.randomUUID().toString(),
                )
            }.onSuccess { txId ->
                _messages.tryEmit("已配对退款并释放原支出预算")
                onDone(txId)
            }.onFailure { onError(it.message ?: "配对退款失败") }
        }
    }

    fun confirmRefundAsStandaloneIncome(
        pendingId: Long,
        accountId: String? = null,
        note: String? = null,
        onDone: (String) -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                captureRepository.confirmRefundAsStandaloneIncome(
                    pendingId = pendingId,
                    accountId = accountId,
                    note = note,
                    expectedEpoch = epoch,
                    operationId = UUID.randomUUID().toString(),
                )
            }.onSuccess { txId ->
                _messages.tryEmit("已记为退款收入")
                onDone(txId)
            }.onFailure { onError(it.message ?: "入账失败") }
        }
    }

    fun discardPending(
        pendingId: Long,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            runCatching { captureRepository.discardPending(pendingId) }
                .onSuccess {
                    _messages.tryEmit("已忽略该条捕获记录")
                    onDone()
                }
                .onFailure { onError(it.message ?: "忽略失败") }
        }
    }

    fun undoAutoCaptured(
        pendingId: Long,
        allowNegative: Boolean = true,
        onDone: () -> Unit = {},
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            val epoch = uiState.value.currentEpoch
            runCatching {
                captureRepository.undoAutoCaptured(
                    pendingId = pendingId,
                    expectedEpoch = epoch,
                    operationId = UUID.randomUUID().toString(),
                    allowNegative = allowNegative,
                )
            }.onSuccess {
                _messages.tryEmit("已撤销自动入账并删除流水")
                onDone()
            }.onFailure { onError(it.message ?: "撤销失败") }
        }
    }

    fun findRefundCandidates(
        pendingId: Long,
        onReady: (List<TransactionEntity>) -> Unit,
        onError: (String) -> Unit = { _messages.tryEmit(it) },
    ) {
        viewModelScope.launch {
            runCatching { captureRepository.findRefundCandidates(pendingId) }
                .onSuccess(onReady)
                .onFailure { onError(it.message ?: "查询退款候选失败") }
        }
    }

    fun deleteMerchantRule(ruleId: Long) {
        viewModelScope.launch {
            runCatching { captureRepository.deleteMerchantRule(ruleId) }
                .onFailure { _messages.tryEmit(it.message ?: "删除规则失败") }
        }
    }

    fun clearCapturedEvents() {
        viewModelScope.launch {
            runCatching { captureRepository.clearCapturedEvents() }
                .onSuccess { _messages.tryEmit("已清空原始捕获日志") }
                .onFailure { _messages.tryEmit(it.message ?: "清空日志失败") }
        }
    }

    fun clearCaptureTraces() {
        viewModelScope.launch {
            runCatching { captureRepository.clearCaptureTraces() }
                .onSuccess { _messages.tryEmit("已清空捕获溯源日志") }
                .onFailure { _messages.tryEmit(it.message ?: "清空溯源失败") }
        }
    }

    class Factory(
        private val ledgerRepository: LedgerRepository,
        private val planningRepository: PlanningRepository,
        private val backupRepository: BackupRepository,
        private val importRepository: ImportRepository,
        private val captureRepository: CaptureRepository,
        private val capturePreferences: CapturePreferences,
        private val themePreferences: ThemePreferences,
        private val reminderPreferences: ReminderPreferences? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return YuliangViewModel(
                ledgerRepository = ledgerRepository,
                planningRepository = planningRepository,
                backupRepository = backupRepository,
                importRepository = importRepository,
                captureRepository = captureRepository,
                capturePreferences = capturePreferences,
                themePreferences = themePreferences,
                reminderPreferences = reminderPreferences,
            ) as T
        }
    }
}
