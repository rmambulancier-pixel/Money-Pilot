package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.YearMonth

/**
 * Échange entre MoneyPilot et Étal (Vinted Assistant), les deux applications du même téléphone.
 *
 * Chacune publie un document JSON par un fournisseur de contenu Android que seule l'autre peut lire
 * (nom de paquet et certificat de signature vérifiés). Rien ne quitte le téléphone. Contrat : docs/echange-etal.md.
 *
 * - Étal → MoneyPilot (« activite ») : ventes (prix, coût, frais, plateforme), commandes fournisseurs et
 *   fournitures, stock. MoneyPilot en tire les achats pour la revente (sortis des budgets du foyer) et la marge réelle.
 * - MoneyPilot → Étal (« banque ») : virements des plateformes arrivés sur le compte, paiements classés en achats
 *   pour la revente. Étal en tire l'argent encore sur les porte-monnaie et les achats à enregistrer.
 */
object Echange {
    const val VERSION = 1
    const val AUTHORITY = "app.moneypilot.echange"
    /** Centre, l'application du centre de commandement : lit la ligne résumé (content://app.moneypilot.resume/ligne). */
    const val CENTRE_PACKAGE = "fr.centre.app"
    const val CENTRE_CERT_SHA256 = "C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49"
    /** Diffusion envoyée à Centre seul quand la ligne change. */
    const val CENTRE_REFRESH = "fr.centre.app.action.REFRESH"
    const val ETAL_PACKAGE = "fr.vintedassistant.mobile"
    const val ETAL_AUTHORITY = "fr.vintedassistant.mobile.echange"
    /** Certificat qui signe Étal (clé du dépôt Étal). */
    const val ETAL_CERT_SHA256 = "2D2CCBDE97AEA0B61FBAB26C09CAFAA6878E9581A0FD1F90FA58382C625517D2"
    const val RESALE_CATEGORY = "Achats pour la revente"

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    // ---------- MoneyPilot → Étal ----------

    @Serializable data class Banque(
        val version: Int = VERSION,
        val app: String = "MoneyPilot",
        val genere: String,
        val depuis: String,
        val versements: List<Versement>,
        val achats: List<Achat>,
    )

    /** Virement d'une plateforme de vente arrivé sur un compte. [montant] en centimes. */
    @Serializable data class Versement(val id: Long, val date: String, val montant: Long, val plateforme: String, val libelle: String)

    /** Paiement bancaire classé en achat pour la revente. [montant] en centimes, positif. */
    @Serializable data class Achat(val id: Long, val date: String, val montant: Long, val libelle: String)

    // ---------- Étal → MoneyPilot ----------

    @Serializable data class Activite(
        val version: Int = 1,
        val app: String = "Étal",
        val genere: String = "",
        val ventes: List<Vente> = emptyList(),
        val commandes: List<Commande> = emptyList(),
        val fournitures: List<Fourniture> = emptyList(),
        val stock: Stock? = null,
    )

    /** Vente non annulée. [date] absente quand Étal ne la connaît pas. Montants en centimes. */
    /** [envoi] : envoi payé par le vendeur et non refacturé (0 si Étal ne l'envoie pas). */
    @Serializable data class Vente(
        val id: Long, val date: String? = null, val prix: Long, val frais: Long = 0, val cout: Long = 0,
        val emballage: Long = 0, val plateforme: String = "Vinted", val envoi: Long = 0,
    ) {
        val marge get() = prix - frais - cout - emballage
    }

    /** [recue] faux : réassort payé mais pas encore livré. */
    @Serializable data class Commande(val id: Long, val date: String, val fournisseur: String, val montant: Long, val recue: Boolean = true)
    @Serializable data class Fourniture(val id: Long, val date: String, val fournisseur: String, val montant: Long)
    /** [enCommande] : pièces payées pas encore livrées, pour [valeurEnCommande]. */
    @Serializable data class Stock(val pieces: Int = 0, val valeurCout: Long = 0, val enLigne: Int = 0, val enCommande: Int = 0, val valeurEnCommande: Long = 0)

    fun parseActivite(s: String): Activite? = runCatching { json.decodeFromString(Activite.serializer(), s) }.getOrNull()
        ?.takeIf { it.version >= 1 }

