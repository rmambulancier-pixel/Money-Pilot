package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.data.db.PlannedExpenseEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Dépenses à prévoir : ce qui tombe à une date connue sans revenir tous les mois (Noël, anniversaires, rentrée, vétérinaire,
 * assurance payée à l'année). Les prélèvements mensuels et la vie de tous les jours sont comptés ailleurs.
 *
 * Deux effets, jamais cachés :
 * - d'ici la paie, la dépense est retirée de ce qu'il reste, sauf la part déjà mise de côté ;
 * - après la paie, elle entre dans un montant à mettre de côté à chaque paie : le plus petit versement régulier qui paie
 *   chaque dépense à sa date.
 *
 * Rien n'est inventé : chaque montant est saisi, ou repris d'une facture passée que l'utilisateur choisit d'ajouter.
 * L'app ne déplace jamais d'argent.
 */
object APrevoir {
    /** Une dépense reste affichée quelques jours après sa date, le temps de confirmer ce qu'elle a coûté ; ensuite, place à la suivante. */
    const val GRACE_JOURS = 3L
    const val ALERTE_JOURS = 14L
    private const val RAPPEL_JOURS = 3L
    /** Autour de la date prévue, un passage du marchand d'origine règle la dépense. */
    private const val FACTURE_JOURS = 45L
    private const val HORIZON_MOIS = 12L
    private const val HORIZON_MAX_MOIS = 36L

    fun date(e: PlannedExpenseEntity): LocalDate = LocalDate.ofEpochDay(e.dateEpochDay)
    fun reste(e: PlannedExpenseEntity): Long = (e.amountCents - e.paidCents).coerceAtLeast(0)

    // ---------- Vie d'une dépense ----------

    /** La fois suivante d'une dépense réglée : l'an prochain, au montant vraiment payé s'il est connu ; null si elle est unique. Un montant jamais confirmé n'est pas rappelé. */
    fun suivante(e: PlannedExpenseEntity, payeCents: Long? = null): PlannedExpenseEntity? = if (!e.yearly) null else
        e.copy(dateEpochDay = date(e).plusYears(1).toEpochDay(), amountCents = payeCents ?: e.amountCents, paidCents = 0,
            lastCents = payeCents ?: e.paidCents.takeIf { it >= e.amountCents })

    /** Ce que le marchand de la facture d'origine a encaissé autour de la date prévue, en une ou plusieurs fois. */
    private fun reglement(e: PlannedExpenseEntity, txs: List<TransactionEntity>, today: LocalDate): Long? {
        val m = e.merchant ?: return null
        val paye = -txs.filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && it.dateEpochDay <= today.toEpochDay() &&
            abs(it.dateEpochDay - e.dateEpochDay) <= FACTURE_JOURS && Contrats.marchand(it.label) == m }.sumOf { it.amountCents }
        return paye.takeIf { it * 100 >= e.amountCents * 65 }
    }

    /** Liste d'aujourd'hui : dépenses réglées ou passées remplacées par la fois suivante, triées par date. */
    fun aJour(l: List<PlannedExpenseEntity>, txs: List<TransactionEntity>, today: LocalDate): List<PlannedExpenseEntity> = l.mapNotNull { depart ->
        val paye = reglement(depart, txs, today)
        generateSequence(if (paye == null) depart else suivante(depart, paye)) { suivante(it) }.firstOrNull { !date(it).plusDays(GRACE_JOURS).isBefore(today) }
    }.sortedWith(compareBy({ it.dateEpochDay }, { it.id }))

    // ---------- Combien mettre de côté ----------

    /** Une somme à avoir à une date : dépense saisie, ou paiement à faire de Coffre. */
    data class Somme(val nom: String, val date: LocalDate, val cents: Long, val depense: PlannedExpenseEntity? = null, val coffre: CoffrePaymentEntity? = null)

    data class Effort(
        /** À mettre de côté à chaque paie, à l'euro supérieur. 0 : ce qui est de côté suffit. */
        val parPaieCents: Long = 0,
        /** Dépense qui fixe ce montant, et nombre de paies d'ici là. */
        val fixePar: Somme? = null, val paies: Int = 0,
        /** Ce qui suffira après elle, quand c'est nettement moins. */
        val ensuiteCents: Long? = null,
    ) {
        val parSemaineCents get() = parPaieCents * 12 / 52
    }

    private fun euroSuperieur(cents: Long) = (cents + 99) / 100 * 100

    /**
     * Plus petit versement régulier, à partir de la paie du [paie] puis chaque mois, qui permet de payer chaque somme à sa
     * date sans jamais manquer. [reserveCents] : déjà de côté.
     */
    fun effort(sommes: List<Somme>, reserveCents: Long, paie: LocalDate): Effort {
        val l = sommes.sortedBy { it.date }
        fun paies(d: LocalDate) = generateSequence(0L) { it + 1 }.takeWhile { !paie.plusMonths(it).isAfter(d) }.count().coerceAtLeast(1)
        fun niveau(suite: List<Somme>, reserve: Long, faites: Int): Pair<Long, Somme>? {
            var cumul = 0L
            var haut: Pair<Long, Somme>? = null
            suite.forEach { s ->
                cumul += s.cents
                val n = (paies(s.date) - faites).coerceAtLeast(1)
                val c = euroSuperieur(((cumul - reserve).coerceAtLeast(0) + n - 1) / n)
                if (c > (haut?.first ?: 0L)) haut = c to s
            }
            return haut
        }
        val (montant, fixe) = niveau(l, reserveCents, 0) ?: return Effort()
        val n = paies(fixe.date)
        val i = l.indexOf(fixe)
        val restant = reserveCents + montant * n - l.take(i + 1).sumOf { it.cents }
        val ensuite = niveau(l.drop(i + 1), restant, n)?.first ?: 0L
        return Effort(montant, fixe, n, ensuite.takeIf { it * 10 <= montant * 8 && i < l.lastIndex })
    }

    // ---------- Bilan ----------

    data class Bilan(
        /** Dépenses saisies, à jour, par date. */
        val depenses: List<PlannedExpenseEntity> = emptyList(),
        /** Celles d'ici la paie, et la part que la réserve ne couvre pas : elle seule est retirée de ce qu'il reste. Passé sa date, une dépense est censée être payée : elle n'est plus retirée. */
        val avant: List<PlannedExpenseEntity> = emptyList(), val avantCents: Long = 0,
        /** Épargne comptée comme déjà mise de côté. */
        val reserveCents: Long = 0,
        /** Sommes d'après la paie, sur douze mois au moins. */
        val sommes: List<Somme> = emptyList(),
        /** À partir de la prochaine paie, attendue le [paie]. */
        val effort: Effort = Effort(), val paie: LocalDate? = null,
        /** Si l'effort commence dès la paie en cours, dépenses d'ici la prochaine comprises : sert au plan du mois. */
        val cettePaie: Effort = Effort(),
        /** Dernier jour avant la paie, et épargne du plan pas encore versée : pour refaire le calcul pendant une saisie. */
        internal val fin: LocalDate? = null, internal val planifieCents: Long = 0,
    ) {
        /** Dépenses encore à payer dans les [jours] prochains jours, sauf celles déjà au calendrier par Coffre. */
        fun dansLes(jours: Long, today: LocalDate) = depenses.filter { e -> reste(e) > 0 && !date(e).isAfter(today.plusDays(jours)) && (e in avant || fin == null || date(e).isAfter(fin)) }

        /** Tout ce qui est noté, mois par mois, dépenses d'ici la paie comprises : douze mois à partir de la paie. */
        fun parMois(): List<Pair<YearMonth, List<Somme>>> {
            val p = paie ?: return emptyList()
            val l = avant.map { Somme(it.name, date(it), reste(it), it) } + sommes
            val debut = minOf(YearMonth.from(p), l.minOfOrNull { YearMonth.from(it.date) } ?: YearMonth.from(p))
            return generateSequence(debut) { it.plusMonths(1) }.takeWhile { it < YearMonth.from(p).plusMonths(12) }.map { m -> m to l.filter { YearMonth.from(it.date) == m } }.toList()
        }

        /** Ce que la réserve paie d'ici la paie. */
        val couvertCents get() = avant.sumOf(::reste) - avantCents
        val vide get() = depenses.isEmpty() && sommes.isEmpty()
    }

    /** Un paiement de Coffre et une dépense saisie désignent la même chose : montant voisin, ou nom commun et montant proche, à un mois près. */
    private fun meme(e: PlannedExpenseEntity, label: String, cents: Long, jour: LocalDate) = abs(jour.toEpochDay() - e.dateEpochDay) <= 31 &&
        (Contrats.proche(cents, reste(e), 2) || (Contrats.memeMarchand(e.name, label) && Contrats.proche(cents, reste(e), 25)))

    /**
     * [reserveCents] : épargne disponible ; [planifieCents] : épargne du plan du mois pas encore versée, elle paiera aussi.
     * [fin] : dernier jour avant la paie ; [paie] : jour où elle est attendue ; [coffre] : paiements à faire d'après la paie ;
     * [comptees] : lignes de l'échéancier déjà retirées d'ici là, pour ne pas compter deux fois une dépense notée aussi dans Coffre.
     */
    fun bilan(
        l: List<PlannedExpenseEntity>, txs: List<TransactionEntity>, reserveCents: Long, fin: LocalDate, paie: LocalDate, today: LocalDate,
        coffre: List<CoffrePaymentEntity> = emptyList(), comptees: List<Echeancier.Ligne> = emptyList(), planifieCents: Long = 0,
    ): Bilan {
        val depenses = aJour(l, txs, today)
        val avant = depenses.filter { e -> !date(e).isBefore(today) && !date(e).isAfter(fin) && reste(e) > 0 &&
            comptees.none { it.source == Echeancier.Source.COFFRE && meme(e, it.label, it.amountCents, it.repere ?: it.date) } }
        val total = avant.sumOf(::reste)
        val reserve = (reserveCents + planifieCents).coerceAtLeast(0)
        val couvert = minOf(total, reserve)
        // Douze mois de paies, davantage si une dépense unique est plus lointaine : il faut commencer tôt pour elle.
        val limite = paie.plusMonths(HORIZON_MAX_MOIS)
        val jusqua = (depenses.filter { !it.yearly }.map(::date) + coffre.map { LocalDate.ofEpochDay(it.dateEpochDay) })
            .filter { !it.isAfter(limite) }.fold(paie.plusMonths(HORIZON_MOIS)) { a, b -> maxOf(a, b) }
        val sommes = depenses.flatMap { e ->
            generateSequence(e) { suivante(it) }.takeWhile { !date(it).isAfter(jusqua) }.filter { date(it).isAfter(fin) && reste(it) > 0 }
                .map { Somme(it.name, date(it), reste(it), e) }.toList()
        } + coffre.mapNotNull { p -> p.amountCents?.let { Somme(p.label, LocalDate.ofEpochDay(p.dateEpochDay), it, coffre = p) } }
            .filter { s -> s.date.isAfter(fin) && !s.date.isAfter(jusqua) && depenses.none { meme(it, s.nom, s.cents, s.date) } }
        val proches = avant.map { Somme(it.name, date(it), reste(it), it) }
        return Bilan(depenses, avant, total - couvert, reserveCents.coerceAtLeast(0), sommes.sortedBy { it.date },
            effort(sommes, reserve - couvert, paie), paie, effort(proches + sommes, reserveCents.coerceAtLeast(0), paie.minusMonths(1)), fin, planifieCents)
    }

    private fun refaire(b: Bilan, l: List<PlannedExpenseEntity>, txs: List<TransactionEntity>, today: LocalDate): Bilan =
        if (b.fin == null || b.paie == null) b else bilan(l, txs, b.reserveCents, b.fin, b.paie, today, b.sommes.mapNotNull { it.coffre }, planifieCents = b.planifieCents)

    /** Le même bilan avec cette dépense, ajoutée ou modifiée, et sans elle : son effet, montré pendant la saisie. */
    fun avec(b: Bilan, e: PlannedExpenseEntity, txs: List<TransactionEntity>, today: LocalDate) = refaire(b, b.depenses.filter { it.id != e.id } + e, txs, today)
    fun sans(b: Bilan, id: Long, txs: List<TransactionEntity>, today: LocalDate) = refaire(b, b.depenses.filter { it.id != id }, txs, today)

    // ---------- Phrases ----------

    /** « aujourd'hui », « dans 9 jours », « dans 3 mois », « il y a 2 jours ». */
    fun quand(d: LocalDate, today: LocalDate): String {
        val j = ChronoUnit.DAYS.between(today, d)
        return when {
            j < -1 -> "il y a ${-j} jours"
            j == -1L -> "hier"
            j == 0L -> "aujourd'hui"
            j == 1L -> "demain"
            j < 60 -> "dans $j jours"
            else -> "dans ${ChronoUnit.MONTHS.between(today, d.plusDays(5))} mois"
        }
    }

    /** « 14 mars », avec l'année si ce n'est pas celle en cours. */
    fun jour(d: LocalDate, today: LocalDate) = PayCycle.short(d) + if (d.year == today.year) "" else " ${d.year}"

    /** D'où vient ce montant : « 610 € à payer d'ici le 15 déc. 2027, moins 40 € déjà de côté, répartis sur 12 paies. » */
    fun explication(b: Bilan, today: LocalDate): String {
        val f = b.effort.fixePar ?: return if (b.sommes.isEmpty()) "Rien à préparer après la paie pour l'instant." else "Ton épargne couvre déjà tout ce qui est noté."
        val i = b.sommes.indexOf(f)
        val deCote = (b.reserveCents + b.planifieCents - b.couvertCents).coerceAtLeast(0)
        return (if (i <= 0) "${f.nom}, ${Money.formatWhole(f.cents)} le ${jour(f.date, today)}" else "${Money.formatWhole(b.sommes.take(i + 1).sumOf { it.cents })} à payer d'ici le ${jour(f.date, today)}") +
            (if (deCote > 0) ", moins ${Money.formatWhole(deCote)} déjà de côté" else "") +
            (if (b.effort.paies > 1) ", répartis sur ${b.effort.paies} paies." else ", sur une seule paie.") +
            (b.effort.ensuiteCents?.let { if (it == 0L) " Après, il n'y aura plus rien à ajouter." else " Après, ${Money.formatWhole(it)} suffiront." } ?: "")
    }

    /** Pour les questions et l'IA du téléphone : montant par paie et prochaines dates. Null si rien n'est noté. */
    fun resume(b: Bilan, today: LocalDate): String? {
        if (b.vide) return null
        val prochaines = (b.avant.map { Somme(it.name, date(it), reste(it), it) } + b.sommes).take(4).joinToString(", ") { "${it.nom} le ${jour(it.date, today)} (${Money.formatWhole(it.cents)})" }
        return (if (b.effort.parPaieCents > 0) "${Money.formatWhole(b.effort.parPaieCents)} à mettre de côté à chaque paie. " else "") + explication(b, today) +
            if (prochaines.isEmpty()) "" else " Prochaines dépenses : $prochaines."
    }

    /**
     * Ce que ce montant demande au quotidien. [h] : habitudes mesurées ; quand les comptes finissent d'ordinaire à sec, le dire :
     * la somme n'existe pas encore, elle se prend sur la vie courante.
     */
    fun realite(b: Bilan, besoin: Rythme.Besoin?, h: Foyer.Habitudes?): String? {
        val e = b.effort
        if (e.parPaieCents <= 0) return null
        val semaine = "${Money.formatWhole(e.parSemaineCents.coerceAtLeast(100))} de moins par semaine" + (besoin?.let { ", sur ${Money.formatWhole(it.semaineCents)} d'habitude" } ?: "")
        return if (h != null && h.aSec * 2 >= h.periodes) "D'habitude, il ne reste rien avant la paie (${h.aSec} fois sur ${h.periodes}) : cet argent se prend sur la vie courante, $semaine."
            else "Pris sur la vie courante, c'est $semaine."
    }

    /** Ce qu'il en est d'une dépense proche, pour l'alerte et la notification. */
    fun conseil(b: Bilan, e: PlannedExpenseEntity, today: LocalDate): String = when {
        date(e).isBefore(today) -> if (e.yearly) "Sa date est passée. Note ce qu'elle a coûté dans « À prévoir » : ce sera ton repère l'an prochain." else "Sa date est passée : elle n'est plus comptée."
        e !in b.avant -> b.paie?.let { "Elle tombe après la paie attendue le ${PayCycle.short(it)} : garde ${Money.formatWhole(euroSuperieur(reste(e)))} sur celle-ci." } ?: "Elle approche."
        b.avantCents == 0L -> "Ton épargne la couvre."
        b.couvertCents > 0 -> "Ton épargne en couvre une partie, le reste est déjà retiré de ce qu'il te reste jusqu'à la paie."
        else -> "Elle est déjà retirée de ce qu'il te reste jusqu'à la paie."
    }.let { if (it.endsWith("..")) it.dropLast(1) else it }

    /** Dépenses des [ALERTE_JOURS] prochains jours. */
    fun proches(b: Bilan, today: LocalDate) = b.depenses.filter { reste(it) > 0 && !date(it).isAfter(today.plusDays(ALERTE_JOURS)) }

    /** Une notification deux semaines avant, un rappel trois jours avant, jamais davantage. Clé à retenir et dépense, ou null. */
    fun aNotifier(b: Bilan, deja: Set<String>, today: LocalDate): Pair<String, PlannedExpenseEntity>? = proches(b, today).filter { !date(it).isBefore(today) }.firstNotNullOfOrNull { e ->
        val rappel = !date(e).isAfter(today.plusDays(RAPPEL_JOURS))
        "${e.id}:${e.dateEpochDay}:${if (rappel) RAPPEL_JOURS else ALERTE_JOURS}".takeIf { it !in deja }?.let { it to e }
    }

    // ---------- Propositions ----------

    enum class Genre { NOEL, ANNIVERSAIRE, RENTREE, ACTIVITES, ANIMAUX, FACTURE }

    data class Proposition(
        /** Retenue par « Ignorer ». */
        val cle: String, val genre: Genre, val nom: String, val detail: String,
        /** Montant de la facture passée ; jamais proposé sans facture. */
        val cents: Long? = null, val jour: LocalDate? = null, val marchand: String? = null,
    )

    private fun prochain(mois: Int, jour: Int, today: LocalDate) =
        LocalDate.of(today.year, mois, jour).let { if (it.isAfter(today)) it else it.plusYears(1) }

    /** Ce que ce foyer a sans doute à prévoir et n'a pas encore noté, puis les grosses factures passées une seule fois en un an. */
    fun propositions(
        foyer: Foyer, l: List<PlannedExpenseEntity>, wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate,
        ignorees: Set<String> = emptySet(),
    ): List<Proposition> {
        fun notes(mot: String) = l.count { mot in Text.fold(it.name) }
        val out = ArrayList<Proposition>()
        if (notes("NOEL") == 0) out += Proposition("noel", Genre.NOEL, "Noël", "Cadeaux et repas, avec l'argent prêt avant les achats", jour = prochain(12, 15, today))
        val anniversaires = notes("ANNIVERSAIRE")
        if (foyer.personnes > anniversaires) out += Proposition("anniversaire", Genre.ANNIVERSAIRE, "Anniversaire",
            "${foyer.personnes} personne${if (foyer.personnes > 1) "s" else ""} au foyer, ${if (anniversaires == 0) "aucun noté" else "$anniversaires noté${if (anniversaires > 1) "s" else ""}"}")
        if (foyer.enfants > 0 && notes("RENTREE") == 0) out += Proposition("rentree", Genre.RENTREE, "Rentrée scolaire", "Fournitures, vêtements, assurance scolaire", jour = prochain(8, 25, today))
        if (foyer.enfants > 0 && notes("ACTIVITE") == 0) out += Proposition("activites", Genre.ACTIVITES, "Activités des enfants", "Inscriptions de septembre : sport, danse, musique", jour = prochain(9, 10, today))
        if (foyer.animaux > 0 && notes("VETERINAIRE") == 0) out += Proposition("animaux", Genre.ANIMAUX, "Vétérinaire", "Vaccins et visite de l'année")
        val notees = l.mapNotNull { it.merchant }.toSet()
        val nom = cats.associate { it.id to it.name }
        facturesIsolees(wallets, txs, cats, today).filter { it.marchand !in notees }.take(FACTURES_MAX).forEach { f ->
            out += Proposition("facture:${f.marchand}", Genre.FACTURE, Contrats.nom(f.label),
                (if (f.fois > 1) "Payé en ${f.fois} fois à partir du " else "Payé le ") + jour(f.date, today) + (f.categorieId?.let { nom[it] }?.let { ", $it" } ?: "") +
                    if (f.annuelle) " : déjà le cas l'an dernier" else "",
                f.cents, f.date.plusYears(1), f.marchand)
        }
        return out.filter { it.cle !in ignorees }
    }

    private const val FACTURES_MAX = 6
    private const val FACTURE_CENTS = 100_00L
    /** Un achat payé en plusieurs fois : au plus quatre paiements égaux, sur trois mois. */
    private const val FOIS_MAX = 4
    private const val FOIS_JOURS = 95L
    /** Ce n'est pas là qu'on trouve des factures annuelles : la vie courante, et l'argent envoyé ou déplacé. */
    private val HORS_FACTURES = setOf("ALIMENTATION", "RESTAURANTS ET SORTIES", "VIREMENTS ENVOYES", "RETRAITS D ESPECES", "ACHATS POUR LA REVENTE", "EPARGNE ET INVESTISSEMENTS", "FRAIS BANCAIRES")

    data class Facture(val marchand: String, val label: String, val cents: Long, val date: LocalDate, val fois: Int, val categorieId: Long?, val annuelle: Boolean)

    /**
     * Grosses factures des douze derniers mois passées une seule fois, en un ou plusieurs paiements rapprochés : assurance à
     * l'année, garage, voyage. Un simple relevé : c'est à l'utilisateur de dire celles qui reviendront. Celles déjà payées un an
     * plus tôt au même marchand viennent en premier, puis les contrats, puis les plus chères.
     */
    fun facturesIsolees(wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate): List<Facture> {
        val comptes = wallets.filter { !it.archived && it.type == WalletType.COURANT }.map { it.id }.toSet()
        val exclues = cats.filter { Text.fold(it.name) in HORS_FACTURES }.map { it.id }.toSet()
        val contrats = Contrats.categories(cats)
        val depuis = today.minusMonths(12).toEpochDay()
        val active = txs.filter { it.deletedAt == null && it.walletId in comptes && it.kind != TxKind.TRANSFER && it.dateEpochDay <= today.toEpochDay() }
        val parMarchand = active.groupBy { Contrats.marchand(it.label) }.filterKeys { it.length >= 3 }
        return parMarchand.mapNotNull { (marchand, tous) ->
            val passages = tous.filter { it.amountCents < 0 && it.dateEpochDay >= depuis }.sortedBy { it.dateEpochDay }
            // Contrat mensuel du même marchand : son montant, et ses rattrapages de deux à quatre mois, ne sont pas des factures isolées.
            val mensuels = Contrats.series(passages).filter { it.mois >= 3 }.map { it.montantCents }
            val isoles = passages.filter { p -> mensuels.none { m -> (1..4).any { Contrats.proche(-p.amountCents, it * m, 20) } } }
            val plusGros = isoles.minByOrNull { it.amountCents } ?: return@mapNotNull null
            val gros = isoles.filter { Contrats.proche(-it.amountCents, -plusGros.amountCents, 10) }
            val premier = gros.first()
            val total = -gros.sumOf { it.amountCents }
            when {
                total < FACTURE_CENTS || gros.size > FOIS_MAX || gros.last().dateEpochDay - premier.dateEpochDay > FOIS_JOURS -> null
                // Un magasin où l'on revient n'envoie pas de facture : à côté, seulement de petits paiements.
                isoles.any { it !in gros && it.amountCents * 2 <= plusGros.amountCents } || isoles.size > FOIS_MAX + 2 -> null
                gros.any { it.categoryId in exclues } -> null
                // « Prénom Nom motif To Prénom Nom » : argent envoyé à quelqu'un.
                gros.any { " TO " in " ${Text.fold(it.label)} " } -> null
                tous.filter { it.amountCents > 0 && it.dateEpochDay >= premier.dateEpochDay }.sumOf { it.amountCents } * 10 >= total * 9 -> null
                else -> {
                    val annuelle = tous.any { it.amountCents < 0 && abs(it.dateEpochDay - (premier.dateEpochDay - 365)) <= FACTURE_JOURS }
                    Facture(marchand, plusGros.label, total, LocalDate.ofEpochDay(premier.dateEpochDay), gros.size, premier.categoryId, annuelle)
                }
            }
        }.sortedWith(compareBy<Facture> { !it.annuelle }.thenBy { it.categorieId !in contrats }.thenByDescending { it.cents })
    }
}
