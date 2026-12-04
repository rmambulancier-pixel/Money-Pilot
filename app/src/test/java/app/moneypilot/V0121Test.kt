package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.LiveOpEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.BudgetInsights
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.DateRange
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.Salary
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import app.moneypilot.ui.components.CategoryStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** v0.12.1 : paie en deux fois, demandes d'argent, remboursements, dépenses inhabituelles. */
class V0121Test {
    private val cats = listOf(
        CategoryEntity(1, "Salaire", CategoryKind.INCOME), CategoryEntity(2, "Remboursements", CategoryKind.INCOME),
        CategoryEntity(3, "Virements reçus", CategoryKind.INCOME), CategoryEntity(4, "Ventes", CategoryKind.INCOME),
        CategoryEntity(10, "Transport", CategoryKind.EXPENSE), CategoryEntity(11, "Divers", CategoryKind.EXPENSE),
        CategoryEntity(12, "Assurances", CategoryKind.EXPENSE), CategoryEntity(13, "Télécom et abonnements", CategoryKind.EXPENSE),
    )
    private var id = 1L
    private fun tx(d: String, cents: Long, cat: Long?, label: String = "x", wallet: Long = 1) =
        TransactionEntity(id++, wallet, cents, if (cents > 0) TxKind.INCOME else TxKind.EXPENSE, cat, label, dateEpochDay = LocalDate.parse(d).toEpochDay())

    // ---------- Notifications Revolut ----------

    @Test fun uneDemandeDArgentNEstPasUnPaiement() {
        assertNull(LiveOps.parse("Léa", "Léa vous demande 10,00 €"))
        assertNull(LiveOps.parse("Revolut", "Léa a demandé 10 € pour Pizza"))
        assertNull(LiveOps.parse("Disney+", "Ton paiement de 8,99 € est programmé pour le 5 décembre"))
        assertNull(LiveOps.parse("Revolut", "À court de données mobiles ? Forfait 1 Go à 3,99 €"))
        // Un vrai paiement passe toujours.
        assertEquals(-12_50L, LiveOps.parse("McDonald's", "Vous avez dépensé 12,50 €")!!.amountCents)
    }

    @Test fun libelleSansLaFinDeLaPhrase() {
        assertEquals("McDonald's", LiveOps.trimTail("McDonald's Vous avez dépensé 12 €"))
        assertEquals("Carrefour", LiveOps.trimTail("Carrefour a payé 3 €"))
    }

    @Test fun uneNotificationEnDoubleNeCompteQuUneFois() {
        val t0 = LocalDate.parse("2026-12-03").atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val live = listOf(
            LiveOpEntity(1, t0, -21_24, "Spotify", "Spotify 21,24 €", true),
            LiveOpEntity(2, t0 + 5 * 60_000, -21_24, "Spotify", "Spotify 21,24 €", true),
            LiveOpEntity(3, t0, -9_90, "Boulangerie", "Boulangerie 9,90 €", true),
        )
        val txs = listOf(tx("2026-12-03", -9_90, null, "Boulangerie Martin"))
        val left = LiveOps.uncovered(live, txs, emptyList(), LocalDate.parse("2026-12-03"), ZoneOffset.UTC)
        assertEquals(listOf(-21_24L), left.map { it.amountCents })
    }

    // ---------- Paie en deux fois ----------

    private fun payroll(): List<TransactionEntity> = listOf(
        tx("2026-06-05", 450_00, 1, "TRANSPORTS DU LAC Mai"), tx("2026-06-12", 1_000_00, 1, "TRANSPORTS DU LAC Avance"),
        tx("2026-07-06", 1_050_00, 1, "TRANSPORTS DU LAC Juin"), tx("2026-07-10", 1_000_00, 1, "TRANSPORTS DU LAC Avance"),
        tx("2026-08-05", 800_00, 1, "TRANSPORTS DU LAC Juillet"), tx("2026-08-11", 1_000_00, 1, "TRANSPORTS DU LAC Avance"),
        tx("2026-09-04", 1_100_00, 1, "TRANSPORTS DU LAC Aout"), tx("2026-09-08", 1_000_00, 1, "TRANSPORTS DU LAC Avance"),
        tx("2026-10-05", 1_700_00, 1, "TRANSPORTS DU LAC Septembre"), tx("2026-10-09", 1_000_00, 1, "TRANSPORTS DU LAC Avance"),
        tx("2026-10-09", 48_00, 1, "TRANSPORTS DU LAC Gasoil 08/10/2026"),
        tx("2026-11-03", 1_600_00, 1, "TRANSPORTS DU LAC"), tx("2026-11-09", 1_000_00, 1, "TRANSPORTS DU LAC Avance"),
        // Arrivée sans catégorie : reconnue par l'employeur.
        tx("2026-12-03", 1_300_00, null, "S.A.R.L. TRANSPORTS DU LAC Novembre 2026"),
    )

