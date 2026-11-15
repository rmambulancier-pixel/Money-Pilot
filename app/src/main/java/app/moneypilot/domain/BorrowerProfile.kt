package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth

/**
 * Profil emprunteur : les critères qu'un prêteur regarde sur des relevés de compte,
 * calculés sur l'appareil (fonctions pures). Ce n'est pas un score officiel : il n'en existe
 * pas en France, chaque banque applique sa propre grille. Les seuils sont des repères courants.
 */
object BorrowerProfile {
    enum class Level { GOOD, WATCH, BAD, UNKNOWN }

    data class Criterion(val title: String, val value: String, val level: Level, val advice: String)

    data class Profile(
        val months: Int,
        val criteria: List<Criterion>,
        val verdict: String,
        val debtRatioPct: Int?,
        val monthlyCreditCents: Long,
        val monthlyHousingCents: Long,
        val remainingCents: Long,
        val overdraftDays: Int,
        val incidents: Int,
    ) {
        val rated get() = criteria.count { it.level != Level.UNKNOWN }
        val good get() = criteria.count { it.level == Level.GOOD }
    }

    private val CREDIT = listOf("CREDIT", "PRET", "COFIDIS", "CETELEM", "SOFINCO", "FLOA", "ONEY", "FRANFINANCE", "YOUNITED", "COFINOGA",
        "FINANCO", "DIAC", "LOA", "LEASING", "CA CONSUMER FINANCE", "BNP PARIBAS PF", "CARREFOUR BANQUE")
    private val SPLIT = listOf("ALMA", "KLARNA", "PAYPAL 4X", "PAIEMENT 4X", "PAIEMENT 3X", "SCALAPAY", "PLEDG")
    private val HOUSING = listOf("LOYER", "LOYERS")
    private val INCIDENT = listOf("REJET", "REJETE", "IMPAYE", "IMPAYES", "COMMISSION D INTERVENTION", "COMMISSION INTERVENTION", "AGIOS",
        "INTERETS DEBITEURS", "FRAIS IRREGULARITE", "AVIS A TIERS DETENTEUR", "SAISIE ATTRIBUTION", "SATD", "LETTRE D INFORMATION")
    private val GAMBLING = listOf("FDJ", "PMU", "WINAMAX", "BETCLIC", "UNIBET", "POKERSTARS", "PARIONS SPORT", "ZEBET", "BWIN", "NETBET")

    private fun has(label: String, words: List<String>): Boolean {
        val f = " ${Text.fold(label)} "
        return words.any { f.contains(" $it ") }
    }

    private fun ym(t: TransactionEntity) = YearMonth.from(LocalDate.ofEpochDay(t.dateEpochDay))

    /** Jours où au moins un compte courant a fini la journée sous zéro, sur [days] jours. */
    fun overdraftDays(wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate, days: Int = 180): Int {
        val end = today.toEpochDay()
        val negative = HashSet<Long>()
        wallets.filter { !it.archived && it.type == WalletType.COURANT }.forEach { w ->
            val l = txs.filter { it.deletedAt == null && it.walletId == w.id && it.dateEpochDay <= end }.sortedBy { it.dateEpochDay }
            if (l.isEmpty()) return@forEach
            val start = maxOf(end - days + 1, l.first().dateEpochDay)
            var bal = w.initialBalanceCents
            var i = 0
            while (i < l.size && l[i].dateEpochDay < start) { bal += l[i].amountCents; i++ }
            for (d in start..end) {
                while (i < l.size && l[i].dateEpochDay == d) { bal += l[i].amountCents; i++ }
                if (bal < 0) negative.add(d)
            }
        }
        return negative.size
    }

