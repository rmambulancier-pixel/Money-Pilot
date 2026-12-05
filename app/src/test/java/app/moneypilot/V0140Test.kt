package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.Boutique
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Echange
import app.moneypilot.domain.TxKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** v0.14.0 : la boutique (Étal) comme une petite entreprise. */
class V0140Test {
    private val today = LocalDate.parse("2026-12-05")
    private val cats = listOf(CategoryEntity(1, "Ventes", CategoryKind.INCOME), CategoryEntity(3, Echange.RESALE_CATEGORY, CategoryKind.EXPENSE))
    private var id = 1L
    private fun tx(d: String, c: Long, cat: Long?, label: String) =
        TransactionEntity(id++, 1, c, if (c > 0) TxKind.INCOME else TxKind.EXPENSE, cat, label, dateEpochDay = LocalDate.parse(d).toEpochDay())

    private fun activite(perMonth: List<Int>, stock: Int): Echange.Activite {
        var i = 0L
        val v = perMonth.flatMapIndexed { k, n ->
            val m = YearMonth.from(today).minusMonths((perMonth.size - 1 - k).toLong())
            (1..n).map { j -> Echange.Vente(i++, m.atDay(minOf(j, 28)).toString(), 10_00, 0, 3_00, 20, "Vinted") }
        }
        return Echange.Activite(ventes = v, stock = Echange.Stock(stock, stock * 3_00L, stock / 2))
    }

    @Test fun moisResultatEtTresorerie() {
        val txs = listOf(tx("2026-11-10", 50_00, 1, "MANGOPAY Vinted"), tx("2026-11-03", -80_00, 3, "Nihaojewelry"))
        val r = Boutique.build(activite(listOf(4, 6, 8, 2), 20), txs, cats, today)!!
        val nov = r.months.first { it.ym == YearMonth.of(2026, 11) }
        assertEquals(8, nov.ventes)
        assertEquals(8 * (10_00 - 3_00 - 20L), nov.marge)
        assertEquals(-30_00L, nov.tresorerie)
        assertEquals(-30_00L, r.cashCumul.last().second)
        assertTrue(r.advice.any { it.title.startsWith("La boutique a avancé") })
    }

    @Test fun projectionEtRupture() {
        val r = Boutique.build(activite(listOf(4, 6, 8, 10, 12, 3), 10), emptyList(), cats, today)!!
        assertEquals(6, r.forecast.size)
        assertTrue(r.forecast.all { it.low <= it.ventes && it.ventes <= it.high })
        // Rythme d'environ 10 par mois : 10 pièces ne passent pas le mois prochain.
        assertNotNull(r.rupture)
        assertEquals(YearMonth.from(today).plusMonths(1), r.rupture)
        assertTrue(r.advice.first().urgent)
    }

    @Test fun lissageSurUneSerieReguliere() {
        val f = Boutique.holt(listOf(10.0, 10.0, 10.0, 10.0))
        assertEquals(10.0, f(3).first, 0.01)
        assertNull(Boutique.build(null, emptyList(), cats, today))
    }

    @Test fun simulationMicroEntreprise() {
        val r = Boutique.build(activite(listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 10, 0), 0), emptyList(), cats, today)!!
        // 10 ventes à 10 € en 2026 : 100 € de chiffre, 12,40 € de cotisations, 1 € de versement libératoire.
        assertEquals(100_00L, r.statut.caYear)
        assertEquals(12_40L, r.statut.cotisationsYear)
        assertEquals(1_00L, r.statut.liberatoireYear)
    }

    @Test fun tousLesPaiementsDuFournisseurDeStock() {
        val a = Echange.Activite(commandes = listOf(Echange.Commande(1, "2026-10-13", "Nihaojewelry", 31_07)),
            fournitures = listOf(Echange.Fourniture(2, "2026-11-21", "Action", 5_00)))
        val port = tx("2026-10-14", -14_50, null, "Nihaojewelry")            // port payé à part
        val oubli = tx("2026-08-20", -8_79, null, "Fr.nihaojewelry.com")      // commande absente d'Étal
        val courses = tx("2026-11-22", -23_40, null, "Action")               // magasin généraliste : non
        val order = tx("2026-10-13", -31_07, null, "Nihaojewelry")
        assertEquals(setOf(port.id, oubli.id, order.id), Echange.purchaseMatches(listOf(port, oubli, courses, order), a))
    }

    @Test fun commandeEtalSansPaiementBancaireComptee() {
        val a = activite(listOf(2), 5).copy(commandes = listOf(Echange.Commande(9, "2026-12-02", "Nihaojewelry", 20_00)))
        val r = Boutique.build(a, emptyList(), cats, today)!!
        assertEquals(20_00L, r.months.last().achats)
        val paid = listOf(tx("2026-12-03", -20_40, 3, "Nihaojewelry"))
        assertEquals(20_40L, Boutique.build(a, paid, cats, today)!!.months.last().achats)
    }

    @Test fun reassortEnRouteRepousseLaRupture() {
        val base = activite(listOf(4, 6, 8, 10, 12, 3), 10)
        val enRoute = base.copy(stock = base.stock!!.copy(enCommande = 38, valeurEnCommande = 48_42))
        val sans = Boutique.build(base, emptyList(), cats, today)!!.rupture!!
        val avec = Boutique.build(enRoute, emptyList(), cats, today)!!.rupture
        assertTrue(avec == null || avec > sans)
    }
}
