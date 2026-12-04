package app.moneypilot.domain

import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth

/**
 * Moteur financier déterministe. Fonctions pures, sans Android, sans base de données :
 * toutes testées par JUnit. C'est la SEULE source des chiffres affichés
 * (et, plus tard, des réponses de l'assistant IA).
 *
 * Les listes d'opérations reçues doivent être les opérations actives (hors corbeille) ;
 * par sécurité, chaque fonction ignore quand même les lignes supprimées.
 */
object FinanceEngine {

    data class MonthSummary(
        val incomeCents: Long,
        val expenseCents: Long,
    ) {
        /** Revenus − dépenses réels du mois. */
        val netCents: Long get() = incomeCents - expenseCents
    }

    data class BudgetStatus(
        val categoryId: Long,
        val limitCents: Long,
        val spentCents: Long,
    ) {
        val remainingCents: Long get() = limitCents - spentCents
        val ratio: Float get() = if (limitCents <= 0) 0f else spentCents.toFloat() / limitCents.toFloat()
        val exceeded: Boolean get() = spentCents > limitCents
    }

    data class Occurrence(
        val rule: RecurringRuleEntity,
        val date: LocalDate,
        val paid: Boolean,
    ) {
        /** Montant signé : négatif pour une charge, positif pour un revenu. */
        val signedAmountCents: Long
            get() = if (rule.kind == TxKind.INCOME) rule.amountCents else -rule.amountCents
    }

    data class Forecast(
        val summary: MonthSummary,
        /** Revenus prévus non encore reçus ce mois. */
        val pendingIncomeCents: Long,
        /** Charges prévues non encore payées ce mois. */
        val pendingExpenseCents: Long,
    ) {
        /** Reste à vivre constaté : revenus − dépenses déjà passés. */
        val realCents: Long get() = summary.netCents
        /** Reste à vivre prévisionnel : on ajoute ce qui doit encore tomber ce mois-ci. */
        val projectedCents: Long get() = summary.netCents + pendingIncomeCents - pendingExpenseCents
    }

    private fun TransactionEntity.isActive() = deletedAt == null
    private fun TransactionEntity.inMonth(month: YearMonth): Boolean {
        val d = LocalDate.ofEpochDay(dateEpochDay)
        return d.year == month.year && d.monthValue == month.monthValue
    }

    /** Solde d'un portefeuille = solde initial + somme de toutes ses lignes (virements compris). */
    fun walletBalance(wallet: WalletEntity, txs: List<TransactionEntity>): Long =
        (wallet.initialBalanceCents + txs.filter { it.isActive() && it.walletId == wallet.id }.sumOf { it.amountCents })
            .let { if (wallet.type in NonNegative.TYPES) it.coerceAtLeast(0) else it }

    fun balances(wallets: List<WalletEntity>, txs: List<TransactionEntity>): Map<Long, Long> {
        val sums = txs.filter { it.isActive() }.groupBy { it.walletId }.mapValues { (_, l) -> l.sumOf { it.amountCents } }
        // Épargne, placements, espèces ne passent jamais sous zéro : un solde reconstitué négatif veut dire que la banque
        // n'a pas transmis des intérêts ou des gains (corrigé au rangement, voir NonNegative), pas une dette.
        return wallets.associate { w ->
            val b = w.initialBalanceCents + (sums[w.id] ?: 0L)
            w.id to if (w.type in NonNegative.TYPES) b.coerceAtLeast(0) else b
        }
    }

    /** Total de tous les portefeuilles non archivés. Les virements internes s'annulent. */
    fun totalBalance(wallets: List<WalletEntity>, txs: List<TransactionEntity>): Long {
        val b = balances(wallets, txs)
        return wallets.filter { !it.archived }.sumOf { b[it.id] ?: 0L }
    }

    /** Argent disponible : hors épargne, hors portefeuilles archivés. */
    fun availableBalance(wallets: List<WalletEntity>, txs: List<TransactionEntity>): Long {
        val b = balances(wallets, txs)
        return wallets.filter { !it.archived && it.type.countsAsAvailable }.sumOf { b[it.id] ?: 0L }
    }