    @Test fun reglementEtAvanceSontDeuxGroupes() {
        val today = LocalDate.parse("2026-12-04")
        val m = Salary.detect(payroll(), cats, today)
        // Le règlement ouvre la période, même les mois où l'avance est plus grosse (août : 800 € le 5, 1 000 € le 11).
        assertEquals(listOf("2026-08-05", "2026-09-04", "2026-10-05", "2026-11-03", "2026-12-03").map(LocalDate::parse), m.paydays.takeLast(5))
        assertEquals(Salary.Extra(10, 1_000_00, 6), m.extra)
        val cfg = PayCycle.config(PayCycle.Mode.AUTO, 1, payroll(), cats, today)
        val next = PayCycle.nextPay(cfg, today)!!
        assertEquals("entre le 3 et le 6 janv.", PayCycle.payWindow(next))
        val period = PayCycle.range(PayCycle.monthOf(today, cfg), cfg, today)
        assertEquals(DateRange(LocalDate.parse("2026-12-03"), LocalDate.parse("2027-01-02")), period)
        // L'avance du mois est attendue vers le 10, puis plus du tout une fois reçue.
        assertEquals(LocalDate.parse("2026-12-10") to 1_000_00L, Salary.expectedExtra(cfg.extra, cfg.employerKeys, period, payroll(), cats, today))
        val paid = payroll() + tx("2026-12-09", 1_000_00, 1, "TRANSPORTS DU LAC Avance")
        assertNull(Salary.expectedExtra(cfg.extra, cfg.employerKeys, period, paid, cats, LocalDate.parse("2026-12-10")))
    }

    // ---------- Remboursements ----------

    @Test fun remboursementDeDeuxPeagesCitesParLeurDate() {
        val txs = listOf(
            tx("2026-11-04", -11_00, 10, "Péage Nord"), tx("2026-11-04", -11_00, 10, "Péage Sud"),
            tx("2026-11-05", -22_00, 13, "Google Play App"),
            tx("2026-11-16", 22_00, 2, "S.A.R.L. TRANSPORTS DU LAC Autoroute du 04/11/2026"),
        )
        val r = BudgetInsights.refunds(txs, cats, LocalDate.parse("2026-12-04")).single()
        assertEquals(BudgetInsights.Reason.DATED, r.reason)
        assertEquals(setOf("Péage Nord", "Péage Sud"), r.expenses.map { it.label }.toSet())
    }

    @Test fun fraisDeCarburantRembourseParLEmployeur() {
        val txs = payroll() + tx("2026-10-08", -48_00, 10, "Station Intermarché")
        val r = BudgetInsights.refunds(txs, cats, LocalDate.parse("2026-11-20")).single()
        assertEquals("Station Intermarché", r.expense.label)
    }

    @Test fun montantAuCentimePresAvanceParUnProche() {
        val txs = listOf(tx("2026-11-16", 412_37, 3, "M PAUL MARTIN Virement"), tx("2026-11-19", -412_37, 11, "Garage du Centre", wallet = 2))
        val r = BudgetInsights.refunds(txs, cats, LocalDate.parse("2026-12-04")).single()
        assertEquals(BudgetInsights.Reason.EXACT, r.reason)
        // Refusé une fois, il n'est plus proposé.
        assertTrue(BudgetInsights.refunds(txs, cats, LocalDate.parse("2026-12-04"), setOf(r.key)).isEmpty())
    }

    @Test fun unRemboursementSuitLaDepense() {
        val today = LocalDate.parse("2026-12-10")
        // Reçu de Jean puis envoyé à Jean dix jours plus tard : ce n'est pas un remboursement.
        val before = listOf(tx("2026-10-26", 100_00, 3, "Jean Dupont Virement"), tx("2026-11-05", -100_00, 11, "Jean Dupont Avance réparation"))
        assertTrue(BudgetInsights.refunds(before, cats, today).isEmpty())
        // Envoyé puis rendu : oui.
        val after = listOf(tx("2026-11-05", -100_00, 11, "Jean Dupont Avance réparation"), tx("2026-11-25", 100_00, 3, "Jean Dupont Virement"))
        assertEquals(BudgetInsights.Reason.MERCHANT, BudgetInsights.refunds(after, cats, today).single().reason)
        // Le salaire et les ventes ne sont jamais des remboursements.
        val sale = listOf(tx("2026-11-05", -8_00, 11, "Mercerie"), tx("2026-11-06", 8_00, 4, "MANGOPAY Vinted Remboursement"))
        assertTrue(BudgetInsights.refunds(sale, cats, today).isEmpty())
    }

