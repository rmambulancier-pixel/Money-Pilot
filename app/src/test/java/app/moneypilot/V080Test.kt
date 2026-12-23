package app.moneypilot

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.diag.Diagnostics
import app.moneypilot.domain.InvestMoves
import app.moneypilot.domain.SavingsMoves
import app.moneypilot.domain.TxKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class V080Test {
    @Test fun mouvements_de_placements() {
        listOf("To Robo portfolio", "From Robo portfolio", "To investment account", "Exchanged to XAU", "Exchanged to EUR", "To margin trading account")
            .forEach { assertTrue(it, InvestMoves.matches(it)) }
        listOf("To Compte d'épargne", "Gérard Fontaine To Gérard Fontaine", "Intérêts Robo", "Carrefour").forEach { assertFalse(it, InvestMoves.matches(it)) }
        // L'épargne et les placements ne se marchent pas dessus.
        assertFalse(SavingsMoves.matches("To Robo portfolio"))
    }

    @Test fun gain_des_placements() {
        val d = LocalDate.of(2026, 11, 1).toEpochDay()
        val legs = listOf(
            TransactionEntity(1, 9, 3_000, TxKind.TRANSFER, null, "To investment account", "", d, transferGroupId = "a"),
            TransactionEntity(2, 9, 1_000, TxKind.TRANSFER, null, "Exchanged to XAU", "", d, transferGroupId = "b"),
            TransactionEntity(3, 9, -668, TxKind.TRANSFER, null, "Exchanged to EUR", "", d, transferGroupId = "c"),
        )
        val s = InvestMoves.summary(9, 3_865, legs)
        assertEquals(4_000L, s.depositedCents); assertEquals(668L, s.withdrawnCents); assertEquals(3_332L, s.netInCents); assertEquals(533L, s.gainCents)
    }

    @Test fun journal_technique() {
        val v = Diagnostics.time("test calcul") { 41 + 1 }
        assertEquals(42, v)
        Diagnostics.error("test erreur", "x".repeat(500))
        val ev = Diagnostics.snapshot()
        assertTrue(ev.any { it.name == "test calcul" && it.ms != null })
        assertEquals(300, ev.last { it.name == "test erreur" }.detail!!.length)
    }
}
