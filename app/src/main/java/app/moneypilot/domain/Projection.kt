package app.moneypilot.domain

import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/**
 * Prévision du solde de chaque compte courant, jour par jour.
 * Base : le solde d'aujourd'hui, les mouvements qui reviennent chaque mois (salaire, loyer, virements vers le
 * compte joint, abonnements…) repérés dans les 6 derniers mois, les échéances saisies, et la moyenne des
 * autres dépenses des 90 derniers jours étalée sur chaque jour. C'est une estimation, pas une promesse.
 */
object Projection {
    /** rank : 0 pour le premier versement du mois, 1 pour le second (acompte puis solde). */
    data class Flow(val key: String, val label: String, val amountCents: Long, val dayOfMonth: Int, val rank: Int = 0)
    data class Point(val date: LocalDate, val balanceCents: Long)
    data class WalletForecast(
        val wallet: WalletEntity,
        val points: List<Point>,
        val flows: List<Flow>,
        /** Moyenne par jour de tout le reste (courses, virements variables entre comptes, petites rentrées) sur 6 mois. */
        val dailyVariableCents: Long,
        /** Précision constatée : écart typique entre prévision et solde réel sur les mois passés (null si trop peu d'historique). */
        val marginCents: Long? = null,
    ) {
        val min get() = points.minBy { it.balanceCents }
        val firstNegative get() = points.firstOrNull { it.balanceCents < 0 }
        /** Passage sous zéro au-delà de la marge d'erreur : là, le risque est réel. */
        val firstRisk get() = points.firstOrNull { it.balanceCents < -(marginCents ?: 0L) }
        val end get() = points.last()
    }

    private fun ym(t: TransactionEntity) = YearMonth.from(LocalDate.ofEpochDay(t.dateEpochDay))
    private fun signedKey(t: TransactionEntity) = (if (t.amountCents < 0) "-" else "+") + Text.merchantKey(t.label)

    /**
     * Mouvements mensuels d'un compte : même libellé, une ou deux fois par mois (salaire versé en acompte puis solde),
     * au moins 3 mois sur les 6 derniers, montant assez stable (25 % pour une dépense, 40 % pour une rentrée), encore actifs.
     */
    fun monthlyFlows(walletId: Long, txs: List<TransactionEntity>, today: LocalDate): List<Flow> {
        val from = YearMonth.from(today).minusMonths(6).atDay(1).toEpochDay()
        return txs.filter { it.deletedAt == null && it.walletId == walletId && it.dateEpochDay >= from && it.dateEpochDay <= today.toEpochDay() }
            .groupBy { (if (it.amountCents < 0) "-" else "+") + Text.merchantKey(it.label) }
            .flatMap { (k, l) ->
                if (k.length < 4) return@flatMap emptyList()
                val last = l.maxBy { it.dateEpochDay }
                if (today.toEpochDay() - last.dateEpochDay > 45) return@flatMap emptyList()
                val byMonth = l.groupBy(::ym).mapValues { (_, v) -> v.sortedBy { it.dateEpochDay } }
                if (byMonth.size < 3) return@flatMap emptyList()
                val counts = byMonth.values.map { it.size }.sorted()
                val per = counts[counts.size / 2]
                if (per > 2) return@flatMap emptyList()
                val full = byMonth.values.filter { it.size == per }
                if (full.size < 3) return@flatMap emptyList()
                val tolerance = if (k.startsWith("+")) 40 else 25
                (0 until per).mapNotNull { rank ->
                    val amounts = full.map { it[rank].amountCents }.sorted()
                    val median = amounts[amounts.size / 2]
                    if (abs(median) < 500) return@mapNotNull null
                    val close = amounts.count { abs(it - median) * 100 <= abs(median) * tolerance }
                    if (close * 10 < amounts.size * 6) return@mapNotNull null
                    val days = full.map { LocalDate.ofEpochDay(it[rank].dateEpochDay).dayOfMonth }.sorted()
                    Flow(k, last.label, median, days[days.size / 2], rank)
                }
            }
    }

