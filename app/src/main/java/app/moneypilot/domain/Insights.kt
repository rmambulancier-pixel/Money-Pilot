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
    ) {
        val avgSavedCents get() = avgIncomeCents - avgExpenseCents
        val savingsRatePct: Int? get() = if (avgIncomeCents <= 0) null else (avgSavedCents * 100 / avgIncomeCents).toInt()
        val needsPct: Int? get() = if (avgIncomeCents <= 0) null else (avgNeedsCents * 100 / avgIncomeCents).toInt()
        val wantsPct: Int? get() = if (avgIncomeCents <= 0) null else (avgWantsCents * 100 / avgIncomeCents).toInt()
    }

    data class Advice(val title: String, val text: String)

    data class Report(
        val health: Health,
        val recurring: List<Recurring>,
        val advice: List<Advice>,
        /** Catégorie → budget mensuel proposé (catégories sans budget). */
        val budgetSuggestions: Map<Long, Long>,
    )

    /** Dépenses qui reviennent chaque mois pour un montant stable : abonnements, assurances, crédits… */
    fun recurring(txs: List<TransactionEntity>, today: LocalDate): List<Recurring> {
        val from = YearMonth.from(today).minusMonths(6).atDay(1).toEpochDay()
        return txs.filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && it.dateEpochDay >= from }
            .groupBy { Text.merchantKey(it.label) }
            .mapNotNull { (k, l) ->
                if (k.length < 3) return@mapNotNull null
                val months = l.map { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }.distinct().size
                if (months < 3 || l.size > months * 3 / 2) return@mapNotNull null
                val amounts = l.map { -it.amountCents }.sorted()
                val median = amounts[amounts.size / 2]
                if (median < 100) return@mapNotNull null
                val close = amounts.count { abs(it - median) <= median * 15 / 100 }
                if (close * 10 < amounts.size * 6) return@mapNotNull null
                val last = l.maxBy { it.dateEpochDay }
                if (today.toEpochDay() - last.dateEpochDay > 45) return@mapNotNull null
                Recurring(k, last.label, last.categoryId, median, l.size, last.walletId, LocalDate.ofEpochDay(last.dateEpochDay).dayOfMonth)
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
        inMonths.forEach { t ->
            if (t.kind == TxKind.INCOME) { income += t.amountCents; return@forEach }
            val a = -t.amountCents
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
        val health = Health(months.size, avgIncome, avgExpense, avgNeeds, wants / n, invested / n, savings, emergency, score)

        val rec = recurring(txs, today)
        val name = cats.associate { it.id to it.name }
        val suggestions = byCat.filterKeys { id -> budgets.none { it.categoryId == id } }
            .mapValues { (_, total) -> ((total / n + 999) / 1000) * 1000 }
            .filterValues { it >= 2000 }

        val advice = buildList {
            if (months.isEmpty()) { add(Advice("Pas encore assez d'historique", "Il faut au moins un mois complet d'opérations pour des conseils fiables. Importe un relevé ou relie ta banque.")); return@buildList }
            if (avgExpense > avgIncome) add(Advice("Tu dépenses plus que tu ne gagnes",
                "En moyenne ${Money.format(avgExpense - avgIncome)} de trop par mois sur ${months.size} mois. C'est la priorité absolue : rien d'autre ne compte tant que ce chiffre n'est pas repassé à zéro."))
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
        return Report(health, rec, advice, suggestions)
    }
}
