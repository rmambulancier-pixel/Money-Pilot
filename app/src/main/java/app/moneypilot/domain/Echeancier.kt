package app.moneypilot.domain

import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/**
 * Calendrier des prélèvements des 31 prochains jours, compte courant par compte courant : les échéances saisies,
 * plus les prélèvements repérés tout seuls dans l'historique (contrats du foyer, voir [Contrats], et autres mouvements au
 * même libellé et au montant stable chaque mois, voir Projection.monthlyFlows) qui ne correspondent à aucune échéance saisie,
 * et les paiements à faire notés dans Coffre.
 *
 * Alerte : si, dans les 3 prochains jours, un prélèvement trouvera un compte sans assez d'argent. Un compte Revolut ne
 * passe pas en négatif : le prélèvement serait rejeté. Les rentrées attendues ne comptent que si elles arrivent la
 * veille au plus tard ; le jour même, la charge passe d'abord (prudence).
 */
object Echeancier {
    enum class Source { SAISIE, REPEREE, COFFRE }

    /** Pourquoi un paiement de Coffre est montré sans être compté. */
    enum class Ecart { MONTANT_INCONNU, DEJA_PASSE, TROP_ANCIEN }

    /** amountCents : positif pour une sortie, négatif pour une rentrée (sert seulement au calcul des manques) ; 0 si Coffre l'ignore. */
    data class Ligne(
        val key: String, val label: String, val amountCents: Long, val date: LocalDate, val walletId: Long,
        val source: Source, val ruleId: Long? = null, val enRetard: Boolean = false,
        /** Jour habituel dans le mois (sert à créer une échéance à partir d'un prélèvement repéré). */
        val jour: Int = date.dayOfMonth,
        val ecart: Ecart? = null,
        /** Date notée dans Coffre, ou jour du paiement déjà passé en banque. */
        val repere: LocalDate? = null,
        /** Paiement de Coffre qui a pris la place d'un prélèvement mensuel attendu. */
        val remplace: Boolean = false,
    ) {
        val sortie get() = amountCents > 0 || source == Source.COFFRE
    }

    data class Manque(val ligne: Ligne, val walletName: String, val soldeAvantCents: Long, val manqueCents: Long)

    const val HORIZON_JOURS = 31L
    const val ALERTE_JOURS = 3L
    /** Un prélèvement repéré peut arriver jusqu'à 5 jours après son jour habituel avant d'être considéré comme manqué. */
    private const val RETARD_JOURS = 5L

    private fun courants(wallets: List<WalletEntity>) = wallets.filter { !it.archived && it.type == WalletType.COURANT }

    private fun dateDans(m: YearMonth, jour: Int) = m.atDay(minOf(jour, m.lengthOfMonth()))

    private fun signedKey(t: TransactionEntity) = (if (t.amountCents < 0) "-" else "+") + Text.merchantKey(t.label)

    /** Une échéance saisie couvre déjà ce mouvement : même compte, même sens, et même marchand ou montant et jour proches. */
    private fun couvert(f: Projection.Flow, walletId: Long, rules: List<RecurringRuleEntity>): Boolean = rules.any { r ->
        r.active && r.walletId == walletId && (r.kind == TxKind.EXPENSE) == (f.amountCents < 0) && (
            "${if (r.kind == TxKind.EXPENSE) "-" else "+"}${Text.merchantKey(r.label)}" == f.key ||
                (abs(r.amountCents - abs(f.amountCents)) * 10 <= abs(f.amountCents) && abs(r.dayOfMonth - f.dayOfMonth) <= 3)
            )
    }

    /**
     * Achat en magasin qui revient chaque mois (même enseigne, montant voisin) : ce n'est pas un prélèvement. Mêmes
     * critères que les échéances suspectes : catégorie d'achats courants, plusieurs passages par mois, ou jours dispersés.
     */
    private fun achat(f: Projection.Flow, walletId: Long, active: List<TransactionEntity>, shopping: Set<Long>, today: LocalDate): Boolean {
        if (f.amountCents >= 0) return false
        val from = today.minusMonths(6).toEpochDay()
        val l = active.filter { it.walletId == walletId && it.amountCents < 0 && it.dateEpochDay >= from && signedKey(it) == f.key }
        if (l.isEmpty()) return false
        if (l.maxBy { it.dateEpochDay }.categoryId in shopping) return true
        val months = l.map { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }.distinct().size
        if (l.size * 2 > months * 3) return true
        return !Insights.regularDays(l.map { LocalDate.ofEpochDay(it.dateEpochDay).dayOfMonth })
    }

