package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Ce qui rend un dépassement de budget « bizarre », et comment le lire :
 * - une dépense inhabituelle (facture annuelle, réparation) qui fait exploser un mois ;
 * - un remboursement reçu à part (ami, marchand) qui n'a pas été déduit de la dépense ;
 * - un plafond plus bas que ce que l'on dépense d'habitude.
 */
object BudgetInsights {

    private fun day(t: TransactionEntity) = LocalDate.ofEpochDay(t.dateEpochDay)
    private fun active(t: TransactionEntity) = t.deletedAt == null

    /**
     * Dépenses inhabituelles d'une catégorie sur la période : plus de 2,5 fois ce que ce marchand prélève d'habitude
     * (au moins 3 fois vu avant), ou, pour un marchand nouveau, plus de la moitié de ce que coûte la catégorie en
     * un mois ordinaire. Toujours au-dessus de 80 €.
     */
    fun unusual(txs: List<TransactionEntity>, categoryId: Long, period: DateRange): List<TransactionEntity> {
        val all = txs.filter { active(it) && it.kind == TxKind.EXPENSE && it.categoryId == categoryId }
        val inCat = all.filter { it.amountCents < 0 }
        // Une dépense remboursée (rentrée rattachée du même montant) n'a plus rien d'inhabituel : elle ne coûte rien.
        val refunds = all.filter { it.amountCents > 0 && day(it) in DateRange(period.start.minusDays(60), period.end.plusDays(60)) }
            .map { it.amountCents }.toMutableList()
        val before = inCat.filter { day(it).isBefore(period.start) && !day(it).isBefore(period.start.minusMonths(12)) }
        val monthly = before.groupBy { YearMonth.from(day(it)) }.values.map { l -> -l.sumOf { it.amountCents } }.sorted()
        val usualMonth = if (monthly.size >= 3) monthly[monthly.size / 2] else null
        return inCat.filter { day(it) in period && -it.amountCents >= 80_00 }.filter { t ->
            val key = Text.merchantKey(t.label)
            val past = before.filter { key.isNotBlank() && Text.merchantKey(it.label) == key }.sortedBy { it.dateEpochDay }
            val history = past.map { -it.amountCents }.sorted()
            // Inhabituel sur l'année ET sur les trois dernières fois : un prix qui a changé durablement redevient normal.
            val lastThree = past.takeLast(3).map { -it.amountCents }.sorted()
            when {
                history.size >= 3 -> -t.amountCents * 10 > history[history.size / 2] * 25 && -t.amountCents * 10 > lastThree[1] * 25
                usualMonth != null -> -t.amountCents * 2 > usualMonth
                else -> false
            }
        }.filter { !refunds.remove(-it.amountCents) }.sortedBy { it.amountCents }
    }

    /**
     * Ce que la catégorie coûte d'habitude par mois : moyenne des 6 derniers mois complets, dépenses inhabituelles
     * et remboursements liés compris (une dépense remboursée ne compte pas). Null avec moins de 3 mois d'historique.
     */
    fun typicalMonthly(txs: List<TransactionEntity>, categoryId: Long, today: LocalDate): Long? {
        val months = (1..6).map { YearMonth.from(today).minusMonths(it.toLong()) }
        val first = txs.filter(::active).minOfOrNull { it.dateEpochDay }?.let(LocalDate::ofEpochDay) ?: return null
        val full = months.filter { !it.atDay(1).isBefore(first) }
        if (full.size < 3) return null
        val inCat = txs.filter { active(it) && it.kind == TxKind.EXPENSE && it.categoryId == categoryId && YearMonth.from(day(it)) in full }
        val odd = full.flatMap { m -> unusual(txs, categoryId, DateRange(m.atDay(1), m.atEndOfMonth())) }
        val skip = odd.map { it.id }.toSet()
        // Le remboursement d'une dépense inhabituelle sort avec elle.
        val oddAmounts = odd.map { -it.amountCents }.toMutableList()
        val total = -inCat.filter { t ->
            when {
                t.id in skip -> false
                t.amountCents > 0 && oddAmounts.remove(t.amountCents) -> false
                else -> true
            }
        }.sumOf { it.amountCents }
        return total.coerceAtLeast(0) / full.size
    }

