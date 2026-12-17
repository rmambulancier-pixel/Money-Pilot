package app.moneypilot

import app.moneypilot.domain.Boutique
import app.moneypilot.domain.Echange
import app.moneypilot.domain.NetMargin
import app.moneypilot.domain.NetMargin.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** v0.15.0 : bénéfice net reçu d'Étal, alertes orange et rouge, DAC7 par plateforme, statut. Exemples inventés. */
class V0150Test {
    private val today = LocalDate.parse("2026-12-17")

    /** Vente de 100,00 € dont le bénéfice net vaut exactement [netCents] avec les paramètres par défaut. */
    private fun venteA(netCents: Long, id: Long = 1, date: String = "2026-12-15") =
        Echange.Vente(id, date, prix = 100_00, frais = 0, cout = 100_00 - 12_40 - netCents, emballage = 0, plateforme = "Vinted")

    @Test fun exempleDeLIssueAvecTauxPrudent() {
        // Prix 10,00 €, coût 1,00 €, frais 1,30 €, emballage 0,20 €, cotisations 12,4 % = 1,24 €, impôt 0.
        val b = NetMargin.compute(10_00, 1_00, 1_30, 20)
        assertEquals(1_24L, b.contributionsCents)
        assertEquals(0L, b.taxCents)
        assertEquals(6_26L, b.netCents)
        assertEquals(6260, b.percentBp)
        assertEquals("62,6 %", NetMargin.formatPercent(b.percentBp!!))
        assertEquals(Level.GREEN, b.level)
        assertTrue(b.lines().last().contains("6,26"))
    }

    @Test fun seuilsSurMontantsExacts() {
        assertEquals(Level.RED, venteA(59_90).let(NetMargin::ofSale).level)      // 59,9 %
        assertEquals(Level.ORANGE, venteA(60_00).let(NetMargin::ofSale).level)   // 60 % pile
        assertEquals(Level.ORANGE, venteA(62_00).let(NetMargin::ofSale).level)   // 62 % pile
        assertEquals(Level.GREEN, venteA(62_10).let(NetMargin::ofSale).level)    // 62,1 %
        // 59,995 % : arrondi à 60,0 % à l'affichage, mais rouge.
        val b = NetMargin.compute(200_00, 200_00 - 24_80 - 119_99, 0)
        assertEquals(Level.RED, b.level)
        assertEquals("60,0 %", NetMargin.formatPercent(b.percentBp!!))
        assertEquals(Level.NONE, NetMargin.compute(0, 0, 0).level)
        assertNull(NetMargin.compute(0, 0, 0).percentBp)
    }

    @Test fun acreEtImpotParametrables() {
        val defaut = NetMargin.Params()
        assertEquals(1240, defaut.effectiveContributionBp)
        assertEquals(0, defaut.effectiveTaxBp)
        val acre = NetMargin.compute(10_00, 1_00, 1_30, 20, p = NetMargin.Params(acre = true))
        assertEquals(93L, acre.contributionsCents)                                 // 9,3 %
        assertEquals(6_57L, acre.netCents)
        val impot = NetMargin.compute(10_00, 1_00, 1_30, 20, p = NetMargin.Params(taxRateBp = 100))
        assertEquals(10L, impot.taxCents)
        assertEquals(6_16L, impot.netCents)
        assertEquals(Level.ORANGE, impot.level)                                    // 61,6 %
    }

    @Test fun envoiNonRefactureDeduit() {
        val v = Echange.Vente(1, "2026-12-15", 10_00, 1_30, 1_00, 20, "Vinted", envoi = 50)
        assertEquals(5_76L, NetMargin.ofSale(v).netCents)
        // Un document d'Étal sans le champ envoi reste lisible : 0 par défaut.
        val json = """{"version":1,"ventes":[{"id":1,"date":"2026-12-15","prix":1000,"frais":130,"cout":100,"emballage":20,"plateforme":"Vinted","net":626}]}"""
        val a = Echange.parseActivite(json)!!
        assertEquals(0L, a.ventes.single().envoi)
    }

    @Test fun syntheseAdditionneLesMontants() {
        val b = NetMargin.ofSales(listOf(venteA(70_00, 1), venteA(50_00, 2)))
        assertEquals(200_00L, b.revenueCents)
        assertEquals(120_00L, b.netCents)
        assertEquals(Level.ORANGE, b.level)                                         // 60 %
    }