    // ---------- Construction du document « banque » ----------

    /** Plateforme d'un virement entrant, d'après son libellé. */
    fun platformOf(label: String): String? {
        val f = " ${Text.fold(label)} "
        return when {
            " VINTED" in f || " MANGOPAY" in f -> "Vinted"
            " EBAY" in f -> "eBay"
            " DEPOP" in f -> "Depop"
            " OPLA" in f -> "Opla"
            " LEBONCOIN" in f || " ADEVINTA" in f -> "Leboncoin"
            " ETSY" in f -> "Etsy"
            else -> null
        }
    }

    fun banque(txs: List<TransactionEntity>, cats: List<CategoryEntity>, depuis: LocalDate, now: String): Banque {
        val sales = cats.filter { Text.fold(it.name) == "VENTES" }.map { it.id }.toSet()
        val resale = cats.filter { Text.fold(it.name) == Text.fold(RESALE_CATEGORY) }.map { it.id }.toSet()
        val from = depuis.toEpochDay()
        val active = txs.filter { it.deletedAt == null && it.dateEpochDay >= from }
        val versements = active.filter { it.kind == TxKind.INCOME && it.amountCents > 0 }
            .mapNotNull { t ->
                val p = platformOf(t.label) ?: if (t.categoryId in sales) "Autre" else return@mapNotNull null
                Versement(t.id, LocalDate.ofEpochDay(t.dateEpochDay).toString(), t.amountCents, p, Text.prettyLabel(t.label))
            }
        // Achats pour la revente : le montant net (un remboursement rattaché vient en déduction).
        val achats = active.filter { it.kind == TxKind.EXPENSE && it.categoryId in resale && it.amountCents < 0 }
            .map { Achat(it.id, LocalDate.ofEpochDay(it.dateEpochDay).toString(), -it.amountCents, Text.prettyLabel(it.label)) }
        return Banque(genere = now, depuis = depuis.toString(), versements = versements.sortedBy { it.date }, achats = achats.sortedBy { it.date })
    }

    // ---------- Rapprochement des achats ----------