    /**
     * Rejoue la prévision depuis des dates passées (il y a 30 à 90 jours) et la compare au solde réel des 30 jours suivants.
     * Renvoie l'écart que 3 prévisions sur 4 n'ont pas dépassé, arrondi à 10 €.
     */
    fun backtestMargin(w: WalletEntity, txs: List<TransactionEntity>, today: LocalDate): Long? {
        val mine = txs.filter { it.deletedAt == null && it.walletId == w.id }.sortedBy { it.dateEpochDay }
        if (mine.isEmpty()) return null
        val first = mine.first().dateEpochDay
        // Solde réel à une date : somme cumulée, recherche par dichotomie.
        val days = LongArray(mine.size) { mine[it].dateEpochDay }
        val cum = LongArray(mine.size).also { a -> var acc = 0L; mine.forEachIndexed { i, t -> acc += t.amountCents; a[i] = acc } }
        fun sumUpTo(e: Long): Long {
            var lo = 0; var hi = days.size
            while (lo < hi) { val m = (lo + hi) ushr 1; if (days[m] <= e) lo = m + 1 else hi = m }
            return if (lo == 0) 0L else cum[lo - 1]
        }
        val errors = ArrayList<Long>()
        for (back in listOf(30L, 45L, 60L, 75L, 90L)) {
            val start = today.minusDays(back)
            if (start.toEpochDay() - first < 120) continue
            val past = mine.filter { it.dateEpochDay <= start.toEpochDay() }
            val f = forecast(listOf(w), past, emptyList(), start, days = 30, withMargin = false).firstOrNull() ?: continue
            for (k in 5..30 step 5) {
                val d = start.plusDays(k.toLong())
                if (d.isAfter(today)) break
                val real = w.initialBalanceCents + sumUpTo(d.toEpochDay())
                errors += abs(f.points[k].balanceCents - real)
            }
        }
        if (errors.size < 6) return null
        val p75 = errors.sorted()[errors.size * 3 / 4]
        return (p75 + 999) / 1000 * 1000
    }

    const val HOUSEHOLD_ID = -1L

    /**
     * Tous les comptes courants réunis : les virements entre eux (vers le compte joint, par exemple) s'annulent,
     * ce qui rend la prévision bien plus fiable que compte par compte. Sert aux alertes.
     */
    fun household(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, today: LocalDate,
        days: Int = 60, pendingCents: Long = 0L,
    ): WalletForecast? {
        val cur = wallets.filter { !it.archived && it.type == WalletType.COURANT }
        if (cur.size < 2) return forecast(wallets, txs, rules, today, days, cur.firstOrNull()?.let { mapOf(it.id to pendingCents) } ?: emptyMap()).firstOrNull()
        val ids = cur.map { it.id }.toSet()
        val merged = WalletEntity(HOUSEHOLD_ID, "Comptes courants réunis", WalletType.COURANT, cur.sumOf { it.initialBalanceCents })
        val mtx = txs.filter { it.walletId in ids }.map { it.copy(walletId = HOUSEHOLD_ID) }
            // Un virement interne dont les deux moitiés sont sur des comptes courants ne change rien au total.
            .let { l -> val g = l.filter { it.transferGroupId != null }.groupBy { it.transferGroupId }.filterValues { it.size >= 2 }.keys; l.filter { it.transferGroupId !in g } }
        val mrules = rules.filter { it.walletId in ids }.map { it.copy(walletId = HOUSEHOLD_ID) }
        return forecast(listOf(merged), mtx, mrules, today, days, mapOf(HOUSEHOLD_ID to pendingCents)).firstOrNull()
    }

