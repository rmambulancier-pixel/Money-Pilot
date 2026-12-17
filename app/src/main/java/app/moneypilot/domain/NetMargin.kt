package app.moneypilot.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

/**
 * Bénéfice net de la boutique en pourcentage du chiffre d'affaires, toutes charges comprises : coût d'achat, frais de
 * plateforme et de paiement, envoi non refacturé, emballage, cotisations sociales (micro-entreprise, vente de
 * marchandises) et impôt. Même calcul que Étal (Coffre#25), sur les ventes reçues par l'échange local.
 *
 * Seuils : vert au-dessus de 62 %, orange de 60 à 62 % inclus, rouge sous 60 %. Comparaison sur les montants exacts :
 * 59,99 % reste rouge, 62 % pile est orange.
 */
object NetMargin {
    /** Cotisations, taux prudent : 12,3 % vente de marchandises + 0,1 % formation professionnelle. */
    const val NORMAL_RATE_BP = 1240
    /** ACRE, première année (création après le 1er juillet 2026). */
    const val ACRE_RATE_BP = 930
    const val FLOOR_BP = 6000
    const val TARGET_BP = 6200
    private const val MAX_RATE_BP = 5000

    /** Paramètres modifiables. [taxRateBp] : impôt sur le chiffre d'affaires, 0 par défaut (pas de versement libératoire). */
    data class Params(
        val acre: Boolean = false,
        val contributionRateBp: Int = NORMAL_RATE_BP,
        val acreRateBp: Int = ACRE_RATE_BP,
        val taxRateBp: Int = 0,
        val floorBp: Int = FLOOR_BP,
        val targetBp: Int = TARGET_BP,
    ) {
        val effectiveContributionBp get() = (if (acre) acreRateBp else contributionRateBp).coerceIn(0, MAX_RATE_BP)
        val effectiveTaxBp get() = taxRateBp.coerceIn(0, MAX_RATE_BP)
    }

    enum class Level(val label: String) { GREEN("vert"), ORANGE("orange"), RED("rouge"), NONE("sans objet") }

    /** Montant × taux en points de base, arrondi au centime le plus proche. */
    fun rate(cents: Long, bp: Int): Long = BigDecimal.valueOf(cents).multiply(BigDecimal.valueOf(bp.toLong()))
        .divide(BigDecimal.valueOf(10_000), 0, RoundingMode.HALF_UP).toLong()

    data class Breakdown(
        val revenueCents: Long, val costCents: Long, val feesCents: Long, val shippingCents: Long, val packagingCents: Long,
        val contributionsCents: Long, val taxCents: Long, val floorBp: Int, val targetBp: Int,
    ) {
        val chargesCents get() = costCents + feesCents + shippingCents + packagingCents + contributionsCents + taxCents
        val netCents get() = revenueCents - chargesCents
        /** 6260 = 62,60 % ; null sans chiffre d'affaires. */
        val percentBp: Int? get() = if (revenueCents <= 0) null else BigDecimal.valueOf(netCents).multiply(BigDecimal.valueOf(10_000))
            .divide(BigDecimal.valueOf(revenueCents), 0, RoundingMode.HALF_UP).toInt()
        val level: Level get() = when {
            revenueCents <= 0 -> Level.NONE
            netCents * 10_000 < floorBp.toLong() * revenueCents -> Level.RED
            netCents * 10_000 > targetBp.toLong() * revenueCents -> Level.GREEN
            else -> Level.ORANGE
        }

        fun lines(): List<String> = buildList {
            add("Chiffre d'affaires : ${Money.format(revenueCents)}")
            add("Coût d'achat : −${Money.format(costCents)}")
            add("Frais plateforme et paiement : −${Money.format(feesCents)}")
            if (shippingCents > 0) add("Envoi non refacturé : −${Money.format(shippingCents)}")
            add("Emballage : −${Money.format(packagingCents)}")
            add("Cotisations sociales : −${Money.format(contributionsCents)}")
            add("Impôt : −${Money.format(taxCents)}")
            add("Bénéfice net : ${Money.format(netCents)}" + (percentBp?.let { " (${formatPercent(it)})" } ?: ""))
        }

        operator fun plus(o: Breakdown) = Breakdown(revenueCents + o.revenueCents, costCents + o.costCents, feesCents + o.feesCents,
            shippingCents + o.shippingCents, packagingCents + o.packagingCents, contributionsCents + o.contributionsCents,
            taxCents + o.taxCents, floorBp, targetBp)
    }

