package app.moneypilot.domain

import app.moneypilot.data.db.TransactionEntity

/** Opérations sans catégorie regroupées par marchand, les plus lourdes d'abord. */
object Uncategorized {
    data class Group(val key: String, val label: String, val expense: Boolean, val count: Int, val totalCents: Long, val ids: List<Long>)

    fun groups(txs: List<TransactionEntity>): List<Group> =
        txs.filter { it.deletedAt == null && it.categoryId == null && it.kind != TxKind.TRANSFER }
            .groupBy { Text.merchantKey(it.label).ifEmpty { Text.fold(it.label) } to (it.kind == TxKind.EXPENSE) }
            .map { (k, l) -> Group(k.first, l.first().label, k.second, l.size, l.sumOf { kotlin.math.abs(it.amountCents) }, l.map { it.id }) }
            .sortedByDescending { it.totalCents }
}
