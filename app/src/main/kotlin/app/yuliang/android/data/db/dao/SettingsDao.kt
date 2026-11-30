package app.yuliang.android.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.yuliang.android.data.db.entity.CommandReceiptEntity
import app.yuliang.android.data.db.entity.LedgerSettingsEntity
import app.yuliang.android.data.db.entity.LocalMetaEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SettingsDao {
    @Query("SELECT * FROM ledger_settings WHERE id = 'settings' LIMIT 1")
    fun observeSettings(): Flow<LedgerSettingsEntity?>

    @Query("SELECT * FROM ledger_settings WHERE id = 'settings' LIMIT 1")
    suspend fun getSettings(): LedgerSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: LedgerSettingsEntity)

    @Query("SELECT * FROM local_meta WHERE id = 'local' LIMIT 1")
    fun observeLocalMeta(): Flow<LocalMetaEntity?>

    @Query("SELECT * FROM local_meta WHERE id = 'local' LIMIT 1")
    suspend fun getLocalMeta(): LocalMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLocalMeta(meta: LocalMetaEntity)

    @Query("SELECT * FROM command_receipts WHERE operation_id = :operationId LIMIT 1")
    suspend fun getReceipt(operationId: String): CommandReceiptEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReceipt(receipt: CommandReceiptEntity)

    @Query("SELECT * FROM command_receipts ORDER BY committed_at ASC")
    suspend fun getAllReceipts(): List<CommandReceiptEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReceipts(receipts: List<CommandReceiptEntity>)

    @Query("DELETE FROM command_receipts")
    suspend fun deleteAllReceipts()
}
