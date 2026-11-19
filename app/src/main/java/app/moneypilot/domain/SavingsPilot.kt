package app.moneypilot.domain

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth

/**
 * Pilote d'épargne : le jour de la paie, combien mettre de côté sans risquer de finir le mois à découvert.
 * L'app ne déplace jamais d'argent : elle propose un montant et ouvre l'application de la banque.
 */
object SavingsPilot {
    /** Marge gardée sur le compte au point le plus bas prévu. */
    const val BUFFER_CENTS = 10_000L

    data class Suggestion(
        val wallet: WalletEntity,
        val paydayLabel: String,
        val paydayDate: LocalDate,
        val paydayCents: Long,
        /** Montant proposé (multiple de 10 €), 0 si rien n'est possible sans risque. */
        val amountCents: Long,
        /** Repère : 10 % des revenus mensuels moyens. */
        val targetCents: Long,
        /** Point bas prévu des comptes courants réunis sur 30 jours. */
        val lowestCents: Long,
        val lowestDate: LocalDate,
        /** Déjà versé vers l'épargne depuis la paie. */
        val alreadySavedCents: Long,
    )

    fun suggest(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, household: Projection.WalletForecast?, today: LocalDate,
    ): Suggestion? {
        val active = txs.filter { it.deletedAt == null }
        val savingIds = wallets.filter { it.type == WalletType.EPARGNE }.map { it.id }.toSet()
        val cur = YearMonth.from(today)
        val months = (1..3).map { cur.minusMonths(it.toLong()) }
        val incomeByMonth = months.map { m ->
            active.filter { it.kind == TxKind.INCOME && it.walletId !in savingIds && YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) == m }.sumOf { it.amountCents }
        }.filter { it > 0 }
        if (incomeByMonth.isEmpty()) return null
        val avgIncome = incomeByMonth.sum() / incomeByMonth.size
        val pay = active.filter {
            it.kind == TxKind.INCOME && it.amountCents * 10 >= avgIncome * 4 && it.dateEpochDay in today.minusDays(3).toEpochDay()..today.toEpochDay() &&
                wallets.any { w -> w.id == it.walletId && w.type == WalletType.COURANT }
        }.maxByOrNull { it.dateEpochDay } ?: return null
        val wallet = wallets.first { it.id == pay.walletId }
        // Le point bas se lit sur les comptes courants réunis : l'argent passe souvent du compte qui reçoit la paie au compte joint.
        val f = household ?: return null
        val next30 = f.points.filter { !it.date.isAfter(today.plusDays(30)) }
        val low = next30.minBy { it.balanceCents }
        val target = avgIncome / 10 / 1000 * 1000
        // Transferts vers un compte d'épargne depuis ce compte, depuis la paie.
        val groups = active.filter { it.kind == TxKind.TRANSFER && it.walletId in savingIds && it.amountCents > 0 }.mapNotNull { it.transferGroupId }.toSet()
        val saved = active.filter { it.kind == TxKind.TRANSFER && it.walletId == wallet.id && it.amountCents < 0 && it.transferGroupId in groups &&
            it.dateEpochDay >= pay.dateEpochDay }.sumOf { -it.amountCents }
        val room = low.balanceCents - BUFFER_CENTS
        val amount = (minOf(target - saved, room).coerceAtLeast(0) / 1000) * 1000
        return Suggestion(wallet, pay.label, LocalDate.ofEpochDay(pay.dateEpochDay), pay.amountCents, amount, target, low.balanceCents, low.date, saved)
    }
}
