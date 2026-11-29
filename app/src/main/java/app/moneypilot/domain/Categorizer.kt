package app.moneypilot.domain

import java.text.Normalizer

/** Outils texte communs : majuscules, sans accents, sans ponctuation. */
object Text {
    private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")

    private val NON_ALNUM = Regex("[^A-Z0-9 ]")
    private val SPACES = Regex("\\s+")

    // Les libellés se répètent énormément (2 000 à 3 000 opérations pour quelques centaines de libellés) :
    // on garde le résultat au lieu de refaire normalisation et expressions régulières des milliers de fois.
    private const val CACHE_MAX = 20_000
    private val foldCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val keyCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun fold(s: String): String {
        foldCache[s]?.let { return it }
        val r = Normalizer.normalize(s, Normalizer.Form.NFD).replace(DIACRITICS, "")
            .uppercase()
            .replace('\'', ' ').replace('’', ' ')
            .replace(NON_ALNUM, " ")
            .replace(SPACES, " ")
            .trim()
        if (foldCache.size > CACHE_MAX) foldCache.clear()
        foldCache[s] = r
        return r
    }

    /** Mots parasites des libellés bancaires français. */
    private val NOISE = setOf(
        "CB", "CARTE", "PAIEMENT", "PAR", "PRLV", "PRELEVEMENT", "SEPA", "VIR", "VIREMENT", "INST", "RECU",
        "EMIS", "FACTURE", "ACHAT", "DU", "LE", "LA", "LES", "DE", "DES", "A", "AU", "EN", "ET", "SA", "SAS",
        "SARL", "FR", "FRANCE", "EUR", "X", "XX", "XXX", "XXXX", "REF", "NUM", "ECH", "MDT", "RUM", "ICS",
        "DATE", "RETRAIT", "DAB", "WWW", "COM", "HTTPS", "HTTP",
    )

    /**
     * Clé « marchand » d'un libellé bancaire : deux premiers mots significatifs.
     * "CB CARREFOUR MARKET 12/11 CARTE 4974XXXX1234" → "CARREFOUR MARKET".
     */
    /**
     * Même prélèvement sous deux libellés proches : « Google One » et « Google Google*one 18m ».
     * Vrai si les clés marchand sont égales ou si tous les mots de la clé de référence figurent dans l'autre libellé.
     */
    fun sameMerchant(reference: String, label: String): Boolean {
        val k = merchantKey(reference)
        if (k.length < 3) return false
        if (merchantKey(label) == k) return true
        val words = fold(label).split(' ').toSet()
        return k.split(' ').all { it in words }
    }

    private val CUT = listOf(" Référence :", " Reference :", " · ", " (facture", " Fact N", " To ", " From ", " Votre abonnement", " CB ", " Carte :")
    private val ACRONYM = setOf("SA", "SAS", "SARL", "EDF", "SNCF", "CAF", "CPAM", "URSSAF", "SFR", "TV", "FR", "BNP", "LCL", "MMA", "MAIF", "MACIF", "GMF")

    /**
     * Libellé lisible pour une échéance : coupe la référence de facture et les codes, enlève les mots répétés,
     * met en casse normale. « CAISSE PRIMAIRE D ASSURANCE Référence : CMUC4012… » → « Caisse Primaire d'Assurance ».
     */
    fun prettyLabel(label: String): String {
        var s = label.replace("&#39;", "'").replace('*', ' ').trim()
        (CUT + " (").forEach { c -> val i = s.indexOf(c, ignoreCase = true); if (i > 2) s = s.substring(0, i) }
        val all = s.split(Regex("\\s+")).filter { it.isNotBlank() }
        val words = all.filterIndexed { i, w ->
            !w.any(Char::isDigit) &&                                   // codes, numéros, « Fr0 », « 18m »
                !(w.length == 1 && i == all.lastIndex)                  // lettre isolée en fin de libellé tronqué
        }
        val seen = HashSet<String>()
        val kept = words.filter { seen.add(fold(it)) }.take(5)
        val out = kept.joinToString(" ") { w ->
            val f = fold(w)
            when {
                f in ACRONYM -> w.uppercase()
                w == w.uppercase() && w.any(Char::isLetter) -> if (f.length <= 2 && f in setOf("D", "L")) w.lowercase() else w.lowercase().replaceFirstChar { it.titlecase() }
                else -> w
            }
        }.replace(" d ", " d'").replace(" l ", " l'").replace("d' ", "d'").trim()
        return out.ifBlank { label.take(40) }.take(40)
    }

