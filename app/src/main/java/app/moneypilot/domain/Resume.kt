package app.moneypilot.domain

import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.WalletEntity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Ligne « résumé » de MoneyPilot pour Centre, Étal et le widget compact 4 × 1 (Coffre#28).
 * Contrat commun version 1 (docs/echange-etal.md) : `principal`, `statut`, `ton`, et deux champs facultatifs, `donneesDu`
 * et `details` (Centre seulement).
 *
 * Règle d'honnêteté : aucun chiffre inventé. Sans calcul possible (base fermée, aucun compte, échange coupé,
 * montants masqués), la ligne le dit en gris, sans montant. Les montants sont arrondis à l'euro inférieur (prudent).
 * Une information inconnue est omise. La ligne et ses détails se lisent sans le verrouillage de MoneyPilot : aucun nom de
 * compte, de banque ou de marchand, aucun solde.
 */
object Resume {
    const val AUTHORITY = "app.moneypilot.resume"
    const val VERSION = 1
    /** Longueur maximale du titre (`principal`), pour qu'il tienne sur une ligne chez les lecteurs. */
    const val TITRE_MAX = 36
    const val DETAILS_MAX = 10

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

    data class Detail(val libelle: String, val valeur: String, val ton: Ton = Ton.NORMAL)

    data class Ligne(
        val principal: String, val statut: String, val ton: Ton,
        /** Date des données : voir [donneesDu]. Null : inconnue, champ omis. */
        val donneesDu: OffsetDateTime? = null,
        /** Pour Centre seulement. */
        val details: List<Detail> = emptyList(),
    )

    private const val NBSP = '\u00A0'
    private const val NNBSP = '\u202F'

    /** Euros entiers arrondis vers le bas (jamais un euro de plus que ce qui est sûr), milliers séparés. */
    fun euros(cents: Long): String {
        val e = Math.floorDiv(cents, 100L)
        val neg = e < 0
        val g = kotlin.math.abs(e).toString().reversed().chunked(3).joinToString(NNBSP.toString()).reversed()
        return (if (neg) "−" else "") + g + NBSP + "€"
    }

    fun indisponible(etat: Etat) = Ligne(etat.principal, "", Ton.GRIS)

    private fun numerique(d: LocalDate) = "${d.dayOfMonth}/${"%02d".format(d.monthValue)}"

    /** Première écriture qui tient dans [TITRE_MAX] ; la dernière est la plus courte possible. */
    private fun titre(vararg ecritures: String) = ecritures.firstOrNull { it.length <= TITRE_MAX } ?: ecritures.last()

    /**
     * Ligne calculée à partir du montant sûr (le même que l'accueil et le grand widget). Le titre dit jusqu'à quand :
     * dernier jour compté, soit la veille de la paie attendue (la fin du mois en mois civil). Le statut dit si ça tient au
     * rythme habituel du foyer, qui donne aussi le ton. Ni l'un ni l'autre ne porte l'heure de calcul : la fraîcheur des
     * données est dans `donneesDu`.
     */
    fun ligne(safe: SafeToSpend.Result, today: LocalDate, rythme: Rythme.Situation? = null): Ligne {
        val fin = today.plusDays((safe.daysLeft - 1).toLong())
        val jour = PayCycle.short(fin)
        val total = euros(safe.totalCents)
        val rupture = rythme?.takeIf { it.aSignaler }?.rupture
        val statut = when {
            rythme?.verdict == null -> ""
            rupture != null -> "à sec le ${numerique(rupture)} au rythme habituel"
            rythme.verdict == Rythme.Verdict.TIENT -> "tient au rythme habituel"
            else -> "tout juste au rythme habituel"
        }
        val ton = when {
            rupture == null -> Ton.NORMAL
            rythme.verdict == Rythme.Verdict.SERRE -> Ton.ORANGE
            else -> Ton.ROUGE
        }
        return when (safe.mode) {
            SafeToSpend.Mode.PER_DAY -> {
                val parJour = "${euros(safe.shownCents)}/j"
                Ligne(titre("$parJour sûr · $total jusqu'au $jour", "$parJour sûr · $total jusqu'au ${numerique(fin)}",
                    "$parJour · $total jusqu'au ${numerique(fin)}", "$parJour · $total au ${numerique(fin)}"), statut, ton)
            }
            SafeToSpend.Mode.UNTIL_PAY -> if (safe.next?.late == true) Ligne("$total à tenir · paie en retard", "attendue ${PayCycle.payWindow(safe.next)}", Ton.ORANGE)
                else Ligne(titre("$total à tenir jusqu'au $jour", "$total à tenir jusqu'au ${numerique(fin)}"), statut, ton)
            SafeToSpend.Mode.RESERVE -> Ligne(titre("0${NBSP}€/j sûr · réserve ${euros(safe.cashCents)}"), "revenus du mois dépensés", Ton.ORANGE)
            SafeToSpend.Mode.NOTHING -> Ligne("0${NBSP}€/j sûr jusqu'au $jour", "prélèvements au-dessus des comptes", Ton.ROUGE)
        }
    }

    // ---------- Fraîcheur et détails ----------

    /** Dernière synchronisation réussie de chaque compte compté dans la ligne (le plus récent accès s'il y en a deux), null si jamais. */
    private fun synchros(wallets: List<WalletEntity>, links: List<BankLinkEntity>): List<Pair<WalletEntity, BankLinkEntity>> =
        wallets.filter { !it.archived && it.type.countsAsAvailable }.mapNotNull { w ->
            links.filter { it.walletId == w.id }.maxByOrNull { it.lastSyncMillis ?: 0L }?.let { w to it }
        }

