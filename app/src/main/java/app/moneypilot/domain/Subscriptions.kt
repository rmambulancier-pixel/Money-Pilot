package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/**
 * Abonnements : prélèvements qui reviennent chaque mois chez le même marchand pour un montant stable,
 * dans les catégories abonnements, assurances, énergie et frais bancaires. Un même marchand peut en avoir
 * plusieurs (Google Play à 10,99 € et à 22 €) : on regroupe par marchand PUIS par montant.
 */
object Subscriptions {
    val CATEGORIES = setOf("Télécom et abonnements", "Assurances", "Énergie", "Frais bancaires")

    data class Sub(
        val key: String, val label: String, val categoryId: Long?, val walletId: Long,
        val amountCents: Long, val lastDate: LocalDate, val count: Int, val firstDate: LocalDate,
    ) {
        val nextDate: LocalDate get() = lastDate.plusMonths(1)
        val yearlyCents get() = amountCents * 12
    }

    /** Prélèvement récent qui n'entre dans aucun abonnement connu. sameServiceAs : abonnement du même service (doublon probable). */
    data class NewCharge(val label: String, val amountCents: Long, val date: LocalDate, val sameServiceAs: Sub?)

    data class Report(val subs: List<Sub>, val newCharges: List<NewCharge>) {
        val monthlyCents get() = subs.sumOf { it.amountCents }
        val yearlyCents get() = monthlyCents * 12
    }

    /** Clé de service : mots du libellé sans doublon (« Google*google Play App » et « Google Play Apps » donnent GOOGLE PLAY). */
    fun serviceKey(label: String): String = Text.merchantKey(Text.fold(label).split(' ').distinct().joinToString(" "))

    private fun words(s: String) = Text.fold(s).split(' ').filter { it.length >= 3 && it.none(Char::isDigit) }.toSet()

    private fun ym(t: TransactionEntity) = YearMonth.from(LocalDate.ofEpochDay(t.dateEpochDay))
    private fun close(a: Long, b: Long, pct: Int) = abs(a - b) * 100 <= maxOf(a, b) * pct

    fun detect(txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate): Report {
        val ids = cats.filter { it.name in CATEGORIES }.map { it.id }.toSet()
        val tolerance = cats.filter { it.name == "Assurances" || it.name == "Énergie" }.map { it.id }.toSet()
        val from = YearMonth.from(today).minusMonths(6).atDay(1).toEpochDay()
        val pool = txs.filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && it.categoryId in ids && it.dateEpochDay >= from && it.dateEpochDay <= today.toEpochDay() }
        val used = HashSet<Long>()
        val subs = ArrayList<Sub>()
        val stale = ArrayList<Sub>()
        pool.groupBy { serviceKey(it.label) }.forEach { (key, l) ->
            if (key.length < 3) return@forEach
            // Regroupement par montant : chaque opération rejoint le premier groupe dont elle est proche.
            val clusters = ArrayList<MutableList<TransactionEntity>>()
            l.sortedBy { it.dateEpochDay }.forEach { t ->
                val pct = if (t.categoryId in tolerance) 12 else 3
                clusters.firstOrNull { c -> close(-c.last().amountCents, -t.amountCents, pct) }?.add(t) ?: clusters.add(mutableListOf(t))
            }
            clusters.forEach { c ->
                val months = c.map(::ym).distinct().size
                val last = c.maxBy { it.dateEpochDay }
                if (months < 2 || c.size > months * 3 / 2 + 1) return@forEach
                val sub = Sub(key, last.label, last.categoryId, last.walletId, -last.amountCents, LocalDate.ofEpochDay(last.dateEpochDay), c.size,
                    LocalDate.ofEpochDay(c.minOf { it.dateEpochDay }))
                // Sans prélèvement depuis plus de 40 jours : peut-être continué sous un autre libellé (voir plus bas), sinon arrêté.
                if (today.toEpochDay() - last.dateEpochDay > 40) stale += sub else subs += sub
                c.forEach { used += it.id }
            }
        }
        // Prélèvements des 35 derniers jours restés seuls : suite d'un abonnement sous un autre libellé, doublon, ou nouveauté.
        val recent = pool.filter { it.id !in used && today.toEpochDay() - it.dateEpochDay <= 35 }
        val news = ArrayList<NewCharge>()
        recent.sortedBy { it.dateEpochDay }.forEach { t ->
            val tw = words(t.label)
            // Même service : celui qui partage le plus de mots avec le libellé (Google One plutôt que Google Play).
            fun best(l: List<Sub>) = l.map { it to words(it.label).count { w -> w in tw } }.filter { it.second >= 1 && serviceKey(it.first.label).split(' ').all { w -> w in tw } }
                .maxByOrNull { it.second }?.first
            val d = LocalDate.ofEpochDay(t.dateEpochDay)
            val cont = (subs + stale).filter { close(it.amountCents, -t.amountCents, 3) }.let(::best)
            if (cont != null) {
                val updated = cont.copy(lastDate = maxOf(d, cont.lastDate), label = t.label, count = cont.count + 1)
                if (cont in stale) { stale.remove(cont); subs += updated } else subs[subs.indexOf(cont)] = updated
                return@forEach
            }
            news += NewCharge(t.label, -t.amountCents, d, best(subs))
        }
        return Report(subs.sortedByDescending { it.amountCents }, news.filter { it.amountCents >= 300 })
    }
}
