package app.moneypilot.data.backup

import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.CategoryRuleEntity
import app.moneypilot.data.db.GoalEntity
import app.moneypilot.data.db.PlannedExpenseEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Format JSON de sauvegarde, découplé des entités Room :
 * une évolution du schéma de base ne casse pas la lecture des anciennes sauvegardes.
 * Les enums sont stockés en texte (noms stables).
 */
@Serializable
data class BackupFile(
    val format: Int = CURRENT_FORMAT,
    val appVersion: String,
    val createdAtMillis: Long,
    val wallets: List<BWallet>,
    val categories: List<BCategory>,
    val transactions: List<BTransaction>,
    val budgets: List<BBudget>,
    val rules: List<BRule>,
    val goals: List<BGoal> = emptyList(),
    val categoryRules: List<BCategoryRule> = emptyList(),
    /** Dépenses à prévoir (depuis la 0.24.0 ; absentes des sauvegardes plus anciennes, ignorées par les versions d'avant). */
    val planned: List<BPlanned> = emptyList(),
    /** Réglages utiles à la restauration (portefeuille d'épargne, ville de recherche…). */
    val settings: Map<String, String> = emptyMap(),
) {
    companion object {
        /** 1 = v0.2 ; 2 = v0.3 (objectifs, règles apprises, identifiants d'import). Les deux sont lisibles. */
        const val CURRENT_FORMAT = 2
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}

@Serializable data class BWallet(val id: Long, val name: String, val type: String, val initialBalanceCents: Long, val archived: Boolean, val createdAt: Long)
@Serializable data class BCategory(val id: Long, val name: String, val kind: String, val archived: Boolean, val essential: Boolean = false)
@Serializable data class BTransaction(
    val id: Long, val walletId: Long, val amountCents: Long, val kind: String, val categoryId: Long?,
    val label: String, val note: String, val dateEpochDay: Long, val transferGroupId: String?,
    val recurringRuleId: Long?, val deletedAt: Long?, val createdAt: Long, val updatedAt: Long,
    val externalId: String? = null, val importSource: String? = null,
)
@Serializable data class BGoal(val id: Long, val name: String, val targetCents: Long, val walletId: Long?, val savedCents: Long, val deadlineEpochDay: Long?, val archived: Boolean)
@Serializable data class BPlanned(
    val id: Long, val name: String, val amountCents: Long, val dateEpochDay: Long, val yearly: Boolean = true,
    val paidCents: Long = 0, val merchant: String? = null, val lastCents: Long? = null,
)
@Serializable data class BCategoryRule(val id: Long, val pattern: String, val categoryId: Long, val updatedAt: Long)
@Serializable data class BBudget(val id: Long, val categoryId: Long, val monthlyLimitCents: Long)
@Serializable data class BRule(
    val id: Long, val label: String, val kind: String, val amountCents: Long, val categoryId: Long?,
    val walletId: Long, val dayOfMonth: Int, val startEpochDay: Long, val endEpochDay: Long?, val active: Boolean,
)

data class BackupContent(
    val wallets: List<WalletEntity>,
    val categories: List<CategoryEntity>,
    val transactions: List<TransactionEntity>,
    val budgets: List<BudgetEntity>,
    val rules: List<RecurringRuleEntity>,
    val goals: List<GoalEntity> = emptyList(),
    val categoryRules: List<CategoryRuleEntity> = emptyList(),
    val planned: List<PlannedExpenseEntity> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
)

object BackupMapper {

    fun toFile(c: BackupContent, appVersion: String, now: Long): BackupFile = BackupFile(
        appVersion = appVersion,
        createdAtMillis = now,
        wallets = c.wallets.map { BWallet(it.id, it.name, it.type.name, it.initialBalanceCents, it.archived, it.createdAt) },
        categories = c.categories.map { BCategory(it.id, it.name, it.kind.name, it.archived, it.essential) },
        transactions = c.transactions.map {
            BTransaction(it.id, it.walletId, it.amountCents, it.kind.name, it.categoryId, it.label, it.note,
                it.dateEpochDay, it.transferGroupId, it.recurringRuleId, it.deletedAt, it.createdAt, it.updatedAt,
                it.externalId, it.importSource)
        },
        budgets = c.budgets.map { BBudget(it.id, it.categoryId, it.monthlyLimitCents) },
        rules = c.rules.map {
            BRule(it.id, it.label, it.kind.name, it.amountCents, it.categoryId, it.walletId, it.dayOfMonth,
                it.startEpochDay, it.endEpochDay, it.active)
        },
        goals = c.goals.map { BGoal(it.id, it.name, it.targetCents, it.walletId, it.savedCents, it.deadlineEpochDay, it.archived) },
        categoryRules = c.categoryRules.map { BCategoryRule(it.id, it.pattern, it.categoryId, it.updatedAt) },
        planned = c.planned.map { BPlanned(it.id, it.name, it.amountCents, it.dateEpochDay, it.yearly, it.paidCents, it.merchant, it.lastCents) },
        settings = c.settings,
    )

    /**
     * Convertit ET valide. Lève InvalidBackupException au moindre problème :
     * on ne touche jamais à la base tant que le fichier n'est pas entièrement cohérent.
     */
    fun toContent(f: BackupFile): BackupContent {
        fun fail(msg: String): Nothing = throw BackupCrypto.InvalidBackupException(msg)
        if (f.format > BackupFile.CURRENT_FORMAT) fail("Sauvegarde créée par une version plus récente de MoneyPilot.")

        val wallets = f.wallets.map {
            WalletEntity(it.id, it.name, enumOr<WalletType>(it.type) ?: fail("Type de portefeuille inconnu : ${it.type}"),
                it.initialBalanceCents, it.archived, it.createdAt)
        }
        val categories = f.categories.map {
            CategoryEntity(it.id, it.name, enumOr<CategoryKind>(it.kind) ?: fail("Type de catégorie inconnu : ${it.kind}"), it.archived, it.essential)
        }
        val transactions = f.transactions.map {
            TransactionEntity(it.id, it.walletId, it.amountCents, enumOr<TxKind>(it.kind) ?: fail("Type d'opération inconnu : ${it.kind}"),
                it.categoryId, it.label, it.note, it.dateEpochDay, it.transferGroupId, it.recurringRuleId,
                it.deletedAt, it.createdAt, it.updatedAt, it.externalId, it.importSource)
        }
        val budgets = f.budgets.map { BudgetEntity(it.id, it.categoryId, it.monthlyLimitCents) }
        val rules = f.rules.map {
            RecurringRuleEntity(it.id, it.label, enumOr<TxKind>(it.kind) ?: fail("Type d'échéance inconnu : ${it.kind}"),
                it.amountCents, it.categoryId, it.walletId, it.dayOfMonth, it.startEpochDay, it.endEpochDay, it.active)
        }

        // Intégrité référentielle
        val walletIds = wallets.map { it.id }.toSet()
        val catIds = categories.map { it.id }.toSet()
        val ruleIds = rules.map { it.id }.toSet()
        if (walletIds.size != wallets.size) fail("Identifiants de portefeuille en double.")
        if (transactions.map { it.id }.toSet().size != transactions.size) fail("Identifiants d'opération en double.")
        transactions.forEach { t ->
            if (t.walletId !in walletIds) fail("Opération ${t.id} liée à un portefeuille inexistant.")
            if (t.categoryId != null && t.categoryId !in catIds) fail("Opération ${t.id} liée à une catégorie inexistante.")
            if (t.recurringRuleId != null && t.recurringRuleId !in ruleIds) fail("Opération ${t.id} liée à une échéance inexistante.")
            when (t.kind) {
                TxKind.INCOME -> if (t.amountCents <= 0) fail("Revenu ${t.id} avec un montant non positif.")
                TxKind.EXPENSE -> if (t.amountCents >= 0) fail("Dépense ${t.id} avec un montant non négatif.")
                TxKind.TRANSFER -> if (t.transferGroupId == null) fail("Virement ${t.id} sans groupe.")
            }
        }
        budgets.forEach { if (it.categoryId !in catIds) fail("Budget lié à une catégorie inexistante.") }
        rules.forEach { if (it.walletId !in walletIds) fail("Échéance « ${it.label} » liée à un portefeuille inexistant.") }
        val broken = FinanceEngine.brokenTransferGroups(transactions)
        if (broken.isNotEmpty()) fail("Virements incohérents dans la sauvegarde (${broken.size}).")
        transactions.filter { it.externalId != null }.groupBy { it.walletId to it.externalId }.values
            .firstOrNull { it.size > 1 }?.let { fail("Opération importée en double dans la sauvegarde.") }

        val goals = f.goals.map { GoalEntity(it.id, it.name, it.targetCents, it.walletId, it.savedCents, it.deadlineEpochDay, it.archived) }
        goals.forEach { g -> if (g.walletId != null && g.walletId !in walletIds) fail("Objectif « ${g.name} » lié à un portefeuille inexistant.") }
        val catRules = f.categoryRules.map { CategoryRuleEntity(it.id, it.pattern, it.categoryId, it.updatedAt) }
            .filter { it.categoryId in catIds }

        val planned = f.planned.map { PlannedExpenseEntity(it.id, it.name, it.amountCents, it.dateEpochDay, it.yearly, it.paidCents, it.merchant, it.lastCents) }
        planned.forEach { if (it.amountCents <= 0 || it.paidCents < 0) fail("Dépense à prévoir « ${it.name} » avec un montant invalide.") }
        if (planned.map { it.id }.toSet().size != planned.size) fail("Identifiants de dépense à prévoir en double.")

        return BackupContent(wallets, categories, transactions, budgets, rules, goals, catRules, planned, f.settings)
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String): E? =
        enumValues<E>().firstOrNull { it.name == name }
}