    /**
     * `donneesDu` : la plus ancienne des dernières synchronisations bancaires réussies. Null (champ omis) si aucun compte
     * n'est relié ou si l'un d'eux n'a encore jamais été lu. Jamais l'heure de la réponse.
     */
    fun donneesDu(wallets: List<WalletEntity>, links: List<BankLinkEntity>, zone: ZoneId): OffsetDateTime? {
        val l = synchros(wallets, links).map { it.second.lastSyncMillis }
        if (l.isEmpty() || l.any { it == null }) return null
        return Instant.ofEpochMilli(l.filterNotNull().min()).atZone(zone).toOffsetDateTime()
    }

    private val JOUR_MOIS = DateTimeFormatter.ofPattern("d MMMM", Locale.FRENCH)
    private fun jourMois(d: LocalDate) = if (d.dayOfMonth == 1) "1er " + d.format(DateTimeFormatter.ofPattern("MMMM", Locale.FRENCH)) else d.format(JOUR_MOIS)

    private fun paieAttendue(n: PayCycle.NextPay) = when {
        n.earliest == n.latest -> jourMois(n.date)
        n.earliest.month == n.latest.month -> "entre le ${jourMois(n.earliest).substringBefore(' ')} et le ${jourMois(n.latest)}"
        else -> "entre le ${jourMois(n.earliest)} et le ${jourMois(n.latest)}"
    }

    /** Détails pour Centre : dates, total des prélèvements déduits et fraîcheur de chaque compte. Rien de plus sensible que la ligne. */
    fun details(t: Tableau.Resultat, wallets: List<WalletEntity>, links: List<BankLinkEntity>, now: Instant, zone: ZoneId): List<Detail> = buildList {
        val s = t.situation
        add(Detail("Échéance", jourMois(s.fin)))
        val prelevements = t.echeances.filter { it.sortie && it.source != Echeancier.Source.COFFRE }
        // Arrondi à l'euro supérieur : le total déduit n'est jamais minoré.
        add(Detail("Prélèvements déduits", if (prelevements.isEmpty()) "aucun" else euros(prelevements.sumOf { it.amountCents } + 99)))
        prelevements.minByOrNull { it.date }?.let { add(Detail("Prochain prélèvement", jourMois(it.date))) }
        // Paiements de Coffre et dépenses prévues : un total, ni nom ni date.
        (t.coffreCents + t.prevoir.avantCents).takeIf { it > 0 }?.let { add(Detail("Autres dépenses déduites", euros(it + 99))) }
        t.safe.next?.let { n -> add(Detail("Salaire attendu", paieAttendue(n) + if (n.late) ", en retard" else "", if (n.late) Ton.ORANGE else Ton.NORMAL)) }
        val garde = t.epargnePrevueCents > 0 || s.tresorerieCents > s.resteCents
        add(Detail("Marge de sécurité", if (garde) "argent gardé à part, non compté" else "aucune, tout est compté"))
        s.rupture?.takeIf { s.aSignaler }?.let {
            add(Detail("Au rythme habituel", "à sec le ${jourMois(it)}", if (s.verdict == Rythme.Verdict.SERRE) Ton.ORANGE else Ton.ROUGE))
        }
        val commun = JointShare.jointWallet(wallets, links)?.id
        val comptes = synchros(wallets, links).filter { it.second.lastSyncMillis != null }
        fun nom(w: WalletEntity) = if (w.id == commun) "Compte commun" else "Compte courant"
        comptes.forEachIndexed { i, (w, l) ->
            // Jamais le nom du compte ni de la banque ; un numéro seulement s'il faut les distinguer.
            val memes = comptes.filter { nom(it.first) == nom(w) }
            val numero = if (memes.size > 1) " ${comptes.take(i + 1).count { nom(it.first) == nom(w) }}" else ""
            val le = Instant.ofEpochMilli(l.lastSyncMillis!!).atZone(zone)
            val expire = l.validUntilMillis < now.toEpochMilli()
            add(Detail("${nom(w)}$numero synchronisé", "${jourMois(le.toLocalDate())} à %02dh%02d".format(le.hour, le.minute) + if (expire) ", accès expiré" else "",
                when { expire -> Ton.ROUGE; now.toEpochMilli() - l.lastSyncMillis > 24 * 3_600_000L -> Ton.ORANGE; else -> Ton.NORMAL }))
        }
    }.take(DETAILS_MAX)

    // ---------- Contrat ----------

    /** Ce qui compte pour prévenir Centre : le titre, le ton et la date des données. Un statut reformulé ne suffit pas. */
    fun cle(l: Ligne): String = "${l.principal}|${l.ton.json}|${l.donneesDu?.let(::iso) ?: ""}"

    private fun iso(d: OffsetDateTime): String = d.withNano(0).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    /** Document JSON du contrat version 1 (une ligne, colonne `json`). [genere] : heure de la réponse. */
    fun json(l: Ligne, genere: OffsetDateTime, avecDetails: Boolean = false): String = buildJsonObject {
        put("version", JsonPrimitive(VERSION))
        put("genere", JsonPrimitive(iso(genere)))
        put("principal", JsonPrimitive(l.principal))
        put("statut", JsonPrimitive(l.statut))
        put("ton", JsonPrimitive(l.ton.json))
        l.donneesDu?.let { put("donneesDu", JsonPrimitive(iso(it))) }
        if (avecDetails && l.details.isNotEmpty()) put("details", JsonArray(l.details.take(DETAILS_MAX).map { d ->
            buildJsonObject { put("libelle", JsonPrimitive(d.libelle)); put("valeur", JsonPrimitive(d.valeur)); put("ton", JsonPrimitive(d.ton.json)) }
        }))
    }.toString()
}
