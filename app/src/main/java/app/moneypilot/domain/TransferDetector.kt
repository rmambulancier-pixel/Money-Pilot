package app.moneypilot.domain

import app.moneypilot.data.db.TransactionEntity
import kotlin.math.abs

/**
 * Reconnaît les virements entre deux de VOS comptes importés (ex. Courant → Livret) :
 * la banque les présente comme une dépense d'un côté et un revenu de l'autre,
 * ce qui gonflerait faussement dépenses et revenus.
 *
 * Critères volontairement stricts (mieux vaut rater un virement que fusionner deux opérations distinctes) :
 * - une dépense et un revenu importés, sur deux portefeuilles différents ;
 * - montants exactement opposés ;
 * - dates à 3 jours d'écart au plus ;
 * - LES DEUX libellés ressemblent à un virement (VIR, VIREMENT, TRANSFER, « To … », « … From … ») :
 *   une dépense par carte n'est jamais un virement ;
 * - aucune des deux n'est déjà un virement, liée à une échéance, ou à la corbeille.
 */
object TransferDetector {

    data class Pair(val debitId: Long, val creditId: Long)

    private fun looksLikeTransfer(label: String): Boolean {
        val f = " ${Text.fold(label)} "
        if (SavingsMoves.matches(label)) return false // traités à part (portefeuille d'épargne)
        // Banques françaises (VIR, VIREMENT…) et libellés Revolut (« To X », « Y From X », « Transfer… »).
        return listOf(" VIR ", " VIREMENT", " TRANSFERT", " VIRT ", " TRANSFER", " FROM ").any { f.contains(it) } ||
            f.startsWith(" TO ")
    }

    fun detect(txs: List<TransactionEntity>, maxDays: Long = 3): List<Pair> {
        val eligible = txs.filter {
            it.deletedAt == null && it.importSource != null && it.recurringRuleId == null &&
                (it.kind == TxKind.EXPENSE || it.kind == TxKind.INCOME)
        }
        val credits = eligible.filter { it.kind == TxKind.INCOME }.toMutableList()
        val out = mutableListOf<Pair>()
        for (d in eligible.filter { it.kind == TxKind.EXPENSE && looksLikeTransfer(it.label) }.sortedBy { it.dateEpochDay }) {
            val match = credits
                .filter { c ->
                    c.walletId != d.walletId && c.amountCents == -d.amountCents &&
                        abs(c.dateEpochDay - d.dateEpochDay) <= maxDays &&
                        looksLikeTransfer(c.label)
                }
                .minByOrNull { abs(it.dateEpochDay - d.dateEpochDay) } ?: continue
            credits.remove(match)
            out += Pair(d.id, match.id)
        }
        return out
    }
}