    fun compute(revenueCents: Long, costCents: Long, feesCents: Long, packagingCents: Long = 0, shippingCents: Long = 0, p: Params = Params()) =
        Breakdown(revenueCents, costCents, feesCents, shippingCents, packagingCents,
            rate(revenueCents, p.effectiveContributionBp), rate(revenueCents, p.effectiveTaxBp), p.floorBp, p.targetBp)

    fun ofSale(v: Echange.Vente, p: Params = Params()) = compute(v.prix, v.cout, v.frais, v.emballage, v.envoi, p)

    /** Synthèse : montants additionnés avant le pourcentage. */
    fun ofSales(ventes: List<Echange.Vente>, p: Params = Params()): Breakdown =
        ventes.map { ofSale(it, p) }.fold(compute(0, 0, 0, p = p)) { a, b -> a + b }

    /** « 62,6 % » : une décimale, virgule. */
    fun formatPercent(bp: Int): String {
        val tenths = BigDecimal.valueOf(bp.toLong()).divide(BigDecimal.TEN, 0, RoundingMode.HALF_UP).toLong()
        val abs = kotlin.math.abs(tenths)
        return "${if (tenths < 0) "−" else ""}${abs / 10},${abs % 10} %"
    }

    data class Alert(val key: String, val level: Level, val title: String, val text: String)

    /**
     * Alertes à notifier sur l'activité reçue d'Étal : chaque vente des 30 derniers jours, et le mois en cours.
     * Orange ou rouge : alerte si le niveau diffère du dernier notifié pour la même clé (donc toujours la première fois).
     * Vert : pas d'alerte, et la clé est oubliée pour qu'une nouvelle dégradation alerte de nouveau.
     * Retourne les alertes et la mémoire à garder.
     */
    fun alerts(a: Echange.Activite, p: Params, today: LocalDate, last: Map<String, Level>): Pair<List<Alert>, Map<String, Level>> {
        val out = ArrayList<Alert>()
        val memory = last.toMutableMap()
        fun check(key: String, subject: String, b: Breakdown) {
            val level = b.level
            if (level != Level.ORANGE && level != Level.RED) { memory.remove(key); return }
            if (memory[key] == level) return
            memory[key] = level
            val pct = b.percentBp?.let(::formatPercent) ?: "?"
            val title = if (level == Level.RED) "Bénéfice net sous le plancher : $pct" else "Bénéfice net sous la cible : $pct"
            val seuil = if (level == Level.RED) "plancher de ${formatPercent(b.floorBp)} franchi"
                else "entre ${formatPercent(b.floorBp)} et ${formatPercent(b.targetBp)}"
            out += Alert(key, level, title, "$subject : $pct du prix toutes charges comprises ($seuil). " +
                "Bénéfice ${Money.format(b.netCents)} sur ${Money.format(b.revenueCents)}.")
        }
        val dated = a.ventes.mapNotNull { v -> v.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { it to v } }
        dated.filter { !it.first.isBefore(today.minusDays(30)) }.sortedBy { it.first }.forEach { (d, v) ->
            check("vente:${v.id}", "Vente ${v.plateforme} du ${d.dayOfMonth}/${d.monthValue} à ${Money.format(v.prix)}", ofSale(v, p))
        }
        val m = YearMonth.from(today)
        val month = dated.filter { YearMonth.from(it.first) == m }.map { it.second }
        if (month.isNotEmpty()) check("mois:$m", "Boutique, ${Insights.monthName(m)}", ofSales(month, p))
        // Les ventes sorties de la fenêtre ne sont plus suivies.
        val recentKeys = dated.filter { !it.first.isBefore(today.minusDays(30)) }.map { "vente:${it.second.id}" }.toSet()
        memory.keys.removeAll { it.startsWith("vente:") && it !in recentKeys }
        memory.keys.removeAll { it.startsWith("mois:") && it != "mois:$m" }
        return out to memory
    }
}
