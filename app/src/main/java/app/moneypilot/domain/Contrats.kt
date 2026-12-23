package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

/**
 * Contrats du foyer : logement, énergie, télécom, assurances, crédits, impôts.
 *
 * Reconnus tous comptes courants réunis (un loyer peut passer d'un compte à l'autre) et montant par montant (deux voitures
 * chez le même assureur, deux forfaits chez le même opérateur sont deux contrats). Les mots du libellé comptent, pas leur
 * ordre : la banque l'inverse parfois d'un mois à l'autre.
 */
object Contrats {
    val CATEGORIES = setOf("LOGEMENT", "LOYER", "ENERGIE", "TELECOM ET ABONNEMENTS", "ASSURANCES", "CREDITS", "CREDIT", "IMPOTS ET TAXES", "IMPOTS")
    private const val MINIMUM_CENTS = 5_00L
    /** Sans passage depuis plus longtemps, le contrat n'est plus tenu pour actif. */
    private const val ACTIF_JOURS = 45L
    /** Deux factures du même contrat ne se suivent jamais de plus près : un passage le 30 vaut pour le mois suivant. */
    private const val ECART_MIN_JOURS = 20L

    fun categories(cats: List<CategoryEntity>): Set<Long> = cats.filter { Text.fold(it.name) in CATEGORIES }.map { it.id }.toSet()

    private val HORS_NOM = setOf("PRLV", "PRELEVEMENT", "SEPA", "FACT", "FACTURE", "VOTRE", "ABONNEMENT", "SA", "SAS", "SARL", "SUCCURSALE", "FRANCE", "REF",
        "VIR", "VIREMENT", "CARTE", "COM", "WWW", "DE", "DU", "LA", "LE", "TO", "FROM")

    /** Nom court d'un prélèvement : « TELECOM EXEMPLE PRLV ABC Fact N. FM0001 » → « Telecom Exemple ABC ». */
    fun nom(label: String): String = label.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 && it.none(Char::isDigit) && Text.fold(it) !in HORS_NOM }
        .distinctBy { Text.fold(it) }.take(3).joinToString(" ") { m -> if (m.length <= 3 && m == m.uppercase()) m else m.lowercase().replaceFirstChar { it.titlecase() } }
        .ifBlank { Text.prettyLabel(label) }

    fun marchand(label: String): String = Text.merchantKey(label).split(' ').sorted().joinToString(" ")

    /** Mots sans valeur pour reconnaître un marchand. */
    private val GENERIQUES = setOf("PRLV", "PRELEVEMENT", "SEPA", "FACT", "FACTURE", "FROM", "VIREMENT", "PAIEMENT", "CARTE", "VOTRE", "ABONNEMENT", "MOBILE",
        "TELECOM", "PAYMENT", "SAS", "SARL", "COM", "WWW", "REFUND", "REJET", "RETOUR", "ANNULATION", "REMBOURSEMENT", "ECHEANCE", "PAYER", "REGLEMENT", "POUR", "DES", "LES", "AVIS")
    private fun mots(label: String) = Text.fold(label).split(' ').filter { it.length >= 3 && it.none(Char::isDigit) && it !in GENERIQUES }.toSet()

    /** Les deux libellés partagent un mot qui désigne quelqu'un. */
    fun memeMarchand(a: String, b: String): Boolean = mots(b).let { m -> mots(a).any { it in m } }

    fun proche(a: Long, b: Long, pct: Int) = abs(a - b) * 100 <= maxOf(a, b) * pct

    /** Paiements d'un même contrat, à 20 % près, du plus ancien au plus récent. */
    class Serie(val marchand: String) {
        val passages = ArrayList<TransactionEntity>()
        /** Médiane des trois derniers : suit une hausse de prix, pas un écart isolé. */
        val montantCents get() = passages.takeLast(3).map { -it.amountCents }.sorted().let { it[it.size / 2] }
        val dernier get() = passages.last()
        /** Facture double ou triple payée à la place des précédentes. */
        internal var rattrapage: Long = Long.MIN_VALUE / 2
        /** Jour du dernier règlement. */
        val dernierJour: LocalDate get() = LocalDate.ofEpochDay(maxOf(dernier.dateEpochDay, rattrapage))
        val mois get() = mois(passages)
        /** Jour habituel dans le mois. */
        val jour get() = passages.takeLast(6).map { LocalDate.ofEpochDay(it.dateEpochDay).dayOfMonth }.sorted().let { it[it.size / 2] }

        private fun mois(l: List<TransactionEntity>) = l.map { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }.distinct().size

        /** Assez régulier pour être compté d'avance : trois mois sur les six derniers, une fois par mois, à jour fixe, et toujours actif. */
        fun fiable(today: LocalDate): Boolean {
            val l = passages.filter { it.dateEpochDay >= YearMonth.from(today).minusMonths(6).atDay(1).toEpochDay() }
            val absence = today.toEpochDay() - dernier.dateEpochDay
            val actif = absence <= ACTIF_JOURS || (today.toEpochDay() - rattrapage <= ACTIF_JOURS && absence <= ACTIF_JOURS + 31)
            return actif && mois(l) >= 3 && l.size * 2 <= mois(l) * 3 &&
                Insights.regularDays(l.map { LocalDate.ofEpochDay(it.dateEpochDay).dayOfMonth })
        }

        /** Prochaines dates, au jour habituel, à partir de [depuis]. */
        fun dates(depuis: LocalDate): Sequence<LocalDate> =
            generateSequence(YearMonth.from(dernierJour)) { it.plusMonths(1) }.map { it.atDay(minOf(jour, it.lengthOfMonth())) }
                .filter { !it.isBefore(dernierJour.plusDays(ECART_MIN_JOURS)) && !it.isBefore(depuis) }
    }

    /** Paiements de contrats des douze derniers mois, du plus ancien au plus récent. */
    fun paiements(wallets: List<WalletEntity>, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate): List<TransactionEntity> {
        val comptes = wallets.filter { !it.archived && it.type == WalletType.COURANT }.map { it.id }.toSet()
        val ids = categories(cats)
        if (ids.isEmpty()) return emptyList()
        return txs.filter { it.deletedAt == null && it.walletId in comptes && it.kind != TxKind.TRANSFER && it.categoryId in ids && it.amountCents <= -MINIMUM_CENTS &&
            it.dateEpochDay >= today.minusMonths(12).toEpochDay() && it.dateEpochDay <= today.toEpochDay() }.sortedBy { it.dateEpochDay }
    }

    fun series(paiements: List<TransactionEntity>): List<Serie> = paiements.groupBy { marchand(it.label) }.filterKeys { it.length >= 3 }.flatMap { (m, l) ->
        val out = ArrayList<Serie>()
        l.forEach { t -> (out.filter { proche(-t.amountCents, it.montantCents, 20) }.minByOrNull { abs(-t.amountCents - it.montantCents) } ?: Serie(m).also { out += it }).passages += t }
        // Un paiement double, sans passage du contrat dans les semaines voisines, règle ses factures en retard.
        out.forEach { s ->
            l.filter { t -> t !in s.passages && (2..3).any { proche(-t.amountCents, it * s.montantCents, 8) } && s.passages.none { abs(it.dateEpochDay - t.dateEpochDay) < ECART_MIN_JOURS } }
                .maxOfOrNull { it.dateEpochDay }?.let { s.rattrapage = it }
        }
        out
    }
}