    fun forecast(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, today: LocalDate,
        days: Int = 60, pendingByWallet: Map<Long, Long> = emptyMap(), withMargin: Boolean = true,
    ): List<WalletForecast> {
        val balances = FinanceEngine.balances(wallets, txs)
        val active = txs.filter { it.deletedAt == null }
        return wallets.filter { !it.archived && it.type == WalletType.COURANT }.mapNotNull { w ->
            val mine = active.filter { it.walletId == w.id }
            if (mine.isEmpty()) return@mapNotNull null
            val flows = monthlyFlows(w.id, active, today)
            val flowKeys = flows.map { it.key.drop(1) }.toSet()
            // Tout le reste (courses, virements irréguliers entre comptes, petites rentrées) suit le rythme habituel du mois :
            // moyenne, jour du mois par jour du mois, sur les 6 derniers mois. Un compte vidé vers le compte joint juste après
            // la paie garde ainsi ce rythme au lieu d'une baisse régulière qui ferait croire à un découvert.
            val fromE = maxOf(today.minusDays(180).toEpochDay(), mine.minOf { it.dateEpochDay })
            val span = (today.toEpochDay() - fromE).coerceAtLeast(1)
            val flowKeySigned = flows.map { it.key }.toSet()
            val window = mine.filter { it.dateEpochDay >= fromE && it.dateEpochDay < today.toEpochDay() }
            val domSum = LongArray(32); val domCount = IntArray(32)
            for (e in fromE until today.toEpochDay()) domCount[LocalDate.ofEpochDay(e).dayOfMonth]++
            window.filter { (if (it.amountCents < 0) "-" else "+") + Text.merchantKey(it.label) !in flowKeySigned }
                .forEach { domSum[LocalDate.ofEpochDay(it.dateEpochDay).dayOfMonth] += it.amountCents }
            // Correction : ce que les mouvements mensuels modélisés n'expliquent pas (3e versement d'un mois, montant qui varie…).
            var modeled = 0L
            for (e in fromE until today.toEpochDay()) {
                val d = LocalDate.ofEpochDay(e)
                flows.forEach { f -> if (minOf(f.dayOfMonth, d.lengthOfMonth()) == d.dayOfMonth) modeled += f.amountCents }
            }
            val flowReal = window.filter { (if (it.amountCents < 0) "-" else "+") + Text.merchantKey(it.label) in flowKeySigned }.sumOf { it.amountCents }
            val correction = (flowReal - modeled) / span
            // Moins de 4 mois d'historique : pas assez de mois pour un rythme fiable, on répartit uniformément.
            val usePattern = span >= 120
            val uniform = window.filter { (if (it.amountCents < 0) "-" else "+") + Text.merchantKey(it.label) !in flowKeySigned }.sumOf { it.amountCents } / span
            fun residual(d: LocalDate): Long {
                if (!usePattern) return uniform + correction
                val dom = d.dayOfMonth
                var r = if (domCount[dom] > 0) domSum[dom] / domCount[dom] else 0L
                // Dernier jour d'un mois court : on ajoute les jours qui n'existent pas (29 à 31).
                if (dom == d.lengthOfMonth()) for (x in dom + 1..31) if (domCount[x] > 0) r += domSum[x] / domCount[x]
                return r + correction
            }
            val variable = window.sumOf { it.amountCents }.let { total -> (total - modeled) / span }
            // Échéances saisies, si elles ne doublonnent pas un mouvement mensuel repéré.
            val ruleFlows = rules.filter { it.walletId == w.id && Text.merchantKey(it.label) !in flowKeys }
            // Ce qui est déjà passé ce mois-ci ne sera pas compté une seconde fois.
            val thisMonth = mine.filter { ym(it) == YearMonth.from(today) }
            // Calculé une fois (et non pour chaque jour de la prévision).
            val thisMonthKeys = thisMonth.groupingBy(::signedKey).eachCount()
            val doneFlows = flows.filter { (thisMonthKeys[it.key] ?: 0) > it.rank }.toSet()
            val paidRules = thisMonth.mapNotNull { it.recurringRuleId }.toSet()
            fun alreadyThisMonth(f: Flow) = f in doneFlows

            var bal = (balances[w.id] ?: 0L) + (pendingByWallet[w.id] ?: 0L)
            val points = ArrayList<Point>(days + 1)
            points += Point(today, bal)
            for (i in 1..days) {
                val d = today.plusDays(i.toLong())
                val dom = d.dayOfMonth
                val last = d.lengthOfMonth()
                fun hits(day: Int) = minOf(day, last) == dom
                flows.forEach { f -> if (hits(f.dayOfMonth) && !(YearMonth.from(d) == YearMonth.from(today) && alreadyThisMonth(f))) bal += f.amountCents }
                ruleFlows.forEach { r ->
                    val started = r.active && !d.isBefore(LocalDate.ofEpochDay(r.startEpochDay)) && (r.endEpochDay == null || d.toEpochDay() <= r.endEpochDay)
                    val inMonth = YearMonth.from(d) == YearMonth.from(today)
                    val paid = inMonth && r.id in paidRules
                    if (started && hits(r.dayOfMonth) && !paid) bal += if (r.kind == TxKind.EXPENSE) -r.amountCents else r.amountCents
                }
                bal += residual(d)
                points += Point(d, bal)
            }
            WalletForecast(w, points, flows.sortedBy { it.dayOfMonth }, variable, if (withMargin) backtestMargin(w, active, today) else null)
        }
    }
}
