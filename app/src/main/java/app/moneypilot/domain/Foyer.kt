package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Le foyer : sa composition (saisie par l'utilisateur, jamais devinée), ses habitudes mesurées sur les dernières paies,
 * ce qui peut aider à tenir, et ce que les comptes reliés ne montrent pas.
 */
@Serializable
data class Foyer(val adultes: Int = 0, val enfants: Int = 0, val animaux: Int = 0) {
    val personnes get() = adultes + enfants
    val renseigne get() = personnes > 0

    fun texte(): String = listOfNotNull(
        n(adultes, "adulte"), n(enfants, "enfant"), when (animaux) { 0 -> null; 1 -> "1 animal"; else -> "$animaux animaux" },
    ).let { if (it.size > 1) it.dropLast(1).joinToString(", ") + " et " + it.last() else it.joinToString() }

    private fun n(k: Int, mot: String) = if (k == 0) null else "$k $mot${if (k > 1) "s" else ""}"

    companion object {
        const val MAX = 15
        fun encode(f: Foyer): String = Echange.json.encodeToString(serializer(), f)
        fun decode(s: String): Foyer = if (s.isBlank()) Foyer() else runCatching { Echange.json.decodeFromString(serializer(), s) }.getOrNull()
            ?.let { Foyer(it.adultes.coerceIn(0, MAX), it.enfants.coerceIn(0, MAX), it.animaux.coerceIn(0, MAX)) } ?: Foyer()
    }

    // ---------- Habitudes ----------

    /** Mesurées sur les dernières périodes de paie complètes (6 au plus) et les 12 dernières semaines. */
    data class Habitudes(
        val periodes: Int,
        /** Périodes où les comptes courants réunis sont tombés à 50 € ou moins, et jours d'avance sur la paie (médiane). */
        val aSec: Int, val joursAvantPaie: Int,
        /** Part de la vie courante dépensée dans les 10 premiers et les 10 derniers jours (%). */
        val debutPct: Int, val finPct: Int,
        /** Achats de moins de 15 €, par semaine. */
        val petitsParSemaine: Int, val petitsCentsParSemaine: Long,
    )

    /** Ce qui peut libérer de l'argent d'ici la paie. cents : montant en jeu. */
    data class Levier(val cible: Cible, val titre: String, val detail: String, val cents: Long)
    enum class Cible { ABONNEMENTS, EPARGNE, PETITS_ACHATS, BOUTIQUE, CLASSER, BANQUE }

    /** Ce que MoneyPilot ne voit pas : dit clairement, pour ne pas prendre une partie du budget pour le tout. */
    data class AngleMort(val cible: Cible, val titre: String, val detail: String)

    object Analyse {
        /** Sous ce solde réuni, on considère les comptes courants à sec. */
        const val A_SEC_CENTS = 50_00L
        const val PETIT_ACHAT_CENTS = 15_00L
        const val PERIODES = 6
        private const val ABSENCE_JOURS = 90L

        private fun pct(part: Long, total: Long) = ((part * 100 + total / 2) / total).toInt().coerceIn(0, 100)

        fun habitudes(
            wallets: List<WalletEntity>, txs: List<TransactionEntity>, vie: Rythme.Filtre, paies: List<LocalDate>, today: LocalDate,
        ): Habitudes? {
            val comptes = wallets.filter { !it.archived && it.type == WalletType.COURANT }
            val ids = comptes.map { it.id }.toSet()
            val active = txs.filter { it.deletedAt == null && it.walletId in ids }
            val premier = active.minOfOrNull { it.dateEpochDay } ?: return null
            // Une période se juge entière : entre deux paies espacées d'un mois environ, l'historique du compte couvrant tout.
            val periodes = paies.filter { !it.isAfter(today) }.sorted().zipWithNext()
                .filter { (a, b) -> ChronoUnit.DAYS.between(a, b) in 20..45 && a.toEpochDay() >= premier }.takeLast(PERIODES)
            if (periodes.size < 3) return null

            val parJour = active.groupBy { it.dateEpochDay }.mapValues { (_, l) -> l.sumOf { it.amountCents } }.toSortedMap()
            var solde = comptes.sumOf { it.initialBalanceCents }
            val soldes = HashMap<Long, Long>()
            val fin = periodes.last().second.toEpochDay()
            for (d in premier..fin) { solde += parJour[d] ?: 0L; soldes[d] = solde }
            // Le jour de la paie et le lendemain sont ignorés : le versement et les gros prélèvements s'y croisent.
            val seches = periodes.mapNotNull { (a, b) ->
                (a.toEpochDay() + 2 until b.toEpochDay()).firstOrNull { (soldes[it] ?: Long.MAX_VALUE) <= A_SEC_CENTS }?.let { (b.toEpochDay() - it).toInt() }
            }.sorted()

            val vecu = active.filter { vie(it) }
            var total = 0L; var debut = 0L; var finPeriode = 0L
            periodes.forEach { (a, b) ->
                vecu.forEach { t ->
                    if (t.dateEpochDay < a.toEpochDay() || t.dateEpochDay >= b.toEpochDay()) return@forEach
                    total -= t.amountCents
                    if (t.dateEpochDay < a.toEpochDay() + 10) debut -= t.amountCents
                    if (t.dateEpochDay >= b.toEpochDay() - 10) finPeriode -= t.amountCents
                }
            }
            if (total <= 0) return null

            val lundi = Rythme.lundi(today)
            val de = maxOf(lundi.minusWeeks(Rythme.SEMAINES.toLong()), Rythme.lundi(LocalDate.ofEpochDay(premier)))
            val semaines = ChronoUnit.WEEKS.between(de, lundi).toInt().coerceAtLeast(1)
            val petits = vecu.filter { it.dateEpochDay >= de.toEpochDay() && it.dateEpochDay < lundi.toEpochDay() && it.amountCents < 0 && -it.amountCents < PETIT_ACHAT_CENTS }
            return Habitudes(periodes.size, seches.size, if (seches.isEmpty()) 0 else seches[seches.size / 2],
                pct(debut, total), pct(finPeriode, total),
                petits.size / semaines, -petits.sumOf { it.amountCents } / semaines)
        }

        /** Point final, sans le doubler après une date abrégée (« le 2 janv. »). */
        private fun phraseFinie(s: String) = if (s.endsWith('.')) s else "$s."

        /** « Netflix.com netflix.com » → « Netflix.com », « Google Play App » → « Google Play ». */
        private fun court(label: String): String {
            val mots = Text.prettyLabel(label).split(' ').filter { it.isNotBlank() }
            val un = mots.firstOrNull() ?: return label.take(20)
            val deux = mots.getOrNull(1)?.takeIf { it.length > 1 && !it.startsWith(un, ignoreCase = true) } ?: return un.take(20)
            return "$un $deux".take(24)
        }

        fun leviers(
            s: Rythme.Situation, h: Habitudes?, wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate,
        ): List<Levier> = buildList {
            val nom = cats.associate { it.id to it.name }
            val abos = Subscriptions.detect(txs, cats, today).subs.filter {
                nom[it.categoryId] == "Télécom et abonnements" && !Cancellation.isTelecom(it.label) && !it.nextDate.isBefore(today) && !it.nextDate.isAfter(s.fin)
            }
            if (abos.isNotEmpty()) add(Levier(Cible.ABONNEMENTS,
                if (abos.size == 1) "1 abonnement passe avant ${Rythme.jusque(s)}" else "${abos.size} abonnements passent avant ${Rythme.jusque(s)}",
                phraseFinie(abos.take(3).joinToString(", ") { "${court(it.label)} ${Rythme.jour(it.nextDate, today)}" } +
                    (if (abos.size > 3) " et ${abos.size - 3} autre${if (abos.size > 4) "s" else ""}" else "")) +
                    " Arrêté ou mis en pause avant sa date, un abonnement n'est pas prélevé.",
                abos.sumOf { it.amountCents }))
            val soldes = FinanceEngine.balances(wallets, txs)
            val epargne = wallets.filter { !it.archived && it.type == WalletType.EPARGNE }.sumOf { (soldes[it.id] ?: 0L).coerceAtLeast(0) }
            if (epargne >= 10_00) add(Levier(Cible.EPARGNE, "Épargne disponible", "Un virement vers le compte courant couvre tout ou partie du manque.", epargne))
            if (h != null && h.petitsParSemaine >= 3) add(Levier(Cible.PETITS_ACHATS, "Un petit achat sur deux",
                "Environ ${h.petitsParSemaine} achats de moins de 15 € par semaine, ${Money.formatWhole(h.petitsCentsParSemaine)} en tout. La moitié, d'ici ${Rythme.jusque(s)} :",
                h.petitsCentsParSemaine * s.jours / 14))
            val revente = cats.filter { it.name == Echange.RESALE_CATEGORY }.map { it.id }.toSet()
            val stock = -txs.filter { it.deletedAt == null && it.categoryId in revente && it.dateEpochDay >= s.debut.toEpochDay() && it.dateEpochDay <= today.toEpochDay() }.sumOf { it.amountCents }
            if (stock > 0) add(Levier(Cible.BOUTIQUE, "Réassort de la boutique",
                "Pris sur les comptes du foyer depuis le ${PayCycle.short(s.debut)} : le prochain achat peut attendre ${Rythme.jusque(s)}.", stock))
        }

        private val ALLOCATIONS = listOf("CAF", "MSA", "ALLOCATIONS FAMILIALES", "CAISSE D ALLOCATIONS")

        fun anglesMorts(f: Foyer, wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate): List<AngleMort> = buildList {
            val depuis = today.minusDays(ABSENCE_JOURS)
            val recents = txs.filter { it.deletedAt == null && it.dateEpochDay >= depuis.toEpochDay() && it.dateEpochDay <= today.toEpochDay() }
            // Historique trop court : une absence ne voudrait rien dire.
            if (recents.isEmpty() || txs.none { it.deletedAt == null && it.dateEpochDay < depuis.toEpochDay() }) return@buildList
            fun vide(categorie: String) = cats.filter { it.name == categorie }.map { it.id }.toSet().let { ids -> recents.none { it.categoryId in ids } }
            if (f.adultes >= 2) {
                val joint = JointShare.jointWallet(wallets)?.id
                val autre = joint?.let { JointShare.contributions(txs, it, DateRange(depuis, today)) }.orEmpty()
                    .filter { it.who != JointShare.MOI && it.who != JointShare.AUTRES }.maxByOrNull { it.cents }
                if (autre != null) add(AngleMort(Cible.BANQUE, "Le compte de ${autre.who}",
                    "Environ ${Money.formatWhole(autre.cents / 3)} par mois en arrivent sur le compte commun. Ce compte n'est pas relié : ses autres rentrées et ses dépenses ne sont pas comptées ici."))
            }
            if (f.enfants >= 2 && recents.none { t -> t.amountCents > 0 && " ${Text.fold(t.label)} ".let { l -> ALLOCATIONS.any { l.contains(" $it ") } } })
                add(AngleMort(Cible.BANQUE, "Les allocations familiales",
                    "La Caf ou la MSA en verse à partir de deux enfants de moins de 20 ans à charge. Aucun versement sur les comptes reliés depuis 3 mois : elles arrivent peut-être sur un autre compte."))
            if (f.enfants > 0 && vide("Enfants et famille")) add(AngleMort(Cible.CLASSER, if (f.enfants > 1) "Les dépenses des enfants" else "Les dépenses de l'enfant",
                "Rien dans « Enfants et famille » depuis 3 mois : cantine, vêtements ou activités sont rangés ailleurs, ou payés d'un autre compte."))
            if (f.animaux > 0 && vide("Animaux")) add(AngleMort(Cible.CLASSER, if (f.animaux > 1) "Les dépenses des animaux" else "Les dépenses de l'animal",
                "Rien dans « Animaux » depuis 3 mois : nourriture et vétérinaire sont rangés ailleurs, ou payés d'un autre compte."))
        }
    }
}
