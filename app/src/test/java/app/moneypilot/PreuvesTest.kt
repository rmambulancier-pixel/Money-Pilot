package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Echange
import app.moneypilot.domain.Preuves
import app.moneypilot.domain.Preuves.Confiance
import app.moneypilot.domain.Preuves.Nature
import app.moneypilot.domain.Preuves.Sens
import app.moneypilot.domain.Preuves.Type
import app.moneypilot.domain.TxKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Preuves bancaires des virements des plateformes pour Étal, contrat version 2 (Coffre#34). Exemples inventés. */
class PreuvesTest {
    private val depuis = LocalDate.parse("2025-11-01")
    private val cats = listOf(
        CategoryEntity(id = 1, name = "Ventes", kind = CategoryKind.INCOME),
        CategoryEntity(id = 2, name = "Alimentation", kind = CategoryKind.EXPENSE),
    )

    private fun tx(id: Long, cents: Long, label: String, date: String = "2026-12-03", cat: Long? = null, deleted: Boolean = false) =
        TransactionEntity(
            id = id, walletId = 1, amountCents = cents, kind = if (cents > 0) TxKind.INCOME else TxKind.EXPENSE, categoryId = cat,
            label = label, dateEpochDay = LocalDate.parse(date).toEpochDay(), deletedAt = if (deleted) 1L else null,
        )

    private fun classify(t: TransactionEntity) = Preuves.classify(t, Preuves.salesCategories(cats))

    /** Journal en mémoire : applique le plan comme le fait la base (numéros croissants). */
    private class Journal {
        val events = mutableListOf<Preuves.Evenement>()
        fun latest() = events.groupBy { it.id }.map { (_, l) -> l.maxBy { it.seq } }
        fun sync(txs: List<TransactionEntity>, cats: List<CategoryEntity>, depuis: LocalDate): List<Preuves.Evenement> {
            val added = Preuves.plan(Preuves.current(txs, cats, depuis), latest(), depuis).map { a ->
                Preuves.Evenement(events.size + 1L, a.type, a.id, a.remplace, a.mouvement, a.raison).also { events += it }
            }
            return added
        }
    }

    @Test fun mangopayVinted() {
        val m = classify(tx(1, 12_50, "VIR SEPA MANGOPAY VINTED REF 123456789"))!!
        assertEquals("Vinted", m.plateforme)
        assertEquals(Nature.VENTE, m.nature)
        assertEquals(Confiance.HAUTE, m.confiance)
        assertEquals(Sens.ENTREE, m.sens)
        assertEquals(12_50L, m.montant)
        assertEquals("2026-12-03", m.date)
        assertFalse("pas de numéro long dans le libellé", Regex("\\d{5,}").containsMatchIn(m.libelle))
    }

    @Test fun mangopaySeulConfianceMoyenne() {
        val m = classify(tx(2, 20_00, "VIREMENT MANGOPAY SA"))!!
        assertEquals("Vinted", m.plateforme)
        assertEquals(Nature.VENTE, m.nature)
        assertEquals(Confiance.MOYENNE, m.confiance)
        assertTrue(m.raison!!.contains("Mangopay"))
    }

    @Test fun ebaySarl() {
        val m = classify(tx(3, 45_00, "eBay S.à r.l. payout"))!!
        assertEquals("eBay", m.plateforme)
        assertEquals(Nature.VENTE, m.nature)
        assertEquals(Confiance.HAUTE, m.confiance)
    }

    @Test fun depopOplaLeboncoinPrevus() {
        assertEquals("Depop", classify(tx(4, 18_00, "DEPOP PAYOUT"))!!.plateforme)
        assertEquals("Opla", classify(tx(5, 9_00, "VIR OPLA"))!!.plateforme)
        assertEquals("Leboncoin", classify(tx(6, 30_00, "LEBONCOIN PAIEMENT SECURISE"))!!.plateforme)
    }

    @Test fun remboursementDansLesDeuxSens() {
        val recu = classify(tx(7, 8_00, "REMBOURSEMENT VINTED"))!!
        assertEquals(Nature.REMBOURSEMENT, recu.nature)
        assertEquals(Sens.ENTREE, recu.sens)
        val rendu = classify(tx(8, -5_00, "VINTED REFUND"))!!
        assertEquals(Nature.REMBOURSEMENT, rendu.nature)
        assertEquals(Sens.SORTIE, rendu.sens)
        assertEquals(5_00L, rendu.montant)
    }

    @Test fun annulationEtFrais() {
        assertEquals(Nature.ANNULATION, classify(tx(9, 12_50, "ANNULATION VIREMENT MANGOPAY VINTED"))!!.nature)
        val frais = classify(tx(10, -2_95, "VINTED BOOST ARTICLE"))!!
        assertEquals(Nature.FRAIS, frais.nature)
        assertEquals(Confiance.HAUTE, frais.confiance)
    }

    @Test fun testBancaireDeUnCentime() {
        val m = classify(tx(11, 1, "MANGOPAY VINTED VERIFICATION"))!!
        assertEquals(Nature.TEST, m.nature)
        assertEquals(Confiance.HAUTE, m.confiance)
        val douteux = classify(tx(12, 50, "VINTED"))!!
        assertEquals(Nature.TEST, douteux.nature)
        assertEquals(Confiance.MOYENNE, douteux.confiance)
    }

    @Test fun petitRemboursementPasUnTest() {
        assertEquals(Nature.REMBOURSEMENT, classify(tx(23, 50, "REMBOURSEMENT VINTED"))!!.nature)
    }

    @Test fun mouvementInconnu() {
        val m = classify(tx(13, -15_00, "VINTED"))!!
        assertEquals(Nature.INCONNU, m.nature)
        assertEquals(Confiance.BASSE, m.confiance)
        assertNotNull(m.raison)
    }

    @Test fun groupeOuAmbiguSansForcerDePlateforme() {
        val m = classify(tx(14, 60_00, "VIREMENT VINTED EBAY"))!!
        assertNull(m.plateforme)
        assertEquals(Confiance.BASSE, m.confiance)
        assertTrue(m.raison!!.contains("plusieurs plateformes"))
        val ventes = classify(tx(15, 25_00, "VIR CLIENT EXEMPLE", cat = 1))!!
        assertNull(ventes.plateforme)
        assertEquals(Confiance.BASSE, ventes.confiance)
    }

    @Test fun rienDInutile() {
        assertNull("sans rapport", classify(tx(16, -42_00, "CARREFOUR MARKET")))
        assertNull("salaire", classify(tx(17, 1500_00, "VIR SALAIRE SOCIETE")))
        assertNull("supprimé", classify(tx(18, 12_50, "MANGOPAY VINTED", deleted = true)))
        val iban = classify(tx(19, 12_50, "VIR MANGOPAY VINTED FR7612345678901234567890123"))!!
        assertFalse(Regex("\\d{5,}").containsMatchIn(iban.libelle))
    }

    @Test fun doublonJamaisTransmisDeuxFois() {
        val j = Journal()
        val txs = listOf(tx(20, 12_50, "MANGOPAY VINTED"), tx(21, 45_00, "EBAY S A R L"), tx(22, -42_00, "CARREFOUR"))
        val first = j.sync(txs, cats, depuis)
        assertEquals(listOf(Type.NOUVEAU, Type.NOUVEAU), first.map { it.type })
        assertTrue("deuxième lecture : rien de nouveau", j.sync(txs, cats, depuis).isEmpty())
        // Libellé reformulé sans changement de classement : pas de correction.
        assertTrue(j.sync(listOf(txs[0].copy(label = "MANGOPAY VINTED VIR"), txs[1]), cats, depuis).isEmpty())
        assertEquals(1, j.events.count { it.id == 20L && it.type == Type.NOUVEAU })
    }

    @Test fun correctionExpliciteDeClassification() {
        val j = Journal()
        j.sync(listOf(tx(30, 12_50, "MANGOPAY VINTED")), cats, depuis)
        val c = j.sync(listOf(tx(30, 12_50, "MANGOPAY VINTED REMBOURSEMENT")), cats, depuis).single()
        assertEquals(Type.CORRECTION, c.type)
        assertEquals(1L, c.remplace)
        assertEquals(Nature.REMBOURSEMENT, c.mouvement!!.nature)
        assertEquals("l'historique est conservé", 2, j.events.size)
        assertEquals(Nature.VENTE, j.events.first().mouvement!!.nature)
    }

    @Test fun retraitPuisRetour() {
        val j = Journal()
        val t = tx(40, 12_50, "MANGOPAY VINTED")
        j.sync(listOf(t), cats, depuis)
        val r = j.sync(listOf(t.copy(deletedAt = 5L)), cats, depuis).single()
        assertEquals(Type.RETRAIT, r.type)
        assertEquals(1L, r.remplace)
        val back = j.sync(listOf(t), cats, depuis).single()
        assertEquals(Type.CORRECTION, back.type)
        assertEquals(2L, back.remplace)
        // Sortie de la fenêtre de lecture : rien n'est inscrit.
        assertTrue(j.sync(emptyList(), cats, LocalDate.parse("2027-01-01")).isEmpty())
    }

    @Test fun totalMensuelParPlateforme() {
        val j = Journal()
        j.sync(listOf(
            tx(50, 12_50, "MANGOPAY VINTED", "2026-11-04"),
            tx(51, 7_50, "MANGOPAY VINTED", "2026-11-20"),
            tx(52, 1, "MANGOPAY VINTED VERIF", "2026-11-21"),
            tx(53, 45_00, "EBAY S A R L", "2026-11-22"),
            tx(54, 9_90, "MANGOPAY VINTED", "2026-12-02"),
        ), cats, depuis)
        val t = Preuves.totaux(j.latest())
        val vintedNov = t.single { it.plateforme == "Vinted" && it.mois == "2026-11" }
        assertEquals(20_00L, vintedNov.recu)
        assertEquals(2, vintedNov.ventes)
        assertEquals(3, vintedNov.mouvements)
        assertEquals(52L, vintedNov.dernierId)
        assertEquals(45_00L, t.single { it.plateforme == "eBay" && it.mois == "2026-11" }.recu)
        assertEquals(9_90L, t.single { it.plateforme == "Vinted" && it.mois == "2026-12" }.recu)
        assertEquals(listOf("2026-11", "2026-11", "2026-12"), t.map { it.mois })
    }

    @Test fun documentVersion2() {
        val j = Journal()
        j.sync(listOf(tx(60, 12_50, "MANGOPAY VINTED")), cats, depuis)
        val doc = Preuves.Document(genere = "2026-12-05T00:30:00+01:00", apres = 0, dernierSeq = 1, suite = false,
            evenements = j.events, totaux = Preuves.totaux(j.latest()))
        val s = Echange.json.encodeToString(Preuves.Document.serializer(), doc)
        assertTrue(s.contains("\"version\":2"))
        assertTrue(s.contains("\"type\":\"nouveau\""))
        assertTrue(s.contains("\"nature\":\"vente\""))
        assertTrue(s.contains("\"confiance\":\"haute\""))
        assertTrue(s.contains("\"sens\":\"entree\""))
        assertFalse(s.contains("solde"))
        assertEquals(doc, Echange.json.decodeFromString(Preuves.Document.serializer(), s))
    }
}
