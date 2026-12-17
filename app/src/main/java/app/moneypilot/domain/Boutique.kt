package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * La boutique (Étal) vue comme une petite entreprise : ventes et marge d'après Étal, argent réellement entré et sorti
 * d'après la banque, projections, conseils, et ce que coûterait une déclaration en micro-entreprise.
 *
 * Tout est calculé sur le téléphone. Les projections sont statistiques (lissage exponentiel amorti sur les ventes
 * mensuelles) : avec quelques mois d'historique, la fourchette compte plus que le chiffre central.
 */
object Boutique {

    data class Month(
        val ym: YearMonth,
        val ventes: Int,
        /** Prix de vente cumulé (chiffre d'affaires). */
        val ca: Long,
        val cogs: Long,
        val frais: Long,
        val emballage: Long,
        /** Virements des plateformes arrivés sur les comptes. */
        val encaisse: Long,
        /** Achats de stock et fournitures payés. */
        val achats: Long,
    ) {
        val marge get() = ca - cogs - frais - emballage
        /** Ce que la boutique a apporté (positif) ou pris (négatif) à la trésorerie du foyer ce mois-là. */
        val tresorerie get() = encaisse - achats
    }

    data class Forecast(val ym: YearMonth, val ventes: Double, val low: Double, val high: Double, val ca: Long, val marge: Long)

    data class Advice(val title: String, val detail: String, val urgent: Boolean = false)

    /** Simulation d'une micro-entreprise de vente de marchandises (taux 2026). */
    data class Statut(
        val caYear: Long, val cotisationsYear: Long, val impotYear: Long,
        val caNext12: Long, val cotisationsNext12: Long, val acreNext12: Long,
        val params: NetMargin.Params,
    )

    /** Une plateforme face au seuil de déclaration, sur l'année civile. */
    data class Dac7Line(val platform: String, val sales: Int, val revenueCents: Long) {
        val reached get() = Echange.Dac7.reached(sales, revenueCents)
        val progress get() = Echange.Dac7.progress(sales, revenueCents)
    }

    data class Report(
        val months: List<Month>,
        val forecast: List<Forecast>,
        val year: Int,
        val ventesYear: Int,
        val caYear: Long,
        val margeYear: Long,
        val achatsYear: Long,
        val encaisseYear: Long,
        val panierMoyen: Long,
        val margeParPiece: Long,
        /** Ventes par mois, moyenne des 3 derniers mois complets. */
        val ventesParMois: Double,
        val stock: Echange.Stock?,
        /** Mois de stock au rythme actuel, null sans ventes. */
        val moisDeStock: Double?,
        /** Mois où le stock actuel serait épuisé au rythme projeté, sans réassort. */
        val rupture: YearMonth?,
        /** Trésorerie cumulée de la boutique (encaissé − achats) depuis le début, mois par mois. */
        val cashCumul: List<Pair<YearMonth, Long>>,
        /** Mois où la trésorerie cumulée redevient positive au rythme projeté, sans nouvel achat ; null si déjà positive ou hors horizon. */
        val pointMort: YearMonth?,
        /** Ventes encaissées par les plateformes mais pas encore virées sur un compte. */
        val enAttente: Long,
        val parPlateforme: Map<String, Int>,
        /** Vinted, eBay, Leboncoin, Depop, Opla toujours, plus toute autre plateforme qui a vendu. */
        val dac7: List<Dac7Line>,
        /** Bénéfice net toutes charges comprises : année, mois en cours. */
        val netYear: NetMargin.Breakdown?,
        val netMonth: NetMargin.Breakdown?,
        /** Ventes des 30 derniers jours sous la cible (orange) ou le plancher (rouge), la pire d'abord. */
        val ventesSousCible: List<Pair<Echange.Vente, NetMargin.Breakdown>>,
        val advice: List<Advice>,
        val statut: Statut,
        val fromEtal: Boolean,
    )

    const val HORIZON = 6

    private val ONLINE = setOf("Vinted", "eBay", "Leboncoin", "Depop", "Opla", "Etsy")

