package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Coffre
import app.moneypilot.domain.Echeancier
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.Tableau
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Paiements et relevés lus dans Coffre : lecture stricte, et une même dépense comptée une seule fois. Exemples inventés. */
class CoffreTest {
    private val energie = CategoryEntity(1, "Énergie", CategoryKind.EXPENSE)
    private val courses = CategoryEntity(2, "Alimentation", CategoryKind.EXPENSE)
    private val cats = listOf(energie, courses)
    private val compte = WalletEntity(1, "Compte", WalletType.COURANT, 2_000_00)
    private val commun = WalletEntity(2, "Commun", WalletType.COURANT, 500_00)
    private val wallets = listOf(compte, commun)
    private val cycle = PayCycle.Config(PayCycle.Mode.FIXED, 5)
    private val today = d("2026-12-20")
    private var id = 1L

    private fun d(s: String) = LocalDate.parse(s)
    private fun tx(date: String, cents: Long, label: String, wallet: Long = 1, cat: CategoryEntity = energie) =
        TransactionEntity(id++, wallet, cents, if (cents < 0) TxKind.EXPENSE else TxKind.INCOME, cat.id, label, dateEpochDay = d(date).toEpochDay())
    private fun p(cle: String, libelle: String, jour: String, cents: Long?) = CoffrePaymentEntity(cle, libelle, d(jour).toEpochDay(), cents)
    private fun calendrier(coffre: List<CoffrePaymentEntity>, txs: List<TransactionEntity> = emptyList(), exclus: Set<String> = emptySet()) =
        Echeancier.calendrier(wallets, txs, emptyList(), today, cats, exclus, coffre)
    private fun tableau(coffre: List<CoffrePaymentEntity>, txs: List<TransactionEntity> = emptyList(), exclus: Set<String> = emptySet()) =
        Tableau.calculer(wallets, txs, emptyList(), cats, cycle, today, exclus = exclus, coffre = coffre)
    /** Électricité prélevée le 3 de chaque mois sur le compte commun. */
    private val electricite = (7..12).map { tx(LocalDate.of(2026, it, 3).toString(), -84_00, "PRLV SEPA ELECTRICITE EXEMPLE", wallet = 2) }

    // ---------- Lecture ----------

    @Test fun paiementsDuContrat() {
        val l = Coffre.paiements("""{"version":1,"genere":"2026-12-23T07:00:00Z","paiements":[
            {"cle":"coffre-31","jour":"2027-01-03","libelle":"Facture d'électricité","montantCentimes":8420,"devise":"EUR"},
            {"cle":"coffre-32","jour":"2027-01-10","libelle":"Cantine"},
            {"cle":"coffre-33","jour":"2027-01-12","libelle":"Livre commandé","montantCentimes":1900,"devise":"GBP"},
            {"cle":"coffre-34","jour":"2027-01-14","libelle":"  ","montantCentimes":-500,"devise":"EUR","nouveau":true},
            {"cle":"","jour":"2027-01-15","libelle":"Sans clé"},{"cle":"coffre-35","jour":"15/01/2027","libelle":"Date illisible"},
            {"cle":"coffre-31","jour":"2027-02-03","libelle":"Clé déjà vue"}]}""")!!
        assertEquals(listOf("coffre-31", "coffre-32", "coffre-33", "coffre-34"), l.map { it.cle })
        assertEquals(CoffrePaymentEntity("coffre-31", "Facture d'électricité", d("2027-01-03").toEpochDay(), 84_20), l[0])
        assertNull("montant absent : inconnu, pas zéro", l[1].amountCents)
        assertNull("autre monnaie : jamais additionnée à des euros", l[2].amountCents)
        assertNull("montant impossible", l[3].amountCents)
        assertEquals("Paiement", l[3].label)
        assertEquals("liste vide : tout est payé", emptyList<CoffrePaymentEntity>(), Coffre.paiements("""{"version":1,"paiements":[]}"""))
    }

    @Test fun documentIllisibleOuAutreVersion() {
        listOf("", "pas du json", "[]", "{}", """{"version":2,"paiements":[]}""").forEach {
            assertNull(it, Coffre.paiements(it))
            assertNull(it, Coffre.releves(it))
        }
    }

