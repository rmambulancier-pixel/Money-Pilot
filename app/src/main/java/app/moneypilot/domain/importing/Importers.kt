package app.moneypilot.domain.importing

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.Money
import app.moneypilot.domain.Text
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Ligne bancaire importée, avant enregistrement. amountCents signé (négatif = débit). */
data class ImportedLine(
    val externalId: String,
    val date: LocalDate,
    val amountCents: Long,
    val label: String,
    /** Code d'activité du marchand (MCC, norme ISO 18245) quand la banque le transmet. */
    val mcc: String? = null,
)

class ImportException(message: String) : Exception(message)

object TextDecoding {
    /** UTF-8 si valide, sinon Windows-1252 (encodage fréquent des exports des banques françaises). */
    fun decode(bytes: ByteArray, hint: String? = null): String {
        if (hint != null) runCatching { return String(bytes, Charset.forName(hint)) }
        val utf8 = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            utf8.decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (e: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1252"))
        }
    }
}

fun sha1(s: String): String =
    MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

/** Montant au format bancaire : "-1 234,56", "1234.56", "+12,5", "12,50 €", "(12,50)". */
fun parseSignedAmount(raw: String): Long? {
    var s = raw.trim().replace("€", "").replace("EUR", "").replace(" ", "").replace(" ", "").replace(" ", "")
    if (s.isEmpty()) return null
    var negative = false
    if (s.startsWith("(") && s.endsWith(")")) { negative = true; s = s.substring(1, s.length - 1) }
    if (s.startsWith("-") || s.startsWith("−")) { negative = true; s = s.substring(1) }
    else if (s.startsWith("+")) s = s.substring(1)
    if (s.endsWith("-")) { negative = true; s = s.dropLast(1) }
    // "1.234,56" → "1234,56" ; "1,234.56" → "1234.56"
    val lastComma = s.lastIndexOf(','); val lastDot = s.lastIndexOf('.')
    s = when {
        lastComma >= 0 && lastDot >= 0 && lastComma > lastDot -> s.replace(".", "")
        lastComma >= 0 && lastDot >= 0 -> s.replace(",", "")
        else -> s
    }
    // Montants à 3 décimales ou plus (rare) : refusés plutôt qu'arrondis en silence.
    val cents = Money.parseEurosToCents(s) ?: return null
    return if (negative) -cents else cents
}

// ======================= OFX =======================

/**
 * OFX 1.x (SGML, balises non fermées) et 2.x (XML). Seules les opérations du relevé
 * (<STMTTRN>) sont lues. FITID sert d'identifiant anti-doublon.
 */
object OfxParser {
    private fun tag(block: String, name: String): String? =
        Regex("<$name>\\s*([^<\\r\\n]*)", RegexOption.IGNORE_CASE).find(block)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    fun looksLikeOfx(text: String) = text.contains("<OFX>", ignoreCase = true) || text.contains("OFXHEADER", ignoreCase = true)