    fun build(etal: Echange.Activite?, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate,
              params: NetMargin.Params = NetMargin.Params()): Report? {
        val resale = cats.filter { Text.fold(it.name) == Text.fold(Echange.RESALE_CATEGORY) }.map { it.id }.toSet()
        val salesCat = cats.filter { Text.fold(it.name) == "VENTES" }.map { it.id }.toSet()
        val active = txs.filter { it.deletedAt == null }
        val payouts = active.filter { t -> t.kind == TxKind.INCOME && t.amountCents > 0 && (Echange.platformOf(t.label) != null || t.categoryId in salesCat) }
        val bankBuys = active.filter { it.kind == TxKind.EXPENSE && it.categoryId in resale }
        val ventes = etal?.ventes.orEmpty().mapNotNull { v -> v.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { it to v } }
        if (ventes.isEmpty() && payouts.isEmpty()) return null

        fun ym(d: Long) = YearMonth.from(LocalDate.ofEpochDay(d))
        val now = YearMonth.from(today)
        val firstData = listOfNotNull(ventes.minOfOrNull { YearMonth.from(it.first) }, payouts.minOfOrNull { ym(it.dateEpochDay) }, bankBuys.minOfOrNull { ym(it.dateEpochDay) })
            .minOrNull() ?: now
        val start = maxOf(firstData, now.minusMonths(23))
        // Achats : ce qui est sorti des comptes (catégorie « Achats pour la revente »), plus les commandes et fournitures
        // d'Étal qu'aucun paiement bancaire ne règle (payées autrement : carte cadeau, porte-monnaie de la plateforme…).
        val left = bankBuys.toMutableList()
        val etalBuys: List<Pair<YearMonth, Long>> = etal?.let { a ->
            (a.commandes.map { it.date to it.montant } + a.fournitures.map { it.date to it.montant }).mapNotNull { (d, amount) ->
                val day = runCatching { LocalDate.parse(d) }.getOrNull() ?: return@mapNotNull null
                val paid = left.filter { it.dateEpochDay in day.toEpochDay() - 1..day.toEpochDay() + 7 && abs(-it.amountCents - amount) * 4 <= amount }
                    .minByOrNull { abs(-it.amountCents - amount) }
                if (paid != null) { left.remove(paid); null } else YearMonth.from(day) to amount
            }
        }.orEmpty()
        val months = generateSequence(start) { it.plusMonths(1) }.takeWhile { it <= now }.map { m ->
            val vs = ventes.filter { YearMonth.from(it.first) == m }.map { it.second }
            Month(
                m, vs.size, vs.sumOf { it.prix }, vs.sumOf { it.cout }, vs.sumOf { it.frais }, vs.sumOf { it.emballage },
                payouts.filter { ym(it.dateEpochDay) == m }.sumOf { it.amountCents },
                -bankBuys.filter { ym(it.dateEpochDay) == m }.sumOf { it.amountCents } + etalBuys.filter { it.first == m }.sumOf { it.second },
            )
        }.toList()

        // Sans Étal, la banque donne le chiffre d'affaires (virements) mais pas les ventes ni la marge.
        val fromEtal = ventes.isNotEmpty()
        val full = months.filter { it.ym < now }
        val series = (if (fromEtal) full.map { it.ventes.toDouble() } else full.map { it.encaisse.toDouble() }).dropWhile { it == 0.0 }
        val recent = ventes.filter { !it.first.isBefore(today.minusDays(90)) }.map { it.second }.ifEmpty { ventes.map { it.second } }
        val panier = if (recent.isEmpty()) 0 else recent.sumOf { it.prix } / recent.size
        val margePiece = if (recent.isEmpty()) 0 else recent.sumOf { it.marge } / recent.size
        val last3 = full.takeLast(3)
        val parMois = if (last3.isEmpty()) 0.0 else last3.sumOf { if (fromEtal) it.ventes.toDouble() else it.encaisse.toDouble() } / last3.size

        // Projection : lissage exponentiel de Holt, tendance amortie, fourchette à 80 %.
        val proj = holt(series)
        val forecast = (1..HORIZON).map { h ->
            val (c, sd) = proj(h)
            val low = max(0.0, c - 1.28 * sd)
            val high = c + 1.28 * sd
            val m = now.plusMonths(h.toLong())
            if (fromEtal) Forecast(m, c, low, high, (c * panier).roundToLong(), (c * margePiece).roundToLong())
            else Forecast(m, c, low, high, c.roundToLong(), 0)
        }

        val stock = etal?.stock
        val moisDeStock = if (stock != null && parMois > 0 && fromEtal) stock.pieces / parMois else null
        var cumulSold = 0.0
        // Le réassort en route compte : il sera vendable avant que le stock actuel soit épuisé.
        val available = (stock?.pieces ?: 0) + (stock?.enCommande ?: 0)
        val rupture = if (stock != null && fromEtal && available > 0) forecast.firstOrNull { cumulSold += it.ventes; cumulSold > available }?.ym else null

        var cash = 0L
        val cashCumul = months.map { cash += it.tresorerie; it.ym to cash }
        var c2 = cash
        val pointMort = if (cash >= 0) null else forecast.firstOrNull { f ->
            c2 += if (fromEtal) (f.ventes * (panier - (if (recent.isEmpty()) 0 else recent.sumOf { it.frais } / recent.size))).roundToLong() else f.ca
            c2 >= 0
        }?.ym

        val since = today.minusMonths(13).withDayOfMonth(1)
        val paidByPlatform = payouts.filter { !LocalDate.ofEpochDay(it.dateEpochDay).isBefore(since) }
            .groupBy { Echange.platformOf(it.label) ?: "Autre" }.mapValues { (_, l) -> l.sumOf { it.amountCents } }
        val enAttente = ventes.filter { !it.first.isBefore(since) && it.second.plateforme in ONLINE }.groupBy { it.second.plateforme }
            .map { (p, l) -> l.sumOf { it.second.prix - it.second.frais } - (paidByPlatform[p] ?: 0) }.filter { it > 0 }.sum()

        val yearMonths = months.filter { it.ym.year == today.year }
        val caYear = if (fromEtal) yearMonths.sumOf { it.ca } else yearMonths.sumOf { it.encaisse }
        val caNext12 = run {
            val f6 = forecast.sumOf { it.ca }
            f6 + (forecast.lastOrNull()?.ca ?: 0) * (12 - forecast.size)
        }
        val statut = Statut(
            caYear, NetMargin.rate(caYear, params.contributionRateBp), NetMargin.rate(caYear, params.effectiveTaxBp),
            caNext12, NetMargin.rate(caNext12, params.contributionRateBp), NetMargin.rate(caNext12, params.acreRateBp), params,
        )
        val yearSales = ventes.filter { it.first.year == today.year }.map { it.second }
        val parPlateforme = yearSales.groupingBy { it.plateforme }.eachCount()
        val dac7 = (Echange.Dac7.PLATFORMS + parPlateforme.keys.filter { it !in Echange.Dac7.PLATFORMS && it != "Vente directe" }).distinct().map { p ->
            Dac7Line(p, parPlateforme[p] ?: 0, yearSales.filter { it.plateforme == p }.sumOf { it.prix })
        }
        val monthSales = ventes.filter { YearMonth.from(it.first) == now }.map { it.second }
        val netYear = if (fromEtal && yearSales.isNotEmpty()) NetMargin.ofSales(yearSales, params) else null
        val netMonth = if (fromEtal && monthSales.isNotEmpty()) NetMargin.ofSales(monthSales, params) else null
        val sousCible = ventes.filter { !it.first.isBefore(today.minusDays(30)) }.map { it.second to NetMargin.ofSale(it.second, params) }
            .filter { it.second.level == NetMargin.Level.ORANGE || it.second.level == NetMargin.Level.RED }
            .sortedBy { it.second.percentBp ?: 0 }

        val report = Report(
            months, forecast, today.year, yearMonths.sumOf { it.ventes }, caYear, yearMonths.sumOf { it.marge },
            yearMonths.sumOf { it.achats }, yearMonths.sumOf { it.encaisse }, panier, margePiece, parMois, stock, moisDeStock, rupture,
            cashCumul, pointMort, enAttente, parPlateforme, dac7, netYear, netMonth, sousCible, emptyList(), statut, fromEtal,
        )
        return report.copy(advice = advice(report, recent, today))
    }

