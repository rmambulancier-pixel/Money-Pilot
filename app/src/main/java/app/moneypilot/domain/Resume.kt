package app.moneypilot.domain

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime

/**
 * Ligne « résumé » de MoneyPilot pour le centre de commandement d'Étal et le widget compact 4 × 1 (Coffre#28).
 * Contrat commun version 1 (docs/centre-commandement.md d'Étal) : `principal`, `statut`, `ton`.
 *
 * Règle d'honnêteté : aucun chiffre inventé. Sans calcul possible (base fermée, aucun compte, échange coupé,
 * montants masqués), la ligne le dit en gris, sans montant. Les montants sont arrondis à l'euro inférieur (prudent).
 */
object Resume {
    const val AUTHORITY = "app.moneypilot.resume"
    const val VERSION = 1

    enum class Ton(val json: String) { NORMAL("normal"), VERT("vert"), ORANGE("orange"), ROUGE("rouge"), GRIS("gris") }

    /** Pourquoi la ligne n'a pas de montant. */
    enum class Etat(val principal: String) {
        /** Base chiffrée pas encore ouverte (téléphone redémarré, clé indisponible). */
        INDISPONIBLE("ouvre MoneyPilot pour calculer"),
        /** Aucun compte courant suivi : rien à calculer. */
        AUCUN_COMPTE("aucun compte suivi"),
        /** L'utilisateur a masqué les montants des widgets (Plus, Sécurité). */
        MASQUE("montants masqués"),
        /** Échange avec Étal coupé (Plus, Sécurité) : réponse au centre de commandement seulement. */
        DESACTIVE("lien avec Étal coupé"),
        /** Lien avec Centre coupé (Plus, Sécurité) : réponse à Centre seulement. */
        DESACTIVE_CENTRE("lien avec Centre coupé"),
    }

    data class Ligne(val principal: String, val statut: String, val ton: Ton)

    private const val NBSP = '\u00A0'
    private const val NNBSP = '\u202F'

    /** Euros entiers arrondis vers le bas (jamais un euro de plus que ce qui est sûr), milliers séparés. */
    fun euros(cents: Long): String {
        val e = Math.floorDiv(cents, 100L)
        val neg = e < 0
        val g = kotlin.math.abs(e).toString().reversed().chunked(3).joinToString(NNBSP.toString()).reversed()
        return (if (neg) "−" else "") + g + NBSP + "€"
    }

    private fun heure(t: LocalTime) = "%02dh%02d".format(t.hour, t.minute)

    fun indisponible(etat: Etat) = Ligne(etat.principal, "", Ton.GRIS)

    /**
     * Ligne calculée à partir du montant sûr (le même que l'accueil et le grand widget).
     * « dispo » : ce qui reste sûr à dépenser jusqu'à la fin de la période de paie (fin de mois pour une paie mensuelle).
     */
    fun ligne(safe: SafeToSpend.Result, today: LocalDate, now: LocalTime): Ligne {
        val fin = today.plusDays((safe.daysLeft - 1).toLong())
        val jusqua = "jusqu'au ${fin.dayOfMonth}/${"%02d".format(fin.monthValue)}"
        val maj = heure(now)
        return when (safe.mode) {
            SafeToSpend.Mode.PER_DAY -> Ligne("${euros(safe.shownCents)}/j sûr · ${euros(safe.totalCents)} dispo",
                "$jusqua · $maj", Ton.NORMAL)
            SafeToSpend.Mode.UNTIL_PAY -> if (safe.next?.late == true)
                Ligne("${euros(safe.totalCents)} à tenir · paie en retard", maj, Ton.ORANGE)
            else Ligne("${euros(safe.totalCents)} à tenir jusqu'à la paie", "$jusqua · $maj", Ton.NORMAL)
            SafeToSpend.Mode.RESERVE -> Ligne("0${NBSP}€/j sûr · réserve ${euros(safe.cashCents)}", "revenus du mois dépensés · $maj", Ton.ORANGE)
            SafeToSpend.Mode.NOTHING -> Ligne("0${NBSP}€/j sûr · échéances au-dessus des comptes", maj, Ton.ROUGE)
        }
    }

    private val HEURE = Regex("""(?: · )?\d{2}h\d{2}$""")

    /**
     * Ce qui compte pour dire que la ligne a changé : texte principal, ton et statut sans l'heure de calcul
     * (sinon la ligne « changerait » à chaque minute).
     */
    fun cle(l: Ligne): String = "${l.principal}|${l.ton.json}|${l.statut.replace(HEURE, "")}"

    /** Document JSON du contrat version 1 (une ligne, colonne `json`). */
    fun json(l: Ligne, genere: OffsetDateTime): String = buildJsonObject {
        put("version", JsonPrimitive(VERSION))
        put("genere", JsonPrimitive(genere.withNano(0).toString()))
        put("principal", JsonPrimitive(l.principal))
        put("statut", JsonPrimitive(l.statut))
        put("ton", JsonPrimitive(l.ton.json))
    }.toString()
}
