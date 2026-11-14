package app.moneypilot.data

import androidx.room.withTransaction
import app.moneypilot.data.backup.BackupContent
import app.moneypilot.data.backup.BackupCrypto
import app.moneypilot.data.backup.BackupFile
import app.moneypilot.data.backup.BackupMapper
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.TxKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID

/**
 * Point d'entrée unique pour toutes les écritures.
 * Les règles de signe et de cohérence sont appliquées ICI, pas dans l'interface.
 */
class Repository(private val db: AppDatabase) {

    val wallets = db.wallets().observeAll()
    val categories = db.categories().observeAll()
    val transactions = db.transactions().observeActive()
    val deletedTransactions = db.transactions().observeDeleted()
    val budgets = db.budgets().observeAll()
    val rules = db.rules().observeAll()

    fun close() = db.close()

    // ---------- Opérations (revenus / dépenses) ----------

    /**
     * Crée ou modifie un revenu ou une dépense.
     * [amountCents] est toujours POSITIF en entrée ; le signe est appliqué selon [kind].
     */
    suspend fun saveIncomeOrExpense(
        id: Long?,
        kind: TxKind,
        walletId: Long,
        amountCents: Long,
        categoryId: Long?,
        label: String,
        note: String,
        date: LocalDate,
        recurringRuleId: Long? = null,
    ) {
        require(kind != TxKind.TRANSFER) { "Utiliser saveTransfer pour un virement" }
        require(amountCents > 0) { "Montant strictement positif attendu" }
        val signed = if (kind == TxKind.EXPENSE) -amountCents else amountCents
        val now = System.currentTimeMillis()
        if (id == null) {
            db.transactions().insert(
                TransactionEntity(
                    walletId = walletId, amountCents = signed, kind = kind, categoryId = categoryId,
                    label = label.trim(), note = note.trim(), dateEpochDay = date.toEpochDay(),
                    recurringRuleId = recurringRuleId, createdAt = now, updatedAt = now,
                )
            )
        } else {
            val old = db.transactions().getById(id) ?: return
            db.transactions().update(
                old.copy(
                    walletId = walletId, amountCents = signed, kind = kind, categoryId = categoryId,
                    label = label.trim(), note = note.trim(), dateEpochDay = date.toEpochDay(), updatedAt = now,
                )
            )
        }
    }

    /**
     * Virement interne en partie double : deux lignes liées, écrites dans UNE transaction SQL.
     * Si [groupId] est fourni, l'ancien virement est remplacé.
     */
    suspend fun saveTransfer(
        groupId: String?,
        fromWalletId: Long,
        toWalletId: Long,
        amountCents: Long,
        label: String,
        date: LocalDate,
    ) {
        require(amountCents > 0) { "Montant strictement positif attendu" }
        require(fromWalletId != toWalletId) { "Portefeuilles source et destination identiques" }
        val now = System.currentTimeMillis()
        val text = label.trim().ifEmpty { "Virement interne" }
        db.withTransaction {
            val gid = groupId ?: UUID.randomUUID().toString()
            val existing = if (groupId != null) db.transactions().getByTransferGroup(groupId) else emptyList()
            val debit = existing.firstOrNull { it.amountCents < 0 }
            val credit = existing.firstOrNull { it.amountCents > 0 }
            val newDebit = TransactionEntity(
                id = debit?.id ?: 0, walletId = fromWalletId, amountCents = -amountCents, kind = TxKind.TRANSFER,
                categoryId = null, label = text, dateEpochDay = date.toEpochDay(), transferGroupId = gid,
                createdAt = debit?.createdAt ?: now, updatedAt = now,
            )
            val newCredit = newDebit.copy(id = credit?.id ?: 0, walletId = toWalletId, amountCents = amountCents,
                createdAt = credit?.createdAt ?: now)
            if (debit == null) db.transactions().insert(newDebit) else db.transactions().update(newDebit)
            if (credit == null) db.transactions().insert(newCredit) else db.transactions().update(newCredit)
        }
    }

    suspend fun getTransaction(id: Long) = db.transactions().getById(id)
    suspend fun getTransferLegs(groupId: String) = db.transactions().getByTransferGroup(groupId)

    /** Corbeille. Un virement part toujours avec ses deux jambes. */
    suspend fun moveToTrash(tx: TransactionEntity) = db.withTransaction {
        db.transactions().softDelete(idsOfGroup(tx), System.currentTimeMillis())
    }

