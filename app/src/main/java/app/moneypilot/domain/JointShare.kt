package app.moneypilot.domain

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate

/** Qui alimente le compte joint : tes virements internes d'un côté, les versements nommés de l'autre. */
object JointShare {
    data class Part(val who: String, val cents: Long, val count: Int)

    const val MOI = "Toi (depuis tes comptes)"
    const val AUTRES = "Recharges et autres"

    private fun looksJoint(s: String) = s.contains("&") || s.contains("joint", ignoreCase = true) || s.contains("commun", ignoreCase = true)

    /**
     * Le compte joint est reconnu à son nom, ou au nom d'origine du compte à la banque
     * (conservé dans la liaison bancaire, donc insensible à un renommage du portefeuille).
     */
    fun jointWallet(wallets: List<WalletEntity>, links: List<app.moneypilot.data.db.BankLinkEntity> = emptyList()): WalletEntity? {
        val active = wallets.filter { !it.archived }
        return active.firstOrNull { looksJoint(it.name) }
            ?: links.firstOrNull { looksJoint(it.accountLabel) }?.let { l -> active.firstOrNull { it.id == l.walletId } }
    }

    /** Note posée à la synchro sur un crédit portant un code commerçant : un remboursement sur la carte, pas un apport. */
    const val REMBOURSEMENT_CARTE = "Remboursement carte"

    private val ENSEIGNES = listOf("LECLERC", "CARREFOUR", "INTERMARCHE", "LIDL", "ALDI", "AUCHAN", "AMAZON", "DECATHLON",
        "INTERSPORT", "KIABI", "GEMO", "IKEA", "BOUYGUES", "ORANGE", "PETROLEC", "TOTALENERGIES", "VINCI") // Ni Apple ni Google : leurs « Pay » servent aux rechargements.

    fun estRemboursement(t: TransactionEntity): Boolean {
        if (t.note.startsWith(REMBOURSEMENT_CARTE)) return true
        val mots = " ${Text.fold(t.label)} "
        return ENSEIGNES.any { mots.contains(" $it ") }
    }

    fun contributions(txs: List<TransactionEntity>, walletId: Long, r: DateRange): List<Part> =
        txs.filter { it.deletedAt == null && it.walletId == walletId && it.amountCents > 0 && LocalDate.ofEpochDay(it.dateEpochDay) in r }
            .filter { it.kind == TxKind.TRANSFER || !estRemboursement(it) }
            .groupBy { t ->
                when {
                    t.kind == TxKind.TRANSFER -> MOI
                    else -> TransferDetector.firstName(t.label)?.lowercase()?.replaceFirstChar { it.titlecase() } ?: AUTRES
                }
            }
            .map { (who, l) -> Part(who, l.sumOf { it.amountCents }, l.size) }
            .sortedByDescending { it.cents }
}