    /** Lissage de Holt à tendance amortie. Retourne, pour un horizon h, la prévision et son écart type. */
    fun holt(s: List<Double>, alpha: Double = 0.5, beta: Double = 0.3, phi: Double = 0.8): (Int) -> Pair<Double, Double> {
        if (s.isEmpty()) return { 0.0 to 0.0 }
        if (s.size == 1) return { s[0] to s[0] * 0.5 }
        var level = s[0]
        var trend = s[1] - s[0]
        val errors = ArrayList<Double>()
        for (t in 1 until s.size) {
            val predicted = level + phi * trend
            errors += s[t] - predicted
            val prev = level
            level = alpha * s[t] + (1 - alpha) * (level + phi * trend)
            trend = beta * (level - prev) + (1 - beta) * phi * trend
        }
        val rmse = sqrt(errors.sumOf { it * it } / errors.size)
        // Peu d'historique : au moins 30 % du niveau d'incertitude.
        val sigma = max(rmse, 0.3 * abs(level))
        return { h ->
            var damp = 0.0; var p = phi
            repeat(h) { damp += p; p *= phi }
            max(0.0, level + damp * trend) to sigma * sqrt(h.toDouble())
        }
    }

    private fun advice(r: Report, recent: List<Echange.Vente>, today: LocalDate): List<Advice> {
        val out = ArrayList<Advice>()
        r.netMonth?.let { b ->
            if (b.level == NetMargin.Level.RED || b.level == NetMargin.Level.ORANGE) {
                val pct = b.percentBp?.let(NetMargin::formatPercent) ?: "?"
                out += Advice(if (b.level == NetMargin.Level.RED) "Bénéfice net du mois sous le plancher : $pct" else "Bénéfice net du mois sous la cible : $pct",
                    "Toutes charges comprises, il reste ${Money.format(b.netCents)} sur ${Money.format(b.revenueCents)} de ventes. " +
                        "Plancher ${NetMargin.formatPercent(b.floorBp)}, cible ${NetMargin.formatPercent(b.targetBp)} : relever les prix d'entrée, " +
                        "refuser les offres trop basses, regrouper les envois.", urgent = b.level == NetMargin.Level.RED)
            }
        }
        val pieceCost = if (recent.isEmpty()) 0 else recent.sumOf { it.cout } / recent.size
        if (r.rupture != null) {
            val need = ceil(r.ventesParMois * 2).toLong()
            out += Advice("Réassort à prévoir avant ${Insights.monthName(r.rupture)}",
                "Au rythme projeté, le stock (${r.stock?.pieces ?: 0} pièces" + (r.stock?.enCommande?.takeIf { it > 0 }?.let { ", plus $it en route" } ?: "") +
                    ") sera épuisé en ${Insights.monthName(r.rupture)}. " +
                    "Deux mois de ventes, c'est environ $need pièces, soit ${Money.formatWhole(need * pieceCost)} au coût moyen actuel.",
                urgent = r.rupture <= YearMonth.from(today).plusMonths(1))
        }
        r.moisDeStock?.let { m ->
            if (m > 6) out += Advice("Stock dormant",
                "${r.stock?.pieces ?: 0} pièces, soit ${"%.0f".format(java.util.Locale.FRANCE, m)} mois de ventes au rythme actuel. Avant tout réassort : baisser les prix " +
                    "des pièces les plus anciennes, les mettre sur une deuxième plateforme, faire des lots.")
        }
        if (r.fromEtal && r.panierMoyen > 0 && r.margeParPiece * 100 < r.panierMoyen * 40)
            out += Advice("Marge serrée",
                "Il reste ${Money.format(r.margeParPiece)} par pièce sur un prix moyen de ${Money.format(r.panierMoyen)}. " +
                    "Revoir les prix d'entrée ou le coût d'emballage, ou regrouper les ventes en lots pour un seul envoi.")
        if (r.enAttente >= 30_00) out += Advice("${Money.format(r.enAttente)} pas encore virés",
            "Ventes encaissées par les plateformes mais pas arrivées sur un compte. Les virer les remet dans le reste à vivre ; " +
                "les laisser, c'est financer les prochains achats sans toucher au compte.")
        val cash = r.cashCumul.lastOrNull()?.second ?: 0
        val bankSeen = r.months.any { it.encaisse > 0 || it.achats > 0 }
        if (!bankSeen) Unit
        else if (cash < 0) out += Advice("La boutique a avancé ${Money.formatWhole(-cash)} au foyer",
            "Depuis le début, les achats dépassent les virements reçus. " +
                (r.pointMort?.let { "Au rythme projeté et sans nouvel achat, l'argent est revenu en ${Insights.monthName(it)}." }
                    ?: "Au rythme projeté, l'argent ne revient pas dans les 6 mois sans hausse des ventes ou baisse des achats."),
            urgent = r.pointMort == null)
        else if (r.cashCumul.size >= 3) out += Advice("La boutique rapporte de la trésorerie",
            "${Money.formatWhole(cash)} de plus sur les comptes que d'achats payés depuis le début.")
        val total = r.parPlateforme.values.sum()
        val top = r.parPlateforme.maxByOrNull { it.value }
        if (total >= 15 && top != null && top.value * 10 >= total * 9)
            out += Advice("Tout sur ${top.key}",
                "${top.value} ventes sur $total cette année. Une deuxième plateforme élargit la clientèle, et chaque plateforme a son propre " +
                    "seuil de déclaration au fisc (30 ventes ou 2 000 € par an).")
        val last = r.months.lastOrNull { it.ym < YearMonth.from(today) }
        val before = r.months.filter { it.ym < YearMonth.from(today) }.dropLast(1).takeLast(3)
        if (last != null && before.size == 3) {
            val avg = before.sumOf { it.ca } / 3
            if (avg > 0 && last.ca * 10 >= avg * 13) out += Advice("${Insights.monthName(last.ym).replaceFirstChar { it.uppercase() }} au-dessus de la moyenne",
                "${Money.format(last.ca)} de ventes contre ${Money.format(avg)} en moyenne les trois mois d'avant. Regarder ce qui a marché " +
                    "(pièces, prix, jours de mise en ligne) pour le refaire.")
            if (avg > 0 && last.ca * 10 <= avg * 7) out += Advice("${Insights.monthName(last.ym).replaceFirstChar { it.uppercase() }} en retrait",
                "${Money.format(last.ca)} de ventes contre ${Money.format(avg)} en moyenne. Remettre en avant les pièces en ligne depuis longtemps.")
        }
        return out.sortedByDescending { it.urgent }
    }

