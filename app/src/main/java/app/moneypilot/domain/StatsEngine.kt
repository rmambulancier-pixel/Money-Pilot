package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.GoalEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.roundToInt

/** Période de calcul, bornes incluses. */
data class DateRange(val start: LocalDate, val end: LocalDate) {
    operator fun contains(d: LocalDate) = !d.isBefore(start) && !d.isAfter(end)
    val days: Long get() = ChronoUnit.DAYS.between(start, end) + 1
}

enum class PeriodType(val label: String) { WEEK("Semaine"), MONTH("Mois"), YEAR("Année") }

/**
 * Statistiques déterministes (fonctions pures). Virements internes toujours exclus,
 * corbeille toujours exclue.
 */
object StatsEngine {

    data class Totals(val incomeCents: Long, val expenseCents: Long) {
        val netCents get() = incomeCents - expenseCents
        /** Taux d'épargne en % (null si aucun revenu). */
        val savingsRatePct: Int? get() = if (incomeCents <= 0) null else ((netCents * 100.0) / incomeCents).roundToInt()
    }

    data class CategoryLine(val categoryId: Long?, val cents: Long, val previousCents: Long, val count: Int) {
        /** Évolution en % vs période précédente (null si rien avant). */
        val changePct: Int? get() = if (previousCents <= 0) null else (((cents - previousCents) * 100.0) / previousCents).roundToInt()
    }

    data class Bar(val label: String, val cents: Long, val current: Boolean)

    data class NeedsWants(val needsCents: Long, val wantsCents: Long, val uncategorizedCents: Long) {
        val total get() = needsCents + wantsCents + uncategorizedCents
        val wantsPct: Int get() = if (total == 0L) 0 else ((wantsCents * 100.0) / total).roundToInt()
    }

    fun range(type: PeriodType, anchor: LocalDate): DateRange = when (type) {
        PeriodType.WEEK -> {
            val start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            DateRange(start, start.plusDays(6))
        }
        PeriodType.MONTH -> YearMonth.from(anchor).let { DateRange(it.atDay(1), it.atEndOfMonth()) }
        PeriodType.YEAR -> DateRange(anchor.withDayOfYear(1), anchor.withDayOfYear(anchor.lengthOfYear()))
    }

    fun previous(type: PeriodType, anchor: LocalDate): DateRange = when (type) {
        PeriodType.WEEK -> range(type, anchor.minusWeeks(1))
        PeriodType.MONTH -> range(type, anchor.minusMonths(1))
        PeriodType.YEAR -> range(type, anchor.minusYears(1))
    }

    fun shift(type: PeriodType, anchor: LocalDate, delta: Long): LocalDate = when (type) {
        PeriodType.WEEK -> anchor.plusWeeks(delta)
        PeriodType.MONTH -> anchor.plusMonths(delta)
        PeriodType.YEAR -> anchor.plusYears(delta)
    }

    private fun TransactionEntity.date() = LocalDate.ofEpochDay(dateEpochDay)
    private fun TransactionEntity.ok() = deletedAt == null

    fun totals(txs: List<TransactionEntity>, r: DateRange): Totals {
        var inc = 0L; var exp = 0L
        txs.forEach { t ->
            if (!t.ok() || t.date() !in r) return@forEach
            when (t.kind) {
                TxKind.INCOME -> inc += t.amountCents
                TxKind.EXPENSE -> exp -= t.amountCents
                TxKind.TRANSFER -> Unit
            }
        }
        return Totals(inc, exp)
    }

    /** Variation en % d'une dépense entre deux périodes (null si base nulle). */
    fun changePct(current: Long, previous: Long): Int? =
        if (previous <= 0) null else (((current - previous) * 100.0) / previous).roundToInt()

    fun categoryBreakdown(txs: List<TransactionEntity>, r: DateRange, prev: DateRange): List<CategoryLine> {
        val cur = txs.filter { it.ok() && it.kind == TxKind.EXPENSE && it.date() in r }.groupBy { it.categoryId }
        val before = txs.filter { it.ok() && it.kind == TxKind.EXPENSE && it.date() in prev }
            .groupBy { it.categoryId }.mapValues { (_, l) -> l.sumOf { -it.amountCents } }
        return cur.map { (cat, l) -> CategoryLine(cat, l.sumOf { -it.amountCents }, before[cat] ?: 0L, l.size) }
            .sortedByDescending { it.cents }
    }

