package app.moneypilot.domain

import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Plan du mois, posé le jour de la paie : l'argent des comptes courants, plus les rentrées attendues d'ici la prochaine
 * paie, moins les prélèvements attendus d'ici là (calendrier des échéances, saisies et repérées), moins l'épargne
 * choisie : ce qui reste est la vie courante, et son montant par jour.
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
    ) {
        val chargesCents get() = charges.sumOf { it.amountCents }
        val rentreesCents get() = rentrees.sumOf { -it.amountCents }
        val vieCouranteCents get() = disponibleCents + rentreesCents - chargesCents - epargneCents
        /** Jours de vie courante : d'aujourd'hui à la veille de la prochaine paie, au moins 1. */
        fun jours(today: LocalDate) = ChronoUnit.DAYS.between(today, prochainePaie).toInt().coerceAtLeast(1)
        fun parJourCents(today: LocalDate) = vieCouranteCents.coerceAtLeast(0) / jours(today)
        val deficit get() = vieCouranteCents < 0
        /** Épargne la plus haute qui laisse la vie courante à zéro (multiple de 10 €). */
        val epargneMaxCents get() = ((disponibleCents + rentreesCents - chargesCents).coerceAtLeast(0) / PAS_CENTS) * PAS_CENTS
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

    fun proposer(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, today: LocalDate,
        paieDate: LocalDate, paieCents: Long, prochainePaie: LocalDate, epargneCents: Long,
        cats: List<app.moneypilot.data.db.CategoryEntity> = emptyList(),
        exclus: Set<String> = emptySet(),
    ): Proposition {
        val ids = courants(wallets).map { it.id }.toSet()
        val soldes = FinanceEngine.balances(wallets, txs)
        val dispo = ids.sumOf { soldes[it] ?: 0L }
        val cal = Echeancier.calendrier(wallets, txs, rules, today, cats, exclus).filter { it.date.isBefore(prochainePaie) }
        // La prochaine paie elle-même n'appartient pas à la période, même repérée un ou deux jours avant la date prévue ;
        // les compléments (avance en cours de mois) en font partie.
        val employeur = Salary.employerKeys(txs, cats)
        val rentrees = cal.filter { !it.sortie }.filter { l ->
            !(l.key.removePrefix("+") in employeur && !l.date.isBefore(prochainePaie.minusDays(5)))
        }
        return Proposition(paieDate, paieCents, dispo, prochainePaie, cal.filter { it.sortie }, rentrees, epargneCents.coerceAtLeast(0))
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

    /** Épargne proposée : celle du pilote d'épargne, ramenée à ce que le plan permet. */
    fun epargneProposee(pilote: SavingsPilot.Suggestion?, p: Proposition): Long =
        minOf(pilote?.amountCents ?: 0L, p.epargneMaxCents).coerceAtLeast(0)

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
