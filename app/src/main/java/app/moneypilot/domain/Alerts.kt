package app.moneypilot.domain

import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth

/** Points à surveiller, affichés sur l'accueil et envoyés en notification. */
object Alerts {
    fun compute(
        wallets: List<WalletEntity>, cats: List<CategoryEntity>, txs: List<TransactionEntity>, budgets: List<BudgetEntity>,
        rules: List<RecurringRuleEntity>, links: List<BankLinkEntity>, today: LocalDate, nowMillis: Long,
        cycle: PayCycle.Config = PayCycle.Config(PayCycle.Mode.CALENDAR),
    ): List<String> {
        val out = mutableListOf<String>()
        val period = PayCycle.range(PayCycle.monthOf(today, cycle), cycle, today)
        val name = cats.associate { it.id to it.name }
        FinanceEngine.budgetStatuses(budgets, txs, period).filter { it.exceeded }.forEach {
            out += "Budget ${name[it.categoryId] ?: "?"} dépassé de ${Money.format(-it.remainingCents)}"
        }
        FinanceEngine.upcoming(rules, txs, today, limit = 30, hideMissed = true)
            .filter { it.rule.kind == TxKind.EXPENSE && !it.date.isBefore(today) && !it.date.isAfter(today.plusDays(2)) }
            .forEach { out += "${it.rule.label} : ${Money.format(it.rule.amountCents)} le ${it.date.dayOfMonth}/${it.date.monthValue}" }
        val f = FinanceEngine.forecast(txs, rules, period, today)
        val available = FinanceEngine.availableBalance(wallets, txs)
        if (f.pendingExpenseCents > 0 && available < f.pendingExpenseCents) {
            out += "Solde disponible (${Money.format(available)}) inférieur aux charges restant à payer d'ici la prochaine paie (${Money.format(f.pendingExpenseCents)})"
        }
        Insights.priceIncreases(txs, cats, today).filter { today.toEpochDay() - it.dateEpochDay <= 31 }.forEach {
            out += if (it.duplicate) "Deux prélèvements ${it.label} en moins de 3 semaines (${Money.format(it.beforeCents)} et ${Money.format(it.afterCents)}) : deux abonnements actifs ?"
                else "Hausse de prix : ${it.label} passe de ${Money.format(it.beforeCents)} à ${Money.format(it.afterCents)} (+${it.pct} %, ${Money.format(it.yearlyExtraCents)} de plus par an)"
        }
        Projection.household(wallets, txs, rules, today, 30)?.firstRisk?.let {
            out += "Prévision : tes comptes courants passeraient sous zéro vers le ${it.date.dayOfMonth}/${it.date.monthValue} (${Money.format(it.balanceCents)} au total)"
        }
                Insights.recentWithdrawals(wallets, txs, today).let { (n, total) ->
            if (n >= 3 && total >= 1_000) out += "Épargne : $n retraits cette semaine (${Money.format(total)}). Ce qui ressort aussitôt n'est pas de l'épargne."
        }
        Subscriptions.detect(txs, cats, today).newCharges.filter { it.sameServiceAs != null && today.toEpochDay() - it.date.toEpochDay() <= 10 }.forEach {
            out += "Nouveau prélèvement ${it.label.take(30)} (${Money.format(it.amountCents)}) en plus de l'abonnement ${it.sameServiceAs!!.label.take(24)} : deux abonnements ?"
        }
                links.filter { it.validUntilMillis - nowMillis < 7L * 86_400_000 }.map { it.bankName }.distinct()
            .forEach { out += "Accès bancaire $it à renouveler" }
        return out
    }
}
