package app.moneypilot.domain

import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Coach de gestion : indicateurs et conseils calculés (fonctions pures, aucune IA).
 * Base : les 3 derniers mois complets ayant des données.
 */
object Insights {
    const val SAVINGS_CATEGORY = "Épargne et investissements"

    data class Recurring(val key: String, val label: String, val categoryId: Long?, val monthlyCents: Long, val occurrences: Int,
        val walletId: Long = 0, val dayOfMonth: Int = 1) {
        val yearlyCents get() = monthlyCents * 12
    }

    /** Entrées et sorties d'un mois complet (sorties hors épargne et investissements). */
    data class MonthFlow(val month: YearMonth, val incomeCents: Long, val expenseCents: Long, val investedCents: Long) {
        val netCents get() = incomeCents - expenseCents
    }

    /** Prélèvement régulier dont le montant vient d'augmenter. */
    /** duplicate : l'ancien prix est encore prélevé à côté du nouveau, c'est sans doute un second abonnement. */
    data class PriceChange(val key: String, val label: String, val categoryId: Long?, val beforeCents: Long, val afterCents: Long, val dateEpochDay: Long,
        val duplicate: Boolean = false) {
        val pct get() = ((afterCents - beforeCents) * 100 / beforeCents).toInt()
        val yearlyExtraCents get() = (afterCents - beforeCents) * 12
    }

