package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth

/**
 * Plan d'économies : chaque piste est tirée des opérations réelles et chiffrée par mois.
 * Aucune donnée ne sort du téléphone ; aucun conseil financier, des constats et des ordres de grandeur.
 */
object SavingsPlan {

    enum class Section(val title: String) { SPEND_LESS("Dépenser moins"), SAVE("Mettre de côté"), EARN("Gagner plus") }
    enum class Action { SUBSCRIPTIONS, STATS, REVOLUT, GOALS, FORECAST, LINK, NONE }

    data class Idea(
        val section: Section,
        val title: String,
        val detail: String,
        /** Gain mensuel estimé (0 si non chiffrable). */
        val monthlyCents: Long,
        val action: Action = Action.NONE,
        val link: String? = null,
        /** Sûr (doublon, frais) ou à arbitrer (réduire une envie). */
        val certain: Boolean = false,
    ) { val yearlyCents get() = monthlyCents * 12 }

    data class Plan(val ideas: List<Idea>) {
        fun of(s: Section) = ideas.filter { it.section == s }
        /** Économies possibles par mois (dépenser moins). */
        val spendLessCents get() = of(Section.SPEND_LESS).sumOf { it.monthlyCents }
        val certainCents get() = of(Section.SPEND_LESS).filter { it.certain }.sumOf { it.monthlyCents }
    }

    /** Catégories qu'on ne « réduit » pas en un geste : contrats, impôts, santé, dettes. */
    private val FIXED = setOf("LOGEMENT", "LOYER", "CREDITS", "CREDIT", "IMPOTS ET TAXES", "IMPOTS", "ASSURANCES", "SANTE", "EPARGNE",
        "PLACEMENTS", "INVESTISSEMENTS", "SALAIRE", "VIREMENTS", "VIREMENTS ENVOYES", "VIREMENTS RECUS", "PROCHES", "FAMILLE", "ENFANTS", "PENSION", "ENERGIE", "TELECOM ET ABONNEMENTS",
        "ACHATS POUR LA REVENTE")

    private val FEES = listOf("FRAIS", "COMMISSION", "AGIOS", "COTISATION CARTE", "INTERETS DEBITEURS", "FEE", "FEES", "PENALITE", "REJET")

    private fun day(t: TransactionEntity) = LocalDate.ofEpochDay(t.dateEpochDay)
    private fun ok(t: TransactionEntity) = t.deletedAt == null

