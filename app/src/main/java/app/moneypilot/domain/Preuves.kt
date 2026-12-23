package app.moneypilot.domain

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * Preuve bancaire des virements des plateformes de vente, pour Étal (contrat version 2 de docs/echange-etal.md).
 *
 * Une notification de plateforme ne prouve pas l'arrivée de l'argent : MoneyPilot transmet les mouvements bancaires
 * liés aux plateformes, classés (vente reçue, remboursement, annulation, frais, test de quelques centimes, inconnu)
 * avec un niveau de confiance. Rien d'autre : ni solde, ni IBAN, ni mouvement sans rapport avec une plateforme.
 *
 * Chaque transmission est inscrite dans un journal à numéros croissants : un mouvement n'est annoncé qu'une fois comme
 * « nouveau » ; un changement de classification produit une « correction » qui cite l'événement remplacé ; un mouvement
 * supprimé ou sorti du périmètre produit un « retrait ». L'historique n'est jamais réécrit.
 */
object Preuves {
    const val VERSION = 2
    const val PAGE = 500
    const val INDETERMINEE = "Indéterminée"

    @Serializable enum class Nature {
        @SerialName("vente") VENTE, @SerialName("remboursement") REMBOURSEMENT, @SerialName("annulation") ANNULATION,
        @SerialName("frais") FRAIS, @SerialName("test") TEST, @SerialName("inconnu") INCONNU,
    }

    @Serializable enum class Confiance { @SerialName("haute") HAUTE, @SerialName("moyenne") MOYENNE, @SerialName("basse") BASSE }

    @Serializable enum class Sens { @SerialName("entree") ENTREE, @SerialName("sortie") SORTIE }

    /**
     * Mouvement bancaire lié à une plateforme. [id] : identifiant stable de l'opération dans MoneyPilot (conservé par les
     * sauvegardes). [montant] en centimes, positif ; [sens] dit s'il entre ou sort. [plateforme] null quand elle est
     * ambiguë (voir [raison]).
     */
    @Serializable data class Mouvement(
        val id: Long, val date: String, val montant: Long, val sens: Sens, val plateforme: String?,
        val nature: Nature, val confiance: Confiance, val raison: String? = null, val libelle: String,
    ) {
        /** Ce qui compte pour Étal : un libellé mieux nettoyé ou une raison reformulée ne valent pas correction. */
        fun memeClassement(o: Mouvement) =
            date == o.date && montant == o.montant && sens == o.sens && plateforme == o.plateforme && nature == o.nature && confiance == o.confiance
    }

    object Type { const val NOUVEAU = "nouveau"; const val CORRECTION = "correction"; const val RETRAIT = "retrait" }

    /** Événement du journal. [remplace] : numéro de l'événement précédent du même mouvement (correction, retrait). */
    @Serializable data class Evenement(
        val seq: Long, val type: String, val id: Long, val remplace: Long? = null, val mouvement: Mouvement? = null, val raison: String? = null,
    )

    /** Totaux de contrôle d'un mois et d'une plateforme, sur ce qui a été transmis et n'est pas retiré. */
    @Serializable data class Total(
        val plateforme: String, val mois: String, val recu: Long, val ventes: Int, val mouvements: Int, val dernierId: Long, val dernierSeq: Long,
    )

    /**
     * [journal] : identifiant du journal (date de son premier événement, en millisecondes ; vide tant qu'il est vide).
     * S'il change (base effacée, réinstallation, nouveau téléphone), les numéros ont recommencé : Étal relit depuis
     * apres=0 et refait son rapprochement. [reprise] : vrai si [apres] dépasse le dernier numéro, même signification.
     */
    @Serializable data class Document(
        val version: Int = VERSION, val app: String = "MoneyPilot", val genere: String, val journal: String = "",
        val apres: Long, val dernierSeq: Long, val reprise: Boolean = false,
        val suite: Boolean, val evenements: List<Evenement>, val totaux: List<Total>,
    )

    // ---------- Classification ----------

    private fun has(f: String, vararg words: String) = words.any { " $it" in f }

    /** Plateformes citées dans un libellé ; Mangopay seul compte pour Vinted, avec une confiance moindre. */
    fun platformsIn(label: String): Set<String> {
        val f = " ${Text.fold(label)} "
        return buildSet {
            if (has(f, "VINTED", "MANGOPAY")) add("Vinted")
            if (has(f, "EBAY")) add("eBay")
            if (has(f, "DEPOP")) add("Depop")
            if (has(f, "OPLA")) add("Opla")
            if (has(f, "LEBONCOIN", "ADEVINTA")) add("Leboncoin")
            if (has(f, "ETSY")) add("Etsy")
        }
    }

    private val LONG_NUMBER = Regex("\\d{5,}")

    /** Libellé lisible, sans numéro long (référence, compte) : rien de plus que le nom du payeur. */
    fun cleanLabel(label: String) = Text.prettyLabel(label).replace(LONG_NUMBER, "…").trim()

