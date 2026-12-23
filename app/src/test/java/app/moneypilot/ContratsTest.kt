package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Contrats
import app.moneypilot.domain.Echeancier
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.Possibles
import app.moneypilot.domain.Tableau
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Contrats du foyer : prélèvements comptés d'avance, et prélèvements seulement possibles. Exemples inventés. */
class ContratsTest {
    private val assurances = CategoryEntity(1, "Assurances", CategoryKind.EXPENSE)
    private val telecom = CategoryEntity(2, "Télécom et abonnements", CategoryKind.EXPENSE)
    private val logement = CategoryEntity(3, "Logement", CategoryKind.EXPENSE)
    private val courses = CategoryEntity(4, "Alimentation", CategoryKind.EXPENSE)
    private val remboursements = CategoryEntity(5, "Remboursements", CategoryKind.INCOME)
    private val cats = listOf(assurances, telecom, logement, courses, remboursements)
    private val a = WalletEntity(1, "Compte A", WalletType.COURANT, 1_000_00)
    private val b = WalletEntity(2, "Compte B", WalletType.COURANT, 1_000_00)
    private val comptes = listOf(a, b)
    private val today = LocalDate.parse("2026-12-03")
    private var id = 1L

    private fun tx(date: String, cents: Long, label: String, cat: CategoryEntity, wallet: Long = 1) = TransactionEntity(id++, wallet, cents,
        if (cents < 0) TxKind.EXPENSE else TxKind.INCOME, cat.id, label, dateEpochDay = LocalDate.parse(date).toEpochDay())
    private fun mensuel(label: String, cents: Long, jour: Int, mois: Iterable<Int>, cat: CategoryEntity, wallet: Long = 1) =
        mois.map { tx(LocalDate.of(2026, it, jour).toString(), cents, label, cat, wallet) }
    private fun calendrier(txs: List<TransactionEntity>, jour: LocalDate = today, rules: List<RecurringRuleEntity> = emptyList(), exclus: Set<String> = emptySet()) =
        Echeancier.calendrier(comptes, txs, rules, jour, cats, exclus)
    private fun List<Echeancier.Ligne>.resume() = map { "${it.date} ${it.amountCents / 100} c${it.walletId}" }
    private fun possibles(txs: List<TransactionEntity>, jour: LocalDate = today, fin: String = "2027-01-01", exclus: Set<String> = emptySet()) =
        LocalDate.parse(fin).let { f -> Possibles.detecter(comptes, txs, cats, jour, f, calendrier(txs, jour, exclus = exclus).filter { !it.date.isAfter(f) }, exclus) }

    // ---------- Prélèvements comptés ----------

    @Test fun deuxContratsChezLeMemeAssureurLeMemeJour() {
        val txs = mensuel("ASSUREUR AUTO--EX111 RQ2026001 Assureur", -60_00, 5, 8..11, assurances) + mensuel("ASSUREUR AUTO--EX222 RQ2026002 Assureur", -38_00, 5, 8..11, assurances)
        assertEquals(listOf("2026-12-05 60 c1", "2026-12-05 38 c1"), calendrier(txs).resume())
        // Chacun son manque : les alertes gardent des clés distinctes.
        val alertes = Alerts.list(listOf(a.copy(initialBalanceCents = 4 * 98_00 + 10_00)), cats, txs, emptyList(), emptyList(), emptyList(), today, 0L).filter { it.kind == Alerts.Kind.FUNDS && it.key.startsWith("manque") }
        assertEquals(2, alertes.map { it.key }.distinct().size)
    }

    @Test fun libelleInverseParLaBanque() {
        val txs = mensuel("AUTO--EX111 RQ2026001 Assureur", -60_00, 5, 7..9, assurances) + mensuel("ASSUREUR AUTO--EX111 RQ2026001 Assureur", -60_00, 5, 10..11, assurances)
        assertEquals(listOf("2026-12-05 60 c1"), calendrier(txs).resume())
    }

