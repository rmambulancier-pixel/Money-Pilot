package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Mois aligné sur la paie. Un cycle va du jour de paie à la veille de la paie suivante.
 *
 * Chaque cycle porte le nom du mois qui contient son 15 : une paie du 28 novembre ouvre le
 * cycle « décembre » (28/11 → 27/12), c'est l'argent de décembre.
 */
object PayCycle {

    enum class Mode(val label: String) {
        CALENDAR("Mois civil (du 1er au 31)"),
        AUTO("De paie à paie (détection automatique)"),
        FIXED("Jour fixe"),
    }

    data class Config(val mode: Mode = Mode.AUTO, val fixedDay: Int = 1, val paydays: List<LocalDate> = emptyList())

    /** Écart au-delà duquel deux paies ne forment plus un cycle (paie manquante dans l'historique). */
    private const val MAX_GAP_DAYS = 45L
    /** Deux versements plus proches que ça sont la même paie (salaire versé en deux fois). */
    private const val MIN_SPACING_DAYS = 20L

    /**
     * Dates de paie : rentrées de la catégorie Salaire, assez grosses (40 % de la paie habituelle),
     * une seule par période de 20 jours (la plus grosse).
     */
    fun detectPaydays(txs: List<TransactionEntity>, categories: List<CategoryEntity>): List<LocalDate> {
        val salaryIds = categories.filter { it.name.equals("Salaire", ignoreCase = true) }.map { it.id }.toSet()
        if (salaryIds.isEmpty()) return emptyList()
        val salaries = txs.filter { it.deletedAt == null && it.kind == TxKind.INCOME && it.categoryId in salaryIds && it.amountCents > 0 }
        if (salaries.isEmpty()) return emptyList()
        val biggestByMonth = salaries.groupBy { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }
            .values.map { l -> l.maxOf { it.amountCents } }.sorted()
        val usual = biggestByMonth[biggestByMonth.size / 2]
        val big = salaries.filter { it.amountCents * 10 >= usual * 4 }.sortedBy { it.dateEpochDay }
        val kept = ArrayList<TransactionEntity>()
        for (t in big) {
            val last = kept.lastOrNull()
            if (last != null && t.dateEpochDay - last.dateEpochDay < MIN_SPACING_DAYS) {
                if (t.amountCents > last.amountCents) kept[kept.size - 1] = t
            } else kept += t
        }
        return kept.map { LocalDate.ofEpochDay(it.dateEpochDay) }.distinct()
    }

    /**
     * Paies passées et à venir. Une paie attendue mais pas encore arrivée est repoussée à demain :
     * le cycle en cours s'allonge tant que le salaire n'est pas tombé.
     */
    fun timeline(paydays: List<LocalDate>, today: LocalDate): List<LocalDate> {
        if (paydays.isEmpty()) return emptyList()
        val past = paydays.filter { !it.isAfter(today) }.sorted()
        val last = past.lastOrNull() ?: return paydays.sorted()
        val future = ArrayList<LocalDate>()
        var next = last.plusMonths(1)
        if (!next.isAfter(today)) next = today.plusDays(1)
        repeat(24) { future += next; next = next.plusMonths(1) }
        return past + future
    }

    fun range(month: YearMonth, cfg: Config, today: LocalDate): DateRange = when (cfg.mode) {
        Mode.CALENDAR -> calendar(month)
        Mode.FIXED -> {
            val d = cfg.fixedDay.coerceIn(1, 28)
            if (d == 1) calendar(month) else {
                val startMonth = if (d <= 15) month else month.minusMonths(1)
                val start = startMonth.atDay(d)
                DateRange(start, start.plusMonths(1).minusDays(1))
            }
        }
        Mode.AUTO -> {
            val line = timeline(cfg.paydays, today)
            val anchor = month.atDay(15)
            val i = line.indexOfLast { !it.isAfter(anchor) }
            if (i < 0 || i + 1 >= line.size) calendar(month) else {
                val start = line[i]
                val end = line[i + 1].minusDays(1)
                if (ChronoUnit.DAYS.between(start, line[i + 1]) > MAX_GAP_DAYS || ChronoUnit.DAYS.between(start, anchor) > MAX_GAP_DAYS) calendar(month)
                else DateRange(start, end)
            }
        }
    }

    /** Le cycle (nommé par son mois) qui contient ce jour. */
    fun monthOf(day: LocalDate, cfg: Config, today: LocalDate = day): YearMonth {
        val base = YearMonth.from(day)
        return listOf(base, base.plusMonths(1), base.minusMonths(1)).firstOrNull { day in range(it, cfg, today) } ?: base
    }

    /** Prochaine paie attendue ; late = la date habituelle est passée sans salaire. */
    data class NextPay(val date: LocalDate, val late: Boolean)

    fun nextPay(cfg: Config, today: LocalDate): NextPay? = when (cfg.mode) {
        Mode.CALENDAR -> null
        Mode.FIXED -> {
            val d = cfg.fixedDay.coerceIn(1, 28)
            val thisMonth = today.withDayOfMonth(d)
            NextPay(if (thisMonth.isAfter(today)) thisMonth else thisMonth.plusMonths(1), false)
        }
        Mode.AUTO -> cfg.paydays.filter { !it.isAfter(today) }.maxOrNull()?.let { last ->
            val expected = last.plusMonths(1)
            // Plus de 20 jours de retard : ce n'est plus une paie en retard, c'est un historique incomplet.
            if (ChronoUnit.DAYS.between(expected, today) > 20) null else NextPay(expected, !expected.isAfter(today))
        }
    }

    fun calendar(month: YearMonth) = DateRange(month.atDay(1), month.atEndOfMonth())

    fun isCalendar(r: DateRange) = r.start.dayOfMonth == 1 && r.end == YearMonth.from(r.start).atEndOfMonth()

    private val SHORT = arrayOf("janv.", "févr.", "mars", "avr.", "mai", "juin", "juil.", "août", "sept.", "oct.", "nov.", "déc.")
    fun short(d: LocalDate) = "${if (d.dayOfMonth == 1) "1er" else d.dayOfMonth} ${SHORT[d.monthValue - 1]}"

    /** « du 28 nov. au 27 déc. », vide pour un mois civil. */
    fun label(r: DateRange): String = if (isCalendar(r)) "" else "du ${short(r.start)} au ${short(r.end)}"
}