    /** Plafond conseillé quand le budget est nettement sous l'habitude (15 % de plus), arrondi à 10 € au-dessus. */
    fun suggestedLimit(typical: Long?, limit: Long): Long? {
        if (typical == null || typical * 100 <= limit * 115) return null
        return (typical + 9_99) / 10_00 * 10_00
    }

    /** Remboursement probable : une rentrée qui correspond à une ou deux dépenses déjà payées. */
    data class RefundMatch(val income: TransactionEntity, val expenses: List<TransactionEntity>, val reason: Reason) {
        /** Clé de refus : la rentrée (« ce n'est pas un remboursement »). */
        val key get() = income.id.toString()
        val expense get() = expenses.first()
    }

    enum class Reason { DATED, MERCHANT, WORD, EXACT }

    private val REFUND_WORDS = listOf("REFUND", "REMBOURSEMENT", "REMBOURSE", "AVOIR", "RETOUR", "ANNULATION", "RESTITUTION")
    /** Catégories de rentrées qui peuvent cacher un remboursement (un ami, l'employeur, un marchand) ; pas le salaire ni les ventes. */
    private val PERSON_INCOME = setOf("VIREMENTS RECUS", "REMBOURSEMENTS", "AUTRES REVENUS")
    private val WORK_EXPENSES = listOf("GASOIL", "GAZOLE", "CARBURANT", "ESSENCE", "AUTOROUTE", "PEAGE", "PARKING", "FRAIS", "REMBOURSEMENT")
    private val DATE_REF = Regex("""(?<![0-9])([0-3]?[0-9])[/.-]([01]?[0-9])(?:[/.-]((?:20)?[0-9]{2}))?(?![0-9])""")

    /** Date citée dans le libellé (« Remboursement gasoil 13/10/2026 », « Autoroute du 04/11 »), au plus tard le jour de la rentrée. */
    fun citedDate(label: String, received: LocalDate): LocalDate? = DATE_REF.findAll(label).firstNotNullOfOrNull { m ->
        val d = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt()
        val y = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
        runCatching {
            if (y != null) LocalDate.of(y, mo, d)
            else LocalDate.of(received.year, mo, d).let { if (it.isAfter(received)) it.minusYears(1) else it }
        }.getOrNull()?.takeIf { !it.isAfter(received) && ChronoUnit.DAYS.between(it, received) <= 90 }
    }

