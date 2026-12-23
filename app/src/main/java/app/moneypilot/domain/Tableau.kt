package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate

/**
 * « Combien reste-t-il » : calculé une fois, de la même façon partout (accueil, budget du foyer, plan du mois, widgets,
 * ligne de Centre, questions, alertes).
 */
object Tableau {
    data class Resultat(
        val period: DateRange,
        /** Argent des comptes, épargne exclue. */
        val disponibleCents: Long,
        /** Paiements lus en direct et pas encore dans le solde (négatif). */
        val enDirectCents: Long,
        /** Épargne du plan du mois pas encore versée, mise à part. */
        val epargnePrevueCents: Long,
        val safe: SafeToSpend.Result,
        /** Prélèvements et revenus saisis, comptés d'ici la paie. */
        val echeances: List<Echeancier.Ligne>,
        /** Virements repérés dans l'historique d'ici la paie, montrés mais jamais comptés. */
        val nonComptees: List<Echeancier.Ligne>,
        /** Prélèvements qui peuvent s'ajouter d'ici la paie : signalés, jamais déduits. */
        val possibles: List<Possibles.Possible>,
        val situation: Rythme.Situation,
        val vie: Rythme.Filtre,
    )

    fun calculer(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, cats: List<CategoryEntity>,
        cfg: PayCycle.Config, today: LocalDate,
        /** Paiements lus dans les notifications, et opérations en attente chez la banque (négatifs). */
        enDirectCents: Long = 0, enAttenteCents: Long = 0,
        /** Prélèvements repérés que l'utilisateur a écartés. */
        exclus: Set<String> = emptySet(),
        epargnePrevueCents: Long = 0,
    ): Resultat {
        val period = PayCycle.range(PayCycle.monthOf(today, cfg), cfg, today)
        val next = PayCycle.nextPay(cfg, today)
        val calendrier = Echeancier.calendrier(wallets, txs, rules, today, cats, exclus)
        val comptees = Echeancier.comptees(calendrier, rules, txs, cats, next?.date, wallets)
        val vie = Rythme.Filtre(wallets, txs, cats, today, exclus)
        val semaines = Rythme.semaines(txs, vie, today, cfg.paydays)
        val besoin = Rythme.besoin(semaines)
        val safe = SafeToSpend.compute(wallets, txs, rules, period, today, cfg, enDirectCents, enAttenteCents, cats, comptees, epargnePrevueCents, besoin)
        val s = Rythme.situation(wallets, txs, cats, today, period, safe, comptees, vie, semaines, besoin, enDirectCents + enAttenteCents)
        val employeurs = Salary.employerKeys(txs, cats)
        val horizon = SafeToSpend.horizon(next, period, today)
        val comptesDIciLa = comptees.filter { !it.date.isAfter(horizon) }
        return Resultat(period, FinanceEngine.availableBalance(wallets, txs), enDirectCents, epargnePrevueCents, safe, comptesDIciLa,
            calendrier.filter { !it.sortie && it.source == Echeancier.Source.REPEREE && !it.date.isAfter(horizon) && it.key.removePrefix("+") !in employeurs },
            Possibles.detecter(wallets, txs, cats, today, horizon, comptesDIciLa, exclus), s, vie)
    }

    /** Épargne du plan validé qui reste à verser. */
    fun epargneRestante(plan: PlanDuMois.Valide?, wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate): Long =
        if (plan == null || !PlanDuMois.actif(plan, today)) 0
        else (plan.epargneCents - PlanDuMois.suivre(plan, wallets, txs, today).epargneFaiteCents).coerceAtLeast(0)
}