    /**
     * Classe une opération, ou null si elle n'a rien à voir avec une plateforme de vente (transfert interne, opération
     * supprimée, aucune plateforme citée et pas classée « Ventes »).
     */
    fun classify(t: TransactionEntity, salesCategories: Set<Long>): Mouvement? {
        if (t.deletedAt != null || t.kind == TxKind.TRANSFER || t.transferGroupId != null || t.amountCents == 0L) return null
        val platforms = platformsIn(t.label)
        val sales = t.categoryId != null && t.categoryId in salesCategories && t.amountCents > 0
        if (platforms.isEmpty() && !sales) return null
        val f = " ${Text.fold(t.label)} "
        val sens = if (t.amountCents > 0) Sens.ENTREE else Sens.SORTIE
        val amount = kotlin.math.abs(t.amountCents)
        val reasons = mutableListOf<String>()
        val platform = when {
            platforms.size > 1 -> { reasons += "plusieurs plateformes citées (${platforms.sorted().joinToString(", ")})"; null }
            platforms.size == 1 -> platforms.first()
            else -> { reasons += "classé en Ventes, aucune plateforme dans le libellé"; null }
        }
        val onlyMangopay = platform == "Vinted" && !has(f, "VINTED")
        if (onlyMangopay) reasons += "Mangopay sert aussi d'autres plateformes"
        var conf: Confiance
        val nature = when {
            has(f, "ANNUL", "CANCEL", "REVERSAL", "REJET", "RETOUR VIR") -> { conf = Confiance.HAUTE; Nature.ANNULATION }
            has(f, "REMBOURS", "REFUND", "REMB") -> { conf = Confiance.HAUTE; Nature.REMBOURSEMENT }
            has(f, "FRAIS", "FEE", "COMMISSION", "BOOST", "MISE EN AVANT", "VITRINE") -> { conf = Confiance.HAUTE; Nature.FRAIS }
            sens == Sens.ENTREE && amount < 100 -> {
                conf = if (amount <= 10 || has(f, "VERIF", "TEST")) Confiance.HAUTE else Confiance.MOYENNE
                if (conf == Confiance.MOYENNE) reasons += "moins de 1 €, sans mention de vérification"
                Nature.TEST
            }
            sens == Sens.ENTREE -> { conf = Confiance.HAUTE; Nature.VENTE }
            else -> { conf = Confiance.BASSE; reasons += "paiement à la plateforme : achat ou frais, indéterminé"; Nature.INCONNU }
        }
        if (platform == null) conf = Confiance.BASSE
        else if (onlyMangopay && conf == Confiance.HAUTE) conf = Confiance.MOYENNE
        return Mouvement(
            id = t.id, date = LocalDate.ofEpochDay(t.dateEpochDay).toString(), montant = amount, sens = sens, plateforme = platform,
            nature = nature, confiance = conf, raison = reasons.takeIf { it.isNotEmpty() }?.joinToString(" ; "), libelle = cleanLabel(t.label),
        )
    }

    fun salesCategories(cats: List<CategoryEntity>) = cats.filter { Text.fold(it.name) == "VENTES" }.map { it.id }.toSet()

    /** Mouvements à transmettre aujourd'hui, à partir de [depuis]. */
    fun current(txs: List<TransactionEntity>, cats: List<CategoryEntity>, depuis: LocalDate): List<Mouvement> {
        val sales = salesCategories(cats)
        val from = depuis.toEpochDay()
        return txs.filter { it.dateEpochDay >= from }.mapNotNull { classify(it, sales) }.sortedWith(compareBy({ it.date }, { it.id }))
    }

    // ---------- Journal ----------

    /** Événement à inscrire au journal (le numéro est attribué à l'écriture). */
    data class AInscrire(val type: String, val id: Long, val remplace: Long?, val mouvement: Mouvement?, val raison: String?)

    /**
     * Compare l'état actuel au dernier événement de chaque mouvement ([derniers]) et renvoie ce qu'il faut inscrire :
     * jamais deux « nouveau » pour un même mouvement, une correction explicite quand le classement change, un retrait
     * quand un mouvement transmis disparaît (supprimé, sorti du périmètre). Un mouvement plus ancien que [depuis] sort
     * simplement de la fenêtre : rien n'est inscrit.
     */
    fun plan(current: List<Mouvement>, derniers: List<Evenement>, depuis: LocalDate): List<AInscrire> {
        val last = derniers.associateBy { it.id }
        val out = mutableListOf<AInscrire>()
        current.forEach { m ->
            val p = last[m.id]
            when {
                p == null -> out += AInscrire(Type.NOUVEAU, m.id, null, m, null)
                p.type == Type.RETRAIT -> out += AInscrire(Type.CORRECTION, m.id, p.seq, m, "mouvement de nouveau présent")
                p.mouvement == null || !p.mouvement.memeClassement(m) -> out += AInscrire(Type.CORRECTION, m.id, p.seq, m, "classement modifié")
            }
        }
        val present = current.map { it.id }.toSet()
        val from = depuis.toString()
        derniers.filter { it.type != Type.RETRAIT && it.id !in present && (it.mouvement?.date ?: from) >= from }
            .forEach { out += AInscrire(Type.RETRAIT, it.id, it.seq, null, "mouvement supprimé ou sans rapport avec une plateforme") }
        return out
    }

    /** Totaux par plateforme et par mois, sur le dernier état transmis de chaque mouvement non retiré. */
    fun totaux(derniers: List<Evenement>): List<Total> =
        derniers.filter { it.type != Type.RETRAIT && it.mouvement != null }
            .groupBy { e -> val m = e.mouvement!!; (m.plateforme ?: INDETERMINEE) to m.date.take(7) }
            .map { (k, l) ->
                val ventes = l.mapNotNull { it.mouvement }.filter { it.nature == Nature.VENTE && it.sens == Sens.ENTREE }
                val last = l.maxBy { it.seq }
                Total(k.first, k.second, ventes.sumOf { it.montant }, ventes.size, l.size, last.id, last.seq)
            }
            .sortedWith(compareBy({ it.mois }, { it.plateforme }))
}