    @Test fun loyerPasseSurLAutreCompte() {
        val txs = mensuel("Bailleur Exemple Loyer", -300_00, 8, 6..9, logement, wallet = 2) + mensuel("Bailleur Exemple Loyer", -300_00, 8, 10..11, logement, wallet = 1)
        assertEquals("compté une fois, sur le compte qui le paie désormais", listOf("2026-12-08 300 c1"), calendrier(txs).resume())
    }

    @Test fun passageEnAvanceVautPourLeMoisSuivant() {
        val txs = mensuel("TELECOM EXEMPLE PRLV ABC Mobile", -17_00, 6, 7..11, telecom) + tx("2026-11-30", -17_00, "TELECOM EXEMPLE PRLV ABC Mobile", telecom)
        assertTrue("décembre est déjà réglé", calendrier(txs).none { it.date.monthValue == 12 })
        val p = possibles(txs).single()
        assertEquals("mais le suivant peut avancer aussi", Possibles.Motif.HABITUEL, p.motif)
        assertEquals("attendu vers le 30 déc.", Possibles.raison(p, today))
        assertEquals("attendu depuis le 30 déc.", Possibles.raison(p, LocalDate.parse("2026-12-31")))
        assertEquals("Telecom Exemple ABC", Possibles.nom(p))
    }

    @Test fun factureDoubleRegleLeMoisManque() {
        val txs = mensuel("OPERATEUR EXEMPLE Fibre", -44_00, 8, 4..7, telecom) + tx("2026-09-06", -88_00, "OPERATEUR EXEMPLE Fibre", telecom)
        assertEquals("ni en retard, ni compté deux fois", listOf("2026-10-08 44 c1"), calendrier(txs, LocalDate.parse("2026-09-10")).resume())
    }

    @Test fun hausseDePrixSuivie() {
        val txs = mensuel("ASSUREUR AUTO--EX111", -54_00, 5, 6..8, assurances) + mensuel("ASSUREUR AUTO--EX111", -60_00, 5, 9..11, assurances)
        assertEquals(60_00L, calendrier(txs).single().amountCents)
    }

    @Test fun echeanceSaisieNeCouvreQueSonContrat() {
        val txs = mensuel("ASSUREUR AUTO--EX111 Assureur", -60_00, 5, 8..11, assurances) + mensuel("ASSUREUR AUTO--EX222 Assureur", -38_00, 5, 8..11, assurances)
        val regle = RecurringRuleEntity(7, "Assureur auto", TxKind.EXPENSE, 60_00, assurances.id, 1, 5, LocalDate.parse("2026-01-01").toEpochDay())
        val l = calendrier(txs, rules = listOf(regle))
        assertEquals(listOf("2026-12-05 60 c1", "2026-12-05 38 c1"), l.resume())
        assertEquals(listOf(Echeancier.Source.SAISIE, Echeancier.Source.REPEREE), l.map { it.source })
    }

    @Test fun achatsDUneCategorieDeContratsPasComptes() {
        val txs = (8..11).flatMap { m -> listOf(3, 11, 19, 27).map { tx(LocalDate.of(2026, m, it).toString(), -10_00, "BOUTIQUE EN LIGNE EXEMPLE", telecom) } }
        assertTrue("quatre achats par mois : pas un contrat", calendrier(txs).isEmpty())
        val arrete = mensuel("SALLE EXEMPLE Abonnement", -30_00, 5, 5..9, telecom)
        assertTrue("rien depuis deux mois : contrat arrêté", calendrier(arrete).isEmpty())
    }

