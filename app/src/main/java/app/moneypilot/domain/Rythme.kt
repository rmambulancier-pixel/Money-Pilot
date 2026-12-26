package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * Rythme du foyer : ce qu'il faut d'habitude pour vivre, ce qu'il reste, et si ça tient jusqu'à la paie.
 *
 * La prévision du solde (Projection) apprend les habitudes telles quelles : un foyer à sec chaque fin de mois y passe
 * pour normal, puisqu'il dépense peu quand il n'a plus rien. Ici, on compare ce qui reste au besoin réel d'une semaine
 * ordinaire, mesuré sur les 12 dernières semaines :
 *
 * - vie courante : dépenses des comptes courants, remboursements déduits, hors prélèvements mensuels (saisis ou repérés),
 *   contrats, impôts, épargne, voyages et achats pour la revente ;
 * - semaine habituelle : moyenne de la moitié centrale des semaines, une fois écartés le quart le plus cher et le quart le
 *   moins cher. La médiane seule sautait d'un tiers en deux semaines chez un foyer qui alterne semaines de paie et semaines
 *   maigres, et donnait un montant qu'aucune semaine n'avait vu ;
 * - semaine économe : moyenne du quart le moins cher (3 semaines sur 12), un niveau que le foyer a vraiment tenu.
 *
 * Les rentrées sans date fixe (virements d'un proche, ventes) ne sont jamais comptées d'avance : elles sont seulement
 * signalées, et entrent dans l'enveloppe quand elles arrivent.
 */
object Rythme {
    const val SEMAINES = 12
    /** En dessous, pas assez d'habitudes : aucun verdict plutôt qu'un verdict au hasard. */
    const val SEMAINES_MIN = 6

    /** Catégories de contrats et de charges : elles ne disent rien du coût d'une semaine ordinaire. */
    private val HORS_VIE_COURANTE = Contrats.CATEGORIES + setOf("FRAIS BANCAIRES", "EPARGNE ET INVESTISSEMENTS", "ACHATS POUR LA REVENTE", "VOYAGES")

    private fun day(t: TransactionEntity) = LocalDate.ofEpochDay(t.dateEpochDay)
    fun lundi(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private fun courants(wallets: List<WalletEntity>) = wallets.filter { !it.archived && it.type == WalletType.COURANT }

    // ---------- Vie courante ----------

    /** Dit si une opération relève de la vie courante. Construit une fois, appliqué à toutes les opérations. */
    class Filtre(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate, exclus: Set<String> = emptySet(),
    ) {
        private val comptes = courants(wallets).map { it.id }.toSet()
        private val horsCategories = cats.filter { Text.fold(it.name) in HORS_VIE_COURANTE }.map { it.id }.toSet()
        private val prelevements = Echeancier.prelevements(wallets, txs, today, cats, exclus)

        operator fun invoke(t: TransactionEntity): Boolean =
            t.deletedAt == null && t.kind == TxKind.EXPENSE && t.walletId in comptes && t.recurringRuleId == null &&
                t.categoryId !in horsCategories && (t.amountCents > 0 || Echeancier.cle(t) !in prelevements)
    }

    // ---------- Besoin ----------

    data class Besoin(
        /** Semaine habituelle (moyenne de la moitié centrale) et semaine économe (moyenne du quart le moins cher). */
        val semaineCents: Long, val economeCents: Long, val semaines: Int,
    ) {
        val jourCents get() = semaineCents / 7
        val economeJourCents get() = economeCents / 7
    }

    private fun mediane(l: List<Long>): Long = l.sorted().let { s -> if (s.isEmpty()) 0 else (s[(s.size - 1) / 2] + s[s.size / 2]) / 2 }

    data class SemaineVecue(val debut: LocalDate, val depenseCents: Long, val avecPaie: Boolean)

    /**
     * Total des opérations retenues par [choix], semaine par semaine (du lundi au dimanche), sur les [n] dernières semaines
     * complètes. Les semaines d'avant [depuis] (début de l'historique) n'existent pas : elles ne comptent pas pour zéro.
     */
    private fun parSemaine(txs: List<TransactionEntity>, today: LocalDate, depuis: LocalDate, n: Int, choix: (TransactionEntity) -> Boolean): List<Pair<LocalDate, Long>> {
        val courante = lundi(today)
        val totaux = HashMap<LocalDate, Long>()
        val de = courante.minusWeeks(n.toLong()).toEpochDay()
        txs.forEach { t -> if (t.dateEpochDay >= de && t.dateEpochDay < courante.toEpochDay() && choix(t)) totaux.merge(lundi(day(t)), t.amountCents, Long::plus) }
        return (n downTo 1).map { courante.minusWeeks(it.toLong()) }.filter { !it.isBefore(depuis) }.map { it to (totaux[it] ?: 0L) }
    }

    /** Vie courante des dernières semaines complètes, de la plus ancienne à la plus récente. */
    fun semaines(txs: List<TransactionEntity>, vie: Filtre, today: LocalDate, paies: List<LocalDate> = emptyList(), n: Int = SEMAINES): List<SemaineVecue> {
        val premier = txs.asSequence().filter { vie(it) }.minOfOrNull { it.dateEpochDay }?.let(LocalDate::ofEpochDay) ?: return emptyList()
        return parSemaine(txs, today, premier, n) { vie(it) }.map { (d, c) ->
            SemaineVecue(d, (-c).coerceAtLeast(0), paies.any { p -> !p.isBefore(d) && p.isBefore(d.plusDays(7)) })
        }
    }

    fun besoin(semaines: List<SemaineVecue>): Besoin? {
        if (semaines.size < SEMAINES_MIN) return null
        val s = semaines.map { it.depenseCents }.sorted()
        val quart = s.size / 4
        fun moyenne(l: List<Long>) = l.sum() / l.size
        val habituelle = moyenne(s.subList(quart, s.size - quart))
        return if (habituelle <= 0) null else Besoin(habituelle, moyenne(s.take(quart)), s.size)
    }

    /** Rentrées des comptes courants hors employeur, par semaine (médiane) : virements de proches, ventes, prestations. */
    private fun rentreesLibres(wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate): Long {
        val ids = courants(wallets).map { it.id }.toSet()
        val salaires = Salary.salaryCategoryIds(cats)
        val employeurs = Salary.employerKeys(txs, cats)
        val premier = txs.asSequence().filter { it.deletedAt == null && it.walletId in ids }.minOfOrNull { it.dateEpochDay }?.let(LocalDate::ofEpochDay) ?: return 0
        val l = parSemaine(txs, today, premier, SEMAINES) { t ->
            t.deletedAt == null && t.kind == TxKind.INCOME && t.walletId in ids && t.categoryId !in salaires && Text.merchantKey(t.label) !in employeurs
        }
        return if (l.size < SEMAINES_MIN) 0 else mediane(l.map { it.second })
    }

    // ---------- Ça tient ? ----------

    enum class Verdict(val label: String) {
        TIENT("Ça tient"),
        /** Pas au rythme habituel, mais oui avec des semaines économes, un rythme déjà tenu par le foyer. */
        SERRE("Serré"),
        NE_TIENT_PAS("Ne tient pas"),
    }

    /** Part de la semaine du lundi au dimanche qui appartient à la période de paie. */
    data class Enveloppe(val debut: LocalDate, val fin: LocalDate, val cents: Long)

    data class Situation(
        val today: LocalDate,
        /** Premier jour de la période (la paie) et dernier jour à tenir (la veille de la suivante). */
        val debut: LocalDate, val fin: LocalDate,
        /** Vrai si la fin de période est une paie attendue (faux : fin de mois civil). */
        val paie: Boolean,
        val jours: Int,
        /** Ce qui reste pour vivre d'ici là, prélèvements déduits (jamais négatif). */
        val resteCents: Long,
        /** Même chose sans plancher : négatif quand les prélèvements dépassent l'argent des comptes. */
        val tresorerieCents: Long,
        val semaines: List<SemaineVecue>,
        val besoin: Besoin?,
        val verdict: Verdict?,
        /** Premier jour sans argent au rythme habituel. */
        val rupture: LocalDate?,
        /** Ce qui manque au plus bas, au rythme habituel puis avec des semaines économes. */
        val manqueCents: Long, val manqueEconomeCents: Long,
        /** Ce qu'il resterait au plus bas au rythme habituel : le seul argent qu'on peut épargner sans se mettre à sec. */
        val margeCents: Long,
        /** Enveloppe de la semaine en cours et vie courante déjà dépensée depuis son début. */
        val semaine: Enveloppe,
        val depenseSemaineCents: Long,
        /**
         * Ce qui peut encore être dépensé d'ici la fin de la semaine : le reste de l'enveloppe, ou, si elle est dépassée, la
         * part de ces jours dans ce qui reste jusqu'à la paie (il faut bien vivre jusqu'à dimanche).
         */
        val dIciFinSemaineCents: Long,
        /** Enveloppes des semaines suivantes jusqu'à la paie, avec ce qui restera vraiment. */
        val suivantes: List<Enveloppe>,
        /** Prélèvements attendus d'ici la paie. */
        val prelevements: List<Echeancier.Ligne>,
        /** Rentrées habituelles sans date fixe, par semaine (médiane) : jamais comptées d'avance. */
        val rentreesLibresCents: Long,
    ) {
        val parJourCents get() = resteCents / jours
        /** Négatif quand la semaine a déjà dépassé son enveloppe. */
        val resteSemaineCents get() = semaine.cents - depenseSemaineCents
        val joursSemaine get() = (ChronoUnit.DAYS.between(today, semaine.fin) + 1).toInt().coerceAtLeast(1)
        /** Jours entre la rupture prévue et la paie. */
        val joursSansRien get() = rupture?.let { (ChronoUnit.DAYS.between(it, fin) + 1).toInt() } ?: 0
        /** Une rupture la veille de la paie relève de l'arrondi : on ne la signale que deux jours avant au moins. */
        val aSignaler get() = verdict != null && verdict != Verdict.TIENT && joursSansRien >= 2
    }

    /** Un mouvement daté de la simulation (négatif : prélèvement, positif : rentrée sûre). */
    private class Mouvement(val date: LocalDate, val cents: Long)

    /**
     * Déroule la trésorerie jour par jour jusqu'à [fin]. Aujourd'hui, seul le reste du besoin du jour est retiré.
     * Renvoie le premier jour négatif et le point le plus bas.
     */
    private fun derouler(depart: Long, jourCents: Long, dejaAujourdhui: Long, mouvements: List<Mouvement>, today: LocalDate, fin: LocalDate): Pair<LocalDate?, Long> {
        var solde = depart
        var bas = Long.MAX_VALUE
        var rupture: LocalDate? = null
        var d = today
        while (!d.isAfter(fin)) {
            solde += mouvements.filter { it.date == d || (d == today && it.date.isBefore(today)) }.sumOf { it.cents }
            solde -= if (d == today) (jourCents - dejaAujourdhui).coerceAtLeast(0) else jourCents
            if (solde < bas) bas = solde
            if (solde < 0 && rupture == null) rupture = d
            d = d.plusDays(1)
        }
        return rupture to (if (bas == Long.MAX_VALUE) solde else bas)
    }

    /** Répartit [total] entre les semaines, au prorata des jours. Euros entiers, le reste sur la dernière. */
    private fun repartir(total: Long, debut: LocalDate, fin: LocalDate): List<Enveloppe> {
        val out = ArrayList<Enveloppe>()
        var a = debut
        var reste = total.coerceAtLeast(0)
        while (!a.isAfter(fin)) {
            val b = minOf(lundi(a).plusDays(6), fin)
            val joursRestants = ChronoUnit.DAYS.between(a, fin) + 1
            val part = if (b == fin) reste else reste * (ChronoUnit.DAYS.between(a, b) + 1) / joursRestants / 100 * 100
            out += Enveloppe(a, b, part)
            reste -= part
            a = b.plusDays(1)
        }
        return out
    }

    fun situation(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate,
        period: DateRange, safe: SafeToSpend.Result, echeances: List<Echeancier.Ligne>, vie: Filtre, vecues: List<SemaineVecue>, besoin: Besoin?,
        /** Paiements faits mais pas encore dans les opérations (négatifs) : déjà dépensés cette semaine. */
        enCoursCents: Long = 0,
    ): Situation {
        val late = safe.next?.late == true
        val fin = if (late) today.plusDays(2) else maxOf(period.end, today)
        val jours = (ChronoUnit.DAYS.between(today, fin) + 1).toInt()
        val utiles = echeances.filter { !it.date.isAfter(if (late) today.plusDays(3) else fin) }
        val tresorerie = safe.cashCents
        // Montant à répartir : celui de l'accueil ; quand le foyer vit sur sa réserve, ce que gardent les comptes.
        val reste = when (safe.mode) {
            SafeToSpend.Mode.PER_DAY, SafeToSpend.Mode.UNTIL_PAY -> safe.totalCents
            SafeToSpend.Mode.RESERVE, SafeToSpend.Mode.NOTHING -> safe.cashCents
        }.coerceAtLeast(0)

        // Simulation : l'argent des comptes, chaque prélèvement et chaque rentrée sûre à sa date.
        val avance = safe.expected?.takeIf { !it.first.isAfter(fin) }
        val depart = tresorerie + utiles.sumOf { it.amountCents } - (avance?.second ?: 0L)
        val mouvements = utiles.map { Mouvement(it.date, -it.amountCents) } + listOfNotNull(avance?.let { Mouvement(it.first, it.second) })
        val aujourdhui = -txs.filter { it.dateEpochDay == today.toEpochDay() && vie(it) }.sumOf { it.amountCents } - enCoursCents
        val (rupture, bas) = besoin?.let { derouler(depart, it.jourCents, aujourdhui, mouvements, today, fin) } ?: (null to tresorerie)
        val (ruptureEconome, basEconome) = besoin?.let { derouler(depart, it.economeJourCents, aujourdhui, mouvements, today, fin) } ?: (null to tresorerie)
        val verdict = when {
            besoin == null -> null
            rupture == null -> Verdict.TIENT
            ruptureEconome == null -> Verdict.SERRE
            else -> Verdict.NE_TIENT_PAS
        }

        // La semaine : ce qui restait à son début, au prorata des jours. L'enveloppe ne bouge donc pas quand on dépense.
        val debut = minOf(period.start, today)
        val debutSemaine = maxOf(lundi(today), debut)
        val depense = (-txs.filter { !day(it).isBefore(debutSemaine) && it.dateEpochDay <= today.toEpochDay() && vie(it) }.sumOf { it.amountCents } - enCoursCents)
            .coerceAtLeast(0)
        val semaine = repartir(reste + depense, debutSemaine, fin).first()
        val joursSemaine = (ChronoUnit.DAYS.between(today, semaine.fin) + 1).coerceAtLeast(1)
        val dIciFinSemaine = if (semaine.cents >= depense) semaine.cents - depense else if (joursSemaine >= jours) reste else reste * joursSemaine / jours / 100 * 100
        val apres = semaine.fin.plusDays(1)
        val suivantes = if (apres.isAfter(fin)) emptyList() else repartir(reste - dIciFinSemaine, apres, fin)

        return Situation(today, debut, fin, safe.next != null, jours, reste, tresorerie, vecues, besoin, verdict, rupture,
            (-bas).coerceAtLeast(0), (-basEconome).coerceAtLeast(0), if (besoin == null) 0 else bas.coerceAtLeast(0),
            semaine, depense, dIciFinSemaine, suivantes, utiles.filter { it.sortie }, rentreesLibres(wallets, txs, cats, today))
    }

    // ---------- Phrases ----------

    private val JOURS = arrayOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")
    private fun nom(d: LocalDate) = "${JOURS[d.dayOfWeek.value - 1]} ${if (d.dayOfMonth == 1) "1er" else d.dayOfMonth}"

    fun jour(d: LocalDate, today: LocalDate): String = when {
        d == today -> "aujourd'hui"
        d == today.plusDays(1) -> "demain"
        ChronoUnit.DAYS.between(today, d) in 2..6 -> nom(d)
        else -> "le ${PayCycle.short(d)}"
    }

    fun jusque(s: Situation) = if (s.paie) "la paie" else "la fin du mois"
    private fun n(k: Int, mot: String) = "$k $mot${if (k > 1) "s" else ""}"

    /** Le verdict et ses chiffres, sans morale. */
    fun phrase(s: Situation): String? {
        val b = s.besoin ?: return null
        val habitude = "${Money.formatWhole(b.jourCents)} par jour"
        if (s.verdict == Verdict.TIENT) return "En restant autour de ${Money.formatWhole(b.semaineCents)} par semaine, l'habitude du foyer, ça tient jusqu'à ${jusque(s)}" +
            // La marge porte sur tout l'argent des comptes, pas sur le montant à dépenser affiché au-dessus : on le dit.
            if (s.margeCents >= 10_00) " : au plus bas, il resterait ${Resume.euros(s.margeCents)} sur les comptes." else "."
        val constat = when {
            s.tresorerieCents < 0 -> "Ce qui est à payer d'ici là prend tout ce qu'il y a sur les comptes."
            s.resteCents < 1_00 -> "Il ne reste presque rien pour ${n(s.jours, "jour")}."
            s.resteCents < b.jourCents -> "Il reste ${Resume.euros(s.resteCents)} pour ${n(s.jours, "jour")}, moins d'une journée habituelle (${Money.formatWhole(b.jourCents)})."
            s.joursSansRien >= 2 -> "Au rythme habituel ($habitude), plus rien ${jour(s.rupture!!, s.today)}, ${s.joursSansRien} jours avant ${jusque(s)}."
            else -> "Au rythme habituel ($habitude), ça passe tout juste : il manque ${Money.formatWhole(s.manqueCents)} la veille de ${jusque(s)}."
        }
        return if (s.verdict == Verdict.SERRE) "$constat Avec des semaines économes (${Money.formatWhole(b.economeCents)}), ça tient."
            else "$constat Même avec des semaines économes (${Money.formatWhole(b.economeCents)}), il manque ${Money.formatWhole(s.manqueEconomeCents)}${if (s.tresorerieCents < 0) " en tout" else ""}."
    }

    /** Dernier jour de la semaine en cours : « dimanche 28 », ou « ce soir ». */
    fun finSemaine(s: Situation) = if (s.semaine.fin == s.today) "ce soir" else nom(s.semaine.fin)

    /** « du lundi 22 au dimanche 28 ». */
    fun dates(e: Enveloppe) = if (e.debut == e.fin) "du ${nom(e.debut)}" else "du ${nom(e.debut)} au ${nom(e.fin)}"

    /** Ce qu'il reste de la semaine, en une phrase. */
    fun phraseSemaine(s: Situation): String = when {
        s.resteSemaineCents >= 0 -> "Il reste ${Resume.euros(s.resteSemaineCents)} jusqu'à ${finSemaine(s)}, sur ${Money.formatWhole(s.semaine.cents)} pour la semaine."
        else -> "Il reste ${Resume.euros(s.dIciFinSemaineCents)} jusqu'à ${finSemaine(s)} : la semaine a dépassé son enveloppe de ${Money.formatWhole(-s.resteSemaineCents)} " +
            "(${Money.formatWhole(s.depenseSemaineCents)} dépensés pour ${Money.formatWhole(s.semaine.cents)} prévus)."
    }

    /**
     * Texte à partager avec l'autre adulte du foyer : des phrases, aucun libellé d'opération ni solde de compte.
     * L'app ne l'envoie jamais elle-même.
     */
    fun partage(s: Situation): String = listOfNotNull(
        "Budget de la maison ${dates(s.semaine)}.",
        phraseSemaine(s),
        if (s.prelevements.isNotEmpty()) "Prélèvements encore à passer d'ici ${jusque(s)} : ${Money.formatWhole(s.prelevements.sumOf { it.amountCents })}." else null,
        "Il reste ${Resume.euros(s.resteCents)} pour vivre jusqu'au ${PayCycle.short(s.fin)}, soit ${Resume.euros(s.parJourCents)} par jour.",
        phrase(s)?.takeIf { s.resteCents >= (s.besoin?.jourCents ?: 0L) },
    ).joinToString(" ")
}