    fun build(
        wallets: List<WalletEntity>, cats: List<CategoryEntity>, txs: List<TransactionEntity>, today: LocalDate,
        /** Point bas prévu des comptes courants sur 60 jours (null = pas de prévision). */
        lowestCents: Long? = null,
        salaryDays: List<LocalDate> = emptyList(),
        /** Activité lue dans Étal (Vinted Assistant) quand l'échange est activé : ventes réelles, coûts, stock. */
        etal: Echange.Activite? = null,
    ): Plan {
        val ideas = ArrayList<Idea>()
        val active = txs.filter(::ok)
        val catName = cats.associate { it.id to it.name }
        val expenses = active.filter { it.kind == TxKind.EXPENSE }
        val months = (1..6).map { YearMonth.from(today).minusMonths(it.toLong()) }
        val firstDay = active.minOfOrNull { it.dateEpochDay }?.let(LocalDate::ofEpochDay)
        val fullMonths = months.filter { firstDay != null && !it.atDay(1).isBefore(firstDay) }

        // 1. Même service prélevé plusieurs fois (même clé de service exacte) : à vérifier, pas forcément un doublon
        //    (deux véhicules assurés, deux lignes téléphoniques…).
        val subs = Subscriptions.detect(active, cats, today)
        subs.subs.groupBy { Subscriptions.serviceKey(it.label) }
            .filter { (k, l) -> k.length >= 3 && l.size >= 2 }
            .forEach { (_, l) ->
                val cheaper = l.minBy { it.amountCents }
                ideas += Idea(Section.SPEND_LESS, "Prélevé ${l.size} fois : ${cheaper.label.take(24)}",
                    "${l.size} abonnements actifs chez le même service (${l.joinToString(" et ") { Money.format(it.amountCents) }}). " +
                        "Si l'un ne sert plus, le résilier rapporte ${Money.format(cheaper.yearlyCents)} par an.",
                    cheaper.amountCents, Action.SUBSCRIPTIONS)
            }
        // Nouveau prélèvement d'un service déjà payé : doublon probable.
        subs.newCharges.filter { it.sameServiceAs != null }.forEach { n ->
            ideas += Idea(Section.SPEND_LESS, "Doublon probable : ${n.label.take(26)}",
                "Nouveau prélèvement de ${Money.format(n.amountCents)} le ${n.date.dayOfMonth}/${n.date.monthValue} alors que " +
                    "${n.sameServiceAs!!.label.take(24)} est déjà payé ${Money.format(n.sameServiceAs.amountCents)} par mois.",
                n.amountCents, Action.SUBSCRIPTIONS, certain = true)
        }

        // 2. Hausses de prix récentes.
        Insights.priceIncreases(active, cats, today).filter { !it.duplicate && today.toEpochDay() - it.dateEpochDay <= 90 }.forEach {
            ideas += Idea(Section.SPEND_LESS, "Hausse : ${it.label.take(30)}",
                "Passé de ${Money.format(it.beforeCents)} à ${Money.format(it.afterCents)} (+${it.pct} %). Une offre concurrente ou une formule inférieure " +
                    "évite ${Money.format(it.yearlyExtraCents)} de plus par an.", it.afterCents - it.beforeCents, Action.SUBSCRIPTIONS)
        }

        // 3. Frais bancaires.
        val feeFrom = today.minusDays(180).toEpochDay()
        val fees = expenses.filter { t -> t.dateEpochDay >= feeFrom && FEES.any { (" " + Text.fold(t.label) + " ").contains(" $it ") } && t.transferGroupId == null }
        if (fees.isNotEmpty()) {
            val monthly = -fees.sumOf { it.amountCents } / 6
            if (monthly >= 100) ideas += Idea(Section.SPEND_LESS, "Frais bancaires",
                "${fees.size} frais en 6 mois (${Money.format(-fees.sumOf { it.amountCents })}). Commissions, rejets ou formule payante : " +
                    "c'est l'économie la plus facile, souvent un simple changement d'offre ou un compte jamais à découvert.",
                monthly, certain = true)
        }

        // 4. Catégories à revenir à ton meilleur niveau : moyenne des 3 derniers mois contre ton 2e meilleur mois sur 6.
        if (fullMonths.size >= 3) {
            val byCatMonth = expenses.filter { it.categoryId != null && YearMonth.from(day(it)) in fullMonths }
                .groupBy { it.categoryId!! }
                .mapValues { (_, l) -> fullMonths.associateWith { m -> -l.filter { YearMonth.from(day(it)) == m }.sumOf { it.amountCents } } }
            byCatMonth.forEach { (cat, perMonth) ->
                val name = catName[cat] ?: return@forEach
                if (Text.fold(name) in FIXED) return@forEach
                val recent = fullMonths.take(3).map { perMonth[it] ?: 0L }
                val avg = recent.sum() / 3
                // Les mois sans aucune dépense ne servent pas de repère (catégorie créée en cours de route).
                val sorted = perMonth.values.filter { it > 0 }.sorted()
                if (sorted.size < 4) return@forEach
                val target = sorted[1]
                val gain = avg - target
                if (avg >= 3000 && gain >= 1500 && gain * 10 >= avg) {
                    ideas += Idea(Section.SPEND_LESS, name,
                        "${Money.format(avg)} par mois ces 3 derniers mois. Tu as déjà fait ${Money.format(target)} : y revenir libère " +
                            "${Money.format(gain)} par mois, ${Money.format(gain * 12)} par an.", gain, Action.STATS)
                }
            }
        }

        // 5. Petites dépenses fréquentes (boulangerie, tabac, café, livraisons…).
        val from90 = today.minusDays(90).toEpochDay()
        expenses.filter { it.dateEpochDay >= from90 && -it.amountCents in 1..1500 }
            .filter { t -> t.categoryId?.let { catName[it] }?.let { Text.fold(it) !in FIXED } ?: true }
            .groupBy { Text.merchantKey(it.label) }
            .filter { (k, l) -> k.length >= 3 && l.size >= 12 }
            .entries.sortedByDescending { e -> -e.value.sumOf { it.amountCents } }.take(3)
            .forEach { (_, l) ->
                val monthly = -l.sumOf { it.amountCents } / 3
                val avgTicket = -l.sumOf { it.amountCents } / l.size
                if (monthly >= 3000) ideas += Idea(Section.SPEND_LESS, "Petites dépenses : ${l.first().label.take(24)}",
                    "${l.size / 3} passages par mois à ${Money.format(avgTicket)} en moyenne, ${Money.format(monthly)} par mois. " +
                        "Un passage sur trois en moins : ${Money.format(monthly / 3)} par mois.", monthly / 3, Action.STATS)
            }

        // --- Mettre de côté ---
        val monthlyExp = if (fullMonths.isEmpty()) 0L else
            -expenses.filter { YearMonth.from(day(it)) in fullMonths.take(3) }.sumOf { it.amountCents } / minOf(3, fullMonths.size)

        // Arrondi à l'euro supérieur des paiements carte.
        val card = expenses.filter { it.dateEpochDay >= from90 && it.transferGroupId == null && -it.amountCents in 1..20000 }
        val roundUp = card.sumOf { (100 - (-it.amountCents % 100)) % 100 } / 3
        if (roundUp >= 300) ideas += Idea(Section.SAVE, "Arrondi à l'euro",
            "Arrondir chaque paiement à l'euro supérieur aurait mis ${Money.format(roundUp)} de côté par mois ces 3 derniers mois, " +
                "sans y penser. Revolut le propose dans ses coffres (option « arrondis »).", roundUp, Action.REVOLUT)

        // Argent qui dort sur les comptes courants au-delà du point bas prévu.
        if (lowestCents != null && monthlyExp > 0) {
            val buffer = monthlyExp / 5
            val idle = lowestCents - buffer
            if (idle >= 10000) ideas += Idea(Section.SAVE, "Argent qui dort",
                "Même au point bas prévu des 60 prochains jours, tes comptes courants gardent ${Money.format(lowestCents)}. " +
                    "En laissant une marge de ${Money.format(buffer)}, ${Money.format(idle / 1000 * 1000)} peuvent aller sur un livret rémunéré dès maintenant.",
                0, Action.FORECAST)
        }

        // Matelas de sécurité : 3 mois de dépenses.
        val savings = FinanceEngine.balances(wallets, active).filterKeys { id -> wallets.any { it.id == id && it.type == WalletType.EPARGNE && !it.archived } }.values.sum()
        if (monthlyExp > 0) {
            val target = monthlyExp * 3
            if (savings < target) {
                // Effort plafonné à 10 % des revenus : un objectif tenable vaut mieux qu'un objectif ambitieux abandonné.
                val income = active.filter { it.kind == TxKind.INCOME && YearMonth.from(day(it)) in fullMonths.take(3) }.sumOf { it.amountCents } / minOf(3, fullMonths.size)
                val gap = target - savings
                val perMonth = minOf(gap / 12, (income / 10).coerceAtLeast(1000)).coerceAtLeast(1000)
                val monthsNeeded = (gap + perMonth - 1) / perMonth
                ideas += Idea(Section.SAVE, "Matelas de sécurité",
                    "Repère courant : 3 mois de dépenses, soit ${Money.format(target)}. Il manque ${Money.format(gap)} : " +
                        "${Money.format(perMonth)} par mois, versés le jour de la paie, le constituent en $monthsNeeded mois.", perMonth, Action.GOALS)
            } else ideas += Idea(Section.SAVE, "Matelas de sécurité en place",
                "${Money.format(savings)} d'épargne pour ${Money.format(monthlyExp)} de dépenses par mois. Au-delà, l'épargne de long terme peut viser plus de rendement.", 0)
        }

        // --- Gagner plus ---
        val santeIds = cats.filter { Text.fold(it.name) == "SANTE" }.map { it.id }.toSet()
        val sante = -expenses.filter { it.dateEpochDay >= from90 && it.categoryId in santeIds }.sumOf { it.amountCents }
        val reimb = active.filter { it.kind == TxKind.INCOME && it.dateEpochDay >= from90 &&
            listOf("CPAM", "AMELI", "MUTUELLE", "ASSURANCE MALADIE", "REMBOURSEMENT").any { k -> Text.fold(it.label).contains(k) } }.sumOf { it.amountCents }
        if (sante >= 3000 && reimb * 2 < sante) ideas += Idea(Section.EARN, "Remboursements santé",
            "${Money.format(sante)} de dépenses santé en 3 mois pour ${Money.format(reimb)} de remboursements repérés. " +
                "Vérifie sur ameli.fr et l'espace de ta mutuelle qu'aucune feuille de soins n'est restée en attente.",
            0, Action.LINK, "https://www.ameli.fr")

        val salaryIds = cats.filter { Text.fold(it.name) == "SALAIRE" }.map { it.id }.toSet()
        val pay = if (fullMonths.isEmpty()) 0L else active.filter { it.kind == TxKind.INCOME && it.categoryId in salaryIds && YearMonth.from(day(it)) in fullMonths.take(3) }
            .sumOf { it.amountCents } / minOf(3, fullMonths.size)
        // Au-delà d'environ 1,5 smic net, la prime d'activité devient rare : on ne l'évoque qu'en dessous.
        if (salaryDays.isNotEmpty() && pay in 1..220000) {
            ideas += Idea(Section.EARN, "Prime d'activité",
                "Ton salaire tourne autour de ${Money.format(pay)} par mois. La prime d'activité dépend des revenus et de la composition du foyer : " +
                    "le simulateur de la CAF donne la réponse en quelques minutes, et la demande se refait chaque trimestre.",
                0, Action.LINK, "https://www.caf.fr/allocataires/mes-services-en-ligne/estimer-vos-droits")
        }
        // Ventes en ligne (Vinted, Leboncoin…) : ce qui rentre vraiment, et le seuil où la plateforme prévient le fisc.
        val salesIds = cats.filter { Text.fold(it.name) == "VENTES" }.map { it.id }.toSet()
        val sales = active.filter { it.kind == TxKind.INCOME && it.categoryId in salesIds && it.amountCents > 0 }
        val recentSales = sales.filter { it.dateEpochDay >= from90 }
        val shop = etal?.let { Echange.bilan(it, today) }
        if (shop != null && (shop.byPlatform.isNotEmpty() || (shop.stock?.pieces ?: 0) > 0)) {
            val n = shop.byPlatform.values.sum()
            val split = if (shop.byPlatform.size > 1) " (" + shop.byPlatform.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ${it.value}" } + ")" else ""
            val dac7 = when {
                shop.dac7Reached.isNotEmpty() -> " Seuil de déclaration atteint sur ${shop.dac7Reached.joinToString(" et ")} (30 ventes ou 2 000 € par plateforme) : " +
                    "elle transmet tes ventes au fisc et te demande un court formulaire. Ce n'est pas un impôt en soi ; acheter pour revendre est une activité à déclarer."
                shop.dac7Near.isNotEmpty() -> " " + shop.dac7Near.entries.joinToString(" ; ") { (p, left) ->
                    "$left vente${if (left > 1) "s" else ""} avant le seuil de déclaration sur $p" } + "."
                else -> ""
            }
            ideas += Idea(Section.EARN, "Ta boutique (Étal)",
                "${today.year} : $n vente${if (n > 1) "s" else ""}$split, ${Money.format(shop.revenue)}, soit ${Money.format(shop.margin)} de marge " +
                    "après pièces, frais et emballages." +
                    (shop.bestMonth?.let { (m, v) -> " Meilleur mois : ${Insights.monthName(m)} (${Money.format(v)})." } ?: "") +
                    (shop.stock?.takeIf { it.pieces > 0 }?.let { st -> " Stock : ${st.pieces} pièce${if (st.pieces > 1) "s" else ""} " +
                        "(${Money.format(st.valeurCout)} au prix d'achat), dont ${st.enLigne} en ligne." } ?: "") + dac7,
                shop.monthlyMargin.coerceAtLeast(0))
        } else if (recentSales.size >= 3) {
            val year = sales.filter { day(it).year == today.year }
            val n = year.size
            val total = year.sumOf { it.amountCents }
            val best = sales.filter { YearMonth.from(day(it)) > YearMonth.from(today).minusMonths(6) }.groupBy { YearMonth.from(day(it)) }
                .maxByOrNull { (_, l) -> l.sumOf { it.amountCents } }
            val perMonth = recentSales.sumOf { it.amountCents } / 3
            val dac7 = when {
                n >= 30 || total > 2000_00 -> " Seuil de déclaration atteint pour ${today.year} (30 ventes ou 2 000 € sur une plateforme) : elle transmet tes ventes " +
                    "au fisc et te demande un court formulaire. Ce n'est pas un impôt : revendre ses affaires personnelles n'est en général pas imposable ; " +
                    "acheter ou fabriquer pour revendre est une activité à déclarer."
                n >= 20 -> " Au plus ${30 - n} vente${if (30 - n > 1) "s" else ""} avant que la plateforme transmette tes ventes ${today.year} au fisc " +
                    "(seuil de 30 ventes ou 2 000 €) : ce n'est pas un impôt en soi."
                else -> ""
            }
            ideas += Idea(Section.EARN, "Tes ventes en ligne",
                "${recentSales.size} virements de ventes en 3 mois, ${Money.format(recentSales.sumOf { it.amountCents })}" +
                    (best?.let { (m, l) -> ". Meilleur mois : ${Insights.monthName(m)} (${l.size}, ${Money.format(l.sumOf { it.amountCents })})" } ?: "") +
                    (if (n > recentSales.size) ". Depuis le 1er janvier : $n, ${Money.format(total)}" else "") +
                    ". Un virement peut regrouper plusieurs ventes." + dac7,
                perMonth)
        } else ideas += Idea(Section.EARN, "Revendre ce qui dort",
            "Vêtements, électronique, meubles, équipements de loisirs : les plateformes de seconde main transforment un placard en rentrée d'argent. " +
                "Indique la vente comme revenu « Ventes » pour la suivre ici.", 0)
        ideas += Idea(Section.EARN, "Cashback et points",
            "Ta banque ou ta carte propose peut-être des remises chez certains marchands : active-les avant tes achats prévus (carburant, courses, voyages).",
            0, Action.REVOLUT)

        return Plan(ideas.sortedWith(compareBy<Idea> { it.section.ordinal }.thenByDescending { it.certain }.thenByDescending { it.monthlyCents }))
    }
}