    @Test fun relevesRangesDansCoffre() {
        val a = "a".repeat(64); val b = "b".repeat(64); val c = "c".repeat(64)
        fun doc(sha: String, uri: String, plus: String, genre: String = "releve") = """{"genre":"$genre","mime":"application/pdf","taille":90112,"sha256":"$sha","uri":"$uri"$plus}"""
        val l = Coffre.releves("""{"version":1,"documents":[
            ${doc(a, "content://fr.coffre.app.echange/document/40", ""","debut":"2026-09-01","fin":"2026-09-30","emetteur":"Revolut"""")},
            ${doc(b.uppercase(), "content://fr.coffre.app.echange/document/41", ""","debut":"2025-12-15","fin":"2026-10-14"""")},
            ${doc(c, "content://fr.coffre.app.echange/document/42", "")},
            ${doc(a, "content://fr.coffre.app.echange/document/43", "")},
            ${doc("d".repeat(64), "content://autre.application/document/1", "")}, ${doc("e".repeat(64), "content://fr.coffre.app.echange/document/../1", "")},
            ${doc("court", "content://fr.coffre.app.echange/document/44", "")}, ${doc("f".repeat(64), "content://fr.coffre.app.echange/document/45", "", "bulletin")}]}""")!!
        assertEquals("le plus récent d'abord, sans date à la fin ; ni adresse d'une autre application, ni empreinte fausse, ni autre genre",
            listOf(b, a, c), l.map { it.sha256 })
        assertEquals("Relevé de compte, du 15 déc. 2025 au 14 oct. 2026", Coffre.titre(l[0]))
        assertEquals("Revolut, septembre 2026", Coffre.titre(l[1]))
        assertEquals("Relevé de compte", Coffre.titre(l[2]))
    }

    // ---------- Calendrier ----------

    @Test fun paiementPrevuSansToucherAuSolde() {
        val facture = p("coffre-31", "Cantine", "2027-01-03", 84_20)
        val l = calendrier(listOf(facture)).single()
        assertEquals(Echeancier.Source.COFFRE, l.source)
        assertEquals("coffre:coffre-31", l.key)
        assertEquals("aucun compte deviné", 0L, l.walletId)
        val sans = tableau(emptyList()); val avec = tableau(listOf(facture))
        assertEquals("solde inchangé", sans.disponibleCents, avec.disponibleCents)
        assertEquals("compté dans ce qu'il reste", sans.situation.resteCents - 84_20, avec.situation.resteCents)
        assertEquals(84_20L, avec.coffreCents)
        assertEquals(listOf("84,20 € à payer notés dans Coffre"), avec.dejaRetire().map { it.replace('\u00a0', ' ').replace('\u202f', ' ') })
        assertTrue("au-delà de 31 jours : pas dans le calendrier", calendrier(listOf(p("coffre-40", "Taxe", "2027-02-15", 300_00))).isEmpty())
    }

    @Test fun montantInconnuMontreJamaisCompte() {
        val t = tableau(listOf(p("coffre-32", "Cantine", "2026-12-28", null)))
        assertEquals(tableau(emptyList()).situation.resteCents, t.situation.resteCents)
        assertTrue(t.echeances.isEmpty())
        val l = t.coffreNonComptes.single()
        assertEquals(Echeancier.Ecart.MONTANT_INCONNU, l.ecart)
        assertEquals(0L, l.amountCents)
        assertTrue("jamais rangé parmi les rentrées", l.sortie)
    }

    @Test fun prelevementHabituelEtPaiementDeCoffreUneSeuleFois() {
        assertEquals("prélèvement repéré seul", listOf(Echeancier.Source.REPEREE), calendrier(emptyList(), electricite).map { it.source })
        // La facture exacte est dans Coffre : elle remplace l'estimation et garde le compte prélevé.
        val l = calendrier(listOf(p("coffre-31", "Facture d'électricité", "2027-01-05", 91_30)), electricite).single()
        assertEquals(Echeancier.Source.COFFRE, l.source)
        assertEquals(91_30L, l.amountCents)
        assertEquals("compte du prélèvement habituel", 2L, l.walletId)
        assertTrue(l.remplace)
        assertEquals("rien en commun : les deux restent", 2, calendrier(listOf(p("coffre-50", "Cantine", "2027-01-05", 45_60)), electricite).size)
        // Compte presque vide : l'alerte porte sur la facture exacte.
        val m = Echeancier.manques(listOf(compte, commun.copy(initialBalanceCents = electricite.sumOf { -it.amountCents } + 20_00)), electricite, emptyList(), d("2027-01-02"),
            cats = cats, coffre = listOf(p("coffre-31", "Facture d'électricité", "2027-01-03", 91_30))).single()
        assertEquals(71_30L, m.manqueCents)
    }

