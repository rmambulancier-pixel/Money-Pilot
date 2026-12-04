package app.moneypilot.domain

import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Montant sûr à dépenser, le même partout (accueil, widget, « Par jour ? »).
 *
 * Deux limites, on garde la plus basse :
 * - budget : revenus de la période − dépenses − échéances restantes (vivre de ses revenus du mois) ;
 * - trésorerie : argent sur les comptes courants − échéances à payer d'ici la paie − paiements pas encore passés
 *   (ne pas finir à découvert, même si le budget dit le contraire).
 * Quand les revenus de la période sont épuisés mais que les comptes gardent de quoi tenir, l'argent vient de la réserve.
 */
object SafeToSpend {

    enum class Mode {
        /** Plusieurs jours devant soi : un montant par jour. */
        PER_DAY,
        /** Moins de 4 jours avant la paie, ou paie en retard : le total à tenir. */
        UNTIL_PAY,
        /** Revenus de la période dépensés, mais les comptes ont une réserve (échéances déduites). */
        RESERVE,
        /** Rien de sûr : les échéances dépassent l'argent disponible. */
        NOTHING,
    }

    data class Result(
        val mode: Mode,
        /** Montant affiché : par jour (PER_DAY), total sinon. */
        val shownCents: Long,
        val totalCents: Long,
        val budgetCents: Long,
        val cashCents: Long,
        val daysLeft: Int,
        val billsCents: Long,
        val next: PayCycle.NextPay?,
        /** Complément de salaire attendu dans la période et compté (date estimée, montant). */
        val expected: Pair<LocalDate, Long>? = null,
    )

    fun compute(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>,
        period: DateRange, today: LocalDate, cfg: PayCycle.Config,
        /** Paiements lus dans les notifications, pas encore transmis par la banque (négatifs). */
        liveCents: Long = 0,
        /** Opérations en attente chez la banque (négatives), déjà retirées du solde affiché par la banque. */
        pendingCents: Long = 0,
        cats: List<app.moneypilot.data.db.CategoryEntity> = emptyList(),
    ): Result {
        val next = PayCycle.nextPay(cfg, today)
        val late = next?.late == true
        // Avance sur salaire habituelle pas encore reçue : elle fait partie des revenus de la période.
        val expected = Salary.expectedExtra(cfg.extra, cfg.employerKeys, period, txs, cats, today)
        val daysLeft = (ChronoUnit.DAYS.between(today, period.end) + 1).toInt().coerceAtLeast(1)
        // Fin de l'horizon : la veille de la paie ; paie en retard, on suppose qu'elle arrive sous 3 jours.
        val horizon = if (late) today.plusDays(3) else period.end
        val bills = FinanceEngine.upcoming(rules, txs, today, limit = 100, hideMissed = true)
            .filter { it.rule.kind == TxKind.EXPENSE && !it.date.isBefore(today) && !it.date.isAfter(horizon) }
            .sumOf { it.rule.amountCents }
        val budget = FinanceEngine.forecast(txs, rules, period, today).projectedCents + liveCents + pendingCents + (expected?.second ?: 0L)
        val cash = FinanceEngine.availableBalance(wallets, txs) + liveCents - bills +
            (expected?.takeIf { !it.first.isAfter(horizon) }?.second ?: 0L)
        val total = minOf(budget, cash)
        val mode = when {
            total > 0 && (late || daysLeft <= 3) -> Mode.UNTIL_PAY
            total > 0 -> Mode.PER_DAY
            cash > 0 -> Mode.RESERVE
            else -> Mode.NOTHING
        }
        val shown = when (mode) {
            Mode.PER_DAY -> total / daysLeft
            Mode.UNTIL_PAY -> total
            Mode.RESERVE -> cash
            Mode.NOTHING -> 0
        }
        return Result(mode, shown, total, budget, cash, daysLeft, bills, next, expected)
    }
}
