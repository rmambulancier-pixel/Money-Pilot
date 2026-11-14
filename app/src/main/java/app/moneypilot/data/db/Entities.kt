package app.moneypilot.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType

@Entity(tableName = "wallets")
data class WalletEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: WalletType,
    /** Solde au moment de la création du portefeuille dans l'app (centimes, peut être négatif). */
    @ColumnInfo(name = "initial_balance_cents") val initialBalanceCents: Long,
    val archived: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: CategoryKind,
    val archived: Boolean = false,
)

/**
 * Une ligne = un mouvement sur UN portefeuille.
 * amountCents est signé : positif = entrée d'argent, négatif = sortie.
 * - INCOME  : amount > 0, categoryId de type INCOME
 * - EXPENSE : amount < 0, categoryId de type EXPENSE
 * - TRANSFER: deux lignes (−x et +x) partageant transferGroupId, categoryId null
 * Le solde d'un portefeuille est donc simplement initial + SUM(amount_cents).
 */
@Entity(
    tableName = "transactions",
    indices = [
        Index("wallet_id"),
        Index("date_epoch_day"),
        Index("transfer_group_id"),
        Index("recurring_rule_id"),
        Index("deleted_at"),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "wallet_id") val walletId: Long,
    @ColumnInfo(name = "amount_cents") val amountCents: Long,
    val kind: TxKind,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    val label: String,
    val note: String = "",
    /** Date de l'opération en jours depuis le 01/01/1970 (LocalDate.toEpochDay()). */
    @ColumnInfo(name = "date_epoch_day") val dateEpochDay: Long,
    @ColumnInfo(name = "transfer_group_id") val transferGroupId: String? = null,
    /** Renseigné quand l'opération règle une échéance récurrente. */
    @ColumnInfo(name = "recurring_rule_id") val recurringRuleId: Long? = null,
    /** Corbeille : null = active. */
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "budgets",
    indices = [Index(value = ["category_id"], unique = true)],
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(name = "monthly_limit_cents") val monthlyLimitCents: Long,
)

/**
 * Échéance récurrente mensuelle (loyer, abonnement, crédit, salaire...).
 * Elle ne crée JAMAIS d'opération toute seule : elle produit des prévisions,
 * et l'utilisateur confirme le paiement, ce qui crée une vraie opération liée.
 */
@Entity(tableName = "recurring_rules")
data class RecurringRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val label: String,
    /** INCOME ou EXPENSE uniquement. */
    val kind: TxKind,
    /** Montant positif ; le signe vient de kind. */
    @ColumnInfo(name = "amount_cents") val amountCents: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "wallet_id") val walletId: Long,
    /** 1 à 31 ; ramené au dernier jour pour les mois courts. */
    @ColumnInfo(name = "day_of_month") val dayOfMonth: Int,
    @ColumnInfo(name = "start_epoch_day") val startEpochDay: Long,
    /** Fin d'un crédit par exemple ; null = sans fin. */
    @ColumnInfo(name = "end_epoch_day") val endEpochDay: Long? = null,
    val active: Boolean = true,
)