    private val FR = java.util.Locale.FRENCH
    fun monthName(m: YearMonth): String = m.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, FR)

    /** « octobre 2026 » ou « août à octobre 2026 » (« décembre 2025 à février 2026 » si l'année change). */
    fun periodLabel(months: List<YearMonth>): String {
        if (months.isEmpty()) return ""
        val a = months.min(); val b = months.max()
        return when {
            a == b -> "${monthName(a)} ${a.year}"
            a.year == b.year -> "${monthName(a)} à ${monthName(b)} ${b.year}"
            else -> "${monthName(a)} ${a.year} à ${monthName(b)} ${b.year}"
        }
    }

    /** Catégories où une hausse de prix d'un prélèvement régulier est significative même si le montant varie un peu. */
    private val CONTRACT_CATEGORIES = setOf("Télécom et abonnements", "Assurances", "Logement", "Énergie", "Crédits", "Frais bancaires", "Enfants et famille")

    /**
     * Hausses de prix : dernier paiement mensuel plus cher que le prix habituel.
     * Le prix habituel doit être stable : identique au centime sur les paiements précédents (et pas un montant rond),
     * ou à 3 % près pour un contrat (assurance, forfait, énergie…). Ça écarte les courses et le carburant.
     */
    fun priceIncreases(txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate): List<PriceChange> {
        val from = YearMonth.from(today).minusMonths(8).atDay(1).toEpochDay()
        val contract = cats.filter { it.name in CONTRACT_CATEGORIES }.map { it.id }.toSet()
        return txs.filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && it.dateEpochDay >= from && it.dateEpochDay <= today.toEpochDay() }
            .groupBy { Text.merchantKey(it.label) }
            .mapNotNull { (k, all) ->
                if (k.length < 3) return@mapNotNull null
                val l = all.sortedBy { it.dateEpochDay }
                val months = l.map { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }.distinct().size
                // Une fois par mois (au plus un mois sur cinq avec deux passages), à date fixe.
                if (months < 3 || l.size * 5 > months * 6) return@mapNotNull null
                if (!regularDays(l.map { LocalDate.ofEpochDay(it.dateEpochDay).dayOfMonth })) return@mapNotNull null
                val last = l.last()
                if (today.toEpochDay() - last.dateEpochDay > 40) return@mapNotNull null
                val lastYm = YearMonth.from(LocalDate.ofEpochDay(last.dateEpochDay))
                val prev = l.filter { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) < lastYm }.takeLast(3).map { -it.amountCents }
                if (prev.size < 2) return@mapNotNull null
                val before = prev.sorted()[prev.size / 2]
                val after = -last.amountCents
                if (before < 100) return@mapNotNull null
                // Montant rond (50,00 €) répété : souvent un plein ou un retrait, pas un prix. Accepté seulement pour un contrat.
                val identical = prev.size >= 3 && prev.all { it == before } && (before % 100 != 0L || last.categoryId in contract)
                val stableContract = last.categoryId in contract && prev.all { abs(it - before) * 100 <= before * 3 }
                if (!identical && !stableContract) return@mapNotNull null
                if (after * 100 < before * 104 || after - before < 50 || after > before * 3) return@mapNotNull null
                val dup = l.any { it !== last && abs(-it.amountCents - before) * 100 <= before * 3 && abs(it.dateEpochDay - last.dateEpochDay) <= 20 }
                PriceChange(k, last.label, last.categoryId, before, after, last.dateEpochDay, dup)
            }.sortedByDescending { it.yearlyExtraCents }
    }

    /** Épargne d'un mois : ce qui est entré sur les comptes d'épargne et ce qui en est ressorti. */
    data class SavingsMonth(val month: YearMonth, val inCents: Long, val outCents: Long, val withdrawals: Int) {
        val keptCents get() = inCents - outCents
    }

    fun savingsFlows(wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate, months: Int = 6): List<SavingsMonth> {
        val ids = wallets.filter { it.type == WalletType.EPARGNE && !it.archived }.map { it.id }.toSet()
        if (ids.isEmpty()) return emptyList()
        val cur = YearMonth.from(today)
        return (months - 1 downTo 0).map { cur.minusMonths(it.toLong()) }.map { m ->
            val l = txs.filter { it.deletedAt == null && it.walletId in ids && YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) == m }
            SavingsMonth(m, l.filter { it.amountCents > 0 }.sumOf { it.amountCents }, l.filter { it.amountCents < 0 }.sumOf { -it.amountCents },
                l.count { it.amountCents < 0 })
        }.filter { it.inCents > 0 || it.outCents > 0 }
    }

    /** Retraits de l'épargne sur les 7 derniers jours : (nombre, total). */
    fun recentWithdrawals(wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate): kotlin.Pair<Int, Long> {
        val ids = wallets.filter { it.type == WalletType.EPARGNE && !it.archived }.map { it.id }.toSet()
        val l = txs.filter { it.deletedAt == null && it.walletId in ids && it.amountCents < 0 && today.toEpochDay() - it.dateEpochDay in 0..6 }
        return l.size to l.sumOf { -it.amountCents }
    }

    data class Health(
        val months: Int,
        val avgIncomeCents: Long,
        /** Dépenses hors épargne/investissements. */
        val avgExpenseCents: Long,
        val avgNeedsCents: Long,
        val avgWantsCents: Long,
        val avgInvestedCents: Long,
        val savingsBalanceCents: Long,
        val emergencyMonths: Double?,
        val score: Int,
        /** Détail des mois analysés, du plus ancien au plus récent. */
        val monthly: List<MonthFlow> = emptyList(),
    ) {
        val period get() = periodLabel(monthly.map { it.month })
        val avgSavedCents get() = avgIncomeCents - avgExpenseCents
        val savingsRatePct: Int? get() = if (avgIncomeCents <= 0) null else (avgSavedCents * 100 / avgIncomeCents).toInt()
        val needsPct: Int? get() = if (avgIncomeCents <= 0) null else (avgNeedsCents * 100 / avgIncomeCents).toInt()
        val wantsPct: Int? get() = if (avgIncomeCents <= 0) null else (avgWantsCents * 100 / avgIncomeCents).toInt()
    }

    data class Advice(val title: String, val text: String)

    data class Report(
        val health: Health,
        val recurring: List<Recurring>,
        val priceIncreases: List<PriceChange>,
        val advice: List<Advice>,
        /** Catégorie → budget mensuel proposé (catégories sans budget). */
        val budgetSuggestions: Map<Long, Long>,
    )

    /** Dépenses qui reviennent chaque mois pour un montant stable : abonnements, assurances, crédits… */
    /** Catégories d'achats au fil de l'eau : un magasin fréquenté chaque mois n'est pas une échéance. */
    val SHOPPING = setOf("ALIMENTATION", "COURSES", "RESTAURANTS", "RESTAURANTS ET SORTIES", "CARBURANT", "RETRAITS", "HABILLEMENT",
        "CADEAUX", "LOISIRS", "DIVERS", "SHOPPING", "BRICOLAGE", "MAISON")

    /** Jours du mois groupés à ±4 jours (le prélèvement glisse avec les week-ends, un achat en magasin non). */
    fun regularDays(days: List<Int>): Boolean {
        if (days.size < 3) return false
        val med = days.sorted()[days.size / 2]
        fun dist(a: Int) = minOf(abs(a - med), 31 - abs(a - med))
        return days.count { dist(it) <= 4 } * 10 >= days.size * 7
    }

    /**
     * Échéances qui ressemblent à des achats : catégorie d'achats courants, ou opérations du marchand à des jours
     * dispersés / plusieurs fois par mois sur les 6 derniers mois.
     */
    fun suspiciousRules(rules: List<app.moneypilot.data.db.RecurringRuleEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate):
        List<Pair<app.moneypilot.data.db.RecurringRuleEntity, String>> {
        val shopping = cats.filter { Text.fold(it.name) in SHOPPING }.map { it.id }.toSet()
        val from = today.minusMonths(6).toEpochDay()
        val recent = txs.filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && it.dateEpochDay >= from }
        return rules.filter { it.active && it.kind == TxKind.EXPENSE }.mapNotNull { r ->
            if (r.categoryId != null && r.categoryId in shopping) return@mapNotNull r to "classée en achats courants"
            val m = recent.filter { it.recurringRuleId == r.id || Text.sameMerchant(r.label, it.label) }
            if (m.size < 3) return@mapNotNull null
            val months = m.map { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }.distinct().size
            when {
                m.size * 2 > months * 3 -> r to "${m.size} passages en $months mois"
                !regularDays(m.map { LocalDate.ofEpochDay(it.dateEpochDay).dayOfMonth }) -> r to "jamais le même jour du mois"
                else -> null
            }
        }
    }

    fun recurring(txs: List<TransactionEntity>, today: LocalDate, cats: List<CategoryEntity> = emptyList()): List<Recurring> {
        val from = YearMonth.from(today).minusMonths(6).atDay(1).toEpochDay()
        val shopping = cats.filter { Text.fold(it.name) in SHOPPING }.map { it.id }.toSet()
        return txs.filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && it.amountCents < 0 && it.dateEpochDay >= from && it.categoryId !in shopping }
            .groupBy { Text.merchantKey(it.label) }
            .mapNotNull { (k, l) ->
                if (k.length < 3) return@mapNotNull null
                val months = l.map { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }.distinct().size
                // Une fois par mois (au plus un mois sur cinq avec deux passages), à date fixe.
                if (months < 3 || l.size * 5 > months * 6) return@mapNotNull null
                if (!regularDays(l.map { LocalDate.ofEpochDay(it.dateEpochDay).dayOfMonth })) return@mapNotNull null
                val amounts = l.map { -it.amountCents }.sorted()
                val median = amounts[amounts.size / 2]
                if (median < 100) return@mapNotNull null
                val close = amounts.count { abs(it - median) <= median * 15 / 100 }
                if (close * 10 < amounts.size * 6) return@mapNotNull null
                val last = l.maxBy { it.dateEpochDay }
                if (today.toEpochDay() - last.dateEpochDay > 45) return@mapNotNull null
                Recurring(k, Text.prettyLabel(last.label), last.categoryId, median, l.size, last.walletId, LocalDate.ofEpochDay(last.dateEpochDay).dayOfMonth)
            }.sortedByDescending { it.monthlyCents }
    }

    /** Valeur future d'un versement mensuel, intérêts composés chaque mois. Simulation, pas une promesse. */
    fun futureValue(monthlyCents: Long, annualRatePct: Double, years: Int): Long {
        var v = 0.0
        val r = annualRatePct / 1200.0
        repeat(years * 12) { v = (v + monthlyCents) * (1 + r) }
        return v.roundToLong()
    }

    fun report(
        wallets: List<WalletEntity>, cats: List<CategoryEntity>, txs: List<TransactionEntity>,
        budgets: List<BudgetEntity>, today: LocalDate,
    ): Report {
        val cur = YearMonth.from(today)
        val candidates = (1..3).map { cur.minusMonths(it.toLong()) }
        val active = txs.filter { it.deletedAt == null && it.kind != TxKind.TRANSFER }
        val months = candidates.filter { m -> active.any { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) == m } }
        val n = months.size.coerceAtLeast(1)
        val inMonths = active.filter { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) in months }
        val investId = cats.firstOrNull { it.name == SAVINGS_CATEGORY }?.id
        val essential = cats.filter { it.essential }.map { it.id }.toSet()
        var income = 0L; var needs = 0L; var wants = 0L; var invested = 0L; var uncategorized = 0L
        val byCat = HashMap<Long, Long>()
        val flows = months.associateWith { LongArray(3) }
        inMonths.forEach { t ->
            val f = flows.getValue(YearMonth.from(LocalDate.ofEpochDay(t.dateEpochDay)))
            if (t.kind == TxKind.INCOME) { income += t.amountCents; f[0] += t.amountCents; return@forEach }
            val a = -t.amountCents
            if (t.categoryId != null && t.categoryId == investId) f[2] += a else f[1] += a
            when {
                t.categoryId != null && t.categoryId == investId -> invested += a
                t.categoryId != null && t.categoryId in essential -> needs += a
                else -> { wants += a; if (t.categoryId == null) uncategorized += a }
            }
            t.categoryId?.let { if (it != investId) byCat[it] = (byCat[it] ?: 0L) + a }
        }
        val balances = FinanceEngine.balances(wallets, txs)
        val savings = wallets.filter { !it.archived && it.type == WalletType.EPARGNE }.sumOf { balances[it.id] ?: 0L }
        val avgNeeds = needs / n
        val emergency = if (avgNeeds > 0) savings.toDouble() / avgNeeds else null
        val avgIncome = income / n
        val avgExpense = (needs + wants) / n
        val status = FinanceEngine.budgetStatuses(budgets, txs, cur)

        val rate = if (avgIncome > 0) ((avgIncome - avgExpense) * 100 / avgIncome).toInt() else 0
        val needsPct = if (avgIncome > 0) (avgNeeds * 100 / avgIncome).toInt() else 100
        val score = if (months.isEmpty()) 0 else
            rate.coerceIn(0, 20) * 2 +
                ((emergency ?: 0.0).coerceIn(0.0, 3.0) * 10).toInt() +
                (when { needsPct <= 50 -> 15; needsPct <= 60 -> 10; needsPct <= 70 -> 5; else -> 0 }) +
                (if (status.isEmpty()) 0 else 15 * status.count { !it.exceeded } / status.size)
        val health = Health(months.size, avgIncome, avgExpense, avgNeeds, wants / n, invested / n, savings, emergency, score,
            flows.entries.sortedBy { it.key }.map { (m, f) -> MonthFlow(m, f[0], f[1], f[2]) })

        val rec = recurring(txs, today, cats)
        val name = cats.associate { it.id to it.name }
        val suggestions = byCat.filterKeys { id -> budgets.none { it.categoryId == id } }
            .mapValues { (_, total) -> ((total / n + 999) / 1000) * 1000 }
            .filterValues { it >= 2000 }

        val advice = buildList {
            if (months.isEmpty()) { add(Advice("Pas encore assez d'historique", "Il faut au moins un mois complet d'opérations pour des conseils fiables. Importe un relevé ou relie ta banque.")); return@buildList }
            val detail = health.monthly.joinToString(", ") { "${monthName(it.month)} ${Money.format(it.netCents, signed = true)}" }
            val gap = avgExpense - avgIncome
            // Un écart de moins de 2 % des revenus, c'est l'équilibre : le conseil « te payer en premier » s'en charge.
            if (gap > 0 && gap * 50 > avgIncome) add(Advice("Tu dépenses plus que tu ne gagnes",
                "Sur ${health.period}, ${Money.format(gap)} de trop par mois en moyenne ($detail). " +
                    "Le mois en cours n'est pas compté. C'est la priorité : rien d'autre ne compte tant que ce chiffre n'est pas repassé à zéro."))
            when {
                emergency == null || emergency < 1 -> add(Advice("Constituer un matelas de sécurité",
                    "Objectif n°1 : un mois de dépenses essentielles de côté, soit ${Money.format(avgNeeds)}. Ensuite, viser trois mois (${Money.format(avgNeeds * 3)}). Tu as ${Money.format(savings)} en épargne."))
                emergency < 3 -> add(Advice("Renforcer le matelas de sécurité",
                    "Tu couvres ${"%.1f".format(emergency).replace('.', ',')} mois de dépenses essentielles. Vise trois mois : il manque ${Money.format(avgNeeds * 3 - savings)}."))
                else -> add(Advice("Matelas de sécurité en place",
                    "Trois mois ou plus de dépenses essentielles sont couverts. Le surplus peut travailler sur des placements de long terme, selon ton horizon et le risque que tu acceptes."))
            }
            if (avgIncome > 0 && rate < 10) add(Advice("Te payer en premier",
                "Ton taux d'épargne est de $rate %. Programme un virement automatique de ${Money.format(avgIncome / 10)} (10 % de tes revenus) vers l'épargne le jour de la paie, avant toute dépense. Augmente d'un point à chaque hausse de revenu."))
            else if (avgIncome > 0 && rate < 20) add(Advice("Passer de $rate % à 20 % d'épargne",
                "Il manque ${Money.format(avgIncome * 20 / 100 - (avgIncome - avgExpense))} par mois pour atteindre 20 %, le repère de la règle 50/30/20."))
            byCat.filterKeys { it !in essential }.maxByOrNull { it.value }?.let { (id, total) ->
                val m = total / n
                if (m >= 5000) add(Advice("Premier poste d'envies : ${name[id]}",
                    "${Money.format(m)} par mois en moyenne. Le réduire de 20 % libère ${Money.format(m * 20 / 100 * 12)} par an. Fixe-lui un budget pour le suivre."))
            }
            if (rec.isNotEmpty()) add(Advice("${rec.size} dépenses récurrentes à passer en revue",
                "Elles coûtent ${Money.format(rec.sumOf { it.monthlyCents })} par mois, soit ${Money.format(rec.sumOf { it.yearlyCents })} par an. Résilie ce qui ne sert plus, renégocie assurances et forfaits une fois par an."))
            if (needsPct > 60 && avgIncome > 0) add(Advice("Charges essentielles lourdes",
                "Elles prennent $needsPct % de tes revenus (repère : 50 %). Les leviers sont peu nombreux mais gros : logement, assurances, énergie, crédits, ou augmenter les revenus."))
            if ((needs + wants) > 0 && uncategorized * 10 > (needs + wants)) add(Advice("Classer les opérations sans catégorie",
                "${Money.format(uncategorized / n)} par mois ne sont pas classés : les conseils restent approximatifs tant que ce montant est élevé."))
            if (budgets.isEmpty() && suggestions.isNotEmpty()) add(Advice("Fixer des budgets",
                "Aucun budget n'est défini. Le bouton ci-dessous en propose à partir de ta moyenne des derniers mois ; baisse-les ensuite progressivement."))
        }
        return Report(health, rec, priceIncreases(txs, cats, today), advice, suggestions)
    }
}