    /**
     * Rentrées des 60 derniers jours qui remboursent une dépense, par ordre de fiabilité :
     * 1. la date de la dépense est citée (« Remboursement gasoil 13/10/2026 » : 50 € ce jour-là, ou deux péages de 11 €) ;
     * 2. le marchand de la dépense est cité (« Refund from Amazon ») ;
     * 3. le mot remboursement, et une dépense du même montant à moins de 60 jours ;
     * 4. un montant au centime près (412,37 €), à moins de 30 jours, sans autre dépense du même montant à confondre.
     */
    fun refunds(txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate, dismissed: Set<String> = emptySet()): List<RefundMatch> {
        val name = cats.associate { it.id to Text.fold(it.name) }
        val from = today.minusDays(60).toEpochDay()
        val incomes = txs.filter { t -> active(t) && t.kind == TxKind.INCOME && t.amountCents >= 5_00 && t.dateEpochDay >= from &&
            t.id.toString() !in dismissed && t.categoryId?.let { c -> name[c] }.let { n ->
                n == null || n in PERSON_INCOME ||
                    // Frais remboursés par l'employeur (« Gasoil 08/10 », 55 €) : classés en salaire, mais sous le seuil d'une paie.
                    (n == "SALAIRE" && t.amountCents < Salary.MIN_CENTS && WORK_EXPENSES.any { w -> " ${Text.fold(t.label)} ".contains(" $w") })
            } }
        if (incomes.isEmpty()) return emptyList()
        // Une dépense déjà remboursée (rentrée rattachée du même montant, même catégorie) n'est plus proposée.
        val linked = txs.filter { active(it) && it.kind == TxKind.EXPENSE && it.amountCents > 0 && it.dateEpochDay >= from - 150 }
            .map { it.categoryId to it.amountCents }.toMutableList()
        val expenses = txs.filter { active(it) && it.kind == TxKind.EXPENSE && it.amountCents < 0 && it.dateEpochDay >= from - 150 }
            .sortedBy { it.dateEpochDay }.filter { e -> !linked.remove(e.categoryId to -e.amountCents) }
        fun gap(a: TransactionEntity, b: TransactionEntity) = kotlin.math.abs(a.dateEpochDay - b.dateEpochDay)
        val used = HashSet<Long>()
        return incomes.sortedBy { it.dateEpochDay }.mapNotNull { inc ->
            val free = expenses.filter { it.id !in used }
            val received = day(inc)
            val match: Pair<List<TransactionEntity>, Reason>? = citedDate(inc.label, received)?.let { d ->
                // Le jour cité d'abord, puis la veille ou le lendemain (date de passage en banque) ; une dépense, sinon deux.
                listOf(0, 1).asSequence().mapNotNull { tol ->
                    val near = free.filter { kotlin.math.abs(it.dateEpochDay - d.toEpochDay()) == tol.toLong() ||
                        (tol == 1 && it.dateEpochDay == d.toEpochDay()) }
                    near.firstOrNull { -it.amountCents == inc.amountCents }?.let { listOf(it) }
                        ?: near.indices.asSequence().flatMap { i -> (i + 1 until near.size).asSequence().map { j -> near[i] to near[j] } }
                            .firstOrNull { (a, b) -> a.categoryId == b.categoryId && -(a.amountCents + b.amountCents) == inc.amountCents }
                            ?.let { (a, b) -> listOf(a, b) }
                }.firstOrNull()?.let { it to Reason.DATED }
            } ?: run {
                val same = free.filter { -it.amountCents == inc.amountCents && gap(it, inc) <= 60 &&
                    !(it.dateEpochDay == inc.dateEpochDay && Text.fold(it.label) == Text.fold(inc.label)) }
                if (same.isEmpty()) return@run null
                // Un remboursement suit la dépense (deux jours de battement pour le passage en banque).
                val after = same.filter { it.dateEpochDay <= inc.dateEpochDay + 2 }
                val f = Text.fold(inc.label)
                // Même marchand : les clés marchand de la rentrée et de la dépense partagent un mot (« Refund Bouygues » / « Bouygues Telecom »).
                val incKey = Text.merchantKey(inc.label).split(' ').filter { it.length >= 4 }.toSet()
                val byMerchant = after.filter { e -> Text.merchantKey(e.label).split(' ').any { it.length >= 4 && it in incKey } }
                when {
                    byMerchant.isNotEmpty() -> listOf(byMerchant.minBy { gap(it, inc) }) to Reason.MERCHANT
                    after.isNotEmpty() && REFUND_WORDS.any { " $f ".contains(" $it") } -> listOf(after.minBy { gap(it, inc) }) to Reason.WORD
                    // Montant au centime près : un proche qui avance ou rembourse une facture précise, avant ou après.
                    inc.amountCents % 100 != 0L && inc.amountCents >= 20_00 ->
                        same.filter { gap(it, inc) <= 30 }.singleOrNull()?.let { listOf(it) to Reason.EXACT }
                    else -> null
                }
            }
            match?.let { (es, why) -> used += es.map { it.id }; RefundMatch(inc, es, why) }
        }
    }

}
