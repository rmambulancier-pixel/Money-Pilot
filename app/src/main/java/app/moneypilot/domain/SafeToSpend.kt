package app.moneypilot.domain

import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Montant sûr à dépenser, le même partout (accueil, widget, « Par jour ? »).
 *
 * Deux limites, on garde la plus basse :
 * - budget : revenus de la période − dépenses − échéances restantes (vivre de ses revenus du mois) ;
 * - trésorerie : argent sur les comptes courants − échéances à payer d'ici la paie − paiements pas encore passés
 *   (ne pas finir à découvert, même si le budget dit le contraire).
 * Quand les revenus de la période sont épuisés mais que les comptes gardent de quoi tenir, l'argent vient de la réserve :
 * dès que le besoin du foyer est connu, elle est entamée à hauteur de ce besoin, pas au-delà.
 *
 * L'application passe par [Tableau], qui fournit le calendrier complet des prélèvements (saisis et repérés) : l'accueil,
 * le plan du mois, les widgets et les questions donnent ainsi le même chiffre.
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
        /** Les postes additionnés pour obtenir [budgetCents] et [cashCents] : l'accueil les montre ligne par ligne. */
        val detail: Detail = Detail(),
    )

    /**
     * budget = revenus − depenses + rentreesBudget − aPayerBudget + enDirect + enAttente + avance − réserve.
     * comptes = comptes + enDirectComptes + rentrees − aPayer − réserve + avanceComptes.
     * La réserve est l'épargne prévue et les dépenses prévues (paramètre epargnePrevueCents).
     */
    data class Detail(
        val revenus: Long = 0, val depenses: Long = 0, val rentreesBudget: Long = 0, val aPayerBudget: Long = 0,
        val enDirect: Long = 0, val enAttente: Long = 0, val avance: Long = 0, val avanceComptes: Long = 0,
        val comptes: Long = 0, val rentrees: Long = 0, val aPayer: Long = 0, val enDirectComptes: Long = 0,
    )

    /** Dernier jour dont les prélèvements sont déduits : la veille de la paie ; paie en retard, on la suppose là sous 3 jours. */
    fun horizon(next: PayCycle.NextPay?, period: DateRange, today: LocalDate): LocalDate = if (next?.late == true) today.plusDays(3) else period.end

    fun compute(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>,
        period: DateRange, today: LocalDate, cfg: PayCycle.Config,
        /** Paiements lus dans les notifications, pas encore transmis par la banque (négatifs). */
        liveCents: Long = 0,
        /** Opérations en attente chez la banque (négatives), déjà retirées du solde affiché par la banque. */
        pendingCents: Long = 0,
        cats: List<app.moneypilot.data.db.CategoryEntity> = emptyList(),
        /** Prélèvements saisis et repérés, revenus saisis (Echeancier.comptees) ; null : échéances saisies seulement. */
        echeances: List<Echeancier.Ligne>? = null,
        /** Épargne prévue par le plan du mois et pas encore versée : elle n'est plus à dépenser. */
        epargnePrevueCents: Long = 0,
        /**
         * Besoin habituel du foyer (Rythme). Ce qui restait avant la paie n'est gardé de côté que s'il dépasse une semaine
         * de vie (sinon ce n'est qu'un reliquat) et n'est pas nécessaire pour tenir jusqu'à la paie suivante.
         */
        besoin: Rythme.Besoin? = null,
        /** Part de [liveCents] que le solde de la banque ne contient pas encore : la seule retirée des comptes. */
        liveComptesCents: Long = liveCents,
    ): Result {
        val next = PayCycle.nextPay(cfg, today)
        val late = next?.late == true
        // Avance sur salaire habituelle pas encore reçue : elle fait partie des revenus de la période. Déjà saisie en
        // échéance (montant voisin, à 10 jours près), elle ne compte qu'une fois.
        val expected = Salary.expectedExtra(cfg.extra, cfg.employerKeys, period, txs, cats, today)?.takeIf { (d, c) ->
            echeances.orEmpty().none { !it.sortie && abs(ChronoUnit.DAYS.between(it.date, d)) <= 10 && abs(-it.amountCents - c) * 4 <= c }
        }
        val daysLeft = (ChronoUnit.DAYS.between(today, period.end) + 1).toInt().coerceAtLeast(1)
        val horizon = horizon(next, period, today)
        val bills = echeances?.filter { it.sortie && !it.date.isAfter(horizon) }?.sumOf { it.amountCents }
            ?: FinanceEngine.upcoming(rules, txs, today, limit = 100, hideMissed = true)
                .filter { it.rule.kind == TxKind.EXPENSE && !it.date.isBefore(today) && !it.date.isAfter(horizon) }
                .sumOf { it.rule.amountCents }
        val rentrees = echeances.orEmpty().filter { !it.sortie && !it.date.isAfter(horizon) }.sumOf { -it.amountCents }
        val f = FinanceEngine.forecast(txs, rules, period, today)
        val projected = if (echeances == null) f.projectedCents else f.summary.netCents + rentrees - bills
        val budget = projected + liveCents + pendingCents + (expected?.second ?: 0L) - epargnePrevueCents
        val comptes = FinanceEngine.availableBalance(wallets, txs)
        val avanceComptes = expected?.takeIf { !it.first.isAfter(horizon) }?.second ?: 0L
        val cash = comptes + liveComptesCents + rentrees - bills - epargnePrevueCents + avanceComptes
        val detail = Detail(f.summary.incomeCents, f.summary.expenseCents,
            if (echeances == null) f.pendingIncomeCents else rentrees, if (echeances == null) f.pendingExpenseCents else bills,
            liveCents, pendingCents, expected?.second ?: 0L, avanceComptes, comptes, rentrees, bills,
            liveComptesCents)
        val total = when {
            besoin == null -> minOf(budget, cash)
            cash - budget in 0..besoin.semaineCents -> cash
            else -> minOf(cash, maxOf(budget, besoin.jourCents * (if (late) 3 else daysLeft)))
        }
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
        return Result(mode, shown, total, budget, cash, daysLeft, bills, next, expected, detail)
    }
}
