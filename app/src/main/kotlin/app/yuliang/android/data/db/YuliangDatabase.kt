package app.yuliang.android.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import app.yuliang.android.data.db.dao.CaptureDao
import app.yuliang.android.data.db.dao.LedgerDao
import app.yuliang.android.data.db.dao.PlanningDao
import app.yuliang.android.data.db.dao.SettingsDao
import app.yuliang.android.data.db.entity.AccountEntity
import app.yuliang.android.data.db.entity.BudgetEntity
import app.yuliang.android.data.db.entity.CaptureTraceEntity
import app.yuliang.android.data.db.entity.CapturedEventEntity
import app.yuliang.android.data.db.entity.CategoryEntity
import app.yuliang.android.data.db.entity.CommandReceiptEntity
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

@Database(
    entities = [
        LedgerSettingsEntity::class,
        LocalMetaEntity::class,
        CommandReceiptEntity::class,
        AccountEntity::class,
        CategoryEntity::class,
        IncomeSourceEntity::class,
        TransactionEntity::class,
        PlanEntity::class,
        OccurrenceEntity::class,
        BudgetEntity::class,
        GoalEntity::class,
        ReservationEntity::class,
        ReservationEntryEntity::class,
        PendingTransactionEntity::class,
        CapturedEventEntity::class,
        CaptureTraceEntity::class,
        MerchantRuleEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class YuliangDatabase : RoomDatabase() {
    abstract fun settingsDao(): SettingsDao
    abstract fun ledgerDao(): LedgerDao
    abstract fun planningDao(): PlanningDao
    abstract fun captureDao(): CaptureDao

    companion object {
        private const val DB_NAME = "yuliang_ledger.db"

        private val FOREIGN_KEY_CALLBACK = object : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.setForeignKeyConstraintsEnabled(true)
            }
        }

        fun create(context: Context): YuliangDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                YuliangDatabase::class.java,
                DB_NAME,
            )
                .addCallback(FOREIGN_KEY_CALLBACK)
                .build()

        fun createInMemory(context: Context): YuliangDatabase =
            Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                YuliangDatabase::class.java,
            )
                .allowMainThreadQueries()
                .addCallback(FOREIGN_KEY_CALLBACK)
                .build()
    }
}