    /** Contrats assez réguliers pour être comptés d'avance. Une échéance saisie du même marchand ne couvre que le contrat de son montant. */
    private fun contrats(wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<app.moneypilot.data.db.CategoryEntity>, today: LocalDate) =
        Contrats.series(Contrats.paiements(wallets, txs, cats, today)).filter { it.fiable(today) }

    private fun couvert(s: Contrats.Serie, freres: Int, rules: List<RecurringRuleEntity>): Boolean = rules.any { r ->
        r.active && r.kind == TxKind.EXPENSE && (
            (Contrats.marchand(r.label) == s.marchand && (freres == 1 || Contrats.proche(r.amountCents, s.montantCents, 20))) ||
                (Contrats.proche(r.amountCents, s.montantCents, 10) && abs(r.dayOfMonth - s.jour) <= 3))
    }

    /** Clé d'un mouvement repéré que l'utilisateur a écarté (« Ignorer ») : marchand signé et compte. */
    fun exclusion(key: String, walletId: Long) = "$key|$walletId"

    /** La même clé pour une ligne du calendrier : un paiement de Coffre n'a pas de compte à lui. */
    fun exclusionDe(l: Ligne) = exclusion(l.key, if (l.source == Source.COFFRE) 0 else l.walletId)

    /**
     * Clés (voir [exclusion]) des prélèvements mensuels de chaque compte courant, déjà saisis en échéance ou non, sauf ceux
     * que l'utilisateur a écartés. Tout le reste des dépenses est de la vie courante (voir Rythme).
     */
    fun prelevements(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate,
        cats: List<app.moneypilot.data.db.CategoryEntity> = emptyList(), exclus: Set<String> = emptySet(),
    ): Set<String> {
        val active = txs.filter { it.deletedAt == null }
        val shopping = cats.filter { Text.fold(it.name) in Insights.SHOPPING }.map { it.id }.toSet()
        return courants(wallets).flatMap { w ->
            Projection.monthlyFlows(w.id, active, today)
                .filter { it.amountCents < 0 && !achat(it, w.id, active, shopping, today) }
                .map { exclusion(it.key, w.id) }
        }.filter { it !in exclus }.toSet()
    }

    /** Clé d'une opération, comparable à celles de [prelevements]. */
    fun cle(t: TransactionEntity) = exclusion(signedKey(t), t.walletId)