    suspend fun restoreFromTrash(tx: TransactionEntity) = db.withTransaction {
        db.transactions().restore(idsOfGroup(tx), System.currentTimeMillis())
    }

    suspend fun purgeFromTrash(tx: TransactionEntity) = db.withTransaction {
        db.transactions().purge(idsOfGroup(tx))
    }

    suspend fun emptyTrash() = db.transactions().purgeAllDeleted()

    private suspend fun idsOfGroup(tx: TransactionEntity): List<Long> =
        tx.transferGroupId?.let { g -> db.transactions().getByTransferGroup(g).map { it.id } } ?: listOf(tx.id)

    // ---------- Portefeuilles ----------

    suspend fun saveWallet(w: WalletEntity) {
        if (w.id == 0L) db.wallets().insert(w) else db.wallets().update(w)
    }

    suspend fun walletHasTransactions(id: Long) = db.transactions().countForWallet(id) > 0

    // ---------- Catégories ----------

    suspend fun saveCategory(c: CategoryEntity) {
        if (c.id == 0L) db.categories().insert(c) else db.categories().update(c)
    }

    // ---------- Budgets ----------

    suspend fun setBudget(categoryId: Long, limitCents: Long?) = db.withTransaction {
        if (limitCents == null || limitCents <= 0) {
            db.budgets().deleteForCategory(categoryId)
        } else {
            val existing = db.budgets().getForCategory(categoryId)
            db.budgets().upsert(BudgetEntity(id = existing?.id ?: 0, categoryId = categoryId, monthlyLimitCents = limitCents))
        }
    }

    // ---------- Échéances ----------

    suspend fun saveRule(r: RecurringRuleEntity) {
        require(r.kind != TxKind.TRANSFER)
        require(r.amountCents > 0)
        if (r.id == 0L) db.rules().insert(r) else db.rules().update(r)
    }

    /** Les opérations déjà passées sont conservées, simplement détachées de la règle. */
    suspend fun deleteRule(id: Long) = db.withTransaction {
        db.transactions().detachRule(id)
        db.rules().delete(id)
    }

    /** Confirme le paiement d'une échéance : crée une vraie opération liée à la règle. */
    suspend fun markRulePaid(rule: RecurringRuleEntity, amountCents: Long, date: LocalDate, walletId: Long) =
        saveIncomeOrExpense(
            id = null, kind = rule.kind, walletId = walletId, amountCents = amountCents,
            categoryId = rule.categoryId, label = rule.label, note = "Échéance", date = date,
            recurringRuleId = rule.id,
        )

    // ---------- Sauvegarde ----------

    suspend fun exportBackup(password: CharArray, appVersion: String): ByteArray = withContext(Dispatchers.Default) {
        val content = db.withTransaction {
            BackupContent(
                db.wallets().getAll(), db.categories().getAll(), db.transactions().getAll(),
                db.budgets().getAll(), db.rules().getAll(),
            )
        }
        val json = BackupFile.json.encodeToString(BackupFile.serializer(),
            BackupMapper.toFile(content, appVersion, System.currentTimeMillis()))
        BackupCrypto.encrypt(json.toByteArray(Charsets.UTF_8), password)
    }

    /** Déchiffre et valide, sans rien écrire. Sert à afficher un aperçu avant confirmation. */
    suspend fun readBackup(data: ByteArray, password: CharArray): BackupContent = withContext(Dispatchers.Default) {
        val plain = BackupCrypto.decrypt(data, password)
        val file = try {
            BackupFile.json.decodeFromString(BackupFile.serializer(), plain.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            throw BackupCrypto.InvalidBackupException("Contenu de sauvegarde illisible.")
        }
        BackupMapper.toContent(file)
    }

    /** Remplace TOUTES les données par celles de la sauvegarde, de façon atomique. */
    suspend fun replaceAll(c: BackupContent) = db.withTransaction {
        db.transactions().deleteAll()
        db.budgets().deleteAll()
        db.rules().deleteAll()
        db.categories().deleteAll()
        db.wallets().deleteAll()
        db.wallets().insertAll(c.wallets)
        db.categories().insertAll(c.categories)
        db.rules().insertAll(c.rules)
        db.budgets().insertAll(c.budgets)
        db.transactions().insertAll(c.transactions)
    }
}