    /** Revenus et dépenses du mois, virements EXCLUS. */
    fun monthSummary(txs: List<TransactionEntity>, month: YearMonth): MonthSummary {
        var income = 0L
        var expense = 0L
        for (t in txs) {
            if (!t.isActive() || !t.inMonth(month)) continue
            when (t.kind) {
                TxKind.INCOME -> income += t.amountCents
                TxKind.EXPENSE -> expense += -t.amountCents
                TxKind.TRANSFER -> Unit
            }
        }
        return MonthSummary(income, expense)
    }

    /** Dépenses du mois par catégorie (montants positifs). Clé null = sans catégorie. */
    fun expensesByCategory(txs: List<TransactionEntity>, month: YearMonth): Map<Long?, Long> =
        txs.asSequence()
            .filter { it.isActive() && it.kind == TxKind.EXPENSE && it.inMonth(month) }
            .groupBy { it.categoryId }
            .mapValues { (_, l) -> l.sumOf { -it.amountCents } }

    fun budgetStatuses(budgets: List<BudgetEntity>, txs: List<TransactionEntity>, month: YearMonth): List<BudgetStatus> {
        val spent = expensesByCategory(txs, month)
        return budgets.map { BudgetStatus(it.categoryId, it.monthlyLimitCents, spent[it.categoryId] ?: 0L) }
    }

    /** Date de l'échéance dans le mois donné, ou null si la règle ne s'applique pas ce mois-là. */
    fun occurrenceDate(rule: RecurringRuleEntity, month: YearMonth): LocalDate? {
        if (!rule.active) return null
        val day = rule.dayOfMonth.coerceIn(1, month.lengthOfMonth())
        val date = month.atDay(day)
        val start = LocalDate.ofEpochDay(rule.startEpochDay)
        if (date.isBefore(start)) {
            // L'échéance du mois de départ tombe avant la date de début : pas d'échéance ce mois-là.
            return null
        }
        val end = rule.endEpochDay?.let { LocalDate.ofEpochDay(it) }
        if (end != null && date.isAfter(end)) return null
        return date
    }

    /** Une échéance est payée si une opération active est liée à la règle dans ce mois. */
    fun isPaid(rule: RecurringRuleEntity, month: YearMonth, txs: List<TransactionEntity>): Boolean =
        txs.any { it.isActive() && it.recurringRuleId == rule.id && it.inMonth(month) }

    fun occurrences(rules: List<RecurringRuleEntity>, txs: List<TransactionEntity>, month: YearMonth): List<Occurrence> =
        rules.mapNotNull { r ->
            occurrenceDate(r, month)?.let { Occurrence(r, it, isPaid(r, month, txs)) }
        }.sortedBy { it.date }

    /** Délai après lequel une échéance non retrouvée n'est plus attendue (libellé changé, résiliée, payée autrement). */
    const val MISSED_AFTER_DAYS = 5L

    /** Échéances du mois en cours non retrouvées plus de 5 jours après leur date. */
    fun missed(rules: List<RecurringRuleEntity>, txs: List<TransactionEntity>, today: LocalDate): List<Occurrence> =
        occurrences(rules, txs, YearMonth.from(today)).filter { !it.paid && it.date.isBefore(today.minusDays(MISSED_AFTER_DAYS)) }

    /**
     * today renseigné : une échéance non retrouvée plus de 5 jours après sa date n'est plus comptée comme « à venir »
     * (elle est signalée à part), pour ne pas réduire le reste à vivre avec un prélèvement qui ne viendra pas.
     */
    fun forecast(
        txs: List<TransactionEntity>,
        rules: List<RecurringRuleEntity>,
        month: YearMonth,
        today: LocalDate? = null,
    ): Forecast {
        val occ = occurrences(rules, txs, month).filter { !it.paid && (today == null || !it.date.isBefore(today.minusDays(MISSED_AFTER_DAYS))) }
        return Forecast(
            summary = monthSummary(txs, month),
            pendingIncomeCents = occ.filter { it.rule.kind == TxKind.INCOME }.sumOf { it.rule.amountCents },
            pendingExpenseCents = occ.filter { it.rule.kind == TxKind.EXPENSE }.sumOf { it.rule.amountCents },
        )
    }