    @Test fun notificationOrangeEtRougeUneFoisParNiveau() {
        val a = Echange.Activite(ventes = listOf(venteA(70_00, 1), venteA(61_00, 2), venteA(55_00, 3)))
        val (first, mem) = NetMargin.alerts(a, NetMargin.Params(), today, emptyMap())
        // Vente 2 orange, vente 3 rouge, mois 62 % orange ; la verte ne notifie pas.
        assertEquals(setOf("vente:2", "vente:3", "mois:2026-12"), first.map { it.key }.toSet())
        assertEquals(Level.RED, first.first { it.key == "vente:3" }.level)
        assertTrue(first.first { it.key == "vente:3" }.title.contains("55,0 %"))
        assertFalse(first.any { it.key == "vente:1" })
        // Deuxième lecture identique : rien de nouveau.
        assertTrue(NetMargin.alerts(a, NetMargin.Params(), today, mem).first.isEmpty())
        // La vente 2 passe au rouge (Étal a corrigé un coût) : nouvelle alerte.
        val pire = a.copy(ventes = listOf(venteA(70_00, 1), venteA(58_00, 2), venteA(55_00, 3)))
        val (again, _) = NetMargin.alerts(pire, NetMargin.Params(), today, mem)
        assertEquals(listOf("vente:2"), again.filter { it.key.startsWith("vente") }.map { it.key })
    }

    @Test fun retourAuVertEffaceLeSouvenir() {
        val orange = Echange.Activite(ventes = listOf(venteA(61_00, 1)))
        val (_, mem) = NetMargin.alerts(orange, NetMargin.Params(), today, emptyMap())
        val vert = Echange.Activite(ventes = listOf(venteA(65_00, 1)))
        val (none, mem2) = NetMargin.alerts(vert, NetMargin.Params(), today, mem)
        assertTrue(none.isEmpty())
        assertFalse(mem2.containsKey("vente:1"))
        assertEquals(2, NetMargin.alerts(orange, NetMargin.Params(), today, mem2).first.size)
    }

    @Test fun ventesAnciennesNonNotifiees() {
        val a = Echange.Activite(ventes = listOf(venteA(40_00, 1, "2026-10-01")))
        val (alerts, mem) = NetMargin.alerts(a, NetMargin.Params(), today, mapOf("vente:1" to Level.RED, "mois:2026-11" to Level.ORANGE))
        assertTrue(alerts.isEmpty())
        assertTrue(mem.isEmpty())
    }

    @Test fun dac7ParPlateforme() {
        assertEquals("Depop", Echange.platformOf("DEPOP LTD"))
        assertEquals("Opla", Echange.platformOf("OPLA"))
        assertTrue(Echange.Dac7.reached(30, 0))
        assertFalse(Echange.Dac7.reached(29, 1999_99))
        assertTrue(Echange.Dac7.reached(1, 2000_00))
        val ventes = (1..30).map { Echange.Vente(it.toLong(), "2026-03-01", 5_00, 0, 1_00, 0, "Depop") } +
            listOf(Echange.Vente(99, "2026-04-01", 2100_00, 0, 100_00, 0, "Opla"), Echange.Vente(100, "2026-05-01", 10_00, 0, 1_00, 0, "Vinted"))
        val r = Boutique.build(Echange.Activite(ventes = ventes), emptyList(), emptyList(), today)!!
        assertEquals(listOf("Vinted", "eBay", "Leboncoin", "Depop", "Opla"), r.dac7.map { it.platform })
        assertTrue(r.dac7.first { it.platform == "Depop" }.reached)                 // 30 ventes
        assertTrue(r.dac7.first { it.platform == "Opla" }.reached)                  // 2 100 €
        assertFalse(r.dac7.first { it.platform == "Vinted" }.reached)
        assertEquals(0, r.dac7.first { it.platform == "eBay" }.sales)
    }

    @Test fun boutiqueAfficheBeneficeEtStatut() {
        // 61 % (orange) et 55 % (rouge) : le mois est à 58 %, rouge.
        val a = Echange.Activite(ventes = listOf(venteA(61_00, 1), venteA(55_00, 2)))
        val r = Boutique.build(a, emptyList(), emptyList(), today)!!
        assertEquals(116_00L, r.netYear!!.netCents)
        assertEquals(Level.RED, r.netMonth!!.level)
        assertEquals(listOf(2L, 1L), r.ventesSousCible.map { it.first.id })
        assertEquals(24_80L, r.statut.cotisationsYear)
        assertEquals(0L, r.statut.impotYear)
        assertEquals(NetMargin.rate(r.statut.caNext12, 930), r.statut.acreNext12)
        assertTrue(r.advice.any { it.title.startsWith("Bénéfice net du mois") })
    }
}