    /**
     * Paiements bancaires qui règlent une commande fournisseur ou une fourniture enregistrée dans Étal.
     * Même fournisseur cité dans le libellé, du jour de la commande à 7 jours après, montant à 25 % près
     * (commande en dollars, frais de change) ; sinon montant exact au centime dans la même fenêtre.
     * Chaque paiement ne sert qu'une fois. Retourne les identifiants des opérations.
     */
    fun purchaseMatches(txs: List<TransactionEntity>, a: Activite): Set<Long> {
        data class Rec(val date: LocalDate, val supplier: String, val amount: Long)
        val recs = a.commandes.mapNotNull { c -> runCatching { Rec(LocalDate.parse(c.date), c.fournisseur, c.montant) }.getOrNull() } +
            a.fournitures.mapNotNull { f -> runCatching { Rec(LocalDate.parse(f.date), f.fournisseur, f.montant) }.getOrNull() }
        if (recs.isEmpty()) return emptySet()
        val pool = txs.filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && it.amountCents < 0 && it.transferGroupId == null }
        val used = HashSet<Long>()
        recs.sortedBy { it.date }.forEach { r ->
            val window = pool.filter { it.id !in used && it.dateEpochDay in r.date.toEpochDay() - 1..r.date.toEpochDay() + 7 }
            val words = Text.fold(r.supplier).split(' ').filter { it.length >= 4 }
            fun gap(t: TransactionEntity) = kotlin.math.abs(-t.amountCents - r.amount)
            val byName = window.filter { t -> val f = " ${Text.fold(t.label)} "; words.any { w -> " $w" in f } }
                .filter { r.amount <= 0 || gap(it) * 4 <= r.amount }
            val pick = byName.minByOrNull { gap(it) }
                ?: window.filter { r.amount > 0 && -it.amountCents == r.amount }.minByOrNull { kotlin.math.abs(it.dateEpochDay - r.date.toEpochDay()) }
            pick?.let { used += it.id }
        }
        // Fournisseur de stock propre (Nihaojewelry…) : tous ses paiements sont des achats pour la revente, même un port
        // payé à part ou une commande oubliée dans Étal. Pas les magasins généralistes, qui servent aussi au foyer.
        val supplierWords = a.commandes.flatMap { c -> Text.fold(c.fournisseur).split(' ').filter { it.length >= 5 && it !in GENERALISTES } }.toSet()
        if (supplierWords.isNotEmpty()) pool.filter { t -> val f = " ${Text.fold(t.label)} "; supplierWords.any { w -> " $w" in f } }.forEach { used += it.id }
        return used
    }

    /** Magasins et places de marché généralistes : un paiement chez eux n'est un achat de stock que s'il correspond à une commande. */
    private val GENERALISTES = setOf("AMAZON", "ALIEXPRESS", "SHEIN", "CDISCOUNT", "PAYPAL", "ACTION", "LECLERC", "CARREFOUR", "AUCHAN",
        "INTERMARCHE", "LIDL", "VINTED", "EBAY", "LEBONCOIN", "FNAC", "DARTY", "DECATHLON", "WISH", "JOOM", "TEMU")

    /**
     * Seuil de déclaration des plateformes (directive DAC7), par plateforme et par année civile : 30 ventes ou
     * 2 000 € de ventes. Ce n'est pas un impôt : la plateforme transmet les ventes au fisc.
     */
    object Dac7 {
        const val SALES = 30
        const val REVENUE_CENTS = 2000_00L
        val PLATFORMS = listOf("Vinted", "eBay", "Leboncoin", "Depop", "Opla")
        fun reached(sales: Int, revenueCents: Long) = sales >= SALES || revenueCents >= REVENUE_CENTS
        /** Avancement vers le seuil, de 0 à 1 : le plus avancé des deux critères. */
        fun progress(sales: Int, revenueCents: Long) =
            maxOf(sales.toFloat() / SALES, revenueCents.toFloat() / REVENUE_CENTS).coerceIn(0f, 1f)
    }

    // ---------- Bilan pour « Gagner plus » ----------

    data class Bilan(
        val year: Int,
        /** Ventes de l'année, par plateforme. */
        val byPlatform: Map<String, Int>,
        val revenueByPlatform: Map<String, Long>,
        val revenue: Long,
        val margin: Long,
        /** Marge mensuelle moyenne sur les 3 derniers mois complets. */
        val monthlyMargin: Long,
        val bestMonth: Pair<YearMonth, Long>?,
        /** Plateformes qui ont franchi le seuil de déclaration (30 ventes ou plus de 2 000 €), et celles qui en approchent. */
        val dac7Reached: List<String>,
        val dac7Near: Map<String, Int>,
        val stock: Stock?,
    )

    fun bilan(a: Activite, today: LocalDate): Bilan {
        val dated = a.ventes.mapNotNull { v -> v.date?.let { d -> runCatching { LocalDate.parse(d) }.getOrNull() }?.let { it to v } }
        val year = dated.filter { it.first.year == today.year }.map { it.second }
        val byPlatform = year.groupingBy { it.plateforme }.eachCount()
        val revenueByPlatform = year.groupBy { it.plateforme }.mapValues { (_, l) -> l.sumOf { it.prix } }
        val months = (1..3).map { YearMonth.from(today).minusMonths(it.toLong()) }
        val monthly = months.sumOf { m -> dated.filter { YearMonth.from(it.first) == m }.sumOf { it.second.marge } } / 3
        val best = dated.filter { YearMonth.from(it.first) > YearMonth.from(today).minusMonths(12) }
            .groupBy { YearMonth.from(it.first) }.mapValues { (_, l) -> l.sumOf { it.second.prix } }.maxByOrNull { it.value }?.toPair()
        val reached = byPlatform.keys.filter { p -> Dac7.reached(byPlatform[p] ?: 0, revenueByPlatform[p] ?: 0) }
        val near = byPlatform.filter { (p, n) -> p !in reached && n >= 20 }.mapValues { (_, n) -> 30 - n }
        return Bilan(today.year, byPlatform, revenueByPlatform, year.sumOf { it.prix }, year.sumOf { it.marge }, monthly, best,
            reached.sorted(), near, a.stock)
    }
}
