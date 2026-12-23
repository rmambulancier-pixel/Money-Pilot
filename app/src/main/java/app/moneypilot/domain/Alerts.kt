package app.moneypilot.domain

import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth

/** Points à surveiller, affichés sur l'accueil, dans la page Alertes et envoyés en notification. */
object Alerts {

    enum class Level(val label: String) { URGENT("Urgent"), WATCH("À surveiller"), INFO("Pour info") }
    enum class Kind { RHYTHM, FORECAST, FUNDS, BILL, BUDGET, PRICE, DUPLICATE, SAVINGS, BANK, PAY, RETURNED, PLANNED }

    /**
     * text : phrase complète (notifications, historique) ; title et detail : présentation en carte.
     * key : identifiant stable (pour ne notifier qu'une fois la même alerte).
     */
    data class Alert(
        val kind: Kind, val level: Level, val title: String, val detail: String, val text: String,
        val key: String, val amountCents: Long? = null, val categoryId: Long? = null, val ratio: Float? = null,
    )

    fun compute(
        wallets: List<WalletEntity>, cats: List<CategoryEntity>, txs: List<TransactionEntity>, budgets: List<BudgetEntity>,
        rules: List<RecurringRuleEntity>, links: List<BankLinkEntity>, today: LocalDate, nowMillis: Long,
        cycle: PayCycle.Config = PayCycle.Config(PayCycle.Mode.CALENDAR),
    ): List<String> = list(wallets, cats, txs, budgets, rules, links, today, nowMillis, cycle).map { it.text }

