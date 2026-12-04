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

    data class Config(
        val mode: Mode = Mode.AUTO,
        val fixedDay: Int = 1,
        val paydays: List<LocalDate> = emptyList(),
        /** Avance et retard possibles de la prochaine paie, en jours, par rapport à « dernière paie + 1 mois ». */
        val window: Pair<Int, Int> = 0 to 0,
        /** Complément habituel (avance sur salaire) et clés des employeurs, pour l'attendre dans le montant sûr. */
        val extra: Salary.Extra? = null,
        val employerKeys: Set<String> = emptySet(),
    )

    /** Réglage complet : en mode automatique, la paie (et son éventuelle avance) est détectée dans les opérations. */
    fun config(mode: Mode, fixedDay: Int, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate = LocalDate.now()): Config {
        if (mode != Mode.AUTO) return Config(mode, fixedDay)
        val m = Salary.detect(txs, cats, today)
        return Config(mode, fixedDay, m.paydays, m.window, m.extra, m.employerKeys)
    }

    /** Écart au-delà duquel deux paies ne forment plus un cycle (paie manquante dans l'historique). */
    private const val MAX_GAP_DAYS = 45L
    /** Deux versements plus proches que ça sont la même paie (salaire versé en deux fois). */
    private const val MIN_SPACING_DAYS = 20L

    /** Dates de paie (début de période) : voir [Salary]. */
    fun detectPaydays(txs: List<TransactionEntity>, categories: List<CategoryEntity>, today: LocalDate = LocalDate.now()): List<LocalDate> =
        Salary.detect(txs, categories, today).paydays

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

    /**
     * Prochaine paie attendue : date probable, fenêtre habituelle (du plus tôt au plus tard observés),
     * late = le jour le plus tard est dépassé sans salaire.
     */
    data class NextPay(val date: LocalDate, val late: Boolean, val earliest: LocalDate = date, val latest: LocalDate = date)

    fun nextPay(cfg: Config, today: LocalDate): NextPay? = when (cfg.mode) {
        Mode.CALENDAR -> null
        Mode.FIXED -> {
            val d = cfg.fixedDay.coerceIn(1, 28)
            val thisMonth = today.withDayOfMonth(d)
            NextPay(if (thisMonth.isAfter(today)) thisMonth else thisMonth.plusMonths(1), false)
        }
        Mode.AUTO -> cfg.paydays.filter { !it.isAfter(today) }.maxOrNull()?.let { last ->
            val expected = last.plusMonths(1)
            val earliest = expected.plusDays(cfg.window.first.toLong())
            val latest = expected.plusDays(cfg.window.second.toLong())
            // Plus de 20 jours de retard : ce n'est plus une paie en retard, c'est un historique incomplet.
            if (ChronoUnit.DAYS.between(latest, today) > 20) null else NextPay(expected, today.isAfter(latest), earliest, latest)
        }
    }

    fun calendar(month: YearMonth) = DateRange(month.atDay(1), month.atEndOfMonth())

    fun isCalendar(r: DateRange) = r.start.dayOfMonth == 1 && r.end == YearMonth.from(r.start).atEndOfMonth()

    private val SHORT = arrayOf("janv.", "févr.", "mars", "avr.", "mai", "juin", "juil.", "août", "sept.", "oct.", "nov.", "déc.")
    fun short(d: LocalDate) = "${if (d.dayOfMonth == 1) "1er" else d.dayOfMonth} ${SHORT[d.monthValue - 1]}"

    /** « le 3 janv. » ou « entre le 2 et le 6 janv. ». */
    fun payWindow(n: NextPay): String = if (n.earliest == n.latest) "le ${short(n.date)}"
        else if (n.earliest.month == n.latest.month) "entre le ${if (n.earliest.dayOfMonth == 1) "1er" else n.earliest.dayOfMonth} et le ${short(n.latest)}"
        else "entre le ${short(n.earliest)} et le ${short(n.latest)}"

    /** « du 28 nov. au 27 déc. », vide pour un mois civil. */
    fun label(r: DateRange): String = if (isCalendar(r)) "" else "du ${short(r.start)} au ${short(r.end)}"
}
