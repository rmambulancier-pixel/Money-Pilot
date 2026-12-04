package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import java.time.LocalDate
import java.time.YearMonth

/**
 * Salaire, y compris versé en plusieurs fois (règlement en début de mois, avance en cours de mois).
 *
 * - L'employeur se reconnaît à ses versements déjà classés en Salaire : un versement du même employeur arrive
 *   sans catégorie, il compte quand même (et il est classé).
 * - Les jours de versement sont regroupés (un versement par groupe et par mois) : le groupe présent le plus de mois
 *   (à égalité, le plus gros) donne le jour de paie, celui qui ouvre la période. Les autres groupes réguliers sont des
 *   compléments (avance).
 * - En dessous de 100 €, un versement de l'employeur est un remboursement de frais (carburant, péage) : ignoré.
 */
object Salary {
    const val MIN_CENTS = 100_00L
    private const val JOIN_DAYS = 6
    private const val MIN_GAP_DAYS = 20

    /** Complément habituel (avance) : jour du mois et montant médians. */
    data class Extra(val day: Int, val cents: Long, val months: Int)

    data class Model(
        val paydays: List<LocalDate>,
        /** Décalage possible de la prochaine paie par rapport à « dernière paie + 1 mois » : (avance, retard) en jours. */
        val window: Pair<Int, Int> = 0 to 0,
        val extra: Extra? = null,
        val employerKeys: Set<String> = emptySet(),
    )

    fun salaryCategoryIds(cats: List<CategoryEntity>) = cats.filter { Text.fold(it.name) == "SALAIRE" }.map { it.id }.toSet()

    /** Clés marchand des employeurs : versements classés Salaire d'au moins 100 €. */
    fun employerKeys(txs: List<TransactionEntity>, cats: List<CategoryEntity>): Set<String> {
        val ids = salaryCategoryIds(cats)
        if (ids.isEmpty()) return emptySet()
        return txs.asSequence().filter { it.deletedAt == null && it.kind == TxKind.INCOME && it.categoryId in ids && it.amountCents >= MIN_CENTS }
            .map { Text.merchantKey(it.label) }.filter { it.length >= 3 }.toSet()
    }

    fun isSalary(t: TransactionEntity, salaryIds: Set<Long>, keys: Set<String>): Boolean =
        t.deletedAt == null && t.kind == TxKind.INCOME && t.amountCents >= MIN_CENTS &&
            (t.categoryId in salaryIds || (t.categoryId == null && Text.merchantKey(t.label) in keys))

    private fun day(t: TransactionEntity) = LocalDate.ofEpochDay(t.dateEpochDay)

    /** Écart signé entre deux jours du mois, sur un cercle de 31 jours (le 30 et le 2 sont à 3 jours). */
    private fun circ(a: Int, b: Int): Int { var d = a - b; if (d > 15) d -= 31; if (d < -15) d += 31; return d }

    private class Group(val pays: MutableList<TransactionEntity>) {
        val center: Int get() = pays.map { day(it).dayOfMonth }.sorted()[pays.size / 2]
        val months: Int get() = pays.map { YearMonth.from(day(it)) }.distinct().size
        val median: Long get() = pays.map { it.amountCents }.sorted()[pays.size / 2]
    }

    /**
     * Regroupe les versements par jour du mois, dans l'ordre chronologique : un versement rejoint le groupe dont le jour
     * habituel est le plus proche (6 jours au plus, sur le cercle du mois), à condition que ce groupe n'ait rien reçu
     * depuis 20 jours. Règlement du 2 au 6 et avance du 8 au 12 forment ainsi deux groupes, même s'ils se touchent.
     */
    private fun groups(pays: List<TransactionEntity>): List<Group> {
        val out = ArrayList<Group>()
        for (t in pays.sortedBy { it.dateEpochDay }) {
            val d = day(t).dayOfMonth
            val g = out.asSequence()
                .filter { g -> t.dateEpochDay - g.pays.last().dateEpochDay >= MIN_GAP_DAYS }
                .map { g -> g to kotlin.math.abs(circ(d, g.center)) }
                .filter { it.second <= JOIN_DAYS }
                .minByOrNull { it.second }?.first
            if (g != null) g.pays += t else out += Group(mutableListOf(t))
        }
        return out
    }

