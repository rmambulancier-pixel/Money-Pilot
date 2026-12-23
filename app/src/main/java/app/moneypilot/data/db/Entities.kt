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
    /** Dépense de besoin (logement, énergie, santé...) par opposition aux envies. */
    @ColumnInfo(defaultValue = "0") val essential: Boolean = false,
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
        // Empêche physiquement d'importer deux fois la même ligne bancaire sur un portefeuille.
        Index(value = ["wallet_id", "external_id"], unique = true),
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
    /** Identifiant stable de la ligne d'origine (FITID OFX, référence bancaire...). Null = saisie manuelle. */
    @ColumnInfo(name = "external_id") val externalId: String? = null,
    /** OFX, CSV, BANK ou null (saisie manuelle). */
    @ColumnInfo(name = "import_source") val importSource: String? = null,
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

/** Objectif d'épargne. Progression = solde du portefeuille lié, ou montant mis de côté à la main. */
@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "target_cents") val targetCents: Long,
    @ColumnInfo(name = "wallet_id") val walletId: Long? = null,
    @ColumnInfo(name = "saved_cents") val savedCents: Long = 0,
    @ColumnInfo(name = "deadline_epoch_day") val deadlineEpochDay: Long? = null,
    val archived: Boolean = false,
)

/**
 * Dépense à prévoir : une date connue, une seule fois ou chaque année (Noël, anniversaire, rentrée, vétérinaire, assurance
 * payée à l'année). Elle ne crée jamais d'opération : elle prépare la date (voir domain/APrevoir).
 */
@Entity(tableName = "planned_expenses")
data class PlannedExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "amount_cents") val amountCents: Long,
    /** Jour où l'argent doit être là. */
    @ColumnInfo(name = "date_epoch_day") val dateEpochDay: Long,
    val yearly: Boolean = true,
    /** Déjà payé pour cette date (cadeaux achetés à l'avance). */
    @ColumnInfo(name = "paid_cents") val paidCents: Long = 0,
    /** Marchand de la facture d'origine : son prochain passage règle la dépense tout seul. */
    val merchant: String? = null,
    /** Montant de la fois précédente. */
    @ColumnInfo(name = "last_cents") val lastCents: Long? = null,
)

/** Paiement à faire, lu dans Coffre en lecture seule : la liste est remplacée en entier à chaque lecture réussie. */
@Entity(tableName = "coffre_payments")
data class CoffrePaymentEntity(
    /** Clé stable donnée par Coffre. */
    @PrimaryKey val cle: String,
    val label: String,
    @ColumnInfo(name = "date_epoch_day") val dateEpochDay: Long,
    /** Null : montant inconnu de Coffre, jamais deviné. */
    @ColumnInfo(name = "amount_cents") val amountCents: Long? = null,
)

/** Règle apprise : un libellé contenant [pattern] va dans [categoryId]. */
@Entity(tableName = "category_rules", indices = [Index(value = ["pattern"], unique = true)])
data class CategoryRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pattern: String,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = System.currentTimeMillis(),
)

/** Compte bancaire relié via Enable Banking, associé à un portefeuille local. */
@Entity(tableName = "bank_links", indices = [Index(value = ["account_uid"], unique = true)])
data class BankLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "account_uid") val accountUid: String,
    @ColumnInfo(name = "wallet_id") val walletId: Long,
    @ColumnInfo(name = "bank_name") val bankName: String,
    @ColumnInfo(name = "account_label") val accountLabel: String,
    @ColumnInfo(name = "iban_masked") val ibanMasked: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "valid_until_millis") val validUntilMillis: Long,
    @ColumnInfo(name = "last_sync_millis") val lastSyncMillis: Long? = null,
    @ColumnInfo(name = "last_bank_balance_cents") val lastBankBalanceCents: Long? = null,
)

/**
 * Paiement lu dans une notification Revolut (sur le téléphone). Ce n'est pas une opération :
 * il compte seulement dans le « sûr à dépenser » tant que la banque ne l'a pas transmis.
 * parsed = false : notification non comprise, gardée pour pouvoir améliorer l'analyse (texte visible dans l'app).
 */
@Entity(tableName = "live_ops", indices = [Index("posted_at")])
data class LiveOpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "posted_at") val postedAt: Long,
    @ColumnInfo(name = "amount_cents") val amountCents: Long,
    val label: String,
    /** Texte de la notification, tronqué. */
    val raw: String,
    val parsed: Boolean,
)

/**
 * Journal des transmissions à Étal (preuves bancaires, contrat version 2). Une ligne par événement, jamais modifiée ni
 * effacée : [seq] croissant, [type] nouveau, correction ou retrait, [json] le mouvement transmis (null pour un retrait).
 */
@Entity(tableName = "etal_journal", indices = [Index("mouvement_id")])
data class EtalJournalEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "mouvement_id") val mouvementId: Long,
    val type: String,
    val remplace: Long? = null,
    val json: String? = null,
    val raison: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
)
