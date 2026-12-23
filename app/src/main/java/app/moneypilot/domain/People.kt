package app.moneypilot.domain

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth

/**
 * Argent échangé avec des proches : virements envoyés à une personne et reçus d'elle.
 * Le compte joint est exclu (ce qui y entre relève de « Qui alimente »), comme les entreprises et organismes.
 */
object People {
    data class Person(
        val key: String, val name: String, val sentCents: Long, val receivedCents: Long, val count: Int,
        val lastDate: LocalDate, val sentByMonth: Map<YearMonth, Long>, val receivedByMonth: Map<YearMonth, Long>,
    ) {
        /** Positif : tu as versé plus que tu n'as reçu. */
        val balanceCents get() = sentCents - receivedCents
    }

    private val NOT_A_PERSON = listOf("SARL", "SAS", "SASU", "EURL", "ETABLISSEMENTS", "ETS", "STUDIO", "MANGOPAY", "PAYPAL", "LYDIA", "CPAM", "C P A M",
        "CAISSE", "DGFIP", "FINANCES", "AMBULANCE", "AMAZON", "REFUND", "REVOLUT", "ROBO", "INVESTMENT", "EXCHANGED", "COMPTE", "PORTFOLIO",
        "ASSURANCE", "BANQUE", "SOCIETE", "MAIRIE", "TRESOR", "URSSAF", "TRANSFER", "SUMERIA", "EURO DISNEY", "ORANGE", "FREE", "SFR", "EDF",
        "PARI", "MUTUEL", "BILLET", "TRADING", "ACCOUNT", "EVENTIM", "GOOGLE", "APPLE", "SA", "SCA")

    /** Catégories qui ne relèvent pas d'échanges entre proches (un loyer versé à un particulier reste un loyer). */
    private val EXCLUDED_CATEGORIES = setOf("Logement", "Assurances", "Crédits", "Impôts et taxes", "Énergie", "Télécom et abonnements", "Salaire",
        "Prestations sociales", "Ventes", "Intérêts et placements", "Épargne et investissements")

    private val TO = listOf(" to ", "virement à :", "virement à ", "vir sepa a ", "vir a ")
    private val FROM = listOf(" from ", "virement de :", "virement de ", "vir sepa de ", "vir de ")

    /** Nom de la personne dans un libellé de virement, ou null si ce n'est pas un virement entre particuliers. */
    fun personIn(label: String, outgoing: Boolean): String? {
        val whole = " ${Text.fold(label)} "
        if (NOT_A_PERSON.any { whole.contains(" $it ") }) return null
        // Le DERNIER marqueur : « GERARD FONTAINE Virement de Gerard FONTAINE Payment from Gerard Fontaine » → « Gerard Fontaine ».
        val low = " ${label.lowercase()}"
        val hit = (if (outgoing) TO else FROM).map { it to low.lastIndexOf(it) }.filter { it.second >= 0 }.maxByOrNull { it.second } ?: return null
        val name = low.substring(hit.second + hit.first.length).let { label.substring(label.length - it.length) }.replace(Regex("[^\\p{L} '\\-]"), " ").replace(Regex("\\s+"), " ").trim()
        val f = " ${Text.fold(name)} "
        if (name.length < 3 || NOT_A_PERSON.any { f.contains(" $it ") }) return null
        if (name.split(' ').size > 6) return null
        // Civilités en tête (« M Julien », « Mme Camille ») : retirées.
        return name.replace(Regex("""^(?i)(m|mr|mme|mlle|monsieur|madame)\.?\s+"""), "").trim().takeIf { it.length >= 3 }
    }

    private fun pretty(s: String) = s.lowercase().split(' ', '-').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    fun compute(wallets: List<WalletEntity>, txs: List<TransactionEntity>, today: LocalDate, months: Int = 12,
                cats: List<app.moneypilot.data.db.CategoryEntity> = emptyList()): List<Person> {
        val excluded = cats.filter { it.name in EXCLUDED_CATEGORIES }.map { it.id }.toSet()
        val joint = JointShare.jointWallet(wallets)?.id
        // Le titulaire n'est pas un « proche » : on écarte les mots des noms de ses portefeuilles (hors compte joint, qui porte aussi le nom du conjoint).
        val own = wallets.filter { it.id != joint }.flatMap { Text.fold(it.name).split(' ') }.filter { it.length >= 3 }.toSet()
        val from = YearMonth.from(today).minusMonths(months.toLong() - 1).atDay(1).toEpochDay()
        data class Hit(val t: TransactionEntity, val key: String, val name: String)
        val hits = txs.filter { it.deletedAt == null && it.kind != TxKind.TRANSFER && it.walletId != joint && it.dateEpochDay >= from && it.categoryId !in excluded }
            .mapNotNull { t ->
                val n = personIn(t.label, t.amountCents < 0) ?: return@mapNotNull null
                val first = Text.fold(n).split(' ').firstOrNull { it.length >= 3 } ?: return@mapNotNull null
                if (first in own) return@mapNotNull null
                Hit(t, first, n)
            }
        return hits.groupBy { it.key }.map { (k, l) ->
            val name = l.map { it.name }.maxBy { it.length }
            fun byMonth(sel: (TransactionEntity) -> Boolean) = l.map { it.t }.filter(sel)
                .groupBy { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }.mapValues { (_, v) -> kotlin.math.abs(v.sumOf { it.amountCents }) }
            Person(k, pretty(name), l.filter { it.t.amountCents < 0 }.sumOf { -it.t.amountCents }, l.filter { it.t.amountCents > 0 }.sumOf { it.t.amountCents },
                l.size, LocalDate.ofEpochDay(l.maxOf { it.t.dateEpochDay }), byMonth { it.amountCents < 0 }, byMonth { it.amountCents > 0 })
        }.sortedByDescending { it.sentCents + it.receivedCents }
    }
}
