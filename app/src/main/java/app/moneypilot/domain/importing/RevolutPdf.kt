package app.moneypilot.domain.importing

import app.moneypilot.domain.Text
import java.time.LocalDate

/**
 * Relevé PDF de Revolut (« account-statement », en français), lu à partir de son texte :
 * compte courant, compte joint, compte d'épargne (« dépôt ») et comptes des enfants, en euros.
 *
 * Le sens de chaque opération se déduit du solde affiché ligne après ligne (solde précédent ± montant),
 * ce qui ne dépend pas de la mise en colonnes. Les soldes d'ouverture et de clôture du résumé servent de
 * contrôle : un compte dont les opérations ne retombent pas sur le solde de clôture est signalé.
 * Les opérations « renvoyées » (annulées) sont ignorées, comme les relevés en dollars, livres, etc.
 */
object RevolutPdfParser {

    data class Result(val sections: List<RevolutStatementParser.Section>, val skipped: List<String>)

    // Pas d'espace dans les montants Revolut (« 32589,65€ ») ; on accepte quand même « 1 234,56 », jamais « 8 0,01 ».
    private const val AMT = """(-?(?:\d{1,3}(?:[  ]\d{3})+|\d+),\d{2})€"""
    private val TX = Regex("""^(\d{1,2} \S+ \d{4}) (.+?) $AMT $AMT\s*$""")
    private val SUMMARY = Regex("""^(Compte \(.+?\)|Dépôt|Compte d'épargne) $AMT $AMT $AMT $AMT\s*$""")
    private val IBAN = Regex("""IBAN (FR\d{2}[0-9A-Z ]{10,30}?\d)(?:\s|$)""")
    private val HEADER = Regex("""^Relevé .*\b([A-Z]{3})\s*$""")
    private val NOISE = listOf("Signaler une carte", "Relevé ", "Généré le", "Revolut France", "Date Description", "Date de début", "©", "Page ")

    fun looksLikeIt(text: String) = text.contains("Revolut") && (text.contains("Transactions du compte") || text.contains("Transactions de dépôt"))

    private fun cents(s: String) = parseSignedAmount(s)!!

    private enum class Kind { MAIN, DEPOSIT, CHILD }
    private class Summary(val kind: Kind, val opening: Long, val closing: Long, var name: String? = null)

    private class Open(val name: String, val iban: String?, var prev: Long?, val opening: Long?, val closing: Long?) {
        val lines = ArrayList<ImportedLine>()
        var sum = 0L
        val seen = HashMap<String, Int>()
    }

    fun parseText(text: String): Result {
        val out = ArrayList<RevolutStatementParser.Section>()
        val skipped = ArrayList<String>()
        var currency: String? = null
        var joint = false
        var iban: String? = null
        var summaries = ArrayList<Summary>()
        var summaryIndex = 0
        var cur: Open? = null
        var pending: Triple<LocalDate, Long, StringBuilder>? = null // date, montant signé, libellé
        var reference: String? = null
        var lastWasStart = false

        fun flushTx() {
            val p = pending ?: return
            val sec = cur ?: return
            var label = p.third.toString().replace("&#39;", "'").trim()
            val ref = reference?.replace("&#39;", "'")?.trim()
            if (!ref.isNullOrBlank() && !Text.fold(label).contains(Text.fold(ref))) label = "$label · $ref"
            val base = "${p.first}|${p.second}|${Text.fold(label)}"
            val n = (sec.seen[base] ?: 0) + 1; sec.seen[base] = n
            sec.lines += ImportedLine("rvlpdf:" + sha1("${sec.name}|$base#$n"), p.first, p.second, label)
            sec.sum += p.second
            pending = null; reference = null
        }

        fun closeSection() {
            flushTx()
            val s = cur ?: return
            cur = null
            if (s.lines.isEmpty()) return
            val verified = if (s.opening != null && s.closing != null) s.opening + s.sum == s.closing else null
            out += RevolutStatementParser.Section(s.name, s.iban, s.lines, verified)
        }

        fun open(kind: Kind, childName: String? = null) {
            closeSection()
            if (currency != "EUR") { if (currency != null) skipped += "relevé en $currency"; return }
            // Résumé : le n-ième compte de ce type correspond à la n-ième section du même type.
            val sum = summaries.drop(summaryIndex).firstOrNull { it.kind == kind }?.also { summaryIndex = summaries.indexOf(it) + 1 }
            val name = when (kind) {
                Kind.MAIN -> if (joint) "Compte joint (EUR)" else "Compte courant (EUR)"
                Kind.DEPOSIT -> "Compte d'épargne (EUR)"
                Kind.CHILD -> "Compte de ${childName ?: sum?.name ?: "l'enfant"} (EUR)"
            }
            cur = Open(name, if (kind == Kind.MAIN) iban else null, sum?.opening, sum?.opening, sum?.closing)
        }

        val lines = text.lines().map { it.replace(' ', ' ').trimEnd() }
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            i++
            if (line.isEmpty()) continue

            val hm = HEADER.find(line)
            if (hm != null) {
                val c = hm.groupValues[1]
                if (c != currency) {
                    // Nouveau relevé (autre devise) : nouveau résumé, nouvel IBAN.
                    closeSection()
                    currency = c; joint = line.contains("joint", ignoreCase = true); iban = null
                    summaries = ArrayList(); summaryIndex = 0
                }
                flushTx(); lastWasStart = false
                continue
            }
            if (iban == null) IBAN.find(line)?.let { iban = it.groupValues[1].replace(" ", "") }

            val sm = SUMMARY.find(line)
            if (sm != null) {
                val m = sm
                val kind = when { m.groupValues[1].startsWith("Dépôt") || m.groupValues[1].contains("épargne") -> Kind.DEPOSIT
                    summaries.any { it.kind == Kind.MAIN } -> Kind.CHILD; else -> Kind.MAIN }
                val s = Summary(kind, cents(m.groupValues[2]), cents(m.groupValues[5]))
                if (kind == Kind.CHILD) lines.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("Total") && !it.contains("€") }?.let { s.name = it.split(' ').first() }
                summaries += s
                continue
            }