    fun parse(bytes: ByteArray): List<ImportedLine> {
        val head = String(bytes, 0, minOf(bytes.size, 400), Charsets.ISO_8859_1)
        val charset = when {
            Regex("CHARSET:\\s*1252").containsMatchIn(head) -> "windows-1252"
            Regex("ENCODING=\"?UTF-8", RegexOption.IGNORE_CASE).containsMatchIn(head) -> "UTF-8"
            Regex("CHARSET:\\s*ISO-8859-1", RegexOption.IGNORE_CASE).containsMatchIn(head) -> "ISO-8859-1"
            else -> null
        }
        val text = TextDecoding.decode(bytes, charset)
        if (!looksLikeOfx(text)) throw ImportException("Ce fichier n'est pas un relevé OFX.")
        val account = tag(text, "ACCTID") ?: ""
        val blocks = text.split(Regex("<STMTTRN>", RegexOption.IGNORE_CASE)).drop(1)
            .map { it.substringBefore("</STMTTRN>").substringBefore("</stmttrn>") }
        if (blocks.isEmpty()) throw ImportException("Aucune opération trouvée dans le fichier OFX.")
        return blocks.mapIndexed { i, b ->
            val rawDate = tag(b, "DTPOSTED") ?: tag(b, "DTUSER") ?: throw ImportException("Opération ${i + 1} sans date.")
            val date = runCatching { LocalDate.parse(rawDate.take(8), DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()
                ?: throw ImportException("Date illisible : $rawDate")
            val amount = tag(b, "TRNAMT")?.let { parseSignedAmount(it) } ?: throw ImportException("Montant illisible (opération ${i + 1}).")
            val name = tag(b, "NAME") ?: ""
            val memo = tag(b, "MEMO") ?: ""
            val label = listOf(name, memo).filter { it.isNotBlank() }.distinct().joinToString(" ").replace(Regex("\\s+"), " ").trim()
            val fitid = tag(b, "FITID")
            val ext = if (fitid != null) "ofx:$account:$fitid" else "ofx:" + sha1("$account|$date|$amount|$label|$i")
            ImportedLine(ext, date, amount, label.ifBlank { "Opération" })
        }
    }
}

// ======================= CSV =======================

/**
 * CSV des banques françaises : séparateur ';' (ou ',' / tabulation), dates jj/mm/aaaa,
 * montants à virgule, en une colonne « Montant » ou deux colonnes « Débit » / « Crédit ».
 * L'en-tête est détecté automatiquement, même précédé de lignes d'information.
 */
object CsvParser {

    private val DATE_FORMATS = listOf("dd/MM/yyyy", "dd/MM/yy", "yyyy-MM-dd", "dd-MM-yyyy", "dd.MM.yyyy", "yyyy/MM/dd")
        .map { DateTimeFormatter.ofPattern(it) }

    fun parseDate(s: String): LocalDate? {
        val t = s.trim().take(10)
        return DATE_FORMATS.firstNotNullOfOrNull { f -> runCatching { LocalDate.parse(t, f) }.getOrNull() }
    }

    fun splitLine(line: String, sep: Char): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == sep && !quoted -> { out.add(sb.toString().trim()); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString().trim())
        return out
    }

    private data class Columns(
        val date: Int, val label: List<Int>, val amount: Int?, val debit: Int?, val credit: Int?,
        val state: Int? = null, val fee: Int? = null, val currency: Int? = null,
    )

    private fun findColumns(header: List<String>): Columns? {
        val h = header.map { Text.fold(it) }
        fun idx(pred: (String) -> Boolean) = h.indexOfFirst(pred).takeIf { it >= 0 }
        val date = idx { it == "DATE DE FIN" }
            ?: idx { it == "DATE" || it.startsWith("DATE OPERATION") || it.startsWith("DATE D OPERATION") || it == "DATE COMPTABLE" || it.startsWith("DATE DE COMPTABILISATION") }
            ?: idx { it.startsWith("DATE") && !it.contains("VALEUR") }
            ?: idx { it.startsWith("DATE") }
            // Revolut : « Completed Date » / « Date de fin » (date de comptabilisation) de préférence.
            ?: idx { it.contains("COMPLETED DATE") }
            ?: idx { it.contains("DATE") }
            ?: return null
        val labels = h.indices.filter { i ->
            val c = h[i]
            c.startsWith("LIBELLE") || c.contains("DESCRIPTION") || c.startsWith("INTITULE") || c == "NATURE" ||
                c.contains("DETAIL") || c == "TIERS" || c == "OPERATION" || c.startsWith("INFORMATION")
        }
        val amount = idx { it == "MONTANT" || it.startsWith("MONTANT ") || it == "AMOUNT" || it == "SOMME" || it == "VALEUR" }
        val debit = idx { it.startsWith("DEBIT") }
        val credit = idx { it.startsWith("CREDIT") }
        if (amount == null && debit == null && credit == null) return null
        val state = idx { it == "STATE" || it == "ETAT" || it == "STATUT" }
        val fee = idx { it == "FEE" || it == "FRAIS" }
        val currency = idx { it == "CURRENCY" || it == "DEVISE" }
        return Columns(date, labels, amount, debit, credit, state, fee, currency)
    }

    fun parse(bytes: ByteArray): List<ImportedLine> {
        val text = TextDecoding.decode(bytes)
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) throw ImportException("Fichier vide.")
        val sample = lines.take(15).joinToString("\n")
        val sep = listOf(';', '\t', ',').maxBy { c -> sample.count { it == c } }

        var headerIndex = -1
        var cols: Columns? = null
        for ((i, l) in lines.take(30).withIndex()) {
            val c = findColumns(splitLine(l, sep))
            if (c != null) { headerIndex = i; cols = c; break }
        }
        if (cols == null) throw ImportException("En-tête introuvable : le fichier doit contenir une colonne Date et une colonne Montant (ou Débit/Crédit).")

        val seen = HashMap<String, Int>()
        val out = mutableListOf<ImportedLine>()
        for (l in lines.drop(headerIndex + 1)) {
            val f = splitLine(l, sep)
            val date = f.getOrNull(cols.date)?.let { parseDate(it) } ?: continue // lignes de total, pieds de page...
            // Opérations annulées, en attente ou dans une autre devise : ignorées.
            val st = cols.state?.let { Text.fold(f.getOrNull(it) ?: "") } ?: ""
            if (st.isNotEmpty() && st != "COMPLETED" && st != "TERMINE" && st != "EFFECTUE") continue
            val cur = cols.currency?.let { f.getOrNull(it)?.trim()?.uppercase() } ?: ""
            if (cur.isNotEmpty() && cur != "EUR") continue
            val amount: Long = when {
                cols.amount != null -> f.getOrNull(cols.amount)?.let { parseSignedAmount(it) }
                else -> {
                    val d = cols.debit?.let { f.getOrNull(it) }?.takeIf { it.isNotBlank() }?.let { parseSignedAmount(it) }
                    val c = cols.credit?.let { f.getOrNull(it) }?.takeIf { it.isNotBlank() }?.let { parseSignedAmount(it) }
                    when {
                        d != null && d != 0L -> -abs(d)
                        c != null -> abs(c)
                        else -> null
                    }
                }
            }?.let { a -> a - (cols.fee?.let { i -> f.getOrNull(i)?.let { parseSignedAmount(it) } } ?: 0L).let { kotlin.math.abs(it) } } ?: continue
            if (amount == 0L) continue
            val label = cols.label.mapNotNull { f.getOrNull(it) }.filter { it.isNotBlank() }.distinct()
                .joinToString(" ").replace(Regex("\\s+"), " ").trim().ifBlank { "Opération" }
            // Identifiant stable : contenu de la ligne + rang parmi les lignes identiques du fichier
            // (deux cafés identiques le même jour restent deux opérations).
            val base = "$date|$amount|${Text.fold(label)}"
            val n = (seen[base] ?: 0) + 1
            seen[base] = n
            out += ImportedLine("csv:" + sha1("$base#$n"), date, amount, label)
        }
        if (out.isEmpty()) throw ImportException("Aucune opération lisible dans le fichier.")
        return out
    }
}