    @Test fun virementEntreComptesDuFoyerJamaisCompte() {
        val txs = (7..11).flatMap { m ->
            listOf(1L to -900_00L, 2L to 900_00L).map { (w, c) -> tx(LocalDate.of(2026, m, 6).toString(), c, "Vers compte commun", courses, w).copy(kind = TxKind.TRANSFER, categoryId = null, transferGroupId = "g$m") }
        } + fibre
        val jourDePaie = LocalDate.parse("2026-12-05")
        val t = Tableau.calculer(comptes, txs, emptyList(), cats, PayCycle.Config(PayCycle.Mode.FIXED, 5), jourDePaie)
        assertEquals("l'argent reste au foyer", listOf(44_00L), t.echeances.map { it.amountCents })
        assertTrue("mais le calendrier du compte le garde, pour vérifier qu'il aura assez", calendrier(txs, jourDePaie).any { it.amountCents == 900_00L && it.walletId == 1L })
    }

    @Test fun nomsCourts() {
        assertEquals("Telecom Exemple ABC", Contrats.nom("TELECOM EXEMPLE PRLV ABC Mobile Fact N. FM00012345 Telecom Exemple"))
        assertEquals("Mobile Operateur", Contrats.nom("Votre abonnement mobile: 06XXXXX000 (facture: 1234567890) Operateur Sa-operateur"))
        assertEquals("Camille Exemple", Contrats.nom("Virement de Camille Exemple"))
        assertEquals("Streaming", Contrats.nom("Streaming.com streaming.com"))
        assertEquals("un libellé sans mot reste lisible", "12345", Contrats.nom("12345"))
    }

    @Test fun ignorerUnContrat() {
        val txs = mensuel("ASSUREUR AUTO--EX111", -60_00, 5, 8..11, assurances)
        assertTrue(calendrier(txs, exclus = setOf(Echeancier.cle(txs.last()))).isEmpty())
    }

    // ---------- Prélèvements revenus ----------

    private val fibre get() = mensuel("OPERATEUR EXEMPLE Fibre", -44_00, 20, 7..11, telecom)
    private val retour get() = tx("2026-11-25", 44_00, "Refund Operateur Exemple", remboursements)

    @Test fun prelevementRevenuSignale() {
        val p = possibles(fibre + retour).single()
        assertEquals(Possibles.Motif.REVENU, p.motif)
        assertEquals(44_00L, p.cents)
        assertEquals("revenu sur le compte le 25 nov., il peut être présenté de nouveau", Possibles.raison(p, today))
        val alerte = Alerts.list(comptes, cats, fibre + retour, emptyList(), emptyList(), emptyList(), today, 0L, possibles = listOf(p)).single { it.kind == Alerts.Kind.RETURNED }
        assertEquals("Prélèvement revenu : Operateur Exemple Fibre", alerte.title)
        assertEquals(Alerts.Level.WATCH, alerte.level)
        assertTrue("dix jours après, plus d'alerte", Alerts.list(comptes, cats, fibre + retour, emptyList(), emptyList(), emptyList(), LocalDate.parse("2026-12-06"), 0L, possibles = listOf(p)).none { it.kind == Alerts.Kind.RETURNED })
    }

    @Test fun prelevementRevenuPuisRegle() {
        fun revenus(plus: TransactionEntity, jour: String = "2026-12-03") = possibles(fibre + retour + plus, LocalDate.parse(jour)).filter { it.motif == Possibles.Motif.REVENU }
        assertTrue("repayé par carte deux jours après", revenus(tx("2026-11-27", -44_00, "Operateur Exemple", telecom)).isEmpty())
        assertTrue("rattrapé par une facture double", revenus(tx("2026-12-02", -88_00, "OPERATEUR EXEMPLE Fibre", telecom)).isEmpty())
        assertEquals("la facture du mois suivant ne règle pas celle qui est revenue", 1, revenus(tx("2026-12-20", -44_00, "OPERATEUR EXEMPLE Fibre", telecom), "2026-12-21").size)
        assertTrue("trop ancien", possibles(fibre + retour, LocalDate.parse("2027-01-05"), "2027-02-01").none { it.motif == Possibles.Motif.REVENU })
    }

    @Test fun unRemboursementDAchatNEstPasUnPrelevementRevenu() {
        val txs = listOf(tx("2026-11-20", -44_00, "MAGASIN EXEMPLE", courses), tx("2026-11-25", 44_00, "Refund from Magasin Exemple", remboursements))
        assertTrue(possibles(txs).isEmpty())
    }

