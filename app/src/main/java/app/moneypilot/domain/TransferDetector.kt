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
    /** Posé dans la note d'une opération que l'utilisateur a explicitement sortie d'un virement : plus jamais ré-appariée. */
    const val NO_TRANSFER_MARK = "#pas-virement"


    data class Pair(val debitId: Long, val creditId: Long)

    private fun looksLikeTransfer(label: String): Boolean {
        val f = " ${Text.fold(label)} "
        if (SavingsMoves.matches(label)) return false // traités à part (portefeuille d'épargne)
        // Banques françaises (VIR, VIREMENT…) et libellés Revolut (« To X », « Y From X », « Transfer… »).
        return listOf(" VIR ", " VIREMENT", " TRANSFERT", " VIRT ", " TRANSFER", " FROM ", " TO ").any { f.contains(it) }
    }

    private val NOISE = setOf("TO", "FROM", "VIR", "VIREMENT", "VIRT", "TRANSFER", "TRANSFERT", "SEPA", "INST", "DE", "A", "AU", "VERS",
        "RECU", "EMIS", "PAIEMENT", "ENVOYE", "PAR", "MME", "MR", "MLE", "ET",
        "RECHARGE", "TOP", "GOOGLE", "PAY", "APPLE", "VIA", "SUR")

    /** Premier mot significatif du libellé (en pratique : le prénom de l'émetteur ou du bénéficiaire). */
    fun firstName(label: String): String? =
        Text.fold(label).split(' ').firstOrNull { it.length >= 3 && it !in NOISE && it.none { c -> c.isDigit() } }

    /** Si les deux libellés nomment quelqu'un, ce doit être la même personne (un versement du conjoint n'est pas un virement interne). */
    private fun sameParty(a: String, b: String): Boolean {
        val x = firstName(a) ?: return true
        val y = firstName(b) ?: return true
        return x == y
    }

    fun detect(txs: List<TransactionEntity>, maxDays: Long = 3): List<Pair> {
        val eligible = txs.filter {
            it.deletedAt == null && it.importSource != null && it.recurringRuleId == null && !it.note.contains(NO_TRANSFER_MARK) &&
                (it.kind == TxKind.EXPENSE || it.kind == TxKind.INCOME)
        }
        val credits = eligible.filter { it.kind == TxKind.INCOME }.toMutableList()
        val out = mutableListOf<Pair>()
        for (d in eligible.filter { it.kind == TxKind.EXPENSE && looksLikeTransfer(it.label) }.sortedBy { it.dateEpochDay }) {
            val match = credits
                .filter { c ->
                    c.walletId != d.walletId && c.amountCents == -d.amountCents &&
                        abs(c.dateEpochDay - d.dateEpochDay) <= maxDays &&
                        looksLikeTransfer(c.label) && sameParty(d.label, c.label)
                }
                .minByOrNull { abs(it.dateEpochDay - d.dateEpochDay) } ?: continue
            credits.remove(match)
            out += Pair(d.id, match.id)
        }
        return out
    }

    /**
     * Réparation : un virement interne dont la moitié reçue nomme quelqu'un d'autre que l'émetteur
     * (« Stephie … From Stephie P » apparié à « Mickael … To … ») alors qu'un revenu du même jour, même montant,
     * même compte, nomme bien l'émetteur (« Mickael Roth From Mickael R ») : les deux ont été inversés.
     * Renvoie (moitié reçue à rendre en revenu, revenu à mettre dans le virement).
     */
    fun swapRepairs(txs: List<TransactionEntity>): List<kotlin.Pair<Long, Long>> {
        val active = txs.filter { it.deletedAt == null }
        val incomes = active.filter { it.kind == TxKind.INCOME && it.recurringRuleId == null }.toMutableList()
        val out = mutableListOf<kotlin.Pair<Long, Long>>()
        active.filter { it.kind == TxKind.TRANSFER && it.transferGroupId != null }.groupBy { it.transferGroupId }.values.forEach { legs ->
            if (legs.size != 2) return@forEach
            val debit = legs.firstOrNull { it.amountCents < 0 } ?: return@forEach
            val credit = legs.firstOrNull { it.amountCents > 0 } ?: return@forEach
            val who = firstName(debit.label) ?: return@forEach
            val got = firstName(credit.label) ?: return@forEach
            if (who == got) return@forEach
            val swap = incomes.firstOrNull {
                it.walletId == credit.walletId && it.amountCents == credit.amountCents && abs(it.dateEpochDay - credit.dateEpochDay) <= 3 &&
                    firstName(it.label) == who
            } ?: return@forEach
            incomes.remove(swap)
            out += credit.id to swap.id
        }
        return out
    }
}