    fun detect(txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate = LocalDate.now()): Model {
        val ids = salaryCategoryIds(cats)
        val keys = employerKeys(txs, cats)
        val recentFrom = today.minusMonths(12).toEpochDay()
        val pays = txs.filter { isSalary(it, ids, keys) }.sortedBy { it.dateEpochDay }
        if (pays.isEmpty()) return Model(emptyList(), employerKeys = keys)
        val gs = groups(pays)
        fun recentMonths(g: Group) = g.pays.filter { it.dateEpochDay >= recentFrom }.map { YearMonth.from(day(it)) }.distinct().size
        val main = gs.maxWith(compareBy<Group>({ recentMonths(it) }, { it.months }, { it.median }))

        // Une paie par mois : le plus gros versement du groupe principal dans une fenêtre de 20 jours.
        val kept = ArrayList<TransactionEntity>()
        for (t in main.pays.sortedBy { it.dateEpochDay }) {
            val last = kept.lastOrNull()
            if (last != null && t.dateEpochDay - last.dateEpochDay < 20) { if (t.amountCents > last.amountCents) kept[kept.size - 1] = t } else kept += t
        }
        val paydays = kept.map { day(it) }

        // Fenêtre : la prochaine paie peut tomber entre (jour le plus tôt) et (jour le plus tard) observés ces 12 derniers mois.
        val recent = kept.filter { it.dateEpochDay >= recentFrom }.ifEmpty { kept }
        val c = main.center
        val offsets = recent.map { circ(day(it).dayOfMonth, c) }
        val lastOffset = circ(paydays.last().dayOfMonth, c)
        val window = (offsets.min() - lastOffset) to (offsets.max() - lastOffset)

        // Complément régulier (avance) : autre groupe présent au moins 3 des 6 derniers mois.
        val sixMonths = today.minusMonths(6).toEpochDay()
        val extra = gs.filter { it !== main }.mapNotNull { g ->
            val recentPays = g.pays.filter { it.dateEpochDay >= sixMonths }
            val months = recentPays.map { YearMonth.from(day(it)) }.distinct().size
            if (months < 3) null else Extra(Group(recentPays.toMutableList()).center, Group(recentPays.toMutableList()).median, months)
        }.maxByOrNull { it.months }

        return Model(paydays, window, extra, keys)
    }

    /**
     * Complément attendu dans la période en cours et pas encore reçu (date estimée, montant), sinon null.
     * Reçu = un versement de salaire d'au moins la moitié du montant habituel, hors paie d'ouverture.
     */
    fun expectedExtra(extra: Extra?, employerKeys: Set<String>, period: DateRange, txs: List<TransactionEntity>, cats: List<CategoryEntity>,
        today: LocalDate): Pair<LocalDate, Long>? {
        val e = extra ?: return null
        if (today.isAfter(period.end)) return null
        val ids = salaryCategoryIds(cats)
        val received = txs.any { t ->
            isSalary(t, ids, employerKeys) && LocalDate.ofEpochDay(t.dateEpochDay) in period &&
                LocalDate.ofEpochDay(t.dateEpochDay) != period.start && t.amountCents * 2 >= e.cents
        }
        if (received) return null
        // Le jour habituel dans la période : le mois de début, sinon le suivant.
        val candidates = listOf(YearMonth.from(period.start), YearMonth.from(period.start).plusMonths(1))
            .map { it.atDay(e.day.coerceAtMost(it.lengthOfMonth())) }
        val date = candidates.firstOrNull { it in period && it.isAfter(period.start) } ?: return null
        return (if (date.isBefore(today)) today else date) to e.cents
    }
}