    // ---------- Factures manquantes ----------

    /** Mobile à 56 € le 12 : juin jamais passé, double en juillet, puis plus rien depuis octobre. */
    private fun mobile(double: Boolean = true) = mensuel("OPERATEUR EXEMPLE Mobile", -56_00, 12, 1..5, telecom) +
        tx("2026-07-10", if (double) -112_00 else -56_00, "OPERATEUR EXEMPLE Mobile", telecom) + mensuel("OPERATEUR EXEMPLE Mobile", -56_00, 12, 8..10, telecom)
    private fun courses(jour: String) = tx(jour, -20_00, "MARCHE EXEMPLE", courses)

    @Test fun factureJamaisPasseeSignalee() {
        val p = possibles(mobile() + courses("2026-12-02")).single()
        assertEquals(Possibles.Motif.MANQUANT, p.motif)
        assertEquals("celle de novembre et celle de décembre, qui n'est pas comptée", 112_00L, p.cents)
        assertEquals("aucune facture vue depuis le 12 oct., la prochaine peut être double", Possibles.raison(p, today))
        val finie = possibles(mobile() + courses("2026-12-02"), fin = "2026-12-10").single()
        assertEquals("décembre tombe après la paie", 56_00L, finie.cents)
    }

    @Test fun factureManquanteSansPreuveNonSignalee() {
        assertTrue("jamais de facture double : contrat sans doute arrêté", possibles(mobile(double = false) + courses("2026-12-02")).isEmpty())
        assertTrue("banque pas relevée depuis : une absence ne prouve rien", possibles(mobile() + courses("2026-11-20")).isEmpty())
        assertTrue("trois mois sans rien : contrat arrêté", possibles(mobile() + courses("2027-01-28"), LocalDate.parse("2027-01-29"), "2027-02-04").isEmpty())
    }

    @Test fun ignorerNeToucheQueLeSignalement() {
        val txs = fibre + retour
        val p = possibles(txs).single()
        val exclus = setOf(Possibles.exclusion(p))
        assertTrue(possibles(txs, exclus = exclus).isEmpty())
        assertEquals("le prélèvement habituel reste compté", listOf("2026-12-20 44 c1"), calendrier(txs, exclus = exclus).resume())
    }

    // ---------- Jamais déduits, mais dits ----------

    @Test fun possiblesJamaisDeduits() {
        val txs = fibre + retour
        val solde = 2_000_00 + txs.sumOf { it.amountCents }
        val t = Tableau.calculer(comptes, txs, emptyList(), cats, PayCycle.Config(PayCycle.Mode.FIXED, 5), LocalDate.parse("2026-12-06"))
        assertEquals(listOf(44_00L), t.possibles.map { it.cents })
        assertEquals("seul le prélèvement du 20 décembre est retiré", solde - 44_00, t.situation.resteCents)
    }

    @Test fun phraseSeulementSiLaConclusionChange() {
        fun p(cents: Long) = Possibles.Possible("OPERATEUR EXEMPLE", cents, Possibles.Motif.REVENU, today, "k$cents", 1)
        assertEquals("Un prélèvement possible, 44 €, n'est pas compté : s'il tombe, il manque 14 €.", Possibles.phrase(30_00, listOf(p(44_00)))?.replace('\u00a0', ' ')?.replace('\u202f', ' '))
        assertEquals("2 prélèvements possibles, 61 € en tout, ne sont pas comptés : s'ils tombent, il manque 31 €.",
            Possibles.phrase(30_00, listOf(p(44_00), p(17_00)))?.replace('\u00a0', ' ')?.replace('\u202f', ' '))
        assertNull("il en reste assez", Possibles.phrase(300_00, listOf(p(44_00))))
        assertNull("il manquait déjà", Possibles.phrase(-1_00, listOf(p(44_00))))
        assertNull(Possibles.phrase(0, emptyList()))
    }
}
