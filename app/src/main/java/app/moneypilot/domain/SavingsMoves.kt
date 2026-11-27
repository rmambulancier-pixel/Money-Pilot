package app.moneypilot.domain

import app.moneypilot.data.db.TransactionEntity

/**
 * Mouvements vers / depuis une épargne que la banque ne communique pas comme un compte
 * (ex. « Compte d'épargne » ou coffres Revolut). On les reconnaît au libellé pour les transformer
 * en virements vers un portefeuille d'épargne suivi dans MoneyPilot.
 */
object SavingsMoves {
    private val PATTERNS = listOf(
        "TO COMPTE D EPARGNE", "FROM COMPTE D EPARGNE", "VERS COMPTE D EPARGNE", "DEPUIS COMPTE D EPARGNE",
        "TO SAVINGS", "FROM SAVINGS", "TO SAVINGS ACCOUNT", "FROM SAVINGS ACCOUNT",
        "TO COFFRE", "FROM COFFRE", "VERS COFFRE", "DEPUIS COFFRE", "TO VAULT", "FROM VAULT",
        "TO POCKET", "FROM POCKET", "INSTANT ACCESS SAVINGS",
        // Relevés Revolut en français : « À EUR Compte d'épargne », « À partir de EUR Compte d'épargne »
        "A EUR COMPTE D EPARGNE", "A PARTIR DE EUR COMPTE D EPARGNE", "DE EUR COMPTE D EPARGNE",
    )

    fun matches(label: String): Boolean {
        val f = " ${Text.fold(label)} "
        if (f.contains(" INTERETS ")) return false
        return PATTERNS.any { f.contains(" $it") }
    }

    /** Opérations importées, pas encore converties, qui ressemblent à un mouvement d'épargne. */
    fun candidates(txs: List<TransactionEntity>, excludeWalletId: Long? = null): List<TransactionEntity> =
        txs.filter {
            it.deletedAt == null && it.kind != TxKind.TRANSFER && it.walletId != excludeWalletId && !it.note.contains(TransferDetector.NO_TRANSFER_MARK) && matches(it.label)
        }
}

/**
 * Mouvements vers / depuis les placements Revolut (compte de courtage, robo-advisor, cryptos, or).
 * Ce sont des virements vers un portefeuille « Placements », pas des dépenses ni des revenus.
 */
object InvestMoves {
    private val PATTERNS = listOf(
        "TO ROBO PORTFOLIO", "FROM ROBO PORTFOLIO", "TO INVESTMENT ACCOUNT", "FROM INVESTMENT ACCOUNT",
        "TO MARGIN TRADING ACCOUNT", "FROM MARGIN TRADING ACCOUNT", "TO BROKERAGE", "FROM BROKERAGE",
        "VERS COMPTE DE COURTAGE", "DEPUIS COMPTE DE COURTAGE", "TO TRADING ACCOUNT", "FROM TRADING ACCOUNT",
        // Achat (« Exchanged to XAU », « Exchanged to USDC ») et revente (« Exchanged to EUR ») d'or ou de cryptos.
        "EXCHANGED TO", "ECHANGE EN", "CONVERTI EN",
    )

    fun matches(label: String): Boolean {
        val f = " ${Text.fold(label)} "
        return PATTERNS.any { f.contains(" $it") }
    }

    fun candidates(txs: List<TransactionEntity>, excludeWalletId: Long? = null): List<TransactionEntity> =
        txs.filter {
            it.deletedAt == null && it.kind != TxKind.TRANSFER && it.walletId != excludeWalletId && !it.note.contains(TransferDetector.NO_TRANSFER_MARK) && matches(it.label)
        }

    data class Summary(val valueCents: Long, val depositedCents: Long, val withdrawnCents: Long) {
        val netInCents get() = depositedCents - withdrawnCents
        /** Gain ou perte latente : valeur actuelle moins ce qui y a été mis (net des retraits). */
        val gainCents get() = valueCents - netInCents
    }

    fun summary(walletId: Long, balanceCents: Long, txs: List<TransactionEntity>): Summary {
        val legs = txs.filter { it.deletedAt == null && it.walletId == walletId && it.kind == TxKind.TRANSFER }
        return Summary(balanceCents, legs.filter { it.amountCents > 0 }.sumOf { it.amountCents }, legs.filter { it.amountCents < 0 }.sumOf { -it.amountCents })
    }
}

/**
 * Doublons créés par deux imports différents de la même opération (ex. après une reconnexion
 * bancaire qui change les références). Règle prudente : deux opérations identiques
 * (portefeuille, date, montant, libellé) importées DANS LE MÊME LOT sont légitimes
 * (deux cafés le même jour) ; ce qui dépasse ce nombre dans un autre lot est un doublon.
 */
object DuplicateFinder {
    fun extras(txs: List<TransactionEntity>): List<TransactionEntity> {
        val imported = txs.filter { it.deletedAt == null && it.importSource != null && it.kind != TxKind.TRANSFER }
        val out = mutableListOf<TransactionEntity>()
        imported.groupBy { listOf(it.walletId, it.dateEpochDay, it.amountCents, Text.fold(it.label)) }.values
            .filter { it.size > 1 }
            .forEach { group ->
                // Lots = créations à moins d'une minute d'écart.
                val batches = group.groupBy { it.createdAt / 60_000 }
                val legit = batches.values.maxOf { it.size }
                out += group.sortedBy { it.createdAt }.drop(legit)
            }
        return out
    }
}