            when {
                line.startsWith("Transactions du compte") -> { open(Kind.MAIN); lastWasStart = false; continue }
                line.startsWith("Transactions de dépôt") -> { open(Kind.DEPOSIT); lastWasStart = false; continue }
                line.startsWith("Transactions enregistrées sur le compte appartenant à") -> {
                    val who = line.removePrefix("Transactions enregistrées sur le compte appartenant à").trim().substringBefore(" du ").trim()
                    open(Kind.CHILD, who); lastWasStart = false; continue
                }
                // Opérations renvoyées (annulées) : pas de solde, pas de mouvement réel.
                line.startsWith("Renvoyé") || line.startsWith("Opérations renvoyées") -> { closeSection(); lastWasStart = false; continue }
            }

            val sec = cur
            if (sec == null) continue
            val m = TX.find(line)
            if (m != null) {
                val date = RevolutStatementParser.parseFrenchDate(m.groupValues[1])
                if (date != null) {
                    flushTx()
                    val amount = cents(m.groupValues[3])
                    val balance = cents(m.groupValues[4])
                    val prev = sec.prev
                    val desc = m.groupValues[2]
                    val signed = when {
                        prev != null && prev - amount == balance -> -amount
                        prev != null && prev + amount == balance -> amount
                        // Sans solde précédent fiable : d'après le libellé.
                        incoming(desc) -> amount
                        else -> -amount
                    }
                    sec.prev = balance
                    if (signed != 0L) pending = Triple(date, signed, StringBuilder(desc)) else pending = null
                    lastWasStart = true
                    continue
                }
            }
            if (NOISE.any { line.startsWith(it) }) { flushTx(); lastWasStart = false; continue }
            val p = pending ?: continue
            when {
                line.startsWith("Référence :") -> reference = line.removePrefix("Référence :").trim()
                line.startsWith("À :") || line.startsWith("De :") || line.startsWith("Carte :") || line.startsWith("Frais:") -> Unit
                // Libellé coupé sur deux lignes (nom long) : seulement juste après la ligne de date.
                lastWasStart && !line.contains("€") && line.length <= 60 -> p.third.append(' ').append(line)
            }
            lastWasStart = false
        }
        closeSection()
        if (out.isEmpty()) throw ImportException("Aucune opération en euros trouvée dans ce relevé PDF.")
        return Result(out, skipped.distinct())
    }

    private fun incoming(desc: String): Boolean {
        val d = Text.fold(desc)
        return listOf("VIREMENT DE", "RECHARGE", "REMBOURSEMENT", "INTERETS", "PAIEMENT DE", "A EUR COMPTE").any { d.startsWith(it) }
    }
}