// ======================= Planification de l'import =======================

object ImportPlanner {

    enum class Status { NEW, ALREADY_IMPORTED, POSSIBLE_DUPLICATE }

    data class PlannedLine(val line: ImportedLine, val status: Status, val matchedTxId: Long? = null) {
        /** Coché par défaut seulement si c'est une vraie nouveauté. */
        val selectedByDefault get() = status == Status.NEW
    }

    /**
     * Compare les lignes importées aux opérations déjà présentes sur le portefeuille :
     * - même external_id → déjà importée (ignorée) ;
     * - même montant à ±3 jours, sur une opération pas encore rapprochée → doublon probable
     *   (typiquement : saisie manuelle puis import du relevé). Décoché par défaut.
     */
    fun plan(lines: List<ImportedLine>, existing: List<TransactionEntity>, toleranceDays: Long = 3, source: String? = null): List<PlannedLine> {
        // Opérations déjà importées par une AUTRE source (ex. synchro bancaire puis relevé CSV) :
        // même montant à 2 jours près, appariées une à une, considérées comme déjà présentes.
        val otherSource = existing.filter { it.deletedAt == null && it.importSource != null && source != null && it.importSource != source }
            .toMutableList()
        val ids = existing.mapNotNull { it.externalId }.toSet()
        val candidates = existing.filter { it.deletedAt == null && it.externalId == null }.toMutableList()
        // Même opération déjà importée sous une autre référence (reconnexion bancaire) :
        // comptage par (date, montant, libellé) pour ne pas écarter deux achats identiques réels.
        val sameContent = existing.filter { it.externalId != null && it.deletedAt == null }
            .groupingBy { Triple(it.dateEpochDay, it.amountCents, app.moneypilot.domain.Text.fold(it.label)) }
            .eachCount().toMutableMap()
        return lines.distinctBy { it.externalId }.sortedBy { it.date }.map { l ->
            val key = Triple(l.date.toEpochDay(), l.amountCents, app.moneypilot.domain.Text.fold(l.label))
            val cross = otherSource.firstOrNull { t -> t.amountCents == l.amountCents && abs(t.dateEpochDay - l.date.toEpochDay()) <= 2 }
            when {
                l.externalId in ids -> PlannedLine(l, Status.ALREADY_IMPORTED)
                cross != null -> { otherSource.remove(cross); PlannedLine(l, Status.ALREADY_IMPORTED, cross.id) }
                (sameContent[key] ?: 0) > 0 -> {
                    sameContent[key] = sameContent[key]!! - 1
                    PlannedLine(l, Status.ALREADY_IMPORTED)
                }
                else -> {
                    val match = candidates.firstOrNull { t ->
                        t.amountCents == l.amountCents && abs(t.dateEpochDay - l.date.toEpochDay()) <= toleranceDays
                    }
                    if (match != null) {
                        candidates.remove(match) // une saisie ne peut correspondre qu'à une seule ligne
                        PlannedLine(l, Status.POSSIBLE_DUPLICATE, match.id)
                    } else PlannedLine(l, Status.NEW)
                }
            }
        }
    }
}

// ======================= Relevé consolidé Revolut =======================

