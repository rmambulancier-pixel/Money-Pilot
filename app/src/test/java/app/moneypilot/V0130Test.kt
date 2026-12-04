package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Echange
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.NonNegative
import app.moneypilot.domain.SavingsPlan
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** v0.13.0 : soldes impossibles, échange avec Étal. */
class V0130Test {
    private var id = 1L
    private fun day(s: String) = LocalDate.parse(s).toEpochDay()
    private fun tx(d: String, cents: Long, wallet: Long, label: String = "x", cat: Long? = null, kind: TxKind? = null, group: String? = null) =
        TransactionEntity(id++, wallet, cents, kind ?: if (cents > 0) TxKind.INCOME else TxKind.EXPENSE, cat, label, dateEpochDay = day(d), transferGroupId = group)

    // ---------- Épargne jamais négative ----------

    private val savings = WalletEntity(2, "Compte d'épargne", WalletType.EPARGNE, 10_00)

    @Test fun lesInteretsNonTransmisComblentLeRetrait() {
        // 10 € + 1,44 € versés, puis 11,51 € retirés (intérêts compris) : −0,07 € reconstitués, impossible.
        val txs = listOf(
            tx("2026-12-01", 1_44, 2, "To Compte d'épargne", kind = TxKind.TRANSFER, group = "a"),
            tx("2026-12-02", -11_51, 2, "From Compte d'épargne", kind = TxKind.TRANSFER, group = "b"),
        )
        assertEquals(7L, NonNegative.deficit(savings, txs, day("2026-11-20")))
        // Le solde affiché ne descend jamais sous zéro, même avant la correction.
        assertEquals(0L, FinanceEngine.balances(listOf(savings), txs)[2])
        // Corrigé : solde de départ relevé de 7 centimes, plus rien à corriger.
        assertEquals(0L, NonNegative.deficit(savings.copy(initialBalanceCents = 10_07), txs, day("2026-11-20")))
    }

    @Test fun avantLeDernierSoldeSaisiOnNeCorrigePas() {
        // L'historique d'avant la saisie du solde passe sous zéro (intérêts des années passées) : déjà compris dans le solde saisi.
        val txs = listOf(tx("2025-01-10", -50_00, 2, kind = TxKind.TRANSFER, group = "c"), tx("2025-02-10", 60_00, 2, kind = TxKind.TRANSFER, group = "d"))
        assertEquals(0L, NonNegative.deficit(savings, txs, day("2026-01-01")))
        assertEquals(40_00L, NonNegative.deficit(savings, txs, 0))
    }

    @Test fun unCompteCourantPeutEtreADecouvert() {
        val courant = WalletEntity(1, "Courant", WalletType.COURANT, 0)
        assertEquals(-5_00L, FinanceEngine.balances(listOf(courant), listOf(tx("2026-12-01", -5_00, 1)))[1])
    }

    // ---------- Échange avec Étal ----------

    private val cats = listOf(
        CategoryEntity(1, "Ventes", CategoryKind.INCOME), CategoryEntity(2, "Divers", CategoryKind.EXPENSE),
        CategoryEntity(3, Echange.RESALE_CATEGORY, CategoryKind.EXPENSE), CategoryEntity(4, "Salaire", CategoryKind.INCOME),
    )

    @Test fun documentBanqueLimiteAuxVentesEtAuStock() {
        val txs = listOf(
            tx("2026-12-01", 5_00, 1, "MANGOPAY Vinted Payment from Mangopay", 1),
            tx("2026-12-02", 12_00, 1, "eBay S.a.r.l. Payout", null),
            tx("2026-12-03", 1_300_00, 1, "Employeur Novembre", 4),
            tx("2026-11-20", -87_42, 1, "Nihaojewelry", 3),
            tx("2026-11-21", -23_40, 1, "Action", 2),
        )
        val b = Echange.banque(txs, cats, LocalDate.parse("2026-01-01"), "2026-12-05T00:00:00+01:00")
        assertEquals(listOf("Vinted" to 5_00L, "eBay" to 12_00L), b.versements.map { it.plateforme to it.montant })
        assertEquals(listOf(87_42L), b.achats.map { it.montant })
        // Ni le salaire, ni les autres dépenses.
        val text = Echange.json.encodeToString(Echange.Banque.serializer(), b)
        assertTrue("Employeur" !in text && "Action" !in text)
    }

    @Test fun contratActiviteLuAvecDesChampsInconnus() {
        val a = Echange.parseActivite("""{"version":1,"app":"Étal","genere":"2026-12-05T00:00:00","champFutur":true,
            "ventes":[{"id":1,"date":"2026-11-12","prix":850,"frais":0,"cout":210,"emballage":15,"plateforme":"Vinted"},
                      {"id":2,"prix":600,"plateforme":"Vinted"}],
            "commandes":[{"id":3,"date":"2026-11-18","fournisseur":"Nihaojewelry","montant":8699}],
            "fournitures":[{"id":4,"date":"2026-11-21","fournisseur":"Action","montant":500}],
            "stock":{"pieces":120,"valeurCout":15400,"enLigne":45}}""")
        assertNotNull(a)
        assertEquals(625L, a!!.ventes.first().marge)
        assertNull(a.ventes[1].date)
        assertNull(Echange.parseActivite("pas du json"))
    }

    @Test fun achatsDuStockReconnusEnBanque() {
        val a = Echange.Activite(
            commandes = listOf(Echange.Commande(3, "2026-11-18", "Nihaojewelry", 86_99)),
            fournitures = listOf(Echange.Fourniture(4, "2026-11-21", "Action", 5_00)),
        )
        val order = tx("2026-11-20", -87_42, 1, "Nihaojewelry Shenzhen", 2)       // commande en dollars : 0,5 % d'écart
        val sachets = tx("2026-11-21", -5_00, 1, "Action 1234", 2)
        val courses = tx("2026-11-22", -23_40, 1, "Action 1234", 2)               // achat du foyer, même magasin
        val other = tx("2026-11-19", -86_99, 1, "Garage", 2)                        // même montant, autre marchand : la commande a son paiement
        assertEquals(setOf(order.id, sachets.id), Echange.purchaseMatches(listOf(order, sachets, courses, other), a))
    }

    @Test fun bilanEtSeuilDeDeclarationParPlateforme() {
        val today = LocalDate.parse("2026-12-05")
        val ventes = (1..31).map { Echange.Vente(it.toLong(), "2026-${if (it <= 13) "11" else "10"}-${(it % 28 + 1).toString().padStart(2, '0')}", 9_00, 0, 2_00, 15, "Vinted") } +
            (1..3).map { Echange.Vente(100L + it, "2026-11-0$it", 25_00, 2_50, 6_00, 0, "eBay") }
        val b = Echange.bilan(Echange.Activite(ventes = ventes, stock = Echange.Stock(120, 154_00, 45)), today)
        assertEquals(mapOf("Vinted" to 31, "eBay" to 3), b.byPlatform)
        assertEquals(listOf("Vinted"), b.dac7Reached)
        assertEquals(31 * 6_85L + 3 * 16_50L, b.margin)
        val plan = SavingsPlan.build(emptyList(), cats, emptyList(), today, null, emptyList(), Echange.Activite(ventes = ventes, stock = Echange.Stock(120, 154_00, 45)))
        val idea = plan.ideas.first { it.title == "Ta boutique (Étal)" }
        assertTrue(idea.detail, idea.detail.contains("34 ventes (Vinted 31, eBay 3)") && idea.detail.contains("Seuil de déclaration atteint sur Vinted"))
    }
}