    fun compute(wallets: List<WalletEntity>, cats: List<CategoryEntity>, txs: List<TransactionEntity>, today: LocalDate): Profile {
        val cur = YearMonth.from(today)
        val active = txs.filter { it.deletedAt == null && it.kind != TxKind.TRANSFER }
        val recent = (1..3).map { cur.minusMonths(it.toLong()) }.filter { m -> active.any { ym(it) == m } }
        if (recent.isEmpty()) return Profile(0, emptyList(), "Pas encore assez d'historique", null, 0, 0, 0, 0, 0)
        val n = recent.size
        val inRecent = active.filter { ym(it) in recent }
        val creditCat = cats.filter { it.name == "Crédits" }.map { it.id }.toSet()
        val housingCat = cats.filter { it.name == "Logement" }.map { it.id }.toSet()
        val investCat = cats.filter { it.name == Insights.SAVINGS_CATEGORY }.map { it.id }.toSet()
        fun isCredit(t: TransactionEntity) = t.kind == TxKind.EXPENSE && (t.categoryId in creditCat || has(t.label, CREDIT) || has(t.label, SPLIT))
        fun isHousing(t: TransactionEntity) = t.kind == TxKind.EXPENSE && !isCredit(t) && (t.categoryId in housingCat || has(t.label, HOUSING))

        val income = inRecent.filter { it.kind == TxKind.INCOME }.sumOf { it.amountCents } / n
        val credit = inRecent.filter(::isCredit).sumOf { -it.amountCents } / n
        val housing = inRecent.filter(::isHousing).sumOf { -it.amountCents } / n
        val spent = inRecent.filter { it.kind == TxKind.EXPENSE && it.categoryId !in investCat }.sumOf { -it.amountCents } / n
        val gambling = inRecent.filter { it.kind == TxKind.EXPENSE && has(it.label, GAMBLING) }.sumOf { -it.amountCents } / n
        val from6 = today.toEpochDay() - 179
        val last6 = active.filter { it.dateEpochDay >= from6 && it.dateEpochDay <= today.toEpochDay() }
        val splits = last6.count { it.kind == TxKind.EXPENSE && has(it.label, SPLIT) }
        val incidents = last6.count { has(it.label, INCIDENT) }
        val overdraft = overdraftDays(wallets, txs, today)

        val criteria = ArrayList<Criterion>()

        // 1. Taux d'endettement : logement + crédits, rapportés aux revenus.
        val ratio = if (income > 0) ((credit + housing) * 100 / income).toInt() else null
        criteria += if (ratio == null) Criterion("Taux d'endettement", "Aucun revenu vu sur $n mois", Level.UNKNOWN,
            "Sans revenu visible sur les comptes suivis, ce critère ne peut pas être calculé.")
        else Criterion("Taux d'endettement", "$ratio % des revenus",
            when { ratio <= 30 -> Level.GOOD; ratio <= 35 -> Level.WATCH; else -> Level.BAD },
            "${Money.format(housing)} de logement et ${Money.format(credit)} de crédits par mois pour ${Money.format(income)} de revenus. " +
                (if (splits > 0) "$splits paiement(s) fractionné(s) en 6 mois (Alma, Klarna…) : ils sont comptés comme du crédit et un prêteur les voit. " else "") +
                when {
                    ratio <= 30 -> "Tu es sous le repère de 35 %, il reste de la marge pour une mensualité de ${Money.format((income * 35 / 100 - credit - housing).coerceAtLeast(0))}."
                    ratio <= 35 -> "Tu es à la limite du repère de 35 % : un nouveau crédit a peu de chances de passer sans en solder un autre."
                    else -> "Au-dessus du repère de 35 % : solde d'abord le plus petit crédit ou regroupe-les avant toute nouvelle demande."
                })

        // 2. Reste à vivre après logement et crédits.
        val remaining = income - housing - credit
        criteria += if (income <= 0) Criterion("Reste à vivre", "Non calculable", Level.UNKNOWN, "Il dépend des revenus, absents sur la période.")
        else Criterion("Reste à vivre", "${Money.format(remaining)} par mois",
            when { remaining >= 120_000 -> Level.GOOD; remaining >= 80_000 -> Level.WATCH; else -> Level.BAD },
            "Ce qu'il reste une fois le logement et les crédits payés. Les prêteurs veulent en général au moins 800 à 1 200 € pour un foyer, " +
                "davantage avec des enfants. Les versements de ton conjoint vus sur les comptes sont comptés dans les revenus.")

        // 3. Découverts.
        criteria += Criterion("Découverts", if (overdraft == 0) "Aucun jour à découvert en 6 mois" else "$overdraft jour(s) à découvert en 6 mois",
            when { overdraft == 0 -> Level.GOOD; overdraft <= 5 -> Level.WATCH; else -> Level.BAD },
            if (overdraft == 0) "C'est le premier point regardé sur les relevés. Garde trois mois sans découvert avant toute demande."
            else "Un prêteur demande les trois derniers relevés : attends trois mois complets sans découvert avant de déposer un dossier.")

        // 4. Incidents de paiement.
        criteria += Criterion("Incidents de paiement", if (incidents == 0) "Aucun en 6 mois" else "$incidents en 6 mois",
            when { incidents == 0 -> Level.GOOD; incidents <= 2 -> Level.WATCH; else -> Level.BAD },
            if (incidents == 0) "Aucun rejet de prélèvement, agios ou commission d'intervention repéré dans les libellés."
            else "Rejets de prélèvement, agios ou commissions d'intervention repérés dans les libellés. Cherche « rejet » ou « agios » dans Opérations pour les voir.")

        // 5. Régularité des revenus sur 6 mois.
        val six = (1..6).map { cur.minusMonths(it.toLong()) }.filter { m -> active.any { ym(it) == m } }
        val perMonth = six.map { m -> active.filter { it.kind == TxKind.INCOME && ym(it) == m }.sumOf { it.amountCents } }
        val avg6 = if (perMonth.isEmpty()) 0 else perMonth.sum() / perMonth.size
        criteria += if (six.size < 3 || avg6 <= 0) Criterion("Régularité des revenus", "Moins de 3 mois d'historique", Level.UNKNOWN,
            "Il faut au moins trois mois complets pour juger de la stabilité.")
        else {
            val low = (perMonth.min() * 100 / avg6).toInt()
            Criterion("Régularité des revenus", "Mois le plus faible : $low % de la moyenne",
                when { low >= 80 -> Level.GOOD; low >= 60 -> Level.WATCH; else -> Level.BAD },
                "Sur ${six.size} mois : ${Money.format(avg6)} en moyenne, ${Money.format(perMonth.min())} le mois le plus faible. " +
                    "Des revenus stables comptent autant que leur montant.")
        }

        // 6. Capacité d'épargne.
        val rate = if (income > 0) ((income - spent) * 100 / income).toInt() else null
        criteria += if (rate == null) Criterion("Capacité d'épargne", "Non calculable", Level.UNKNOWN, "Elle dépend des revenus, absents sur la période.")
        else Criterion("Capacité d'épargne", "${Money.format(income - spent, signed = true)} par mois ($rate %)",
            when { rate >= 10 -> Level.GOOD; rate >= 0 -> Level.WATCH; else -> Level.BAD },
            when {
                rate >= 10 -> "Tu mets de côté chaque mois : c'est la preuve qu'une mensualité de plus est supportable."
                rate >= 0 -> "Tu finis à l'équilibre sans vraie marge. Une épargne régulière, même de 50 €, pèse dans un dossier."
                else -> "Tu dépenses plus que tu ne gagnes sur la période : aucun prêteur sérieux n'ajoutera une mensualité à ça."
            })

        // 7. Jeux d'argent : affiché seulement s'il y en a.
        if (gambling > 0) criteria += Criterion("Jeux d'argent", "${Money.format(gambling)} par mois",
            if (income > 0 && gambling * 100 <= income * 2) Level.WATCH else Level.BAD,
            "Les paris et jeux en ligne visibles sur les relevés font partie des motifs de refus classiques. À arrêter trois mois avant une demande.")

        val bad = criteria.count { it.level == Level.BAD }
        val watch = criteria.count { it.level == Level.WATCH }
        val verdict = when {
            bad >= 2 || (ratio != null && ratio > 35) -> "Dossier fragile"
            bad == 1 || watch >= 2 -> "Dossier à consolider"
            watch == 1 -> "Dossier correct"
            else -> "Dossier solide"
        }
        return Profile(n, criteria, verdict, ratio, credit, housing, remaining, overdraft, incidents)
    }
}
