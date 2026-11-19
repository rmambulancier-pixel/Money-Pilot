package app.moneypilot.domain

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Lettre de résiliation à compléter. Les références légales sont des repères usuels :
 * les conditions exactes (préavis, engagement) dépendent du contrat.
 */
object Cancellation {
    enum class Kind { INSURANCE, TELECOM, SUBSCRIPTION }

    fun kindOf(categoryName: String?): Kind = when (categoryName) {
        "Assurances" -> Kind.INSURANCE
        "Télécom et abonnements" -> Kind.SUBSCRIPTION
        else -> Kind.SUBSCRIPTION
    }

    /** Forfaits mobile et box : les opérateurs les plus courants. */
    fun isTelecom(label: String): Boolean {
        val f = " ${Text.fold(label)} "
        return listOf("ORANGE", "SFR", "BOUYGUES", "FREE", "SOSH", "RED", "B AND YOU", "NRJ MOBILE", "LA POSTE MOBILE", "PRIXTEL", "SYMA", "LEBARA")
            .any { f.contains(" $it ") }
    }

    fun tips(kind: Kind): String = when (kind) {
        Kind.INSURANCE -> "Après un an de contrat, une assurance auto, habitation ou une complémentaire santé se résilie à tout moment, sans frais. " +
            "Le nouvel assureur peut s'en charger pour toi. Si le contrat se souscrit en ligne, l'assureur doit aussi proposer un bouton de résiliation en ligne."
        Kind.TELECOM -> "Si l'opérateur modifie ton contrat (hausse de prix comprise), tu peux résilier sans frais dans les quatre mois qui suivent. " +
            "Hors engagement, la résiliation est possible à tout moment ; la portabilité du numéro résilie automatiquement l'ancien forfait."
        Kind.SUBSCRIPTION -> "Depuis le 1er juin 2023, tout service qui se souscrit en ligne doit proposer une résiliation en ligne en quelques clics, " +
            "directement accessible. Cherche « Résilier » ou « Gérer l'abonnement » dans ton compte : souvent, la lettre n'est même pas nécessaire."
    }

    fun letter(merchant: String, kind: Kind, change: Insights.PriceChange?, today: LocalDate): String {
        val date = today.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH))
        val ground = when (kind) {
            Kind.INSURANCE -> "Mon contrat ayant plus d'un an, je vous demande de le résilier conformément à l'article L113-15-2 du Code des assurances. " +
                "La résiliation prendra effet un mois après la réception de ce courrier."
            Kind.TELECOM -> if (change != null)
                "Vous avez modifié les conditions tarifaires de mon contrat. Conformément à l'article L224-33 du Code de la consommation, je le résilie sans frais ni pénalité."
                else "Je vous demande de résilier mon contrat dans le respect des conditions de préavis prévues."
            Kind.SUBSCRIPTION -> "Je vous demande de mettre fin à mon abonnement à la prochaine échéance et de cesser tout prélèvement à compter de cette date."
        }
        val price = change?.let {
            "\n\nJe constate que le montant prélevé est passé de ${Money.format(it.beforeCents)} à ${Money.format(it.afterCents)} par mois, ce que je n'accepte pas."
        } ?: ""
        return """[Prénom Nom]
[Adresse]
[Numéro de client ou de contrat]

$merchant
[Adresse du service client]

Le $date

Objet : résiliation de mon contrat [numéro de contrat]
Lettre recommandée avec accusé de réception

Madame, Monsieur,

Je vous informe de ma décision de résilier mon contrat.$price

$ground

Je vous remercie de m'adresser une confirmation écrite de la résiliation et de sa date d'effet, ainsi que, le cas échéant, le remboursement des sommes perçues au-delà de cette date.

Veuillez agréer, Madame, Monsieur, mes salutations distinguées.

[Signature]"""
    }
}
