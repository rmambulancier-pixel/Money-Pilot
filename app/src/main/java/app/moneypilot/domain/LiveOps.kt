package app.moneypilot.domain

import app.moneypilot.data.db.LiveOpEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.importing.ImportedLine
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Paiements « en direct » : lus dans les notifications de l'application Revolut, sur le téléphone.
 * Ils servent seulement à tenir le « sûr à dépenser » à jour avant que la banque ne transmette l'opération ;
 * ils ne deviennent jamais des opérations : la synchro bancaire reste la référence.
 */
object LiveOps {
    const val REVOLUT_PACKAGE = "com.revolut.revolut"

    /** account : compte indiqué dans la notification (« Compte joint »), sinon null. */
    data class Parsed(val amountCents: Long, val label: String, val account: String? = null)

    private val ACCOUNT_PREFIX = Regex("""^\s*(compte joint|joint account|compte commun|compte personnel|compte principal|main account|personal account)\s*[·:\-–]?\s*""", RegexOption.IGNORE_CASE)

    /** Compte cité en tête de la notification, et libellé sans ce préfixe. */
    fun splitAccount(label: String): Pair<String?, String> {
        val m = ACCOUNT_PREFIX.find(label) ?: return null to label
        val rest = label.substring(m.range.last + 1).trim()
        return m.groupValues[1].lowercase() to rest.ifEmpty { "Paiement Revolut" }
    }

    fun isJointHint(account: String?) = account != null && (account.contains("joint") || account.contains("commun"))

    private val AMOUNT = Regex(
        """(?:(?:€|EUR)\s?([+\-−]?\d{1,3}(?:[   .,]\d{3})*(?:[.,]\d{1,2})?))|(?:([+\-−]?\d{1,3}(?:[   .]\d{3})*(?:[.,]\d{1,2})?)\s?(?:€|EUR))""",
    )
    private val IGNORE = listOf("REFUSE", "DECLINED", "ECHOUE", "FAILED", "REJETE", "A CONFIRMER", "CONFIRMEZ", "VERIFIEZ UN PAIEMENT", "APPUYEZ ICI POUR LE VERIFIER", "VERIFY A PAYMENT", "VERIFY THIS PAYMENT", "PLEASE CONFIRM", "CONFIRM YOUR",
        "AUTORISER", "AUTHORISE", "AUTHORIZE", "3D SECURE",
        "3DS", "CODE", "BLOQUE", "BLOCKED", "OFFRE", "CASHBACK OFFER", "INVITE", "PARRAIN", "LIMITE", "EXCHANGE RATE", "TAUX DE CHANGE",
        // Alertes de solde et règles d'arrondi : un montant y figure, mais ce n'est pas un mouvement.
        "SOLDE INFERIEUR", "SOLDE BAS", "SOLDE EST", "VOTRE SOLDE", "NOUVEAU SOLDE", "LOW BALANCE", "BALANCE IS", "BALANCE BELOW", "YOUR BALANCE",
        "CHAQUE DEPENSE", "CHAQUE ACHAT", "ARRONDI", "ROUND UP", "ROUNDUP", "SPARE CHANGE", "EVERY PURCHASE", "EVERY PAYMENT")
    private val INTERNAL = listOf("EPARGNE", "SAVINGS", "COFFRE", "VAULT", "POCKET", "ROBO", "ENTRE VOS COMPTES", "BETWEEN YOUR ACCOUNTS")
    private val INCOME = listOf("RECU", "RECEIVED", "VOUS A ENVOYE", "SENT YOU", "REMBOURSEMENT", "REFUND", "REMBOURSE", "VIREMENT ENTRANT",
        "A ETE CREDITE", "CREDITE", "ARGENT AJOUTE", "MONEY ADDED", "TOP UP", "RECHARGE", "SALAIRE", "PAYMENT FROM", "PAIEMENT DE LA PART")
    private val MERCHANT_MARKERS = listOf(" chez ", " at ", " à ", " to ", " pour ", " auprès de ", " vers ")
    private val SENDER_MARKERS = listOf(" de la part de ", " de ", " from ", " par ")

    /**
     * À garder ? Un paiement compris, ou une notification avec un montant en euros que l'analyse ne sait pas lire
     * (à montrer pour l'améliorer). Publicités, alertes de solde, cours de bourse, parrainage : jetées sans être enregistrées.
     */
    fun worthKeeping(title: String?, text: String?): Boolean {
        if (parse(title, text) != null) return true
        val raw = listOfNotNull(title, text).joinToString(" · ")
        val f = " ${Text.fold(raw)} "
        if (IGNORE.any { f.contains(" $it") } || INTERNAL.any { f.contains(" $it") } || MARKETING.any { f.contains(" $it") }) return false
        return AMOUNT.containsMatchIn(raw)
    }

    private val MARKETING = listOf("REVPOINTS", "GAGNEZ", "JUSQU A", "INVITEZ", "PROFITEZ", "OFFRE", "BLACK FRIDAY", "VOIR CG", "CONDITIONS GENERALES",
        "PRICE IS", "PRICE CHANGED", "COURS", "ATTEINT", "BOOSTEZ", "CARTE CADEAU", "RECHARGEZ", "SECURITE", "PAS OUVERTE")