    @Test fun uneDepenseRembourseeNEstPlusProposee() {
        val history = listOf("2026-08-10", "2026-09-10", "2026-10-10").map { tx(it, -50_00, 11, "Action") }
        val garage = tx("2026-11-19", -412_37, 11, "Garage du Centre")
        val p = DateRange(LocalDate.parse("2026-11-03"), LocalDate.parse("2026-12-02"))
        // Sans remboursement : 412,37 € pour une catégorie à 50 € par mois, c'est inhabituel.
        assertEquals(listOf(garage), BudgetInsights.unusual(history + garage, 11, p))
        val linked = history + listOf(
            garage,
            // Rentrée déjà rattachée : dépense positive dans la même catégorie.
            TransactionEntity(id++, 1, 412_37, TxKind.EXPENSE, 11, "M PAUL MARTIN", dateEpochDay = LocalDate.parse("2026-11-16").toEpochDay()),
            tx("2026-11-20", 412_37, 3, "Autre virement 412,37"),
        )
        assertTrue(BudgetInsights.refunds(linked, cats, LocalDate.parse("2026-12-04")).isEmpty())
        // Remboursée, elle n'est plus « inhabituelle » : elle ne coûte rien.
        assertTrue(BudgetInsights.unusual(linked, 11, p).isEmpty())
    }

    // ---------- Budgets ----------

    @Test fun depenseInhabituelleEtPlafondConseille() {
        val txs = ArrayList<TransactionEntity>()
        listOf("2026-06-03", "2026-07-03", "2026-08-03", "2026-09-03", "2026-10-03").forEach { txs += tx(it, -40_00, 12, "AssurAuto") }
        txs += tx("2026-11-03", -180_00, 12, "AssurAuto")
        listOf("2026-06", "2026-07", "2026-08", "2026-09", "2026-10", "2026-11").forEach { m -> repeat(3) { txs += tx("$m-1${it + 1}", -100_00, 10, "Station Sud") } }
        val p = DateRange(LocalDate.parse("2026-11-03"), LocalDate.parse("2026-12-02"))
        assertEquals(listOf(-180_00L), BudgetInsights.unusual(txs, 12, p).map { it.amountCents })
        assertTrue(BudgetInsights.unusual(txs, 10, p).isEmpty())
        val typical = BudgetInsights.typicalMonthly(txs, 10, LocalDate.parse("2026-12-04"))
        assertEquals(300_00L, typical)
        assertEquals(300_00L, BudgetInsights.suggestedLimit(typical, 180_00))
        assertNull(BudgetInsights.suggestedLimit(typical, 280_00)) // à moins de 15 % : le plafond est tenable
    }

    @Test fun datesCiteesDansUnLibelle() {
        val r = LocalDate.parse("2026-11-16")
        assertEquals(LocalDate.parse("2026-11-04"), BudgetInsights.citedDate("Autoroute du 04/11/2026", r))
        assertEquals(LocalDate.parse("2026-10-13"), BudgetInsights.citedDate("Remboursement gasoil 13/10", r))
        assertNull(BudgetInsights.citedDate("Forfait 3.99", r))
        assertNull(BudgetInsights.citedDate("D01-7654432-0120624", r))
    }

    // ---------- Divers ----------

    @Test fun unPlacementNeVautJamaisMoinsQueZero() {
        val w = listOf(WalletEntity(1, "Courant", WalletType.COURANT, 0), WalletEntity(2, "Placements", WalletType.PLACEMENT, 0))
        val txs = listOf(TransactionEntity(1, 2, -51, TxKind.TRANSFER, null, "From investment account", dateEpochDay = 0, transferGroupId = "g"),
            TransactionEntity(2, 1, 51, TxKind.TRANSFER, null, "From investment account", dateEpochDay = 0, transferGroupId = "g"))
        assertEquals(0L, FinanceEngine.balances(w, txs)[2])
        assertEquals(51L, FinanceEngine.balances(w, txs)[1])
    }

    @Test fun iconesParDebutDeMot() {
        // « EAU » ne doit plus attraper « Cadeaux » ni « Beauté ».
        assertEquals(CategoryStyle.color("Cadeau"), CategoryStyle.color("Cadeaux"))
        assertEquals(CategoryStyle.color("Coiffeur"), CategoryStyle.color("Beauté et bien-être"))
        assertEquals(CategoryStyle.color("Énergie"), CategoryStyle.color("Eau"))
        assertNotNull(CategoryStyle.icon("Ventes"))
        assertTrue(CategoryStyle.color("Ventes") != CategoryStyle.color("Énergie"))
    }
}