    // ---------- Même calculs sur une période quelconque (cycle de paie) ----------

    private fun TransactionEntity.inRange(r: DateRange) = LocalDate.ofEpochDay(dateEpochDay) in r

    fun monthSummary(txs: List<TransactionEntity>, range: DateRange): MonthSummary {
        var income = 0L
        var expense = 0L
        for (t in txs) {
            if (!t.isActive() || !t.inRange(range)) continue
            when (t.kind) {
                TxKind.INCOME -> income += t.amountCents
                TxKind.EXPENSE -> expense += -t.amountCents
                TxKind.TRANSFER -> Unit
            }
        }
        return MonthSummary(income, expense)
    }

    fun expensesByCategory(txs: List<TransactionEntity>, range: DateRange): Map<Long?, Long> =
        txs.asSequence()
            .filter { it.isActive() && it.kind == TxKind.EXPENSE && it.inRange(range) }
            .groupBy { it.categoryId }
            .mapValues { (_, l) -> l.sumOf { -it.amountCents } }

    fun budgetStatuses(budgets: List<BudgetEntity>, txs: List<TransactionEntity>, range: DateRange): List<BudgetStatus> {
        val spent = expensesByCategory(txs, range)
        return budgets.map { BudgetStatus(it.categoryId, it.monthlyLimitCents, spent[it.categoryId] ?: 0L) }
    }

    /** Échéances qui tombent dans la période ; « payée » garde le sens du mois civil de l'échéance. */
    fun occurrences(rules: List<RecurringRuleEntity>, txs: List<TransactionEntity>, range: DateRange): List<Occurrence> {
        val months = generateSequence(YearMonth.from(range.start)) { it.plusMonths(1) }.takeWhile { !it.isAfter(YearMonth.from(range.end)) }.toList()
        return months.flatMap { m ->
            rules.mapNotNull { r -> occurrenceDate(r, m)?.takeIf { it in range }?.let { Occurrence(r, it, isPaid(r, m, txs)) } }
        }.sortedBy { it.date }
    }

    fun forecast(txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, range: DateRange, today: LocalDate?): Forecast {
        val occ = occurrences(rules, txs, range).filter { !it.paid && (today == null || !it.date.isBefore(today.minusDays(MISSED_AFTER_DAYS))) }
        return Forecast(
            summary = monthSummary(txs, range),
            pendingIncomeCents = occ.filter { it.rule.kind == TxKind.INCOME }.sumOf { it.rule.amountCents },
            pendingExpenseCents = occ.filter { it.rule.kind == TxKind.EXPENSE }.sumOf { it.rule.amountCents },
        )
    }

    /** Prochaines échéances non payées à partir d'aujourd'hui, sur le mois courant et le suivant. */
    fun upcoming(
        rules: List<RecurringRuleEntity>,
        txs: List<TransactionEntity>,
        today: LocalDate,
        limit: Int = 5,
        hideMissed: Boolean = false,
    ): List<Occurrence> {
        val m = YearMonth.from(today)
        val current = occurrences(rules, txs, m).filter { !it.paid && (!hideMissed || !it.date.isBefore(today.minusDays(MISSED_AFTER_DAYS))) }
        val next = occurrences(rules, txs, m.plusMonths(1)).filter { !it.paid }
        return (current + next).take(limit)
    }

    /**
     * Contrôle d'intégrité : chaque groupe de virement doit compter exactement deux lignes
     * actives (ou deux supprimées) dont la somme vaut zéro, sur deux portefeuilles différents.
     * Retourne la liste des groupes incohérents (vide = tout va bien).
     */
    fun brokenTransferGroups(allTxs: List<TransactionEntity>): List<String> =
        allTxs.filter { it.kind == TxKind.TRANSFER }
            .groupBy { it.transferGroupId }
            .filter { (group, legs) ->
                group == null ||
                    legs.size != 2 ||
                    legs.sumOf { it.amountCents } != 0L ||
                    legs[0].walletId == legs[1].walletId ||
                    (legs[0].deletedAt == null) != (legs[1].deletedAt == null)
            }
            .keys.map { it ?: "(sans groupe)" }
}
