package app.moneypilot.domain

import app.moneypilot.data.db.BankLinkEntity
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
        // Demandes d'argent (pas un paiement tant qu'elles ne sont pas acceptées), paiements seulement programmés,
        // forfaits de données proposés : un montant y figure, mais rien n'a bougé.
        "A DEMANDE", "VOUS DEMANDE", "DEMANDE DE PAIEMENT", "DEMANDE D ARGENT", "REQUESTED", "REQUESTS", "PAYMENT REQUEST", "SENT YOU A REQUEST",
        "EST PROGRAMME", "PROGRAMME POUR", "SERA PRELEVE", "SERA DEBITE", "SERONT PRELEVES", "SCHEDULED", "WILL BE CHARGED", "UPCOMING PAYMENT",
        "A COURT DE", "DONNEES MOBILES", "FORFAIT DE DONNEES", "ESIM", "RUNNING LOW ON DATA",
        "VERIFICATIONS DE SECURITE", "SECURITY CHECK",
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

    /** Titres qui ne sont pas un commerçant. */
    private val GENERIC_TITLES = listOf("REVOLUT", "PAIEMENT", "PAYMENT", "ACHAT", "PURCHASE", "TRANSACTION", "CARTE", "CARD", "VIREMENT", "TRANSFER",
        "COMPTE JOINT", "JOINT ACCOUNT", "COMPTE COMMUN", "COMPTE PERSONNEL", "COMPTE PRINCIPAL", "MAIN ACCOUNT", "PERSONAL ACCOUNT", "NOTIFICATION")

    /** Fin de libellé qui n'est plus le commerçant : « McDonald's Vous avez dépensé… » → « McDonald's ». */
    private val TAIL = Regex("""\s+(vous\s|votre\s|solde\b|a\s+d[ée]pens|a\s+pay|a\s+demand|a\s+envoy|est\s|sont\s|appuyez|touchez|paiement\s+de\b|payment\b|you\s|your\s|balance\b|spent\b).*$""", RegexOption.IGNORE_CASE)
    fun trimTail(label: String): String = label.replace(TAIL, "").trim().ifEmpty { label }

    /** Analyse le texte d'une notification Revolut. Null si ce n'est pas un mouvement d'argent exploitable. */
    fun parse(title0: String?, text0: String?): Parsed? {
        // Relecture d'une notification enregistrée : « titre · texte » en une seule chaîne.
        val (title, text) = if (text0 == null && title0 != null && title0.contains(" · ")) title0.substringBefore(" · ") to title0.substringAfter(" · ")
            else title0 to text0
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
        return Parsed(if (income) cents else -cents, trimTail(label), acc ?: accountInRaw)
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
        if (!t.isNullOrBlank() && t.any { it.isLetter() } && GENERIC_TITLES.none { g -> Text.fold(t) == g || Text.fold(t).startsWith("$g ") && Text.fold(t).length <= g.length + 12 }) return t
        // Titre générique (« Compte joint ») : le commerçant est peut-être au début du texte.
        val head = text?.let { clean(trimTail(it.replace(amountText, " ").split('·', '\n', ':').first())) }
        if (!head.isNullOrBlank() && head.any { it.isLetter() } && head.length >= 2) return listOfNotNull(title?.let { clean(it) }, head).joinToString(" · ")
        return title?.let { clean(it) }?.takeIf { it.isNotBlank() } ?: "Paiement Revolut"
    }

    /** Délai laissé à la banque pour compter un paiement qui vient d'être notifié. */
    private const val MARGE_SOLDE = 2 * 60_000L

    /**
     * Parmi les paiements pas encore rapprochés, ceux que le solde lu à la banque ne contient pas encore : notifiés après
     * la lecture la plus ancienne des soldes. Les précédents sont déjà retirés du solde, les retirer encore les compterait
     * deux fois (un plein réglé à la pompe, par exemple). Ils restent comptés dans les dépenses, pas sur les comptes.
     */
    fun horsSolde(uncovered: List<LiveOpEntity>, links: List<BankLinkEntity>): List<LiveOpEntity> {
        val lu = links.filter { it.lastBankBalanceCents != null }.mapNotNull { it.lastSyncMillis }.minOrNull() ?: return uncovered
        return uncovered.filter { it.postedAt > lu - MARGE_SOLDE }
    }

    /**
     * Paiements en direct encore à compter comme dépensés (semaine, budget, liste « pas encore passés »).
     * Quand la banque vient de donner ses opérations en attente ([pending] non vide : synchro faite depuis l'ouverture),
     * une notification plus ancienne que la lecture et restée sans opération ne représente plus un paiement : empreinte
     * de pompe remplacée par le montant réel, ou opération déjà connue. Sans synchro, on garde tout.
     */
    fun enCours(
        live: List<LiveOpEntity>, txs: List<TransactionEntity>, pending: Map<Long, List<ImportedLine>>,
        links: List<BankLinkEntity>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault(),
    ): List<LiveOpEntity> {
        val sans = uncovered(live, txs, pending.values.flatten(), today, zone)
        return if (pending.isEmpty()) sans else horsSolde(sans, links)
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
        val sorted = live.filter { it.parsed && it.amountCents != 0L }.filter { !day(it.postedAt, zone).isBefore(from) }.sortedBy { it.postedAt }
        // Une même opération notifiée deux fois (mise à jour, compte joint, rappel) : on n'en garde qu'une.
        val candidates = ArrayList<LiveOpEntity>()
        for (op in sorted) {
            val dup = candidates.any { c -> c.amountCents == op.amountCents && op.postedAt - c.postedAt < 15 * 60_000L &&
                Text.fold(splitAccount(c.label).second) == Text.fold(splitAccount(op.label).second) }
            if (!dup) candidates += op
        }
        if (candidates.isEmpty()) return emptyList()
        data class Seen(val amount: Long, val date: LocalDate, val label: String)
        val pool = (txs.filter { it.deletedAt == null && it.kind != TxKind.TRANSFER && it.dateEpochDay >= from.minusDays(3).toEpochDay() }
            .map { Seen(it.amountCents, LocalDate.ofEpochDay(it.dateEpochDay), it.label) } +
            bankPending.map { Seen(it.amountCents, it.date, it.label) }).toMutableList()
        fun words(s: String) = Text.fold(s).split(' ').filter { it.length >= 4 && it.none(Char::isDigit) }.toSet()
        return candidates.filter { op ->
            val d = day(op.postedAt, zone)
            val w = words(splitAccount(op.label).second)
            fun dist(p: Seen) = kotlin.math.abs(p.date.toEpochDay() - d.toEpochDay())
            // 1. même montant : le plus proche en date, le même commerçant d'abord ;
            // 2. sinon même commerçant dans les 3 jours, montant libre (station-service : 150 € bloqués, plein réel débité).
            val exact = pool.withIndex().filter { (_, p) -> p.amount == op.amountCents && !p.date.isBefore(d.minusDays(3)) && !p.date.isAfter(d.plusDays(5)) }
                .minWithOrNull(compareBy({ if (words(it.value.label).any { x -> x in w }) 0 else 1 }, { dist(it.value) }))
            val i = exact?.index ?: if (w.isEmpty()) -1 else pool.withIndex().filter { (_, p) ->
                (p.amount < 0) == (op.amountCents < 0) && !p.date.isBefore(d.minusDays(1)) && !p.date.isAfter(d.plusDays(3)) && words(p.label).any { it in w }
            }.minByOrNull { dist(it.value) }?.index ?: -1
            if (i >= 0) { pool.removeAt(i); false } else true
        }
    }
}
