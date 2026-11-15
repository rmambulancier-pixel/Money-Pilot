package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Insights
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class InsightsTest {
    private val today = LocalDate.of(2026, 11, 15)
    private var id = 1L
    private fun tx(amount: Long, date: LocalDate, label: String, cat: Long?, wallet: Long = 1) =
        TransactionEntity(id++, wallet, amount, if (amount < 0) TxKind.EXPENSE else TxKind.INCOME, cat, label, "", date.toEpochDay())
    private val cats = listOf(
        CategoryEntity(1, "Logement", CategoryKind.EXPENSE, essential = true), CategoryEntity(2, "Loisirs", CategoryKind.EXPENSE),
        CategoryEntity(3, Insights.SAVINGS_CATEGORY, CategoryKind.EXPENSE), CategoryEntity(4, "Salaire", CategoryKind.INCOME),
    )
    private val wallets = listOf(WalletEntity(1, "Courant", WalletType.COURANT, 0), WalletEntity(2, "Livret", WalletType.EPARGNE, 150_000))
    private val txs = (8..10).flatMap { m ->
        listOf(
            tx(200_000, LocalDate.of(2026, m, 1), "Salaire", 4),
            tx(-100_000, LocalDate.of(2026, m, 5), "Loyer", 1),
            tx(-(m - 7) * 30_000L, LocalDate.of(2026, m, 10), "Sorties diverses", 2),   // 300, 600, 900 € : variable
            tx(-1_399, LocalDate.of(2026, m, 20), "Netflix", 2),
            tx(-10_000, LocalDate.of(2026, m, 21), "To Robo portfolio", 3),
        )
    } + tx(-1_399, LocalDate.of(2026, 11, 3), "Netflix", 2)

    @Test fun indicateurs() {
        val r = Insights.report(wallets, cats, txs, emptyList(), today)
        val h = r.health
        assertEquals(3, h.months)
        assertEquals(200_000L, h.avgIncomeCents)
        assertEquals(161_399L, h.avgExpenseCents)          // l'investissement n'est pas une dépense
        assertEquals(10_000L, h.avgInvestedCents)
        assertEquals(19, h.savingsRatePct)
        assertEquals(50, h.needsPct)
        assertEquals(1.5, h.emergencyMonths!!, 0.001)
        assertEquals(19 * 2 + 15 + 15, h.score)
        assertTrue(r.advice.any { it.title.startsWith("Renforcer le matelas") })
        assertEquals(mapOf(1L to 100_000L, 2L to 62_000L), r.budgetSuggestions)
    }

    @Test fun abonnements_detectes_pas_les_achats_variables() {
        val rec = Insights.recurring(txs, today)
        assertEquals(listOf("NETFLIX", "LOYER", "ROBO PORTFOLIO").sorted(), rec.map { it.key }.sorted())
        assertEquals(1_399L, rec.first { it.key == "NETFLIX" }.monthlyCents)
    }

    @Test fun interets_composes() {
        assertEquals(1_200_000L, Insights.futureValue(10_000, 0.0, 10))
        val fv = Insights.futureValue(10_000, 3.0, 10)
        assertTrue(fv in 1_395_000L..1_405_000L) // ≈ 14 009 €
    }
}