    /** Analyse le texte d'une notification Revolut. Null si ce n'est pas un mouvement d'argent exploitable. */
    fun parse(title: String?, text: String?): Parsed? {
        val raw = listOfNotNull(title, text).joinToString(" · ").replace(Regex("\\s+"), " ").trim()
        if (raw.isEmpty()) return null
        val f = " ${Text.fold(raw)} "
        if (IGNORE.any { f.contains(" $it") }) return null
        if (INTERNAL.any { f.contains(" $it") }) return null
        val m = AMOUNT.find(raw) ?: return null
        val num = (m.groupValues[1].ifEmpty { m.groupValues[2] })
        val negativeSign = num.startsWith("-") || num.startsWith("−")
        val positiveSign = num.startsWith("+")
        val cents = amountToCents(num.trimStart('+', '-', '−')) ?: return null
        if (cents <= 0) return null
        val income = positiveSign || (!negativeSign && INCOME.any { f.contains(" $it") })
        val accountInRaw = ACCOUNT_PREFIX.find(raw)?.groupValues?.get(1)?.lowercase()
        val (acc, label) = splitAccount(merchant(title, text, m.value, if (income) SENDER_MARKERS else MERCHANT_MARKERS))
        return Parsed(if (income) cents else -cents, label, acc ?: accountInRaw)
    }

    private fun amountToCents(s: String): Long? {
        val t = s.replace(Regex("[   ]"), "")
        // Le dernier séparateur suivi de 1 ou 2 chiffres est la décimale ; les autres sont des milliers.
        val dec = Regex("[.,](\\d{1,2})$").find(t)
        val intPart = (if (dec != null) t.substring(0, dec.range.first) else t).replace(".", "").replace(",", "")
        val euros = intPart.toLongOrNull() ?: return null
        val c = dec?.groupValues?.get(1)?.padEnd(2, '0')?.toLong() ?: 0
        return euros * 100 + c
    }

    private fun clean(s: String) = s.replace(Regex("[^\\p{L}\\p{N} '&.\\-]"), " ").replace(Regex("\\s+"), " ").trim().trimEnd('.').take(40)

    private fun merchant(title: String?, text: String?, amountText: String, markers: List<String>): String {
        for (part in listOfNotNull(text, title)) {
            val body = " $part"
            for (marker in markers) {
                val i = body.lowercase().indexOf(marker)
                if (i >= 0) {
                    val after = clean(body.substring(i + marker.length).replace(amountText, " ").split('·', '\n', '(', ':').first())
                        .split(' ').take(4).joinToString(" ")
                    if (after.length >= 2 && after.any { it.isLetter() }) return after
                }
            }
        }
        val t = title?.let { clean(it.replace(amountText, " ")) }
        if (!t.isNullOrBlank() && t.any { it.isLetter() } && !Text.fold(t).startsWith("REVOLUT")) return t
        return "Paiement Revolut"
    }

    /** Date locale d'un horodatage. */
    fun day(millis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    /**
     * Paiements en direct pas encore vus par la banque. Chacun est rapproché, au plus une fois, d'une opération
     * comptabilisée ou en attente : même montant, de trois jours avant à cinq jours après ; à défaut, même commerçant
     * dans les trois jours, quel que soit le montant (une station-service bloque 150 € puis débite le plein réel).
     */
    fun uncovered(
        live: List<LiveOpEntity>, txs: List<TransactionEntity>, bankPending: List<ImportedLine>, today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<LiveOpEntity> {
        val from = today.minusDays(10)
        val candidates = live.filter { it.parsed && it.amountCents != 0L }.filter { !day(it.postedAt, zone).isBefore(from) }
        if (candidates.isEmpty()) return emptyList()
        data class Seen(val amount: Long, val date: LocalDate, val label: String)
        val pool = (txs.filter { it.deletedAt == null && it.kind != TxKind.TRANSFER && it.dateEpochDay >= from.minusDays(3).toEpochDay() }
            .map { Seen(it.amountCents, LocalDate.ofEpochDay(it.dateEpochDay), it.label) } +
            bankPending.map { Seen(it.amountCents, it.date, it.label) }).toMutableList()
        fun words(s: String) = Text.fold(s).split(' ').filter { it.length >= 4 && it.none(Char::isDigit) }.toSet()
        return candidates.sortedBy { it.postedAt }.filter { op ->
            val d = day(op.postedAt, zone)
            var i = pool.indexOfFirst { it.amount == op.amountCents && !it.date.isBefore(d.minusDays(3)) && !it.date.isAfter(d.plusDays(5)) }
            if (i < 0) {
                val w = words(splitAccount(op.label).second)
                if (w.isNotEmpty()) i = pool.indexOfFirst { p ->
                    (p.amount < 0) == (op.amountCents < 0) && !p.date.isBefore(d.minusDays(1)) && !p.date.isAfter(d.plusDays(3)) && words(p.label).any { it in w }
                }
            }
            if (i >= 0) { pool.removeAt(i); false } else true
        }
    }
}
