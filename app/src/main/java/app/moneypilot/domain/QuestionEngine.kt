package app.moneypilot.domain

import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * Assistant déterministe : comprend une liste fermée de questions en français
 * et répond UNIQUEMENT avec des chiffres calculés par FinanceEngine / StatsEngine.
 * S'il ne comprend pas, il le dit et propose des exemples : il n'invente jamais.
 *
 * C'est aussi la future couche « outils » de l'IA locale : le modèle choisira l'intention,
 * ce code fera le calcul.
 */
class QuestionEngine(
    private val wallets: List<WalletEntity>,
    private val categories: List<CategoryEntity>,
    private val txs: List<TransactionEntity>,
    private val budgets: List<BudgetEntity>,
    private val rules: List<RecurringRuleEntity>,
    private val today: LocalDate,
    /** Période en cours (cycle de paie ou mois civil). */
    private val period: DateRange = PayCycle.calendar(YearMonth.from(today)),
    private val cycle: PayCycle.Config = PayCycle.Config(PayCycle.Mode.CALENDAR),
    tableau: Tableau.Resultat? = null,
) {
    /** Les mêmes chiffres que l'accueil ; recalculés ici seulement s'ils ne sont pas fournis. */
    private val tableau by lazy { tableau ?: Tableau.calculer(wallets, txs, rules, categories, cycle, today) }

    data class Answer(val text: String, val understood: Boolean)

    enum class Intent { SPENT, EARNED, BUDGET_LEFT, LEFT_TO_LIVE, BALANCE, SAFE_PER_DAY, TOP, UPCOMING, COMPARE, SAVINGS_RATE, HOLDS, WEEK_LEFT, PLANNED }

    companion object {
        private val QUESTION_START = Regex(
            "^(combien|quel|quelle|quels|quelles|est-ce|est ce|ça tient|ca tient|jusqu'à quand|jusqu'a quand|reste|solde|où|ou part|ou va|mes|mon|ma|bilan|résumé|resume|qu'est-ce|qu est ce|prochaines?|compare|comparaison|taux)\\b",
            RegexOption.IGNORE_CASE,
        )

        /** Vrai si la phrase ressemble à une question plutôt qu'à une saisie de dépense. */
        fun isQuestion(text: String): Boolean {
            val t = text.trim()
            return t.endsWith("?") || QUESTION_START.containsMatchIn(t)
        }

        val EXAMPLES = listOf(
            "Est-ce que ça tient jusqu'à la paie ?",
            "Il reste combien cette semaine ?",
            "Combien j'ai dépensé ce mois ?",
            "Combien en alimentation le mois dernier ?",
            "Il me reste combien en budget loisirs ?",
            "Quel est mon reste à vivre ?",
            "Combien je peux dépenser par jour ?",
            "Où part mon argent cette année ?",
            "Comparé au mois dernier ?",
            "Prochaines échéances ?",
            "Qu'est-ce que je dois prévoir ?",
        )
    }

    private val f = Text::fold

    fun answer(question: String): Answer {
        val q = " ${f(question)} "
        val intent = detectIntent(q) ?: return help()
        val range = detectRange(q)
        val category = detectCategory(q)
        return when (intent) {
            Intent.SPENT -> spent(range, category)
            Intent.EARNED -> earned(range)
            Intent.BUDGET_LEFT -> budgetLeft(category)
            Intent.LEFT_TO_LIVE -> leftToLive()
            Intent.SAFE_PER_DAY -> safePerDay()
            Intent.HOLDS -> Answer(Rythme.phrase(tableau.situation)?.let { listOfNotNull(it, Possibles.phrase(tableau.situation, tableau.possibles)).joinToString(" ") } ?: "Il me faut au moins ${Rythme.SEMAINES_MIN} semaines de dépenses pour connaître le rythme du foyer.", true)
            Intent.WEEK_LEFT -> Answer(Rythme.phraseSemaine(tableau.situation), true)
            Intent.PLANNED -> planned()
            Intent.BALANCE -> balance(q)
            Intent.TOP -> top(range)
            Intent.UPCOMING -> upcoming()
            Intent.COMPARE -> compare(category)
            Intent.SAVINGS_RATE -> savingsRate(range)
        }
    }

    private fun has(q: String, vararg words: String) = words.any { q.contains(" $it ") || q.contains(" $it") }

    private fun detectIntent(q: String): Intent? = when {
        has(q, "TIENT", "TENIR", "TIENDRA", "TIENDRONS", "JUSQU A QUAND") -> Intent.HOLDS
        has(q, "PREVOIR", "METTRE DE COTE", "GROSSE DEPENSE", "GROSSES DEPENSES") -> Intent.PLANNED
        has(q, "PAR JOUR", "QUOTIDIEN") -> Intent.SAFE_PER_DAY
        has(q, "ENVELOPPE") || (has(q, "RESTE") && has(q, "SEMAINE") && !has(q, "BUDGET") && detectCategory(q) == null) -> Intent.WEEK_LEFT
        has(q, "RESTE A VIVRE") -> Intent.LEFT_TO_LIVE
        has(q, "BUDGET") -> Intent.BUDGET_LEFT
        has(q, "TAUX D EPARGNE", "EPARGNE CE", "J AI EPARGNE", "J AI ECONOMISE", "ECONOMISE") -> Intent.SAVINGS_RATE
        has(q, "COMPARE", "COMPARAISON", "PAR RAPPORT", "PLUS QUE", "MOINS QUE") -> Intent.COMPARE
        has(q, "ECHEANCE", "PRELEVEMENT", "A PAYER", "TOMBE", "PROCHAIN") -> Intent.UPCOMING
        has(q, "OU PART", "OU VA", "PLUS GROS", "PLUS GROSSE", "TOP", "PRINCIPAL", "REPARTITION") -> Intent.TOP
        has(q, "SOLDE", "SUR MON COMPTE", "SUR MON LIVRET", "COMBIEN J AI SUR", "J AI COMBIEN", "COMBIEN D ARGENT") -> Intent.BALANCE
        has(q, "GAGNE", "RECU", "REVENU", "TOUCHE", "SALAIRE") -> Intent.EARNED
        has(q, "DEPENSE", "DEPENSES", "CLAQUE", "PAYE", "COUTE", "SORTI") -> Intent.SPENT
        has(q, "IL ME RESTE", "RESTE") -> Intent.LEFT_TO_LIVE
        else -> if (detectCategory(q) != null) Intent.SPENT else null
    }

    private data class Period(val range: DateRange, val label: String)

    private fun detectRange(q: String): Period {
        val months = Month.entries.associateBy { f(it.getDisplayName(TextStyle.FULL_STANDALONE, Locale.FRANCE)) }
        months.entries.firstOrNull { q.contains(" ${it.key} ") || q.contains(" ${it.key}") }?.let { (name, m) ->
            var ym = YearMonth.of(today.year, m)
            if (ym.isAfter(YearMonth.from(today))) ym = ym.minusYears(1)
            return Period(DateRange(ym.atDay(1), ym.atEndOfMonth()), "en ${name.lowercase()} ${ym.year}")
        }
        return when {
            has(q, "AUJOURD HUI", "AUJOURDHUI") -> Period(DateRange(today, today), "aujourd'hui")
            has(q, "AVANT HIER") -> today.minusDays(2).let { Period(DateRange(it, it), "avant-hier") }
            has(q, "HIER") -> today.minusDays(1).let { Period(DateRange(it, it), "hier") }
            has(q, "SEMAINE DERNIERE") -> Period(StatsEngine.previous(PeriodType.WEEK, today), "la semaine dernière")
            has(q, "SEMAINE") -> Period(StatsEngine.range(PeriodType.WEEK, today), "cette semaine")
            has(q, "MOIS DERNIER") -> Period(StatsEngine.previous(PeriodType.MONTH, today), "le mois dernier")
            has(q, "ANNEE DERNIERE", "L AN DERNIER", "L AN PASSE") -> Period(StatsEngine.previous(PeriodType.YEAR, today), "l'année dernière")
            has(q, "ANNEE", "CETTE ANNEE", "DEPUIS JANVIER") -> Period(StatsEngine.range(PeriodType.YEAR, today), "cette année")
            else -> Period(StatsEngine.range(PeriodType.MONTH, today), "ce mois-ci")
        }
    }

    /** Catégorie citée : nom exact (sans accents) ou mot-clé connu (« courses » → Alimentation). */
    private fun detectCategory(q: String): CategoryEntity? {
        val expenseCats = categories.filter { it.kind == CategoryKind.EXPENSE }
        expenseCats.sortedByDescending { it.name.length }.firstOrNull { c ->
            val n = f(c.name)
            q.contains(" $n ") || n.split(' ').filter { it.length >= 5 }.any { q.contains(" $it") }
        }?.let { return it }
        val byName = expenseCats.associateBy { it.name }
        for ((name, keys) in Categorizer.EXPENSE_KEYWORDS) {
            // Seuls les mots-clés longs et non ambigus (« total » désignerait sinon une station-service).
            if (keys.any { it.length >= 5 && it != "TOTAL" && q.contains(" $it ") }) byName[name]?.let { return it }
        }
        return null
    }

    private fun spent(p: Period, c: CategoryEntity?): Answer {
        val inRange = txs.filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && LocalDate.ofEpochDay(it.dateEpochDay) in p.range }
        val sel = if (c == null) inRange else inRange.filter { it.categoryId == c.id }
        val total = sel.sumOf { -it.amountCents }
        val what = c?.let { " en ${it.name.lowercase()}" } ?: ""
        val n = sel.size
        return Answer("Tu as dépensé ${Money.format(total)}$what ${p.label} ($n opération${if (n > 1) "s" else ""}).", true)
    }

    private fun earned(p: Period): Answer {
        val t = StatsEngine.totals(txs, p.range)
        return Answer("Revenus ${p.label} : ${Money.format(t.incomeCents)}.", true)
    }

    private fun budgetLeft(c: CategoryEntity?): Answer {
        val status = FinanceEngine.budgetStatuses(budgets, txs, period)
        val name = categories.associate { it.id to it.name }
        if (c != null) {
            val s = status.firstOrNull { it.categoryId == c.id }
                ?: return Answer("Aucun budget n'est défini pour ${c.name}. Tu peux en créer un dans l'onglet Budgets.", true)
            return Answer(
                if (s.exceeded) "Budget ${c.name} dépassé de ${Money.format(-s.remainingCents)} (${Money.format(s.spentCents)} sur ${Money.format(s.limitCents)})."
                else "Il reste ${Money.format(s.remainingCents)} sur le budget ${c.name} (${Money.format(s.spentCents)} dépensés sur ${Money.format(s.limitCents)}).",
                true,
            )
        }
        if (status.isEmpty()) return Answer("Aucun budget n'est défini. Tu peux en créer dans l'onglet Budgets.", true)
        val lines = status.sortedByDescending { it.ratio }.joinToString("\n") { s ->
            "• ${name[s.categoryId]} : " + if (s.exceeded) "dépassé de ${Money.format(-s.remainingCents)}" else "reste ${Money.format(s.remainingCents)}"
        }
        return Answer("Budgets du mois :\n$lines", true)
    }

    private fun leftToLive(): Answer {
        val s = tableau.situation
        val retire = tableau.dejaRetire()
        if (s.tresorerieCents <= 0) return Answer("Rien de sûr : ${retire.joinToString(", ").ifEmpty { "plus rien de disponible" }}, pour " +
            "${Money.format(tableau.disponibleCents)} sur les comptes.", true)
        val reserve = s.tresorerieCents - s.resteCents
        val detail = listOfNotNull("${Money.format(tableau.disponibleCents)} sur les comptes",
            if (retire.isNotEmpty()) "moins ${retire.joinToString(", ")}" else null,
            if (reserve > 0) "${Money.format(reserve)} de réserve gardés" else null).joinToString(", ")
        return Answer("Il reste ${Money.format(s.resteCents)} pour vivre jusqu'au ${PayCycle.short(s.fin)}, soit ${Money.format(s.parJourCents)} par jour : $detail.", true)
    }

    private fun planned() = Answer(APrevoir.resume(tableau.prevoir, today)
        ?: "Rien n'est noté dans « À prévoir ». Ajoute Noël, les anniversaires ou la rentrée : je calculerai ce qu'il faut mettre de côté à chaque paie.", true)

    private fun safePerDay(): Answer {
        val s = tableau.safe
        return when (s.mode) {
            SafeToSpend.Mode.PER_DAY -> Answer("Tu peux dépenser environ ${Money.format(s.shownCents)} par jour pendant les ${s.daysLeft} jours restants " +
                "(${Money.format(s.totalCents)} au total, échéances déduites).", true)
            SafeToSpend.Mode.UNTIL_PAY -> Answer(if (s.next?.late == true) "Ta paie n'est pas encore arrivée (attendue ${PayCycle.payWindow(s.next)}). D'ici là, ${Money.format(s.totalCents)} restent sûrs à dépenser, échéances déduites."
                else "La paie arrive bientôt : ${Money.format(s.totalCents)} restent sûrs à dépenser d'ici là, échéances déduites.", true)
            SafeToSpend.Mode.RESERVE -> Answer("Les revenus de la période sont dépensés. Tes comptes gardent ${Money.format(s.cashCents)} une fois les échéances payées : " +
                "c'est ta réserve des mois précédents.", true)
            SafeToSpend.Mode.NOTHING -> Answer("Rien de sûr à dépenser : les échéances à venir dépassent ce qu'il y a sur les comptes (${Money.format(s.cashCents)}).", true)
        }
    }

    private fun balance(q: String): Answer {
        val balances = FinanceEngine.balances(wallets, txs)
        val active = wallets.filter { !it.archived }
        val target = active.firstOrNull { w -> f(w.name).split(' ').filter { it.length >= 4 }.any { q.contains(" $it") } }
            ?: when {
                has(q, "LIVRET", "EPARGNE") -> active.firstOrNull { it.type == WalletType.EPARGNE }
                has(q, "ESPECES", "LIQUIDE", "CASH") -> active.firstOrNull { it.type == WalletType.ESPECES }
                else -> null
            }
        if (target != null) return Answer("Solde ${target.name} : ${Money.format(balances[target.id] ?: 0L)}.", true)
        val lines = active.joinToString("\n") { "• ${it.name} : ${Money.format(balances[it.id] ?: 0L)}" }
        return Answer("Disponible (hors épargne) : ${Money.format(FinanceEngine.availableBalance(wallets, txs))}\n$lines", true)
    }

    private fun top(p: Period): Answer {
        val name = categories.associate { it.id to it.name }
        val prev = DateRange(p.range.start.minusDays(p.range.days), p.range.start.minusDays(1))
        val lines = StatsEngine.categoryBreakdown(txs, p.range, prev).take(5)
        if (lines.isEmpty()) return Answer("Aucune dépense ${p.label}.", true)
        val all = StatsEngine.totals(txs, p.range).expenseCents.coerceAtLeast(1)
        return Answer("Principales dépenses ${p.label} :\n" + lines.joinToString("\n") {
            "• ${it.categoryId?.let { id -> name[id] } ?: "Sans catégorie"} : ${Money.format(it.cents)} (${(it.cents * 100 / all)} %)"
        }, true)
    }

    private fun upcoming(): Answer {
        // Tout ce qui est compté d'ici la paie : échéances saisies ou repérées, paiements de Coffre, dépenses prévues.
        val comptees = tableau.aVenir()
        if (comptees.isNotEmpty()) {
            val n = comptees.size - 8
            return Answer("Jusqu'au ${PayCycle.short(tableau.situation.fin)} :\n" + comptees.take(8).joinToString("\n") { (d, nom, c) -> "• ${d.dayOfMonth}/${d.monthValue} $nom : ${Money.format(c, signed = true)}" } +
                if (n > 0) "\n$n de plus dans Échéances." else "", true)
        }
        val up = FinanceEngine.upcoming(rules, txs, today, limit = 6, hideMissed = true)
        if (up.isEmpty()) return Answer("Aucune échéance à venir. Ajoute loyer, abonnements ou crédits dans Échéances.", true)
        return Answer("Prochaines échéances :\n" + up.joinToString("\n") {
            "• ${it.date.dayOfMonth}/${it.date.monthValue} ${it.rule.label} : ${Money.format(it.signedAmountCents, signed = true)}"
        }, true)
    }

    private fun compare(c: CategoryEntity?): Answer {
        val cur = StatsEngine.range(PeriodType.MONTH, today)
        // Comparaison équitable : du 1er au même jour du mois précédent.
        val prevStart = cur.start.minusMonths(1)
        val prevEnd = prevStart.plusDays((today.dayOfMonth - 1).toLong()).let { minOf(it, YearMonth.from(prevStart).atEndOfMonth()) }
        val curR = DateRange(cur.start, today)
        val prevR = DateRange(prevStart, prevEnd)
        fun spentIn(r: DateRange) = txs.filter {
            it.deletedAt == null && it.kind == TxKind.EXPENSE && LocalDate.ofEpochDay(it.dateEpochDay) in r && (c == null || it.categoryId == c.id)
        }.sumOf { -it.amountCents }
        val a = spentIn(curR); val b = spentIn(prevR)
        val what = c?.let { " en ${it.name.lowercase()}" } ?: ""
        val pct = StatsEngine.changePct(a, b)
        val trend = when {
            pct == null -> "pas de point de comparaison le mois dernier"
            pct > 0 -> "+$pct % par rapport au mois dernier à la même date"
            pct < 0 -> "$pct % par rapport au mois dernier à la même date"
            else -> "identique au mois dernier à la même date"
        }
        return Answer("Dépenses$what du 1er au ${today.dayOfMonth} : ${Money.format(a)} contre ${Money.format(b)}, $trend.", true)
    }

    private fun savingsRate(p: Period): Answer {
        val t = StatsEngine.totals(txs, p.range)
        val rate = t.savingsRatePct ?: return Answer("Aucun revenu enregistré ${p.label} : taux d'épargne incalculable.", true)
        return Answer("${p.label.replaceFirstChar { it.uppercase() }} : ${Money.format(t.incomeCents)} de revenus, ${Money.format(t.expenseCents)} de dépenses, soit ${Money.format(t.netCents)} mis de côté ($rate %).", true)
    }

    private fun help() = Answer(
        "Je n'ai pas compris la question. Je réponds par exemple à :\n" + EXAMPLES.joinToString("\n") { "• $it" },
        false,
    )
}
