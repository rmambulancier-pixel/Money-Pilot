package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import java.time.LocalDate
import java.time.YearMonth

/**
 * Textes envoyés au modèle d'IA du téléphone (Gemini Nano, exécuté sur l'appareil).
 * Le modèle accepte environ 4 000 jetons en entrée : on lui donne des totaux calculés par l'app,
 * jamais la liste brute des opérations. Les chiffres viennent de l'app, le modèle ne fait que rédiger.
 */
object AiPrompts {
    private fun m(c: Long) = Money.format(c)

    /** Résumé chiffré compact des finances, base de toutes les questions. */
    fun context(
        wallets: List<WalletEntity>, cats: List<CategoryEntity>, txs: List<TransactionEntity>, rules: List<RecurringRuleEntity>, today: LocalDate,
        rythme: Rythme.Situation? = null, foyer: Foyer = Foyer(), tableau: Tableau.Resultat? = null,
    ): String {
        val name = cats.associate { it.id to it.name }
        val active = txs.filter { it.deletedAt == null && it.kind != TxKind.TRANSFER }
        val bal = FinanceEngine.balances(wallets, txs)
        val sb = StringBuilder()
        sb.append("Date du jour : $today\n")
        sb.append("Comptes : ").append(wallets.filter { !it.archived }.joinToString("; ") { "${it.name} (${it.type.name.lowercase()}) ${m(bal[it.id] ?: 0)}" }).append('\n')
        if (foyer.renseigne) sb.append("Foyer : ${foyer.texte()}\n")
        rythme?.let { s -> Rythme.phrase(s)?.let { sb.append("Budget jusqu'à ${Rythme.jusque(s)} : reste ${m(s.resteCents)} pour ${s.jours} jours. $it ${Rythme.phraseSemaine(s)}\n") } }
        val cur = YearMonth.from(today)
        (0..3).map { cur.minusMonths(it.toLong()) }.forEach { mo ->
            val l = active.filter { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) == mo }
            if (l.isEmpty()) return@forEach
            val inc = l.filter { it.amountCents > 0 }.sumOf { it.amountCents }
            val exp = l.filter { it.amountCents < 0 }.sumOf { -it.amountCents }
            val top = l.filter { it.amountCents < 0 }.groupBy { it.categoryId }.mapValues { (_, v) -> v.sumOf { -it.amountCents } }
                .entries.sortedByDescending { it.value }.take(8).joinToString(", ") { "${name[it.key] ?: "sans catégorie"} ${m(it.value)}" }
            sb.append("${Insights.monthName(mo)} ${mo.year}${if (mo == cur) " (en cours, jusqu'au ${today.dayOfMonth})" else ""} : ")
                .append("entrées ${m(inc)}, sorties ${m(exp)}. Dépenses par catégorie : $top\n")
        }
        val from = today.minusDays(30).toEpochDay()
        val merchants = active.filter { it.amountCents < 0 && it.dateEpochDay >= from }.groupBy { Text.merchantKey(it.label) }
            .mapValues { (_, v) -> v.sumOf { -it.amountCents } to v.size }.entries.sortedByDescending { it.value.first }.take(12)
            .joinToString(", ") { "${it.key.lowercase()} ${m(it.value.first)} (${it.value.second} fois)" }
        if (merchants.isNotEmpty()) sb.append("30 derniers jours, principaux commerces : $merchants\n")
        val rec = Insights.recurring(txs, today).take(10)
        if (rec.isNotEmpty()) sb.append("Dépenses mensuelles régulières : ").append(rec.joinToString(", ") { "${it.label.take(30)} ${m(it.monthlyCents)}" }).append('\n')
        val aVenir = tableau?.aVenir().orEmpty()
        val up = FinanceEngine.upcoming(rules, txs, today, limit = 6, hideMissed = true)
        if (aVenir.isNotEmpty()) sb.append("Échéances d'ici ${Rythme.jusque(tableau!!.situation)} : ").append(aVenir.take(12).joinToString(", ") { (d, nom, c) -> "$nom ${m(c)} le $d" }).append('\n')
        else if (up.isNotEmpty()) sb.append("Échéances à venir : ").append(up.joinToString(", ") { "${it.rule.label} ${m(it.rule.amountCents)} le ${it.date}" }).append('\n')
        tableau?.let { APrevoir.resume(it.prevoir, today) }?.let { sb.append("Dépenses à prévoir : $it\n") }
        return sb.toString()
    }

    fun question(context: String, q: String) = """Tu es l'assistant budgétaire de l'application MoneyPilot. Voici les données de l'utilisateur, calculées par l'application :
$context
Question de l'utilisateur : $q

Réponds en français, en trois phrases au plus, en tutoyant. Utilise uniquement les chiffres ci-dessus, sans en inventer ni refaire de calculs compliqués. Si la réponse n'est pas dans les données, dis-le simplement."""

    fun categorize(merchant: String, categories: List<String>) = """Classe ce libellé d'opération bancaire française dans une seule catégorie.
Libellé : "$merchant"
Catégories possibles : ${categories.joinToString(" | ")}
Réponds uniquement par le nom exact d'une catégorie de la liste, ou par Inconnu si tu n'es pas sûr."""

    /** Retrouve la catégorie dans la réponse du modèle (tolère casse, accents, ponctuation). */
    fun matchCategory(answer: String, categories: List<String>): String? {
        val a = Text.fold(answer)
        if (a.isEmpty() || a.startsWith("INCONNU")) return null
        categories.firstOrNull { Text.fold(it) == a }?.let { return it }
        return categories.filter { a.contains(Text.fold(it)) }.maxByOrNull { it.length }
    }

    fun monthReview(context: String, month: YearMonth) = """Tu es l'assistant budgétaire de l'application MoneyPilot. Voici les données de l'utilisateur :
$context
Rédige en français le bilan de ${Insights.monthName(month)} ${month.year} en cinq phrases courtes, en tutoyant : ce qui a été dépensé, le poste principal, la comparaison avec le mois précédent, et un conseil concret. Utilise uniquement les chiffres fournis, ton direct, sans formule creuse."""
}
