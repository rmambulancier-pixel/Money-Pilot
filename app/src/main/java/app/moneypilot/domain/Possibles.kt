package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Prélèvements qui peuvent s'ajouter d'ici la paie sans être certains : signalés avec leur raison, jamais déduits.
 *
 * - REVENU : prélèvement rejeté ou remboursé (même montant, même marchand), pas repayé depuis : il peut être présenté de
 *   nouveau. Constat seulement : rien ne dit s'il est dû, l'utilisateur peut l'avoir contesté ;
 * - MANQUANT : contrat dont la dernière facture n'est jamais passée, et qui a déjà rattrapé un mois manqué par une facture
 *   double. Sans ce précédent, rien n'est dit : c'est le plus souvent un contrat arrêté ;
 * - HABITUEL : contrat vu au moins trois mois, attendu d'ici la paie un mois après son dernier passage, mais absent des
 *   prélèvements comptés (jours trop variables, ou dernier passage bien plus tôt que d'habitude).
 *
 * Contrats seulement, reconnus comme dans l'échéancier (voir [Contrats]).
 */
object Possibles {
    enum class Motif { REVENU, MANQUANT, HABITUEL }

    data class Possible(
        val label: String, val cents: Long, val motif: Motif,
        /** Jour attendu (HABITUEL), dernier passage (MANQUANT), jour du retour (REVENU). */
        val date: LocalDate,
        val key: String, val walletId: Long,
        /** Nombre de mois que la prochaine facture peut couvrir (MANQUANT). */
        val mois: Int = 1,
    )

    private val RETOURS = listOf("REFUND", "REJET", "RETOUR", "ANNULATION", "REMBOURSEMENT")
    /** Mots sans valeur pour reconnaître un marchand. */
    private val GENERIQUES = setOf("PRLV", "PRELEVEMENT", "SEPA", "FACT", "FACTURE", "FROM", "VIREMENT", "PAIEMENT", "CARTE", "VOTRE", "ABONNEMENT", "MOBILE",
        "TELECOM", "PAYMENT", "SAS", "SARL", "COM", "WWW") + RETOURS
    /** Un prélèvement attendu reste annoncé quelques jours après sa date ; sa facture n'est « manquante » que bien après. */
    private const val RETARD_JOURS = 5L
    private const val MANQUE_JOURS = 12L
    /** Écart entre deux passages qui prouve qu'un mois a été sauté. */
    private const val SAUT_JOURS = 45L
    private const val REVENU_JOURS = 40L
    /** Au-delà, pour un contrat mensuel, un paiement du même montant est la facture suivante, pas le règlement de celle qui est revenue. */
    private const val REGLEMENT_JOURS = 20L

    private fun jour(t: TransactionEntity) = LocalDate.ofEpochDay(t.dateEpochDay)
    private fun mots(label: String) = Text.fold(label).split(' ').filter { it.length >= 3 && it.none(Char::isDigit) && it !in GENERIQUES }.toSet()
    private fun memeMarchand(a: String, b: String) = mots(a).any { it in mots(b) }

    /** Ce que retient « Ignorer » : ce signalement seulement. Le prélèvement habituel du même contrat reste compté. */
    fun exclusion(p: Possible) = "possible|${p.motif}|${p.key}|${p.date}"

    /** Déjà dans les prélèvements comptés, pour un montant voisin : même contrat, ou échéance saisie sous un nom proche ou à la même date. */
    private fun compte(l: Echeancier.Ligne, s: Contrats.Serie, prochain: LocalDate) =
        l.sortie && Contrats.proche(l.amountCents, s.montantCents, 20) && (Contrats.marchand(l.label) == s.marchand ||
            l.source == Echeancier.Source.SAISIE && (memeMarchand(l.label, s.dernier.label) || abs(ChronoUnit.DAYS.between(l.date, prochain)) <= 5))

    fun detecter(
        wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate,
        /** Dernier jour avant la paie, et prélèvements déjà comptés d'ici là. */
        fin: LocalDate, comptes: List<Echeancier.Ligne>, exclus: Set<String> = emptySet(),
    ): List<Possible> {
        val courants = wallets.filter { !it.archived && it.type == WalletType.COURANT }.map { it.id }.toSet()
        val recents = txs.filter { it.deletedAt == null && it.walletId in courants && it.kind != TxKind.TRANSFER && it.dateEpochDay <= today.toEpochDay() }
        val paiements = Contrats.paiements(wallets, txs, cats, today)
        val out = ArrayList<Possible>()
        fun signaler(p: Possible) { if (p.key !in exclus && exclusion(p) !in exclus) out += p }

        // Prélèvements revenus sur le compte. Réglés ensuite au même montant, ils comptent comme un passage normal.
        val vus = HashSet<Long>()
        val impayes = HashSet<Long>()
        recents.filter { it.amountCents > 0 && RETOURS.any { m -> " ${Text.fold(it.label)} ".contains(" $m ") } }.sortedBy { it.dateEpochDay }.forEach { r ->
            val e = paiements.lastOrNull { it.walletId == r.walletId && -it.amountCents == r.amountCents && it.dateEpochDay in r.dateEpochDay - 15..r.dateEpochDay &&
                it.id !in vus && memeMarchand(it.label, r.label) } ?: return@forEach
            vus += e.id
            val suites = recents.filter { it.id != e.id && it.amountCents < 0 && it.dateEpochDay >= r.dateEpochDay && memeMarchand(it.label, e.label) }
            // Même montant tous les mois : passé trois semaines, c'est déjà la facture suivante.
            val mensuel = paiements.filter { it.id != e.id && it.dateEpochDay < e.dateEpochDay && Contrats.marchand(it.label) == Contrats.marchand(e.label) && Contrats.proche(-it.amountCents, r.amountCents, 5) }
                .map { YearMonth.from(jour(it)) }.distinct().size >= 3
            if (suites.any { Contrats.proche(-it.amountCents, r.amountCents, 2) && (!mensuel || it.dateEpochDay - r.dateEpochDay <= REGLEMENT_JOURS) }) return@forEach
            impayes += e.id
            val rattrape = suites.any { p -> (2..4).any { Contrats.proche(-p.amountCents, it * r.amountCents, 8) } }
            if (!rattrape && today.toEpochDay() - r.dateEpochDay <= REVENU_JOURS) signaler(Possible(e.label, r.amountCents, Motif.REVENU, jour(r), Echeancier.cle(e), e.walletId))
        }

        Contrats.series(paiements.filter { it.id !in impayes }).groupBy { it.marchand }.forEach { (marchand, l) ->
            if (out.any { Contrats.marchand(it.label) == marchand }) return@forEach
            val stables = l.filter { it.mois >= 3 && !it.dernierJour.isBefore(today.minusMonths(3)) }
            val principale = stables.maxByOrNull { it.mois } ?: return@forEach

            // Facture jamais passée : tout paiement du même contrat, même d'un autre montant, vaut passage. Jugé sur ce que la
            // banque a déjà transmis : sans opération récente sur ce compte, une absence ne prouve rien.
            val tous = l.flatMap { it.passages }.sortedBy { it.dateEpochDay }
            val dernier = tous.last()
            val vu = jour(recents.filter { it.walletId == dernier.walletId }.maxBy { it.dateEpochDay })
            val manques = generateSequence(1L) { it + 1 }.takeWhile { jour(dernier).plusMonths(it).plusDays(MANQUE_JOURS).isBefore(vu) }.count()
            val dejaDouble = tous.zipWithNext().any { (a, b) -> b.dateEpochDay - a.dateEpochDay >= SAUT_JOURS && Contrats.proche(-b.amountCents, 2 * principale.montantCents, 12) }
            if (dejaDouble && manques in 1..2) {
                // La facture à venir est déjà comptée ailleurs, ou s'ajoute à celles qui manquent.
                val suivante = jour(dernier).plusMonths(manques + 1L)
                val enPlus = if (!suivante.isAfter(fin) && comptes.none { compte(it, principale, suivante) }) 1 else 0
                signaler(Possible(dernier.label, principale.montantCents * (manques + enPlus), Motif.MANQUANT, jour(dernier), Echeancier.cle(dernier), dernier.walletId, manques + 1))
                return@forEach
            }
            stables.forEach { s ->
                val prochain = s.dernierJour.plusMonths(1)
                if (!prochain.isBefore(today.minusDays(RETARD_JOURS)) && !prochain.isAfter(fin) && comptes.none { compte(it, s, prochain) })
                    signaler(Possible(s.dernier.label, s.montantCents, Motif.HABITUEL, prochain, Echeancier.cle(s.dernier), s.dernier.walletId))
            }
        }
        return out.sortedByDescending { it.cents }
    }

    fun nom(p: Possible): String = Contrats.nom(p.label)

    fun phrase(s: Rythme.Situation, l: List<Possible>): String? = phrase(minOf(s.resteCents, s.tresorerieCents), l)

    /** À dire dès l'accueil quand ces prélèvements changent la conclusion : ce qui reste n'y suffirait pas. */
    fun phrase(resteCents: Long, l: List<Possible>): String? {
        val total = l.sumOf { it.cents }
        if (resteCents < 0 || total <= resteCents) return null
        return (if (l.size == 1) "Un prélèvement possible, ${Money.formatWhole(total)}, n'est pas compté : s'il tombe"
            else "${l.size} prélèvements possibles, ${Money.formatWhole(total)} en tout, ne sont pas comptés : s'ils tombent") + ", il manque ${Money.formatWhole(total - resteCents)}."
    }

    fun raison(p: Possible, today: LocalDate): String = when (p.motif) {
        Motif.REVENU -> "revenu sur le compte le ${PayCycle.short(p.date)}, il peut être présenté de nouveau"
        Motif.MANQUANT -> "aucune facture vue depuis le ${PayCycle.short(p.date)}, la prochaine peut ${if (p.mois <= 2) "être double" else "couvrir ${p.mois} mois"}"
        Motif.HABITUEL -> if (p.date.isBefore(today)) "attendu depuis le ${PayCycle.short(p.date)}" else "attendu vers le ${PayCycle.short(p.date)}"
    }
}
