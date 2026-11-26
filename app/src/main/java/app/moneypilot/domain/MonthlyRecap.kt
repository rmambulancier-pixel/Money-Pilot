package app.moneypilot.domain

import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth

/** Lignes du bilan mensuel envoyé en notification le 1er du mois. */
object MonthlyRecap {
    fun lines(
        wallets: List<WalletEntity>, cats: List<CategoryEntity>, txs: List<TransactionEntity>, budgets: List<BudgetEntity>,
        month: YearMonth, today: LocalDate,
    ): List<String> {
        val r = StatsEngine.recap(txs, cats, budgets, month)
        if (r.operationCount == 0) return emptyList()
        val name = cats.associate { it.id to it.name }
        val out = ArrayList<String>()
        out += "Entrées ${Money.format(r.totals.incomeCents)}, sorties ${Money.format(r.totals.expenseCents)} : solde ${Money.format(r.totals.netCents, signed = true)}."
        r.expenseChangePct?.let { out += "Dépenses ${if (it >= 0) "+$it" else "$it"} % par rapport au mois précédent." }
        r.biggestRise?.let { out += "Plus forte hausse : ${name[it.categoryId] ?: "sans catégorie"} (${Money.format(it.previousCents)} → ${Money.format(it.cents)})." }
        Insights.savingsFlows(wallets, txs, today, 2).firstOrNull { it.month == month }?.let {
            out += "Épargne : ${Money.format(it.inCents)} mis de côté, ${Money.format(it.outCents)} repris."
        }
        val subs = Subscriptions.detect(txs, cats, month.atEndOfMonth())
        if (subs.subs.isNotEmpty()) out += "Abonnements : ${Money.format(subs.monthlyCents)} par mois."
        return out
    }
}
