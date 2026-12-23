package app.moneypilot.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface WalletDao {
    @Query("SELECT * FROM wallets ORDER BY archived, id")
    fun observeAll(): Flow<List<WalletEntity>>

    @Query("SELECT * FROM wallets")
    suspend fun getAll(): List<WalletEntity>

    @Insert
    suspend fun insert(w: WalletEntity): Long

    @Update
    suspend fun update(w: WalletEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(list: List<WalletEntity>)

    @Query("DELETE FROM wallets WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM wallets")
    suspend fun deleteAll()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY kind, archived, name COLLATE NOCASE")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories")
    suspend fun getAll(): List<CategoryEntity>

    @Insert
    suspend fun insert(c: CategoryEntity): Long

    @Update
    suspend fun update(c: CategoryEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(list: List<CategoryEntity>)

    @Query("DELETE FROM categories")
    suspend fun deleteAll()
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions WHERE deleted_at IS NULL ORDER BY date_epoch_day DESC, id DESC")
    fun observeActive(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE deleted_at IS NOT NULL ORDER BY deleted_at DESC")
    fun observeDeleted(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions")
    suspend fun getAll(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE transfer_group_id = :groupId")
    suspend fun getByTransferGroup(groupId: String): List<TransactionEntity>

    @Insert
    suspend fun insert(t: TransactionEntity): Long

    @Update
    suspend fun update(t: TransactionEntity)

    @Query("UPDATE transactions SET deleted_at = :at, updated_at = :at WHERE id IN (:ids)")
    suspend fun softDelete(ids: List<Long>, at: Long)

    @Query("UPDATE transactions SET deleted_at = NULL, updated_at = :at WHERE id IN (:ids)")
    suspend fun restore(ids: List<Long>, at: Long)

    @Query("DELETE FROM transactions WHERE id IN (:ids) AND deleted_at IS NOT NULL")
    suspend fun purge(ids: List<Long>)

    @Query("DELETE FROM transactions WHERE deleted_at IS NOT NULL")
    suspend fun purgeAllDeleted()

    @Query("UPDATE transactions SET wallet_id = :to WHERE id IN (:ids)")
    suspend fun moveToWallet(ids: List<Long>, to: Long)

    @Query("DELETE FROM transactions WHERE id IN (:ids)")
    suspend fun hardDelete(ids: List<Long>)

    @Query("UPDATE transactions SET recurring_rule_id = NULL WHERE recurring_rule_id = :ruleId")
    suspend fun detachRule(ruleId: Long)

    /** Empreinte de la table : nombre de lignes et dernière modification. */
    @Query("SELECT COUNT(*) || ':' || IFNULL(MAX(updated_at), 0) || ':' || IFNULL(MAX(created_at), 0) FROM transactions")
    suspend fun signature(): String

    @Query("SELECT COUNT(*) FROM transactions WHERE wallet_id = :walletId")
    suspend fun countForWallet(walletId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(list: List<TransactionEntity>)

    /** Import : une ligne déjà présente (même portefeuille + external_id) est ignorée, pas dupliquée. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(list: List<TransactionEntity>): List<Long>

    @Query("SELECT external_id FROM transactions WHERE wallet_id = :walletId AND external_id IS NOT NULL")
    suspend fun externalIds(walletId: Long): List<String>

    @Query("SELECT * FROM transactions WHERE wallet_id = :walletId AND deleted_at IS NULL")
    suspend fun activeForWallet(walletId: Long): List<TransactionEntity>

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets")
    suspend fun getAll(): List<BudgetEntity>

    @Upsert
    suspend fun upsert(b: BudgetEntity)

    @Query("DELETE FROM budgets WHERE category_id = :categoryId")
    suspend fun deleteForCategory(categoryId: Long)

    @Query("SELECT * FROM budgets WHERE category_id = :categoryId")
    suspend fun getForCategory(categoryId: Long): BudgetEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(list: List<BudgetEntity>)

    @Query("DELETE FROM budgets")
    suspend fun deleteAll()
}

@Dao
interface RecurringRuleDao {
    @Query("SELECT * FROM recurring_rules ORDER BY active DESC, day_of_month")
    fun observeAll(): Flow<List<RecurringRuleEntity>>

    @Query("SELECT * FROM recurring_rules")
    suspend fun getAll(): List<RecurringRuleEntity>

    @Insert
    suspend fun insert(r: RecurringRuleEntity): Long

    @Update
    suspend fun update(r: RecurringRuleEntity)

    @Query("DELETE FROM recurring_rules WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(list: List<RecurringRuleEntity>)

    @Query("DELETE FROM recurring_rules")
    suspend fun deleteAll()
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals ORDER BY archived, id")
    fun observeAll(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM goals")
    suspend fun getAll(): List<GoalEntity>

    @Upsert
    suspend fun upsert(g: GoalEntity)

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(list: List<GoalEntity>)

    @Query("DELETE FROM goals")
    suspend fun deleteAll()
}

@Dao
interface PlannedExpenseDao {
    @Query("SELECT * FROM planned_expenses ORDER BY date_epoch_day, id")
    fun observeAll(): Flow<List<PlannedExpenseEntity>>

    @Query("SELECT * FROM planned_expenses ORDER BY date_epoch_day, id")
    suspend fun getAll(): List<PlannedExpenseEntity>

    @Upsert
    suspend fun upsert(e: PlannedExpenseEntity)

    @Query("DELETE FROM planned_expenses WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(list: List<PlannedExpenseEntity>)

    @Query("DELETE FROM planned_expenses")
    suspend fun deleteAll()
}

@Dao
interface CoffrePaymentDao {
    @Query("SELECT * FROM coffre_payments ORDER BY date_epoch_day, cle")
    fun observeAll(): Flow<List<CoffrePaymentEntity>>

    @Query("SELECT * FROM coffre_payments ORDER BY date_epoch_day, cle")
    suspend fun getAll(): List<CoffrePaymentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<CoffrePaymentEntity>)

    @Query("DELETE FROM coffre_payments")
    suspend fun deleteAll()
}

@Dao
interface CategoryRuleDao {
    @Query("SELECT * FROM category_rules")
    fun observeAll(): Flow<List<CategoryRuleEntity>>

    @Query("SELECT * FROM category_rules")
    suspend fun getAll(): List<CategoryRuleEntity>

    @Query("SELECT * FROM category_rules WHERE pattern = :pattern")
    suspend fun byPattern(pattern: String): CategoryRuleEntity?

    @Upsert
    suspend fun upsert(r: CategoryRuleEntity)

    @Query("DELETE FROM category_rules WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(list: List<CategoryRuleEntity>)

    @Query("DELETE FROM category_rules")
    suspend fun deleteAll()
}

@Dao
interface BankLinkDao {
    @Query("SELECT * FROM bank_links ORDER BY bank_name, account_label")
    fun observeAll(): Flow<List<BankLinkEntity>>

    @Query("SELECT * FROM bank_links")
    suspend fun getAll(): List<BankLinkEntity>

    @Upsert
    suspend fun upsert(l: BankLinkEntity)

    @Query("SELECT * FROM bank_links WHERE account_uid = :uid")
    suspend fun byUid(uid: String): BankLinkEntity?

    @Query("DELETE FROM bank_links WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM bank_links")
    suspend fun deleteAll()
}

@Dao
interface LiveOpDao {
    @Query("SELECT * FROM live_ops ORDER BY posted_at DESC LIMIT 60")
    fun observeRecent(): Flow<List<LiveOpEntity>>

    @Query("SELECT * FROM live_ops WHERE posted_at >= :since ORDER BY posted_at DESC")
    suspend fun since(since: Long): List<LiveOpEntity>

    @Insert
    suspend fun insert(op: LiveOpEntity): Long

    @Query("SELECT * FROM live_ops")
    suspend fun getAll(): List<LiveOpEntity>

    @Query("UPDATE live_ops SET amount_cents = :amount, label = :label, parsed = :parsed WHERE id = :id")
    suspend fun updateParse(id: Long, amount: Long, label: String, parsed: Boolean)

    @Query("DELETE FROM live_ops WHERE posted_at < :before")
    suspend fun deleteBefore(before: Long)

    @Query("DELETE FROM live_ops WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM live_ops")
    suspend fun deleteAll()
}

@Dao
interface EtalJournalDao {
    @Insert
    suspend fun insert(e: EtalJournalEntity): Long

    /** Dernier événement de chaque mouvement. */
    @Query("SELECT * FROM etal_journal WHERE seq IN (SELECT MAX(seq) FROM etal_journal GROUP BY mouvement_id)")
    suspend fun latest(): List<EtalJournalEntity>

    @Query("SELECT * FROM etal_journal WHERE seq > :apres ORDER BY seq LIMIT :limit")
    suspend fun after(apres: Long, limit: Int): List<EtalJournalEntity>

    @Query("SELECT COALESCE(MAX(seq), 0) FROM etal_journal")
    suspend fun lastSeq(): Long

    /** Date de création du premier événement : identifie le journal (null s'il est vide). */
    @Query("SELECT created_at FROM etal_journal ORDER BY seq LIMIT 1")
    suspend fun firstCreatedAt(): Long?
}
