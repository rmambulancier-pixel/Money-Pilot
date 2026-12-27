package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.data.db.PlannedExpenseEntity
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
        /** Prélèvements, paiements de Coffre et revenus saisis, comptés d'ici la paie. */
        val echeances: List<Echeancier.Ligne>,
        /** Virements repérés dans l'historique d'ici la paie, montrés mais jamais comptés. */
        val nonComptees: List<Echeancier.Ligne>,
        /** Prélèvements qui peuvent s'ajouter d'ici la paie : signalés, jamais déduits. */
        val possibles: List<Possibles.Possible>,
        val situation: Rythme.Situation,
        val vie: Rythme.Filtre,
        /** Dépenses à prévoir : celles d'ici la paie sont retirées de ce qu'il reste, les autres donnent un montant par paie. */
        val prevoir: APrevoir.Bilan = APrevoir.Bilan(),
        /** Paiements de Coffre d'ici la paie montrés sans être comptés (montant inconnu, déjà passé, trop ancien). */
        val coffreNonComptes: List<Echeancier.Ligne> = emptyList(),
    ) {
        /** Paiements notés dans Coffre et comptés d'ici la paie : ils sont à faire, personne ne les prélève. */
        val coffreCents get() = echeances.filter { it.source == Echeancier.Source.COFFRE }.sumOf { it.amountCents }

        /** Ce qui est compté d'ici la paie, par date : jour, nom court, montant signé. */
        fun aVenir(): List<Triple<LocalDate, String, Long>> =
            (echeances.map { Triple(it.date, if (it.source == Echeancier.Source.REPEREE) Contrats.nom(it.label) else it.label, -it.amountCents) } +
                prevoir.avant.map { Triple(APrevoir.date(it), it.name, -APrevoir.reste(it)) }).sortedBy { it.first }

        /** Ce qui a déjà été retiré de ce qu'il reste, en morceaux de phrase : « 640 € de prélèvements à venir ». */
        fun dejaRetire(): List<String> = listOfNotNull(
            (safe.billsCents - coffreCents).takeIf { it > 0 }?.let { "${Money.format(it)} de prélèvements à venir" },
            coffreCents.takeIf { it > 0 }?.let { "${Money.format(it)} à payer notés dans Coffre" },
            prevoir.avantCents.takeIf { it > 0 }?.let { "${Money.format(it)} de dépenses prévues" },
            epargnePrevueCents.takeIf { it > 0 }?.let { "${Money.format(it)} d'épargne prévue" },
        )
    }

    fun calculer(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, cats: List<CategoryEntity>,
        cfg: PayCycle.Config, today: LocalDate,
        /** Paiements lus dans les notifications, et opérations en attente chez la banque (négatifs). */
        enDirectCents: Long = 0, enAttenteCents: Long = 0,
        /** Prélèvements repérés que l'utilisateur a écartés. */
        exclus: Set<String> = emptySet(),
        epargnePrevueCents: Long = 0,
        /** Dépenses à prévoir saisies, et paiements à faire lus dans Coffre. */
        prevues: List<PlannedExpenseEntity> = emptyList(), coffre: List<CoffrePaymentEntity> = emptyList(),
        /** L'épargne sert de réserve aux dépenses à prévoir. */
        epargneEnReserve: Boolean = true,
        /** Paiements en direct absents du solde de la banque ([LiveOps.horsSolde]). */
        enDirectComptesCents: Long = enDirectCents,
    ): Resultat {
        val period = PayCycle.range(PayCycle.monthOf(today, cfg), cfg, today)
        val next = PayCycle.nextPay(cfg, today)
        val calendrier = Echeancier.calendrier(wallets, txs, rules, today, cats, exclus, coffre)
        val comptees = Echeancier.comptees(calendrier, rules, txs, cats, next?.date, wallets)
        val vie = Rythme.Filtre(wallets, txs, cats, today, exclus)
        val semaines = Rythme.semaines(txs, vie, today, cfg.paydays)
        val besoin = Rythme.besoin(semaines)
        val horizon = SafeToSpend.horizon(next, period, today)
        val comptesDIciLa = comptees.filter { !it.date.isAfter(horizon) }
        val soldes = FinanceEngine.balances(wallets, txs)
        val epargne = if (epargneEnReserve) wallets.filter { !it.archived && it.type == WalletType.EPARGNE }.sumOf { (soldes[it.id] ?: 0L).coerceAtLeast(0) } else 0
        val paie = maxOf(next?.date ?: period.end.plusDays(1), horizon.plusDays(1))
        val prevoir = APrevoir.bilan(prevues, txs, epargne, horizon, paie, today, Echeancier.coffreAPreparer(coffre, calendrier, horizon, exclus), comptesDIciLa, epargnePrevueCents)
        val safe = SafeToSpend.compute(wallets, txs, rules, period, today, cfg, enDirectCents, enAttenteCents, cats, comptees, epargnePrevueCents + prevoir.avantCents, besoin, enDirectComptesCents)
        val s = Rythme.situation(wallets, txs, cats, today, period, safe, comptees, vie, semaines, besoin, enDirectCents + enAttenteCents)
        val employeurs = Salary.employerKeys(txs, cats)
        return Resultat(period, FinanceEngine.availableBalance(wallets, txs), enDirectComptesCents, epargnePrevueCents, safe, comptesDIciLa,
            calendrier.filter { !it.sortie && it.source == Echeancier.Source.REPEREE && !it.date.isAfter(horizon) && it.key.removePrefix("+") !in employeurs },
            Possibles.detecter(wallets, txs, cats, today, horizon, comptesDIciLa, exclus), s, vie, prevoir,
            calendrier.filter { it.ecart != null && !it.date.isAfter(horizon) })
    }

    /** Épargne du plan validé qui reste à verser. */
    fun epargneRestante(plan: PlanDuMois.Valide?, wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate): Long =
        if (plan == null || !PlanDuMois.actif(plan, today)) 0
        else (plan.epargneCents - PlanDuMois.suivre(plan, wallets, txs, today).epargneFaiteCents).coerceAtLeast(0)
}