/**
 * « consolidated-statement » de Revolut : plusieurs comptes dans un même fichier
 * (personnel EUR/USD/GBP, joint, épargne, investissements), chacun avec son propre tableau.
 * Seuls les comptes courants en EUR sont lus ; l'IBAN de chaque compte est récupéré
 * dans le récapitulatif pour proposer le bon portefeuille.
 */
object RevolutStatementParser {

    /** verified : solde d'ouverture + opérations = solde de clôture (null si le fichier ne donne pas les soldes). */
    data class Section(val name: String, val iban: String?, val lines: List<ImportedLine>, val verified: Boolean? = null)

    private val MONTHS = mapOf(
        "JANV" to 1, "FEVR" to 2, "MARS" to 3, "AVR" to 4, "MAI" to 5, "JUIN" to 6,
        "JUIL" to 7, "AOUT" to 8, "SEPT" to 9, "OCT" to 10, "NOV" to 11, "DEC" to 12,
    )

    fun looksLikeIt(text: String) =
        text.contains("Relevés de transactions") && text.contains("Argent entrant/sortant")

    /** "6 févr. 2024" → 2024-02-06 ; accepte aussi jj/mm/aaaa. */
    fun parseFrenchDate(s: String): LocalDate? {
        CsvParser.parseDate(s)?.let { return it }
        val p = app.moneypilot.domain.Text.fold(s).split(' ')
        if (p.size < 3) return null
        val d = p[0].toIntOrNull() ?: return null
        val m = MONTHS[p[1].take(4).let { if (it.startsWith("MAI")) "MAI" else if (it.startsWith("MARS")) "MARS" else it }] ?: MONTHS[p[1]] ?: return null
        val y = p[2].toIntOrNull() ?: return null
        return runCatching { LocalDate.of(y, m, d) }.getOrNull()
    }

    fun parse(bytes: ByteArray): List<Section> {
        val text = TextDecoding.decode(bytes)
        val rows = text.lines().map { CsvParser.splitLine(it, ',') }
        // 1. IBAN de chaque compte, dans les récapitulatifs du début.
        val ibans = mutableMapOf<String, String>()
        var current: String? = null
        for (r in rows) {
            val c0 = r.getOrNull(0).orEmpty()
            if (c0.startsWith("Compte ") && c0.endsWith(")")) current = c0
            if (c0.startsWith("Numéro de compte") && c0.contains("IBAN") && !c0.contains("LT")) {
                val v = r.getOrNull(1).orEmpty()
                if (current != null && v.startsWith("FR") && current !in ibans) ibans[current] = v
            }
            if (c0.contains("Relevés de transactions")) break
        }
        // 2. Tableaux d'opérations des comptes courants.
        val start = rows.indexOfFirst { it.getOrNull(0).orEmpty().contains("Comptes courants Relevés de transactions") }
        if (start < 0) throw ImportException("Relevé Revolut sans section « Relevés de transactions ».")
        val out = mutableListOf<Section>()
        var name: String? = null
        var i = start + 1
        while (i < rows.size) {
            val r = rows[i]
            val c0 = r.getOrNull(0).orEmpty()
            if (c0.contains("Récapitulatifs") || c0.contains("Transaction Statements") || c0.contains("Relevés de transaction") && i > start + 1 && c0.startsWith("Comptes ")) break
            if (c0.startsWith("Compte ") && c0.endsWith(")")) { name = c0; i++; continue }
            if (c0 == "Date" && r.getOrNull(1) == "Description" && name != null) {
                val eur = name.contains("(EUR)")
                val amountCol = r.indexOfFirst { it.startsWith("Argent entrant") }
                val lines = mutableListOf<ImportedLine>()
                val seen = HashMap<String, Int>()
                i++
                while (i < rows.size) {
                    val row = rows[i]
                    val d = row.getOrNull(0).orEmpty()
                    if (d.isBlank() || d.startsWith("Compte ") || d.startsWith("---")) break
                    val date = parseFrenchDate(d)
                    val amount = row.getOrNull(amountCol)?.let { parseSignedAmount(it) }
                    if (eur && date != null && amount != null && amount != 0L) {
                        // Dans ce relevé, la colonne « Argent entrant/sortant » inclut déjà les frais
                        // (vérifié : solde d'ouverture + somme des lignes = solde de clôture).
                        val net = amount
                        val label = row.getOrNull(1).orEmpty().replace("&#39;", "'").trim().ifBlank { "Opération" }
                        val base = "$date|$net|${app.moneypilot.domain.Text.fold(label)}"
                        val n = (seen[base] ?: 0) + 1; seen[base] = n
                        lines += ImportedLine("rvl:" + sha1("$name|$base#$n"), date, net, label)
                    }
                    i++
                }
                if (eur && lines.isNotEmpty()) out += Section(name, ibans[name], lines)
                continue
            }
            i++
        }
        if (out.isEmpty()) throw ImportException("Aucune opération en euros trouvée dans le relevé Revolut.")
        return out
    }
}
