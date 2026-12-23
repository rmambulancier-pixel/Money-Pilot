package app.moneypilot.domain

import app.moneypilot.data.db.CoffrePaymentEntity
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.YearMonth

/**
 * Ce que Coffre fournit à MoneyPilot, en lecture seule et sur le téléphone : les paiements à faire et les relevés de compte
 * déjà rangés. Contrat : docs/echange-coffre.md. Coffre omet ce qu'il ignore ; ici aussi, l'inconnu reste inconnu.
 */
object Coffre {
    const val PACKAGE = "fr.coffre.app"
    const val AUTHORITY = "fr.coffre.app.echange"
    const val CERT_SHA256 = "2C43DE4BA441EBEF96C6F1A0510B83CB6B49C9B6E06A696D179991DB99402A9F"
    private const val VERSION = 1
    /** Plus lourd, ce n'est pas un relevé de compte. */
    const val TAILLE_MAX = 25 * 1024 * 1024

    @Serializable private data class DocPaiements(val version: Int = 0, val paiements: List<JsonPaiement> = emptyList())
    @Serializable private data class JsonPaiement(val cle: String = "", val jour: String = "", val libelle: String = "", val montantCentimes: Long? = null, val devise: String? = null)
    @Serializable private data class DocDocuments(val version: Int = 0, val documents: List<JsonDocument> = emptyList())
    @Serializable private data class JsonDocument(
        val genre: String = "", val mime: String = "", val taille: Long = 0, val sha256: String = "", val uri: String = "",
        val debut: String? = null, val fin: String? = null, val emetteur: String? = null,
    )

    private fun jour(s: String?) = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** Paiements à faire. Null : document illisible ou d'une autre version, la liste déjà connue est alors gardée. */
    fun paiements(json: String): List<CoffrePaymentEntity>? {
        val d = runCatching { Echange.json.decodeFromString(DocPaiements.serializer(), json) }.getOrNull()?.takeIf { it.version == VERSION } ?: return null
        return d.paiements.mapNotNull { p ->
            val jour = jour(p.jour)
            if (jour == null || p.cle.isBlank()) return@mapNotNull null
            // Un montant dans une autre monnaie ne s'ajoute pas à des euros : il reste inconnu.
            val cents = p.montantCentimes?.takeIf { it > 0 && (p.devise == null || p.devise.equals("EUR", ignoreCase = true)) }
            CoffrePaymentEntity(p.cle.trim().take(100), p.libelle.trim().take(200).ifEmpty { "Paiement" }, jour.toEpochDay(), cents)
        }.distinctBy { it.cle }
    }

    /** Relevé de compte rangé dans Coffre. [sha256] : empreinte du fichier, pour ne pas le reprendre deux fois. */
    data class Releve(val sha256: String, val uri: String, val mime: String, val taille: Long, val debut: LocalDate?, val fin: LocalDate?, val emetteur: String?)

    private val EMPREINTE = Regex("[0-9a-f]{64}")
    private val ADRESSE = Regex("content://${Regex.escape(AUTHORITY)}/document/\\d+")

    /** Relevés de compte, du plus récent au plus ancien. Une adresse qui ne mène pas à Coffre est écartée. */
    fun releves(json: String): List<Releve>? {
        val d = runCatching { Echange.json.decodeFromString(DocDocuments.serializer(), json) }.getOrNull()?.takeIf { it.version == VERSION } ?: return null
        return d.documents.filter { it.genre == "releve" }.mapNotNull { x ->
            val sha = x.sha256.lowercase()
            if (!EMPREINTE.matches(sha) || !ADRESSE.matches(x.uri)) null
            else Releve(sha, x.uri, x.mime, x.taille, jour(x.debut), jour(x.fin), x.emetteur?.trim()?.ifEmpty { null })
        }.distinctBy { it.sha256 }.sortedWith(compareByDescending<Releve> { it.fin ?: it.debut }.thenBy { it.uri })
    }

    /** « Revolut, octobre 2026 », « Revolut, du 5 sept. au 4 oct. 2026 », « Relevé de compte ». */
    fun titre(r: Releve): String {
        val periode = if (r.debut == null || r.fin == null) null else {
            val m = YearMonth.from(r.debut)
            if (r.debut.dayOfMonth == 1 && r.fin == m.atEndOfMonth()) "${Insights.monthName(m)} ${m.year}"
            else "du ${PayCycle.short(r.debut)}${if (r.debut.year == r.fin.year) "" else " ${r.debut.year}"} au ${PayCycle.short(r.fin)} ${r.fin.year}"
        }
        return listOfNotNull(r.emetteur ?: "Relevé de compte", periode).joinToString(", ")
    }
}