    fun merchantKey(label: String): String {
        keyCache[label]?.let { return it }
        val r = fold(label).split(' ')
            .filter { w -> w.length >= 3 && w !in NOISE && w.none { it.isDigit() } }
            .take(2)
            .joinToString(" ")
        if (keyCache.size > CACHE_MAX) keyCache.clear()
        keyCache[label] = r
        return r
    }
}

/**
 * Catégorisation déterministe :
 * 1. règles apprises de l'utilisateur (prioritaires) ;
 * 2. mots-clés intégrés (enseignes et termes français courants).
 * Les mots-clés pointent vers des NOMS de catégories par défaut ; si l'utilisateur les a renommées,
 * seules ses règles apprises s'appliquent.
 */
class Categorizer(
    private val categoryIdByName: Map<String, Long>,
    learnedRules: List<Pair<String, Long>>,
    /** Catégories de dépense : une règle apprise sur un revenu ne s'applique pas à une dépense, et inversement. */
    private val expenseCategoryIds: Set<Long>? = null,
) {
    /** Règles apprises triées du motif le plus long au plus court (le plus précis gagne). */
    private val learned = learnedRules.sortedByDescending { it.first.length }

    fun guess(label: String, expense: Boolean): Long? {
        val folded = Text.fold(label)
        if (folded.isEmpty()) return null
        learned.firstOrNull { (pattern, id) ->
            pattern.isNotEmpty() && " $folded ".contains(" $pattern ") && (expenseCategoryIds == null || (id in expenseCategoryIds) == expense)
        }?.let { return it.second }
        val table = if (expense) EXPENSE_KEYWORDS else INCOME_KEYWORDS
        val words = " $folded "
        for ((category, keys) in table) {
            if (keys.any { k -> words.contains(" $k ") || (k.length >= 6 && words.contains(k)) }) {
                categoryIdByName[category]?.let { return it }
            }
        }
        return null
    }

    /** Catégorie déduite du code d'activité du marchand, quand le libellé seul n'a rien donné. */
    fun byMcc(mcc: String?): Long? {
        val c = mcc?.trim()?.toIntOrNull() ?: return null
        val name = when (c) {
            5411, 5422, 5441, 5451, 5462, 5499, 5300 -> "Alimentation"
            in 5811..5814 -> "Restaurants et sorties"
            5541, 5542, 5983, 4111, 4112, 4121, 4131, 4784, 4789, 7523, in 7531..7549, 5511, 5533 -> "Transport"
            5912, 5975, 5976, in 8011..8099 -> "Santé"
            4812, 4814, 4899, in 5815..5818 -> "Télécom et abonnements"
            in 5611..5699 -> "Habillement"
            5200, 5211, 5231, 5251, 5261, 5712, 5719, 5722, 5732 -> "Maison et bricolage"
            7230, 7297, 7298, 5977 -> "Beauté et bien-être"
            7832, 7841, 7922, in 7991..7999, 5941, 5945, 5942, 5735 -> "Loisirs"
            in 3000..3999, 4511, 7011, 4722, 4411 -> "Voyages"
            6300, 5960 -> "Assurances"
            6010, 6011 -> "Retraits d'espèces"
            4900 -> "Énergie"
            9311, 9222 -> "Impôts et taxes"
            742, 5995 -> "Animaux"
            in 8211..8299 -> "Éducation et formation"
            8398 -> "Dons"
            5310, 5311, 5331, 5399, 5999, 5964 -> "Divers"
            else -> return null
        }
        return categoryIdByName[name] ?: if (name == "Restaurants et sorties") categoryIdByName["Loisirs"] else null
    }

    companion object {
        /** Ordre important : la première catégorie qui correspond gagne. */
        val EXPENSE_KEYWORDS: List<Pair<String, List<String>>> = listOf(
            // Avant « Crédits » : « Cash at Credit Agricole » est un retrait, pas un crédit.
            "Retraits d'espèces" to listOf("CASH AT", "RETRAIT", "DAB", "ATM", "DISTRIBUTEUR BILLETS"),
            "Logement" to listOf("LOYER", "LOYERS", "SYNDIC", "FONCIA", "NEXITY", "HABITAT", "OPAC", "OPH", "CHARGES LOCATIVES"),
            "Énergie" to listOf("EDF", "ENGIE", "TOTALENERGIES", "ELECTRICITE", "GAZ", "VEOLIA", "SAUR", "SUEZ", "EAU", "ENERCOOP", "EKWATEUR", "OHM"),
            "Télécom et abonnements" to listOf("FREE", "FREE MOBILE", "ORANGE", "SFR", "BOUYGUES", "SOSH", "RED", "NETFLIX", "SPOTIFY", "DEEZER", "GOOGLE PLAY", "GOOGLE ONE", "APPLE", "NRJ MOBILE", "LA POSTE MOBILE", "PRIME VIDEO",
                "DISNEY PLUS", "DISNEYPLUS", "CANAL", "AMAZON PRIME", "PRIME VIDEO", "YOUTUBE", "APPLE COM", "GOOGLE", "ICLOUD", "ABONNEMENT", "FORFAIT", "OPENAI", "ANTHROPIC", "CLAUDE"),
            "Assurances" to listOf("ASSURANCE", "ASSURANCES", "MAIF", "MACIF", "MAAF", "MATMUT", "GMF", "AXA", "ALLIANZ", "GROUPAMA", "MMA", "MUTUELLE", "HARMONIE", "MGEN", "PREVOYANCE", "LEOCARE", "COVERD", "HISCOX", "LUKO"),
            "Crédits" to listOf("CREDIT CONSO", "ECHEANCE CREDIT", "REMBOURSEMENT CREDIT", "PRET", "ECHEANCE PRET", "COFIDIS", "CETELEM", "SOFINCO", "FLOA", "ONEY", "FRANFINANCE", "REMBOURSEMENT PRET"),
            "Impôts et taxes" to listOf("DGFIP", "IMPOT", "IMPOTS", "TRESOR PUBLIC", "TAXE", "AMENDE", "ANTAI", "URSSAF"),
            "Santé" to listOf("PHARMACIE", "PHARMA", "MEDECIN", "DOCTEUR", "DR", "DENTISTE", "OPTICIEN", "OPTIQUE", "LABORATOIRE", "LABO", "HOPITAL", "CLINIQUE", "KINE", "DOCTOLIB", "OSTEO"),
            "Transport" to listOf("ESSENCE", "CARBURANT", "GASOIL", "GAZOLE", "DIESEL", "TOTAL", "ESSO", "BP", "SHELL", "AVIA", "INTERMARCHE STATION",
                "SNCF", "OUIGO", "TER", "PETROLEC", "AVIA", "DYNEFF", "ESSO EXPRESS", "BLABLACAR", "UBER", "BOLT", "TAXI", "PEAGE", "VINCI", "SANEF", "APRR", "ASF", "PARKING", "STATIONNEMENT",
                "INDIGO", "BUS", "TRAM", "METRO", "RATP", "EASYPARK", "PAYBYPHONE", "FLOWBIRD", "NORAUTO", "FEU VERT", "SPEEDY", "MIDAS", "GARAGE", "CONTROLE TECHNIQUE"),
            "Restaurants et sorties" to listOf("RESTAURANT", "RESTO", "MCDONALD", "MCDONALDS", "MC DONALD", "MC DONALDS", "MAC DONALD", "MC DO", "MCDO", "MAC DO", "BURGER KING", "KFC", "QUICK", "SUBWAY", "PIZZA", "KEBAB", "SUSHI",
                "DELIVEROO", "UBER EATS", "JUST EAT", "BRASSERIE", "BISTROT", "BURGER", "TACOS", "CREPERIE", "BUFFALO", "FLUNCH", "SAMREST", "BEST SUB", "DOMINO"),
            "Alimentation" to listOf("COURSES", "CARREFOUR", "LECLERC", "AUCHAN", "INTERMARCHE", "LIDL", "ALDI", "CASINO", "MONOPRIX", "FRANPRIX",
                "SUPER U", "HYPER U", "MARCHE U", "SYSTEME U", "NETTO", "LEADER PRICE", "GRAND FRAIS", "PICARD", "SPAR", "VIVAL", "COCCINELLE",
                "BIOCOOP", "NATURALIA", "BOULANGERIE", "BOUCHERIE", "PRIMEUR", "EPICERIE", "MARCHE", "DRIVE",
                "E LECLERC", "U EXPRESS", "CARREFOUR CITY", "CARREFOUR MARKET", "COCCINELLE SUPERMARCHE", "PROXI", "DA SERVICES", "SELECTA", "DISTRIBUTEUR", "MAXICOFFEE", "NESPRESSO", "PICARD"),
            "Divers" to listOf("AMAZON", "ACTION", "LA POSTE", "CDISCOUNT", "ALIEXPRESS", "TEMU", "GIFI", "NOZ", "STOKOMANI", "FNAC DARTY"),
            "Épargne et investissements" to listOf("ROBO PORTFOLIO", "TRADE REPUBLIC", "BINANCE", "COINBASE", "KRAKEN", "REVOLUT DIGITAL ASSETS",
                "CRYPTO", "PEA", "ASSURANCE VIE", "BOURSE DIRECT", "BOURSORAMA BOURSE", "YOMONI", "NALO", "LINXEA", "INVESTISSEMENT",
                "INVESTMENT ACCOUNT", "EXCHANGED TO", "MARGIN TRADING"),
            "Voyages" to listOf("HOTEL", "AIRBNB", "BOOKING", "RYANAIR", "EASYJET", "AIR FRANCE", "VOLOTEA", "TRANSAVIA", "TRAINLINE", "CAMPING", "IBIS", "VOYAGE"),
            "Maison et bricolage" to listOf("IKEA", "LEROY MERLIN", "CASTORAMA", "BRICO", "BRICOMARCHE", "MR BRICOLAGE", "BUT", "CONFORAMA", "MAISONS DU MONDE",
                "BOULANGER", "DARTY", "ELECTRO DEPOT", "JARDILAND", "GAMM VERT", "POINT VERT"),
            "Beauté et bien-être" to listOf("YVES ROCHER", "SEPHORA", "NOCIBE", "MARIONNAUD", "COIFFEUR", "COIFFURE", "BARBIER", "BARBER", "ESTHETIQUE", "PARFUMERIE"),
            "Enfants et famille" to listOf("CANTINE", "CRECHE", "ECOLE", "PERISCOLAIRE", "JOUECLUB", "KING JOUET", "LA GRANDE RECRE", "NOUNOU", "PAJEMPLOI"),
            "Animaux" to listOf("VETERINAIRE", "VETO", "ZOOPLUS", "MAXI ZOO", "ANIMALIS", "TOILETTAGE", "CROQUETTES"),
            "Éducation et formation" to listOf("FORMATION", "UDEMY", "UNIVERSITE", "SCOLARITE", "CNED", "OPENCLASSROOMS", "LIBRAIRIE"),
            "Dons" to listOf("DON", "DONS", "ASSOCIATION", "LEETCHI", "ULULE", "CROIX ROUGE", "RESTOS DU COEUR", "UNICEF"),
            // La restauration est dans « Restaurants et sorties », plus haut.
            "Loisirs" to listOf("EURO DISNEY", "DISNEYLAND", "DISNEY PACKAGES", "PARC", "BAR", "CAFE", "CINEMA", "PATHE", "CGR", "FNAC", "CULTURA", "STEAM", "PLAYSTATION",
                "NINTENDO", "XBOX", "DECATHLON", "SPORT", "SALLE", "BASIC FIT", "FITNESS", "CONCERT", "VOYAGE", "HOTEL", "AIRBNB", "BOOKING",
                "CAFE PRESSE", "TABAC", "PMU", "FDJ", "BOWLING"),
            "Habillement" to listOf("ZARA", "H M", "KIABI", "CELIO", "JULES", "PRIMARK", "VETEMENT", "VETEMENTS", "CHAUSSURES", "GEMO", "LA HALLE", "SHEIN", "VINTED"),
            "Cadeaux" to listOf("CADEAU", "CADEAUX", "FLEURISTE", "INTERFLORA"),
            "Frais bancaires" to listOf("FRAIS D ABONNEMENT", "PLAN FEE", "EXTRA PLAN FEE", "COMMISSION", "AGIOS", "COTISATION CARTE", "FRAIS BANCAIRES", "FRAIS TENUE"),
            // En dernier : un virement vers une personne (« To Paul Martin », « Virement à : … »).
            "Virements envoyés" to listOf("TO", "VIREMENT A", "VIR A", "VIR SEPA A", "VIREMENT EMIS", "VIR EMIS", "PAYLIB", "LYDIA", "WERO"),
        )

        val INCOME_KEYWORDS: List<Pair<String, List<String>>> = listOf(
            "Salaire" to listOf("SALAIRE", "PAIE", "PAYE", "REMUNERATION"),
            "Prestations sociales" to listOf("CAF", "ALLOCATION", "ALLOCATIONS", "APL", "FRANCE TRAVAIL", "POLE EMPLOI", "CPAM", "PRIME ACTIVITE", "RSA"),
            "Remboursements" to listOf("REMBOURSEMENT", "REMB", "AVOIR", "MUTUELLE", "AMELI"),
            "Ventes" to listOf("VINTED", "LEBONCOIN", "VENTE", "EBAY"),
            "Intérêts et placements" to listOf("INTERETS", "INTERET", "DIVIDENDE", "DIVIDENDES", "ROBO PORTFOLIO", "REVOLUT DIGITAL ASSETS", "CASHBACK", "PLUS VALUE"),
            "Virements reçus" to listOf("PAIEMENT ENVOYE PAR", "TRANSFER FROM", "VIREMENT DE", "VIR DE", "VIR SEPA DE", "VIREMENT RECU", "RECHARGE", "LYDIA", "WERO", "PAYLIB"),
        )
    }
}