    fun list(
        wallets: List<WalletEntity>, cats: List<CategoryEntity>, txs: List<TransactionEntity>, budgets: List<BudgetEntity>,
        rules: List<RecurringRuleEntity>, links: List<BankLinkEntity>, today: LocalDate, nowMillis: Long,
        cycle: PayCycle.Config = PayCycle.Config(PayCycle.Mode.CALENDAR),
        /** Net attendu lu dans MesHeures (null : lien coupé ou MesHeures absent). */
        paie: SalaireAttendu.Document? = null,
        /** Prélèvements repérés écartés par l'utilisateur (Echeancier.exclusion). */
        exclus: Set<String> = emptySet(),
        /** Rythme du foyer (Tableau) : ce qui reste tient-il jusqu'à la paie ? */
        rythme: Rythme.Situation? = null,
        /** Prélèvements possibles (Tableau) : seuls ceux qui sont revenus sur le compte font l'objet d'une alerte. */
        possibles: List<Possibles.Possible> = emptyList(),
        /** Dépenses à prévoir (Tableau) : celles des deux prochaines semaines. */
        prevoir: APrevoir.Bilan? = null,
        /** Paiements à faire de Coffre, comptés dans le calendrier. */
        coffre: List<app.moneypilot.data.db.CoffrePaymentEntity> = emptyList(),
    ): List<Alert> {
        val out = mutableListOf<Alert>()
        val period = PayCycle.range(PayCycle.monthOf(today, cycle), cycle, today)
        val name = cats.associate { it.id to it.name }
        FinanceEngine.budgetStatuses(budgets, txs, period).filter { it.exceeded }.sortedByDescending { it.spentCents - it.limitCents }.forEach {
            val n = name[it.categoryId] ?: "?"
            out += Alert(Kind.BUDGET, Level.WATCH, "Budget $n dépassé",
                "${Money.format(it.spentCents)} dépensés pour ${Money.format(it.limitCents)} prévus, soit ${Money.format(-it.remainingCents)} de plus.",
                "Budget $n dépassé de ${Money.format(-it.remainingCents)}", "budget:${it.categoryId}", -it.remainingCents, it.categoryId, it.ratio)
        }
        FinanceEngine.upcoming(rules, txs, today, limit = 30, hideMissed = true)
            .filter { it.rule.kind == TxKind.EXPENSE && !it.date.isBefore(today) && !it.date.isAfter(today.plusDays(2)) }
            .forEach {
                val whenTxt = when (it.date) { today -> "aujourd'hui"; today.plusDays(1) -> "demain"; else -> "le ${it.date.dayOfMonth}/${it.date.monthValue}" }
                out += Alert(Kind.BILL, Level.INFO, "${it.rule.label} $whenTxt", "Prélèvement prévu de ${Money.format(it.rule.amountCents)}.",
                    "${it.rule.label} : ${Money.format(it.rule.amountCents)} le ${it.date.dayOfMonth}/${it.date.monthValue}", "bill:${it.rule.id}:${it.date}", it.rule.amountCents)
            }
        // Le rythme du foyer dit déjà quand l'argent s'arrête : pas deux alertes pour la même chose.
        val serre = rythme?.takeIf(::rythmeASignaler)
        val f = FinanceEngine.forecast(txs, rules, period, today)
        val available = FinanceEngine.availableBalance(wallets, txs)
        if (serre == null && f.pendingExpenseCents > 0 && available < f.pendingExpenseCents) {
            out += Alert(Kind.FUNDS, Level.URGENT, "Solde insuffisant pour les prochains prélèvements",
                "Disponible ${Money.format(available)}, charges restant à payer d'ici la prochaine paie ${Money.format(f.pendingExpenseCents)}.",
                "Solde disponible (${Money.format(available)}) inférieur aux charges restant à payer d'ici la prochaine paie (${Money.format(f.pendingExpenseCents)})",
                "funds", f.pendingExpenseCents - available)
        }
        // Prélèvement des 3 prochains jours sur un compte qui n'aura pas assez : un compte Revolut le rejetterait.
        Echeancier.manques(wallets, txs, rules, today, cats = cats, exclus = exclus, coffre = coffre).forEach { m ->
            val d = m.ligne.date
            val quand = when (d) { today -> "aujourd'hui"; today.plusDays(1) -> "demain"; else -> "le ${d.dayOfMonth}/${d.monthValue}" }
            val repere = m.ligne.source == Echeancier.Source.REPEREE
            val origine = when (m.ligne.source) { Echeancier.Source.REPEREE -> " (prélèvement habituel repéré)"; Echeancier.Source.COFFRE -> " (noté dans Coffre)"; else -> "" }
            val nom = if (repere) Contrats.nom(m.ligne.label) else m.ligne.label
            out += Alert(Kind.FUNDS, Level.URGENT, "Il manquera ${Money.format(m.manqueCents)} sur ${m.walletName} $quand",
                "${nom.take(40)}$origine : ${Money.format(m.ligne.amountCents)}. Solde prévu avant : ${Money.format(m.soldeAvantCents)}.",
                "$nom ${Money.format(m.ligne.amountCents)} $quand : il manquera ${Money.format(m.manqueCents)} sur ${m.walletName}",
                "manque:${m.ligne.key}:${m.ligne.walletId}:$d:${m.ligne.amountCents}", m.manqueCents)
        }
        Insights.priceIncreases(txs, cats, today).filter { today.toEpochDay() - it.dateEpochDay <= 31 }.forEach {
            out += if (it.duplicate) Alert(Kind.DUPLICATE, Level.WATCH, "Deux prélèvements ${it.label.take(30)}",
                "${Money.format(it.beforeCents)} et ${Money.format(it.afterCents)} en moins de 3 semaines : deux abonnements actifs ?",
                "Deux prélèvements ${it.label} en moins de 3 semaines (${Money.format(it.beforeCents)} et ${Money.format(it.afterCents)}) : deux abonnements actifs ?",
                "dup:${it.key}", it.afterCents, it.categoryId)
            else Alert(Kind.PRICE, Level.WATCH, "Hausse de prix : ${it.label.take(30)}",
                "${Money.format(it.beforeCents)} → ${Money.format(it.afterCents)} (+${it.pct} %), ${Money.format(it.yearlyExtraCents)} de plus par an.",
                "Hausse de prix : ${it.label} passe de ${Money.format(it.beforeCents)} à ${Money.format(it.afterCents)} (+${it.pct} %, ${Money.format(it.yearlyExtraCents)} de plus par an)",
                "price:${it.key}:${it.afterCents}", it.yearlyExtraCents, it.categoryId)
        }
        serre?.let { s ->
            val phrase = Rythme.phrase(s).orEmpty()
            val titre = if (s.verdict == Rythme.Verdict.SERRE) "Semaines économes à prévoir jusqu'à ${Rythme.jusque(s)}"
                else "Au rythme habituel, l'argent s'arrête ${Rythme.jour(s.rupture!!, today)}"
            out += Alert(Kind.RHYTHM, if (s.rupture!!.isAfter(today.plusDays(7))) Level.WATCH else Level.URGENT, titre, phrase, phrase,
                "rythme:${s.debut}:${s.verdict}", if (s.verdict == Rythme.Verdict.SERRE) s.manqueCents else s.manqueEconomeCents)
        }
        if (serre == null) Projection.household(wallets, txs, rules, today, 30)?.firstRisk?.let {
            out += Alert(Kind.FORECAST, Level.URGENT, "Risque de découvert vers le ${it.date.dayOfMonth}/${it.date.monthValue}",
                "Tes comptes courants réunis passeraient à ${Money.format(it.balanceCents)} au vu des 6 derniers mois.",
                "Prévision : tes comptes courants passeraient sous zéro vers le ${it.date.dayOfMonth}/${it.date.monthValue} (${Money.format(it.balanceCents)} au total)",
                "forecast:${it.date}", -it.balanceCents)
        }
        Insights.recentWithdrawals(wallets, txs, today).let { (n, total) ->
            if (n >= 3 && total >= 1_000) out += Alert(Kind.SAVINGS, Level.INFO, "$n retraits d'épargne cette semaine",
                "${Money.format(total)} ressortis de l'épargne. Ce qui ressort aussitôt n'est pas de l'épargne.",
                "Épargne : $n retraits cette semaine (${Money.format(total)}). Ce qui ressort aussitôt n'est pas de l'épargne.", "savings:$n:$total", total)
        }
        // Un même service ne fait l'objet que d'une alerte de doublon.
        val dupMerchants = out.filter { it.kind == Kind.DUPLICATE }.map { Text.merchantKey(it.title.removePrefix("Deux prélèvements ")) }.toSet()
        Subscriptions.detect(txs, cats, today).newCharges.filter { it.sameServiceAs != null && today.toEpochDay() - it.date.toEpochDay() <= 10 &&
            Text.merchantKey(it.label) !in dupMerchants }.forEach {
            out += Alert(Kind.DUPLICATE, Level.WATCH, "Nouveau prélèvement ${it.label.take(28)}",
                "${Money.format(it.amountCents)} en plus de l'abonnement ${it.sameServiceAs!!.label.take(24)} : deux abonnements ?",
                "Nouveau prélèvement ${it.label.take(30)} (${Money.format(it.amountCents)}) en plus de l'abonnement ${it.sameServiceAs.label.take(24)} : deux abonnements ?",
                "new:${it.label}:${it.date}", it.amountCents)
        }
        // Écart entre l'attendu de MesHeures et les versements reçus, fenêtre close : constat, jamais une créance.
        paie?.let { SalaireAttendu.comparer(it, txs, cats, today) }.orEmpty()
            .filter { it.etat == SalaireAttendu.Etat.ECART && today.toEpochDay() - it.finFenetre.toEpochDay() <= 45 }.forEach { c ->
                val f = c.fin
                out += Alert(Kind.PAY, if (c.releve.bulletin) Level.WATCH else Level.INFO,
                    "Paie du relevé au ${f.dayOfMonth}/${f.monthValue} : ${Money.format(c.ecartCents, signed = true)}",
                    SalaireAttendu.phrase(c),
                    "Paie du relevé au ${f.dayOfMonth}/${f.monthValue} : ${SalaireAttendu.phrase(c)}",
                    "paie:${c.releve.fin}:${c.recuCents}:${c.releve.netAttenduCents}", kotlin.math.abs(c.ecartCents))
            }
        possibles.filter { it.motif == Possibles.Motif.REVENU && !it.date.isBefore(today.minusDays(10)) }.forEach { p ->
            val texte = "${Possibles.nom(p)}, ${Money.format(p.cents)} : ${Possibles.raison(p, today)}."
            out += Alert(Kind.RETURNED, Level.WATCH, "Prélèvement revenu : ${Possibles.nom(p)}", texte, texte, "revenu:${p.key}:${p.date}", p.cents)
        }
        prevoir?.let { b -> APrevoir.proches(b, today).forEach { e ->
            val conseil = APrevoir.conseil(b, e, today)
            val titre = "${e.name} ${APrevoir.quand(APrevoir.date(e), today)} : ${Money.formatWhole(APrevoir.reste(e))}"
            // Couverte par l'épargne, ou déjà passée : simple information.
            out += Alert(Kind.PLANNED, if (APrevoir.date(e).isBefore(today) || (e in b.avant && b.avantCents == 0L)) Level.INFO else Level.WATCH, titre, conseil, "$titre. $conseil", "prevoir:${e.id}:${e.dateEpochDay}", APrevoir.reste(e))
        } }
        links.filter { it.validUntilMillis - nowMillis < 7L * 86_400_000 }.map { it.bankName }.distinct().forEach {
            out += Alert(Kind.BANK, Level.URGENT, "Accès bancaire $it à renouveler", "Sans renouvellement, la synchronisation s'arrête. Plus → Connexion bancaire.",
                "Accès bancaire $it à renouveler", "bank:$it")
        }
        return out.sortedBy { it.level.ordinal }
    }

