package app.moneypilot.domain

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate

/** Qui alimente le compte joint : tes virements internes d'un côté, les versements nommés de l'autre. */
object JointShare {
    data class Part(val who: String, val cents: Long, val count: Int)

    fun jointWallet(wallets: List<WalletEntity>): WalletEntity? =
        wallets.firstOrNull { !it.archived && (it.name.contains("&") || it.name.contains("joint", ignoreCase = true)) }

    fun contributions(txs: List<TransactionEntity>, walletId: Long, r: DateRange): List<Part> =
        txs.filter { it.deletedAt == null && it.walletId == walletId && it.amountCents > 0 && LocalDate.ofEpochDay(it.dateEpochDay) in r }
            .groupBy { t ->
                when {
                    t.kind == TxKind.TRANSFER -> "Toi (depuis tes comptes)"
                    else -> TransferDetector.firstName(t.label)?.lowercase()?.replaceFirstChar { it.titlecase() } ?: "Recharges et autres"
                }
            }
            .map { (who, l) -> Part(who, l.sumOf { it.amountCents }, l.size) }
            .sortedByDescending { it.cents }
}
