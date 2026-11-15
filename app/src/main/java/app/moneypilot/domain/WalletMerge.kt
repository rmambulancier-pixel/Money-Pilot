package app.moneypilot.domain

import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity

/**
 * Portefeuilles en double : même compte bancaire importé deux fois dans deux portefeuilles
 * (typiquement après une reconnexion où « Créer un nouveau portefeuille » a été choisi).
 */
object WalletMerge {

    private fun key(t: TransactionEntity) = Triple(t.dateEpochDay, t.amountCents, Text.fold(t.label))

    data class Plan(val keepId: Long, val removeId: Long, val moveIds: List<Long>, val dropIds: List<Long>)

    /**
     * Fusion de [remove] dans [keep] : une opération de [remove] déjà présente dans [keep]
     * (même référence bancaire, ou même date + montant + libellé, comptés un à un) est écartée ;
     * les autres sont déplacées.
     */
    fun plan(keep: Long, remove: Long, txs: List<TransactionEntity>): Plan {
        val inKeep = txs.filter { it.walletId == keep && it.deletedAt == null }
        val ids = inKeep.mapNotNull { it.externalId }.toMutableSet()
        val counts = inKeep.groupingBy { key(it) }.eachCount().toMutableMap()
        val move = mutableListOf<Long>(); val drop = mutableListOf<Long>()
        txs.filter { it.walletId == remove }.sortedBy { it.id }.forEach { t ->
            val k = key(t)
            when {
                t.externalId != null && t.externalId in ids -> drop += t.id
                t.deletedAt == null && t.kind != TxKind.TRANSFER && (counts[k] ?: 0) > 0 -> { counts[k] = counts[k]!! - 1; drop += t.id }
                else -> { move += t.id; t.externalId?.let { ids += it } }
            }
        }
        return Plan(keep, remove, move, drop)
    }

    data class Suggestion(val keep: WalletEntity, val remove: WalletEntity, val overlap: Int)

    /**
     * Repère les paires de portefeuilles dont les opérations importées se recouvrent à plus de 50 %.
     * Le portefeuille conservé est celui relié à la banque le plus récemment (sinon celui qui a le plus d'opérations).
     */
    fun suggestions(wallets: List<WalletEntity>, txs: List<TransactionEntity>, links: List<BankLinkEntity>): List<Suggestion> {
        val byWallet = txs.filter { it.deletedAt == null && it.importSource != null && it.kind != TxKind.TRANSFER }
            .groupBy { it.walletId }.mapValues { (_, l) -> l.groupingBy { key(it) }.eachCount() }
        val active = wallets.filter { !it.archived && (byWallet[it.id]?.size ?: 0) >= 3 }
        val out = mutableListOf<Suggestion>()
        val used = mutableSetOf<Long>()
        for (i in active.indices) for (j in i + 1 until active.size) {
            val a = active[i]; val b = active[j]
            if (a.id in used || b.id in used) continue
            val ca = byWallet[a.id]!!; val cb = byWallet[b.id]!!
            val common = ca.entries.sumOf { (k, n) -> minOf(n, cb[k] ?: 0) }
            val smaller = minOf(ca.values.sum(), cb.values.sum())
            if (smaller > 0 && common * 2 > smaller) {
                fun score(w: WalletEntity) = links.filter { it.walletId == w.id }.maxOfOrNull { it.validUntilMillis } ?: 0L
                val (keep, remove) = when {
                    score(a) != score(b) -> if (score(a) > score(b)) a to b else b to a
                    else -> if (ca.values.sum() >= cb.values.sum()) a to b else b to a
                }
                out += Suggestion(keep, remove, common); used += a.id; used += b.id
            }
        }
        return out
    }

    /** Nom lisible pour un compte bancaire dont le « nom » est celui du ou des titulaires. */
    fun friendlyName(bank: String, accountName: String?): String {
        val n = accountName?.trim().orEmpty()
        val joint = n.contains("&") || Regex("\\bET\\b", RegexOption.IGNORE_CASE).containsMatchIn(n) || n.contains("joint", ignoreCase = true)
        val holderLike = n.isEmpty() || n == n.uppercase() || n.split(' ').size in 2..8 && !n.contains("compte", ignoreCase = true)
        return when {
            joint -> "$bank Joint"
            holderLike -> "$bank Personnel"
            else -> n.take(40)
        }
    }
}