    /** Le jour de la paie et le lendemain, les versements et les gros prélèvements se croisent encore : on attend le surlendemain. */
    fun rythmeASignaler(s: Rythme.Situation): Boolean = s.aSignaler && !s.today.isBefore(s.debut.plusDays(2))

    /**
     * Notification « l'argent ne tient pas » : une par période de paie, une seconde seulement si la situation s'aggrave.
     * [deja] : marque de la dernière envoyée. Renvoie la marque à retenir, ou null s'il n'y a rien de nouveau à dire.
     */
    fun rythmeANotifier(s: Rythme.Situation, deja: String): String? {
        if (!rythmeASignaler(s)) return null
        val pire = "${s.debut}|${Rythme.Verdict.NE_TIENT_PAS}"
        return "${s.debut}|${s.verdict}".takeIf { it != deja && deja != pire }
    }

    /** Point de la semaine : le lundi, ou le mardi si le téléphone n'a pas pu l'envoyer la veille. Même principe de marque. */
    fun semaineANotifier(s: Rythme.Situation, deja: String): String? {
        val lundi = Rythme.lundi(s.today)
        return lundi.toString().takeIf { s.besoin != null && !s.today.isAfter(lundi.plusDays(1)) && it != deja }
    }

    /** Résumé : « 6 budgets dépassés · 1 hausse de prix ». */
    fun summary(list: List<Alert>): String {
        val byKind = list.groupingBy { it.kind }.eachCount()
        fun n(k: Kind, one: String, many: String) = byKind[k]?.let { c -> if (c == 1) one else "$c $many" }
        return listOfNotNull(
            n(Kind.RHYTHM, "budget du foyer serré", "budget du foyer serré"),
            n(Kind.FORECAST, "risque de découvert", "risques de découvert"),
            n(Kind.FUNDS, "solde insuffisant", "soldes insuffisants"),
            n(Kind.BANK, "accès bancaire à renouveler", "accès bancaires à renouveler"),
            n(Kind.BUDGET, "1 budget dépassé", "budgets dépassés"),
            n(Kind.PRICE, "1 hausse de prix", "hausses de prix"),
            n(Kind.DUPLICATE, "1 doublon possible", "doublons possibles"),
            n(Kind.BILL, "1 prélèvement imminent", "prélèvements imminents"),
            n(Kind.SAVINGS, "retraits d'épargne", "retraits d'épargne"),
            n(Kind.PAY, "1 écart de paie constaté", "écarts de paie constatés"),
            n(Kind.RETURNED, "1 prélèvement revenu", "prélèvements revenus"),
            n(Kind.PLANNED, "1 dépense à prévoir", "dépenses à prévoir"),
        ).joinToString(" · ")
    }
}
