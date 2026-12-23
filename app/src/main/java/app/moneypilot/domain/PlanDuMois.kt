package app.moneypilot.domain

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Plan du mois, posé le jour de la paie : l'argent des comptes, plus les rentrées sûres d'ici la prochaine paie (revenus
 * saisis, avance de l'employeur), moins les prélèvements attendus d'ici là (saisis et repérés), moins l'épargne choisie :
 * ce qui reste est la vie courante, et son montant par jour. Les chiffres viennent du Tableau, comme ceux de l'accueil.
 *
 * L'app ne déplace jamais d'argent. Une fois validé, le plan est suivi : vie courante dépensée (hors prélèvements du
 * plan et virements) et épargne réellement versée.
 */
object PlanDuMois {
    /** Arrondi de l'épargne proposée et pas des boutons + et −. */
    const val PAS_CENTS = 10_00L

    data class Proposition(
        val paieDate: LocalDate, val paieCents: Long,
        val disponibleCents: Long,
        val prochainePaie: LocalDate,
        val charges: List<Echeancier.Ligne>, val rentrees: List<Echeancier.Ligne>,
        val epargneCents: Long,
        /** Paiements lus en direct, pas encore dans le solde (négatif). */
        val enDirectCents: Long = 0,
        /** Reste de la période précédente, gardé : on vit des revenus de la période (voir SafeToSpend). */
        val reserveCents: Long = 0,
        /** Dépenses à prévoir d'ici la prochaine paie, et la part que l'épargne ne couvre pas (voir APrevoir). */
        val prevues: List<app.moneypilot.data.db.PlannedExpenseEntity> = emptyList(), val prevuesCents: Long = 0,
    ) {
        val chargesCents get() = charges.sumOf { it.amountCents }
        val rentreesCents get() = rentrees.sumOf { -it.amountCents }
        val vieCouranteCents get() = disponibleCents + enDirectCents + rentreesCents - chargesCents - prevuesCents - epargneCents - reserveCents
        /** Jours de vie courante : d'aujourd'hui à la veille de la prochaine paie, au moins 1. */
        fun jours(today: LocalDate) = ChronoUnit.DAYS.between(today, prochainePaie).toInt().coerceAtLeast(1)
        fun parJourCents(today: LocalDate) = vieCouranteCents.coerceAtLeast(0) / jours(today)
        val deficit get() = vieCouranteCents < 0
        /** Épargne la plus haute qui laisse la vie courante à zéro (multiple de 10 €). */
        val epargneMaxCents get() = ((disponibleCents + enDirectCents + rentreesCents - chargesCents - prevuesCents).coerceAtLeast(0) / PAS_CENTS) * PAS_CENTS
    }

    /** Plan validé, gardé dans les réglages (JSON). chargeKeys : prélèvements du plan, exclus de la vie courante. */
    @Serializable data class Valide(
        val paie: String, val prochainePaie: String, val valideLe: String,
        val epargneCents: Long, val vieCouranteCents: Long, val chargesCents: Long,
        val chargeKeys: List<String> = emptyList(),
    )

    data class Suivi(val depenseCents: Long, val resteCents: Long, val parJourCents: Long, val jours: Int, val epargneFaiteCents: Long) {
        val depasse get() = resteCents < 0
    }

    private fun courants(wallets: List<WalletEntity>) = wallets.filter { !it.archived && it.type == WalletType.COURANT }

    /** Prochaine paie : réglage du cycle, sinon un mois après la paie reçue. */
    fun prochainePaie(next: PayCycle.NextPay?, paie: LocalDate, today: LocalDate): LocalDate =
        next?.date?.takeIf { it.isAfter(today) } ?: paie.plusMonths(1)

    /**
     * Proposition calée sur le tableau commun : mêmes prélèvements, mêmes rentrées comptées et même reste que l'accueil.
     * L'épargne est celle que le tableau met de côté.
     */
    fun proposer(t: Tableau.Resultat, paieDate: LocalDate, paieCents: Long, prochainePaie: LocalDate): Proposition {
        val s = t.safe
        val avance = s.expected?.let { (d, c) -> Echeancier.Ligne("avance", "Avance sur salaire", -c, d, 0, Echeancier.Source.REPEREE) }
        val surRevenus = s.mode == SafeToSpend.Mode.PER_DAY || s.mode == SafeToSpend.Mode.UNTIL_PAY
        return Proposition(paieDate, paieCents, t.disponibleCents, prochainePaie, t.echeances.filter { it.sortie },
            t.echeances.filter { !it.sortie } + listOfNotNull(avance), t.epargnePrevueCents, t.enDirectCents,
            if (surRevenus) s.cashCents - s.totalCents else 0, t.prevoir.avant, t.prevoir.avantCents)
    }

    /** Dernier versement de l'employeur (100 € et plus) des 35 derniers jours, null s'il n'y en a pas. */
    fun dernierSalaire(txs: List<TransactionEntity>, cats: List<app.moneypilot.data.db.CategoryEntity>, today: LocalDate): TransactionEntity? {
        val ids = Salary.salaryCategoryIds(cats)
        val keys = Salary.employerKeys(txs, cats)
        return txs.filter { Salary.isSalary(it, ids, keys) && it.dateEpochDay <= today.toEpochDay() && it.dateEpochDay >= today.minusDays(35).toEpochDay() }
            .maxByOrNull { it.dateEpochDay }
    }

    /** Versements d'une même paie (solde puis complément) : ceux de l'employeur des 10 jours qui finissent à [dernier]. */
    const val PAIE_JOURS = 10L

    fun versementsPaie(txs: List<TransactionEntity>, cats: List<app.moneypilot.data.db.CategoryEntity>, dernier: LocalDate): List<TransactionEntity> {
        val ids = Salary.salaryCategoryIds(cats)
        val keys = Salary.employerKeys(txs, cats)
        return txs.filter { Salary.isSalary(it, ids, keys) && it.dateEpochDay <= dernier.toEpochDay() &&
            it.dateEpochDay > dernier.minusDays(PAIE_JOURS).toEpochDay() }.sortedBy { it.dateEpochDay }
    }

    /**
     * Épargne proposée : celle du pilote d'épargne, ou ce que demandent les dépenses à prévoir si c'est davantage
     * ([aPrevoirCents], par paie), ramenée à ce que le plan permet et à ce qu'il resterait en vivant au rythme habituel
     * ([rythme], calculé sans épargne) : mettre de côté puis ressortir l'argent n'est pas épargner.
     */
    fun epargneProposee(pilote: SavingsPilot.Suggestion?, p: Proposition, rythme: Rythme.Situation? = null, aPrevoirCents: Long = 0): Long =
        minOf(maxOf(pilote?.amountCents ?: 0L, (aPrevoirCents + PAS_CENTS - 1) / PAS_CENTS * PAS_CENTS), p.epargneMaxCents, rythme?.takeIf { it.besoin != null }?.let { it.margeCents / PAS_CENTS * PAS_CENTS } ?: Long.MAX_VALUE)
            .coerceAtLeast(0)

    fun valider(p: Proposition, today: LocalDate) = Valide(
        p.paieDate.toString(), p.prochainePaie.toString(), today.toString(), p.epargneCents, p.vieCouranteCents, p.chargesCents,
        p.charges.map { it.key }.distinct(),
    )

    fun encode(v: Valide): String = Echange.json.encodeToString(Valide.serializer(), v)
    fun decode(s: String): Valide? = if (s.isBlank()) null else runCatching { Echange.json.decodeFromString(Valide.serializer(), s) }.getOrNull()

    /** Le plan validé vaut-il encore (jusqu'à la veille de la prochaine paie prévue) ? */
    fun actif(v: Valide?, today: LocalDate): Boolean = v != null && today.isBefore(LocalDate.parse(v.prochainePaie))

    private fun signedKey(t: TransactionEntity) = (if (t.amountCents < 0) "-" else "+") + Text.merchantKey(t.label)

    fun suivre(v: Valide, wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate): Suivi {
        val ids = courants(wallets).map { it.id }.toSet()
        val epargne = wallets.filter { it.type == WalletType.EPARGNE }.map { it.id }.toSet()
        val depuis = LocalDate.parse(v.valideLe).toEpochDay()
        val fin = LocalDate.parse(v.prochainePaie)
        val regleKeys = v.chargeKeys.filter { it.startsWith("regle:") }.mapNotNull { it.removePrefix("regle:").toLongOrNull() }.toSet()
        val active = txs.filter { it.deletedAt == null && it.walletId in ids && it.dateEpochDay >= depuis && it.dateEpochDay <= today.toEpochDay() }
        val depense = active.filter {
            it.kind == TxKind.EXPENSE && it.recurringRuleId !in regleKeys && signedKey(it) !in v.chargeKeys
        }.sumOf { -it.amountCents }
        val groupesEpargne = txs.filter { it.deletedAt == null && it.kind == TxKind.TRANSFER && it.walletId in epargne && it.amountCents > 0 }
            .mapNotNull { it.transferGroupId }.toSet()
        val fait = txs.filter { it.deletedAt == null && it.kind == TxKind.TRANSFER && it.walletId in ids && it.amountCents < 0 &&
            it.transferGroupId in groupesEpargne && it.dateEpochDay >= LocalDate.parse(v.paie).toEpochDay() }.sumOf { -it.amountCents }
        val reste = v.vieCouranteCents - depense
        val jours = ChronoUnit.DAYS.between(today, fin).toInt().coerceAtLeast(1)
        return Suivi(depense, reste, reste.coerceAtLeast(0) / jours, jours, fait)
    }
}