    /** Barres de dépenses : 7 jours (semaine), semaines du mois, ou 12 mois (année). */
    fun spendingBars(txs: List<TransactionEntity>, type: PeriodType, anchor: LocalDate, today: LocalDate, period: DateRange? = null): List<Bar> {
        val r = period ?: range(type, anchor)
        val exp = txs.filter { it.ok() && it.kind == TxKind.EXPENSE && it.date() in r }
        return when (type) {
            PeriodType.WEEK -> (0L until 7L).map { i ->
                val d = r.start.plusDays(i)
                Bar(d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.FRANCE).trimEnd('.').replaceFirstChar { it.titlecase() },
                    exp.filter { it.dateEpochDay == d.toEpochDay() }.sumOf { -it.amountCents }, d == today)
            }
            PeriodType.MONTH -> {
                // Semaines calendaires S1..S5 (S1 = jours 1 à 7, etc.)
                val weeks = ((r.days - 1) / 7 + 1).toInt()
                (0 until weeks).map { w ->
                    val from = r.start.plusDays(w * 7L)
                    val to = minOf(from.plusDays(6), r.end)
                    Bar("${from.dayOfMonth}–${to.dayOfMonth}", exp.filter { it.date() in DateRange(from, to) }.sumOf { -it.amountCents }, today in DateRange(from, to))
                }
            }
            PeriodType.YEAR -> (1..12).map { m ->
                val ym = YearMonth.of(r.start.year, m)
                Bar(ym.month.getDisplayName(java.time.format.TextStyle.NARROW_STANDALONE, Locale.FRANCE).uppercase(),
                    exp.filter { YearMonth.from(it.date()) == ym }.sumOf { -it.amountCents }, YearMonth.from(today) == ym)
            }
        }
    }

    fun needsWants(txs: List<TransactionEntity>, cats: List<CategoryEntity>, r: DateRange): NeedsWants {
        val essential = cats.filter { it.essential }.map { it.id }.toSet()
        var n = 0L; var w = 0L; var u = 0L
        txs.forEach { t ->
            if (!t.ok() || t.kind != TxKind.EXPENSE || t.date() !in r) return@forEach
            when {
                t.categoryId == null -> u -= t.amountCents
                t.categoryId in essential -> n -= t.amountCents
                else -> w -= t.amountCents
            }
        }
        return NeedsWants(n, w, u)
    }

    /**
     * Montant sûr à dépenser par jour jusqu'à la fin du mois :
     * reste à vivre prévisionnel / jours restants (aujourd'hui inclus). Jamais négatif.
     */
    /** Montant sûr par jour jusqu'à la fin de la période (veille de la prochaine paie). */
    fun safePerDay(projectedCents: Long, today: LocalDate, end: LocalDate): Long {
        val daysLeft = (java.time.temporal.ChronoUnit.DAYS.between(today, end) + 1).coerceAtLeast(1)
        return if (projectedCents <= 0) 0 else projectedCents / daysLeft
    }

    fun safePerDay(projectedCents: Long, today: LocalDate): Long {
        val daysLeft = YearMonth.from(today).lengthOfMonth() - today.dayOfMonth + 1
        return if (projectedCents <= 0) 0 else projectedCents / daysLeft
    }

    // ---------- Objectifs ----------

    data class GoalProgress(val goal: GoalEntity, val savedCents: Long, val monthlyNeededCents: Long?) {
        val ratio: Float get() = if (goal.targetCents <= 0) 0f else (savedCents.toFloat() / goal.targetCents).coerceIn(0f, 1f)
        val remainingCents: Long get() = (goal.targetCents - savedCents).coerceAtLeast(0)
        val reached: Boolean get() = savedCents >= goal.targetCents
    }

    fun goalProgress(goal: GoalEntity, wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate): GoalProgress {
        val saved = goal.walletId?.let { wid ->
            wallets.firstOrNull { it.id == wid }?.let { FinanceEngine.walletBalance(it, txs) }
        } ?: goal.savedCents
        val remaining = (goal.targetCents - saved).coerceAtLeast(0)
        val monthly = goal.deadlineEpochDay?.let { dl ->
            val deadline = LocalDate.ofEpochDay(dl)
            val months = ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(deadline)) + 1
            if (months <= 0) remaining else (remaining + months - 1) / months   // arrondi au centime supérieur
        }
        return GoalProgress(goal, saved, monthly)
    }

    // ---------- Bilan du mois ----------

    data class Recap(
        val month: YearMonth,
        val totals: Totals,
        val previousTotals: Totals,
        val expenseChangePct: Int?,
        val biggestRise: CategoryLine?,
        val biggestDrop: CategoryLine?,
        val topCategory: CategoryLine?,
        val largestExpense: TransactionEntity?,
        val budgetsKept: Int,
        val budgetsTotal: Int,
        val operationCount: Int,
        val needsWants: NeedsWants,
    )

    fun recap(
        txs: List<TransactionEntity>,
        cats: List<CategoryEntity>,
        budgets: List<app.moneypilot.data.db.BudgetEntity>,
        month: YearMonth,
    ): Recap {
        val r = DateRange(month.atDay(1), month.atEndOfMonth())
        val p = month.minusMonths(1).let { DateRange(it.atDay(1), it.atEndOfMonth()) }
        val t = totals(txs, r)
        val pt = totals(txs, p)
        val lines = categoryBreakdown(txs, r, p)
        val rises = lines.filter { it.previousCents > 0 && it.cents > it.previousCents }
        val drops = categoryBreakdown(txs, p, r) // catégories du mois précédent, comparées au mois courant
            .map { CategoryLine(it.categoryId, it.previousCents, it.cents, 0) }
            .filter { it.cents < it.previousCents }
        val status = FinanceEngine.budgetStatuses(budgets, txs, month)
        val inMonth = txs.filter { it.ok() && it.date() in r }
        return Recap(
            month = month,
            totals = t,
            previousTotals = pt,
            expenseChangePct = changePct(t.expenseCents, pt.expenseCents),
            biggestRise = rises.maxByOrNull { it.cents - it.previousCents },
            biggestDrop = drops.maxByOrNull { it.previousCents - it.cents },
            topCategory = lines.firstOrNull(),
            largestExpense = inMonth.filter { it.kind == TxKind.EXPENSE }.minByOrNull { it.amountCents },
            budgetsKept = status.count { !it.exceeded },
            budgetsTotal = status.size,
            operationCount = inMonth.count { it.kind != TxKind.TRANSFER },
            needsWants = needsWants(txs, cats, r),
        )
    }
}
