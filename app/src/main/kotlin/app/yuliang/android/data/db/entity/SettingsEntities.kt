package app.yuliang.android.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.yuliang.core.DomainInfo
import app.yuliang.core.calendar.LedgerDate
import app.yuliang.core.model.BudgetMode

@Entity(tableName = "ledger_settings")
data class LedgerSettingsEntity(
    @PrimaryKey
    val id: String = SINGLETON_ID,
    val currency: String = DomainInfo.CURRENCY_CNY,
    @ColumnInfo(name = "time_zone")
    val timeZone: String = LedgerDate.DEFAULT_TIME_ZONE,
    @ColumnInfo(name = "accounting_cycle_start_day")
    val accountingCycleStartDay: Int = 1,
    @ColumnInfo(name = "budget_mode")
    val budgetMode: BudgetMode = BudgetMode.MONTHLY,
    @ColumnInfo(name = "monthly_budget_minor")
    val monthlyBudgetMinor: Long = 0L,
    @ColumnInfo(name = "daily_budget_minor")
    val dailyBudgetMinor: Long = 0L,
    @ColumnInfo(name = "default_forecast_days")
    val defaultForecastDays: Int = 30,
    @ColumnInfo(name = "last_exported_at")
    val lastExportedAt: Long? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val SINGLETON_ID = "settings"
    }
}

@Entity(tableName = "local_meta")
data class LocalMetaEntity(
    @PrimaryKey
    val id: String = SINGLETON_ID,
    val epoch: String,
    @ColumnInfo(name = "change_version")
    val changeVersion: Long = 0L,
    @ColumnInfo(name = "last_migrated_from_v2_at")
    val lastMigratedFromV2At: Long? = null,
) {
    companion object {
        const val SINGLETON_ID = "local"
    }
}

@Entity(
    tableName = "command_receipts",
    indices = [Index(value = ["committed_at"])],
)
data class CommandReceiptEntity(
    @PrimaryKey
    @ColumnInfo(name = "operation_id")
    val operationId: String,
    @ColumnInfo(name = "command_type")
    val commandType: String,
    @ColumnInfo(name = "payload_key")
    val payloadKey: String,
    @ColumnInfo(name = "result_refs_json")
    val resultRefsJson: String,
    @ColumnInfo(name = "committed_at")
    val committedAt: Long,
)
