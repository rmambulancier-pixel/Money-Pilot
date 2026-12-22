package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import kotlinx.serialization.Serializable
import java.time.LocalDate
import kotlin.math.abs

/**
 * Salaire attendu, lu dans MesHeures (content://com.mesheures.app.resume/paie, contrat version 1 de
 * docs/paie-mesheures.md), comparé aux virements de l'employeur reçus.
 *
 * Règle de rattachement : un relevé reçoit les versements de l'employeur arrivés dans les 4 semaines qui suivent sa fin
 * (fin exclue), c'est-à-dire pendant le relevé suivant. MoneyPilot constate un écart, il ne le classe pas : le détail
 * par mécanisme (samedis, repos, pauses, journées) reste dans MesHeures, et rien n'est présenté comme une créance.
 */
object SalaireAttendu {
    const val VERSION = 1
    const val MESHEURES_PACKAGE = "com.mesheures.app"
    const val MESHEURES_AUTHORITY = "com.mesheures.app.resume"
    /** Certificat des compilations de MesHeures (APK publiés du dépôt MesHeures-Neuf). */
    const val MESHEURES_CERT_SHA256 = "8DA22D7BACBE5D2E71380E22A04E01EB8CF5488A890AAD66E6C400D8E4AA7AEA"
    /** Durée d'un relevé : les versements de cette fenêtre après la fin lui sont rattachés. */
    const val FENETRE_JOURS = 28L
    /** Écart en dessous duquel on parle d'arrondi. */
    const val TOLERANCE_CENTS = 100L

    @Serializable data class Releve(val debut: String, val fin: String, val netAttenduCents: Long, val source: String = "estimation") {
        val bulletin get() = source == "bulletin"
    }

    @Serializable data class Document(val version: Int = VERSION, val genere: String = "", val releves: List<Releve> = emptyList())

    fun parse(json: String): Document? = runCatching { Echange.json.decodeFromString(Document.serializer(), json) }.getOrNull()
        ?.takeIf { it.version >= 1 }

    enum class Etat(val label: String) {
        /** Fenêtre ouverte, rien ou pas encore tout reçu. */
        EN_COURS("versement attendu"),
        /** Versé = bulletin (ou estimation), à un euro près. Ne dit rien de la justesse du bulletin. */
        CONFORME("versé conforme au bulletin"),
        /** Fenêtre close et différence au-delà d'un euro : constaté, non classé. */
        ECART("écart constaté"),
    }

    data class Comparaison(
        val releve: Releve, val fin: LocalDate, val finFenetre: LocalDate,
        val versements: List<TransactionEntity>, val recuCents: Long, val etat: Etat,
    ) {
        /** Positif : reçu plus que l'attendu. */
        val ecartCents get() = recuCents - releve.netAttenduCents
    }

    fun comparer(doc: Document, txs: List<TransactionEntity>, cats: List<CategoryEntity>, today: LocalDate): List<Comparaison> {
        val ids = Salary.salaryCategoryIds(cats)
        val keys = Salary.employerKeys(txs, cats)
        val salaires = txs.filter { Salary.isSalary(it, ids, keys) }
        return doc.releves.mapNotNull { r ->
            val fin = runCatching { LocalDate.parse(r.fin) }.getOrNull() ?: return@mapNotNull null
            if (r.netAttenduCents <= 0) return@mapNotNull null
            val finFenetre = fin.plusDays(FENETRE_JOURS)
            val recus = salaires.filter { it.dateEpochDay > fin.toEpochDay() && it.dateEpochDay <= finFenetre.toEpochDay() }.sortedBy { it.dateEpochDay }
            val recu = recus.sumOf { it.amountCents }
            val etat = when {
                abs(recu - r.netAttenduCents) <= TOLERANCE_CENTS -> Etat.CONFORME
                !today.isAfter(finFenetre) -> Etat.EN_COURS
                else -> Etat.ECART
            }
            Comparaison(r, fin, finFenetre, recus, recu, etat)
        }.sortedByDescending { it.fin }
    }

    /**
     * Phrase neutre : constat, jamais « à réclamer ». « Conforme » veut seulement dire que la banque a versé ce que dit
     * le bulletin (ou l'estimation) : la justesse du bulletin lui-même se suit dans les Écarts de MesHeures.
     */
    fun phrase(c: Comparaison): String {
        val au = if (c.releve.bulletin) "au net du bulletin" else "à l'estimation de MesHeures"
        val dapres = if (c.releve.bulletin) "d'après le net du bulletin" else "d'après l'estimation de MesHeures"
        return when (c.etat) {
            Etat.CONFORME -> "Versé ${Money.format(c.recuCents)}, conforme $au." +
                if (c.releve.bulletin) " La justesse du bulletin se suit dans les Écarts de MesHeures." else ""
            Etat.EN_COURS -> "Versé ${Money.format(c.recuCents)} sur ${Money.format(c.releve.netAttenduCents)} attendus $dapres, " +
                "versements comptés jusqu'au ${c.finFenetre.dayOfMonth}/${c.finFenetre.monthValue}."
            Etat.ECART -> "Versé ${Money.format(c.recuCents)} pour ${Money.format(c.releve.netAttenduCents)} attendus $dapres : " +
                "différence de ${Money.format(c.ecartCents, signed = true)}, constatée, non classée. Le détail par mécanisme est dans MesHeures."
        }
    }
}