    /** Résumé chiffré pour l'IA du téléphone. */
    fun prompt(r: Report): String = buildString {
        appendLine("Tu conseilles un vendeur de bijoux et accessoires d'occasion et neufs (Vinted, eBay), activité d'appoint encore non déclarée.")
        appendLine("Données (euros) :")
        r.months.takeLast(6).forEach { m ->
            appendLine("- ${m.ym}: ${m.ventes} ventes, CA ${Money.format(m.ca)}, marge ${Money.format(m.marge)}, achats ${Money.format(m.achats)}, virements ${Money.format(m.encaisse)}")
        }
        appendLine("Panier moyen ${Money.format(r.panierMoyen)}, marge par pièce ${Money.format(r.margeParPiece)}, ${"%.1f".format(java.util.Locale.FRANCE, r.ventesParMois)} ventes par mois.")
        r.stock?.let { appendLine("Stock : ${it.pieces} pièces (${Money.format(it.valeurCout)} au prix d'achat), ${it.enLigne} en ligne.") }
        appendLine("Projection 6 mois (ventes) : " + r.forecast.joinToString { "${it.ym} ${"%.0f".format(java.util.Locale.FRANCE, it.ventes)} (${"%.0f".format(java.util.Locale.FRANCE, it.low)} à ${"%.0f".format(java.util.Locale.FRANCE, it.high)})" })
        appendLine("Trésorerie cumulée de la boutique : ${Money.format(r.cashCumul.lastOrNull()?.second ?: 0)}.")
        appendLine("Écris en français, sans tiret long, 4 conseils concrets et chiffrés, une phrase courte chacun, un par ligne, commençant par « • ». Pas d'introduction ni de conclusion.")
    }
}