    /** Mouvements mensuels repérés automatiquement (sorties et rentrées), à venir sur l'horizon, hors échéances saisies et achats. */
    fun reperes(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, today: LocalDate,
        cats: List<app.moneypilot.data.db.CategoryEntity> = emptyList(),
        exclus: Set<String> = emptySet(),
    ): List<Ligne> {
        val active = txs.filter { it.deletedAt == null }
        val m = YearMonth.from(today)
        val shopping = cats.filter { Text.fold(it.name) in Insights.SHOPPING }.map { it.id }.toSet()
        val contrats = contrats(wallets, txs, cats, today)
        val freres = contrats.groupingBy { it.marchand }.eachCount()
        // Plus de quelques jours de retard : le mois s'est passé sans lui (Possibles le signale), on vise le suivant.
        val lignesContrats = contrats.filter { !couvert(it, freres.getValue(it.marchand), rules) && cle(it.dernier) !in exclus }.flatMap { s ->
            s.dates(today.minusDays(RETARD_JOURS)).takeWhile { !it.isAfter(today.plusDays(HORIZON_JOURS)) }.map { d ->
                Ligne(signedKey(s.dernier), s.dernier.label, s.montantCents, maxOf(d, today), s.dernier.walletId, Source.REPEREE, enRetard = d.isBefore(today), jour = s.jour)
            }
        }
        return lignesContrats + courants(wallets).flatMap { w ->
            val flows = Projection.monthlyFlows(w.id, active, today).filter { !couvert(it, w.id, rules) && !achat(it, w.id, active, shopping, today) && exclusion(it.key, w.id) !in exclus &&
                (it.amountCents > 0 || Contrats.marchand(it.label) !in freres) }
            flows.flatMap { f ->
                // Combien de fois ce mouvement est déjà passé ce mois-ci (acompte puis solde : rang 0 puis 1).
                val passes = active.count { it.walletId == w.id && signedKey(it) == f.key && YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) == m }
                val habituel = dateDans(m, f.dayOfMonth)
                val ceMois: Ligne? = when {
                    passes > f.rank -> null
                    habituel.isBefore(today.minusDays(RETARD_JOURS)) -> null
                    habituel.isBefore(today) -> Ligne(f.key, f.label, -f.amountCents, today, w.id, Source.REPEREE, enRetard = true, jour = f.dayOfMonth)
                    else -> Ligne(f.key, f.label, -f.amountCents, habituel, w.id, Source.REPEREE, jour = f.dayOfMonth)
                }
                val suivants = generateSequence(m.plusMonths(1)) { it.plusMonths(1) }.take(2)
                    .map { Ligne(f.key, f.label, -f.amountCents, dateDans(it, f.dayOfMonth), w.id, Source.REPEREE, jour = f.dayOfMonth) }
                listOfNotNull(ceMois) + suivants
            }
        }.filter { !it.date.isAfter(today.plusDays(HORIZON_JOURS)) }
    }

    /** Échéances saisies non réglées, sur les comptes courants ; une échéance en retard de 5 jours au plus compte pour aujourd'hui. */
    fun saisies(wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, today: LocalDate): List<Ligne> {
        val ids = courants(wallets).map { it.id }.toSet()
        val range = DateRange(today.minusDays(RETARD_JOURS), today.plusDays(HORIZON_JOURS))
        return FinanceEngine.occurrences(rules.filter { it.active && it.walletId in ids }, txs, range).filter { !it.paid }.map { o ->
            val signe = if (o.rule.kind == TxKind.EXPENSE) o.rule.amountCents else -o.rule.amountCents
            Ligne("regle:${o.rule.id}", o.rule.label, signe, maxOf(o.date, today), o.rule.walletId, Source.SAISIE, o.rule.id,
                enRetard = o.date.isBefore(today), jour = o.rule.dayOfMonth)
        }
    }

    // ---------- Paiements à faire de Coffre ----------

    /** Au-delà, un paiement jamais coché dans Coffre est montré, plus compté : il est sans doute fait ou oublié. */
    private const val ANCIEN_JOURS = 31L
    private const val MEME_DATE_JOURS = 7L

    fun cleCoffre(p: CoffrePaymentEntity) = "coffre:${p.cle}"

    /** Même dépense : montant voisin à la même date, ou même nom et montant proche. */
    private fun memeDepense(p: CoffrePaymentEntity, l: Ligne): Boolean {
        val cents = p.amountCents ?: return false
        return l.sortie && l.amountCents > 0 && (Contrats.proche(cents, l.amountCents, 2) || (Contrats.memeMarchand(p.label, l.label) && Contrats.proche(cents, l.amountCents, 25)))
    }

    /** Opération bancaire qui règle déjà ce paiement : au centime près, dans les jours d'avant ; montant rond, il faut aussi le nom. */
    private fun dejaPasse(p: CoffrePaymentEntity, txs: List<TransactionEntity>, comptes: Set<Long>, today: LocalDate): TransactionEntity? {
        val cents = p.amountCents ?: return null
        return txs.filter { it.deletedAt == null && it.walletId in comptes && it.kind == TxKind.EXPENSE && -it.amountCents == cents &&
            it.dateEpochDay in p.dateEpochDay - 15..today.toEpochDay() && (cents % 100 != 0L || Contrats.memeMarchand(p.label, it.label)) }.maxByOrNull { it.dateEpochDay }
    }

    /**
     * Ajoute les paiements de Coffre au calendrier. Une même dépense n'y figure qu'une fois : la ligne de Coffre, exacte, prend la
     * place du prélèvement attendu et garde son compte. Le compte d'un paiement sans équivalent n'est pas deviné (0).
     */
    private fun avecCoffre(
        lignes: List<Ligne>, coffre: List<CoffrePaymentEntity>, wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate, exclus: Set<String>,
    ): List<Ligne> {
        if (coffre.isEmpty()) return lignes
        val comptes = courants(wallets).map { it.id }.toSet()
        val reste = lignes.toMutableList()
        val ajouts = coffre.filter { it.dateEpochDay <= today.plusDays(HORIZON_JOURS).toEpochDay() && exclusion(cleCoffre(it), 0) !in exclus }.sortedBy { it.dateEpochDay }.map { p ->
            val date = LocalDate.ofEpochDay(p.dateEpochDay)
            val passe = dejaPasse(p, txs, comptes, today)
            val meme = if (passe != null) null else reste.filter { memeDepense(p, it) && abs(it.date.toEpochDay() - maxOf(date, today).toEpochDay()) <= MEME_DATE_JOURS }
                .minByOrNull { abs(it.date.toEpochDay() - p.dateEpochDay) }?.also { reste -= it }
            val ecart = when {
                passe != null -> Ecart.DEJA_PASSE
                p.amountCents == null -> Ecart.MONTANT_INCONNU
                date.isBefore(today.minusDays(ANCIEN_JOURS)) -> Ecart.TROP_ANCIEN
                else -> null
            }
            Ligne(cleCoffre(p), p.label, p.amountCents ?: 0, maxOf(date, today), meme?.walletId ?: 0, Source.COFFRE, enRetard = date.isBefore(today) && passe == null,
                jour = date.dayOfMonth, ecart = ecart, repere = passe?.let { LocalDate.ofEpochDay(it.dateEpochDay) } ?: date, remplace = meme != null)
        }
        return reste + ajouts
    }

    /** Paiements de Coffre d'après [fin], au montant connu, qu'aucun prélèvement mensuel ne couvre déjà : à préparer (voir APrevoir). */
    fun coffreAPreparer(coffre: List<CoffrePaymentEntity>, calendrier: List<Ligne>, fin: LocalDate, exclus: Set<String>): List<CoffrePaymentEntity> = coffre.filter { p ->
        val d = LocalDate.ofEpochDay(p.dateEpochDay)
        p.amountCents != null && d.isAfter(fin) && exclusion(cleCoffre(p), 0) !in exclus && calendrier.none { it.key == cleCoffre(p) && (it.ecart != null || it.remplace) } &&
            // Prélèvement mensuel connu : la ligne de ce mois-ci, décalée de mois en mois, tombe à la même date.
            calendrier.none { l -> l.source != Source.COFFRE && memeDepense(p, l) && (0L..36L).any { abs(l.date.plusMonths(it).toEpochDay() - p.dateEpochDay) <= MEME_DATE_JOURS } }
    }

    /** Tout le calendrier, sorties et rentrées, trié par date puis sorties d'abord. */
    fun calendrier(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, today: LocalDate,
        cats: List<app.moneypilot.data.db.CategoryEntity> = emptyList(),
        exclus: Set<String> = emptySet(), coffre: List<CoffrePaymentEntity> = emptyList(),
    ): List<Ligne> =
        avecCoffre(saisies(wallets, txs, rules, today) + reperes(wallets, txs, rules, today, cats, exclus), coffre, wallets, txs, today, exclus)
            .sortedWith(compareBy<Ligne> { it.date }.thenBy { if (it.sortie) 0 else 1 }.thenByDescending { it.amountCents })

    /** Lignes que l'utilisateur a écartées et qui seraient comptées sans cela, une fois chacune. */
    fun ecartes(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, today: LocalDate,
        cats: List<app.moneypilot.data.db.CategoryEntity>, exclus: Set<String>, coffre: List<CoffrePaymentEntity> = emptyList(),
    ): List<Ligne> = if (exclus.isEmpty()) emptyList() else
        calendrier(wallets, txs, rules, today, cats, emptySet(), coffre).filter { it.source != Source.SAISIE && exclusionDe(it) in exclus }.distinctBy { exclusionDe(it) }

    /**
     * Lignes du calendrier comptées d'avance dans « ce qu'il reste » : tous les prélèvements, les paiements de Coffre au montant
     * connu et pas encore passés, et les seuls revenus saisis par l'utilisateur. Un virement seulement repéré dans l'historique (un proche, une vente) n'est pas une promesse :
     * il compte quand il arrive. L'avance de l'employeur est ajoutée par SafeToSpend. La paie elle-même, attendue à
     * [prochainePaie], ouvre la période suivante. Un virement d'un compte courant du foyer à l'autre ne coûte rien.
     */
    fun comptees(
        calendrier: List<Ligne>, rules: List<RecurringRuleEntity>, txs: List<TransactionEntity>,
        cats: List<app.moneypilot.data.db.CategoryEntity>, prochainePaie: LocalDate?, wallets: List<WalletEntity> = emptyList(),
    ): List<Ligne> {
        val salaires = Salary.salaryCategoryIds(cats)
        val employeurs = Salary.employerKeys(txs, cats)
        val regles = rules.associateBy { it.id }
        fun paie(l: Ligne) = prochainePaie != null && !l.date.isBefore(prochainePaie.minusDays(5)) &&
            (l.ruleId?.let { regles[it]?.categoryId } in salaires || Text.merchantKey(l.label) in employeurs)
        val courants = courants(wallets).map { it.id }.toSet()
        val groupes = txs.filter { it.deletedAt == null && it.transferGroupId != null && it.walletId in courants }.groupBy { it.transferGroupId }.filterValues { it.size >= 2 }.keys
        fun interne(l: Ligne) = l.source == Source.REPEREE && groupes.isNotEmpty() &&
            txs.filter { it.deletedAt == null && it.walletId == l.walletId && signedKey(it) == l.key }.maxByOrNull { it.dateEpochDay }?.transferGroupId in groupes
        return calendrier.filter { it.ecart == null && ((it.sortie && !interne(it)) || (it.source == Source.SAISIE && !it.sortie && !paie(it))) }
    }

    /**
     * Prélèvements des [jours] prochains jours qui trouveront leur compte sans assez d'argent. Solde de départ : solde
     * actuel du compte ; chaque rentrée attendue compte à partir du lendemain de sa date.
     */
    fun manques(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, today: LocalDate,
        jours: Long = ALERTE_JOURS,
        cats: List<app.moneypilot.data.db.CategoryEntity> = emptyList(),
        exclus: Set<String> = emptySet(), coffre: List<CoffrePaymentEntity> = emptyList(),
    ): List<Manque> {
        val soldes = FinanceEngine.balances(wallets, txs)
        val cal = calendrier(wallets, txs, rules, today, cats, exclus, coffre).filter { it.ecart == null }
        val limite = today.plusDays(jours)
        return courants(wallets).flatMap { w ->
            var solde = soldes[w.id] ?: 0L
            val out = ArrayList<Manque>()
            cal.filter { it.walletId == w.id && !it.date.isAfter(limite) }.forEach { l ->
                if (l.sortie) {
                    val avant = solde
                    solde -= l.amountCents
                    if (solde < 0) out += Manque(l, w.name, avant, minOf(l.amountCents, -solde))
                } else {
                    // Rentrée : disponible le lendemain ; la liste étant triée, les sorties du même jour sont déjà passées.
                    solde -= l.amountCents
                }
            }
            out
        }
    }

    /** Échéance à créer à partir d'un prélèvement repéré ; catégorie reprise de la dernière opération du même marchand. */
    fun enEcheance(l: Ligne, txs: List<TransactionEntity>, today: LocalDate): RecurringRuleEntity {
        val derniere = txs.filter { it.deletedAt == null && it.walletId == l.walletId && signedKey(it) == l.key }.maxByOrNull { it.dateEpochDay }
        return RecurringRuleEntity(
            label = l.label, kind = if (l.sortie) TxKind.EXPENSE else TxKind.INCOME, amountCents = abs(l.amountCents),
            categoryId = derniere?.categoryId, walletId = l.walletId, dayOfMonth = l.jour, startEpochDay = today.toEpochDay(),
        )
    }
}
