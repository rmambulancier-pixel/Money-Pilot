package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Insights
import app.moneypilot.domain.MonthlyRecap
import app.moneypilot.domain.People
import app.moneypilot.domain.Subscriptions
import app.moneypilot.domain.TransferDetector
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class V070Test {
    private val today = LocalDate.of(2026, 11, 26)
    private var id = 1L
    private fun tx(w: Long, a: Long, d: LocalDate, label: String, cat: Long? = null, kind: TxKind? = null, group: String? = null) =
        TransactionEntity(id++, w, a, kind ?: if (a < 0) TxKind.EXPENSE else TxKind.INCOME, cat, label, "", d.toEpochDay(), transferGroupId = group, importSource = "BANK")
    private val cats = listOf(CategoryEntity(1, "Télécom et abonnements", CategoryKind.EXPENSE), CategoryEntity(2, "Virements envoyés", CategoryKind.EXPENSE),
        CategoryEntity(3, "Virements reçus", CategoryKind.INCOME), CategoryEntity(4, "Logement", CategoryKind.EXPENSE, essential = true))
    private val wallets = listOf(WalletEntity(1, "Mickael Roth", WalletType.COURANT, 0), WalletEntity(2, "Stéphie & Micka", WalletType.COURANT, 0),
        WalletEntity(3, "Compte d'épargne", WalletType.EPARGNE, 0))

    @Test fun abonnements_google() {
        val txs = (8..10).map { tx(2, -999, LocalDate.of(2026, it, 12), "Google One", 1) } +
            tx(2, -999, LocalDate.of(2026, 11, 12), "Google Google*one 18m", 1) + tx(2, -2199, LocalDate.of(2026, 11, 14), "Google*google*one 01m", 1) +
            (8..11).map { tx(1, -1099, LocalDate.of(2026, it, 5), "Google*google Play App", 1) } +
            tx(1, -2200, LocalDate.of(2026, 10, 7), "Google Play Apps", 1) + tx(1, -2200, LocalDate.of(2026, 11, 5), "Google*google Play App", 1)
        val r = Subscriptions.detect(txs, cats, today)
        assertEquals(setOf(999L, 1099L, 2200L), r.subs.map { it.amountCents }.toSet())
        assertEquals(LocalDate.of(2026, 11, 12), r.subs.first { it.amountCents == 999L }.lastDate)
        val n = r.newCharges.single()
        assertEquals(2199L, n.amountCents)
        assertEquals(999L, n.sameServiceAs!!.amountCents)
        assertEquals(4298L, r.monthlyCents)
    }

    @Test fun proches() {
        assertEquals("Gerald Dirgala", People.personIn("GERALD DIRGALA Virement de Gerald DIRGALA Payment from Gerald Dirgala", outgoing = false))
        assertEquals("Gérald Dirgala", People.personIn("Gérald Dirgala Remboursement 1/5 To Gérald Dirgala", outgoing = true))
        assertEquals("Quentin Ponthieux", People.personIn("M QUENTIN PONTHIEUX Virement de M Quentin Ponthieux Payment from M Quentin Ponthieux", outgoing = false))
        assertNull(People.personIn("Sarl Alexq Règlement Roth Mickaël To Sarl Alexq", outgoing = true))
        assertNull(People.personIn("MANGOPAY Vinted Payment from Mangopay", outgoing = false))
        assertNull(People.personIn("To Compte d'épargne", outgoing = true))
        val txs = listOf(
            tx(1, -10_000, LocalDate.of(2026, 10, 5), "Gérald Dirgala Aide ponctuelle To Gérald Dirgala", 2),
            tx(1, 10_000, LocalDate.of(2026, 10, 26), "GERALD DIRGALA Virement de Gerald DIRGALA Payment from Gerald Dirgala", 3),
            tx(1, -30_000, LocalDate.of(2026, 10, 12), "Guy Lague Loyer Pujo (hors APL) To Guy Lague", 4),            // loyer : exclu
            tx(2, -3_000, LocalDate.of(2026, 10, 5), "Enola Ferrete Ponthieux To ENOLA SANDRINE FERRETE PONTHIEUX", 2), // compte joint : exclu
            tx(1, -1_000, LocalDate.of(2026, 10, 8), "Enola Ferrete Ponthieux Bonus note Latin To ENOLA SANDRINE FERRETE PONTHIEUX", 2),
        )
        val p = People.compute(wallets, txs, today, cats = cats)
        assertEquals(listOf("GERALD", "ENOLA"), p.map { it.key })
        assertEquals(0L, p.first().balanceCents)
        assertEquals(1_000L, p[1].sentCents)
    }

    @Test fun epargne_et_bilan() {
        val txs = listOf(
            tx(3, 200, LocalDate.of(2026, 11, 20), "To Compte d'épargne", kind = TxKind.TRANSFER),
            tx(3, 300, LocalDate.of(2026, 11, 21), "To Compte d'épargne", kind = TxKind.TRANSFER),
            tx(3, -400, LocalDate.of(2026, 11, 22), "From Compte d'épargne", kind = TxKind.TRANSFER),
            tx(3, -50, LocalDate.of(2026, 11, 23), "From Compte d'épargne", kind = TxKind.TRANSFER),
        )
        val f = Insights.savingsFlows(wallets, txs, today).single()
        assertEquals(500L, f.inCents); assertEquals(450L, f.outCents); assertEquals(50L, f.keptCents); assertEquals(2, f.withdrawals)
        assertEquals(2 to 450L, Insights.recentWithdrawals(wallets, txs, today))
        val month = listOf(tx(1, 200_000, LocalDate.of(2026, 10, 3), "Salaire"), tx(1, -50_000, LocalDate.of(2026, 10, 9), "Loyer", 4))
        assertTrue(MonthlyRecap.lines(wallets, cats, month, emptyList(), YearMonth.of(2026, 10), LocalDate.of(2026, 11, 1)).first().contains("solde"))
    }

    @Test fun virement_apparie_avec_la_mauvaise_personne() {
        val d = LocalDate.of(2026, 8, 5)
        val txs = listOf(
            tx(1, -50_000, d, "MICKAEL LOUIS ROTH & STEPHIE To MICKAEL LOUIS ROTH & STEPHIE", kind = TxKind.TRANSFER, group = "g"),
            tx(2, 50_000, d, "Stephie Ponthieux From Stephie P", kind = TxKind.TRANSFER, group = "g"),
            tx(2, 50_000, d, "Mickael Roth From Mickael R", 3),
        )
        assertEquals(listOf(2L to 3L), TransferDetector.swapRepairs(txs))
        // Bien apparié : rien à réparer.
        val ok = listOf(txs[0], txs[2].copy(kind = TxKind.TRANSFER, transferGroupId = "g", categoryId = null), txs[1].copy(kind = TxKind.INCOME, transferGroupId = null))
        assertTrue(TransferDetector.swapRepairs(ok).isEmpty())
    }
}