    @Test fun dejaPasseEnBanqueResteACocher() {
        val txs = listOf(tx("2026-12-18", -84_20, "CB ELECTRICITE EXEMPLE"))
        val t = tableau(listOf(p("coffre-31", "Facture d'électricité", "2026-12-20", 84_20)), txs)
        val l = t.coffreNonComptes.single()
        assertEquals(Echeancier.Ecart.DEJA_PASSE, l.ecart)
        assertEquals("jour du paiement en banque", d("2026-12-18"), l.repere)
        assertEquals("déjà sorti du compte : pas retiré une deuxième fois", tableau(emptyList(), txs).situation.resteCents, t.situation.resteCents)
        // Montant rond : un achat ailleurs au même prix n'est pas une preuve, il faut le même nom.
        val rond = p("coffre-60", "Cantine", "2026-12-20", 50_00)
        assertNull(calendrier(listOf(rond), listOf(tx("2026-12-18", -50_00, "HYPER EXEMPLE", cat = courses))).single().ecart)
        assertEquals(Echeancier.Ecart.DEJA_PASSE, calendrier(listOf(rond), listOf(tx("2026-12-18", -50_00, "CANTINE EXEMPLE"))).single().ecart)
        assertNull("trop ancien pour être ce paiement", calendrier(listOf(p("coffre-61", "Facture", "2027-01-10", 84_20)), txs).single().ecart)
    }

    @Test fun retardCompteUnMoisPuisSeulementMontre() {
        val recent = calendrier(listOf(p("coffre-70", "Cantine", "2026-12-10", 45_60))).single()
        assertTrue(recent.enRetard)
        assertNull(recent.ecart)
        assertEquals("à payer dès aujourd'hui", today, recent.date)
        assertEquals("sa date d'origine reste affichée", d("2026-12-10"), recent.repere)
        assertEquals(Echeancier.Ecart.TROP_ANCIEN, calendrier(listOf(p("coffre-71", "Cantine", "2026-11-10", 45_60))).single().ecart)
    }

    @Test fun ecarterPuisRecompter() {
        val c = p("coffre-31", "Cantine", "2027-01-03", 84_20)
        val exclus = setOf(Echeancier.exclusionDe(calendrier(listOf(c)).single()))
        assertTrue(calendrier(listOf(c), exclus = exclus).isEmpty())
        assertEquals(tableau(emptyList()).situation.resteCents, tableau(listOf(c), exclus = exclus).situation.resteCents)
        assertEquals("encore visible, pour revenir en arrière", listOf("Cantine"), Echeancier.ecartes(wallets, emptyList(), emptyList(), today, cats, exclus, listOf(c)).map { it.label })
        val repere = Echeancier.exclusionDe(calendrier(emptyList(), electricite).single())
        assertEquals("un prélèvement repéré aussi", 1, Echeancier.ecartes(wallets, electricite, emptyList(), today, cats, exclus + repere, emptyList()).size)
        assertTrue(Echeancier.ecartes(wallets, electricite, emptyList(), today, cats, emptySet(), listOf(c)).isEmpty())
    }

    /** Les paiements lointains de Coffre se préparent, sauf ceux que le prélèvement mensuel couvre déjà. */
    @Test fun paiementsLointainsAPreparer() {
        val taxe = p("coffre-80", "Taxe foncière", "2027-10-15", 640_00)
        val elec = p("coffre-81", "Facture d'électricité", "2027-03-04", 86_00)
        val inconnu = p("coffre-82", "Voyage scolaire", "2027-04-01", null)
        val t = tableau(listOf(taxe, elec, inconnu), electricite)
        assertEquals(listOf("Taxe foncière"), t.prevoir.sommes.map { it.nom })
    }
}
