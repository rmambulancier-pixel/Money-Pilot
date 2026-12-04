package app.moneypilot.domain

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity

/**
 * Comptes qui ne passent jamais sous zéro : épargne, placements, espèces (chez Revolut, aucun compte ne le peut).
 *
 * MoneyPilot reconstitue leur solde à partir des virements vus depuis le compte courant. Ce que la banque ne
 * transmet pas (intérêts de l'épargne, gains des placements) manque : quand on retire tout, y compris ces
 * intérêts, le solde reconstitué passe sous zéro. Ce n'est pas un découvert, c'est une rentrée invisible.
 * La correction est la plus petite qui rende l'historique possible.
 */
object NonNegative {
    val TYPES = setOf(WalletType.EPARGNE, WalletType.PLACEMENT, WalletType.ESPECES)

    /**
     * Montant à ajouter au solde de départ pour qu'aucune fin de journée à partir du jour [fromDay] (dernier solde
     * saisi ou création du compte), ni le solde actuel, ne soit sous zéro. 0 si l'historique est possible.
     */
    fun deficit(w: WalletEntity, txs: List<TransactionEntity>, fromDay: Long): Long {
        var b = w.initialBalanceCents
        var worst = 0L
        txs.asSequence().filter { it.deletedAt == null && it.walletId == w.id }
            .groupBy { it.dateEpochDay }.toSortedMap()
            .forEach { (d, l) ->
                // Fin de journée : l'ordre des mouvements d'un même jour n'est pas connu.
                b += l.sumOf { it.amountCents }
                if (d >= fromDay && b < worst) worst = b
            }
        if (b < worst) worst = b
        return -worst
    }
}
