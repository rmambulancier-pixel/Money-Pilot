package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Insights
import app.moneypilot.domain.Money
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class CoachDetailTest {
    private val today = LocalDate.of(2026, 11, 19)
    private var id = 1L
    private fun tx(amount: Long, date: LocalDate, label: String, cat: Long? = null, kind: TxKind? = null) =
        TransactionEntity(id++, 1, amount, kind ?: if (amount < 0) TxKind.EXPENSE else TxKind.INCOME, cat, label, "", date.toEpochDay())
    private val cats = listOf(CategoryEntity(1, "Assurances", CategoryKind.EXPENSE, essential = true), CategoryEntity(2, "Loisirs", CategoryKind.EXPENSE),
        CategoryEntity(3, "Alimentation", CategoryKind.EXPENSE, essential = true), CategoryEntity(4, "Salaire", CategoryKind.INCOME))
    private val wallets = listOf(WalletEntity(1, "Courant", WalletType.COURANT, 0))

    @Test fun detail_mensuel_et_periode() {
        val txs = listOf(
            tx(300_000, LocalDate.of(2026, 8, 1), "Salaire", 4), tx(-340_000, LocalDate.of(2026, 8, 10), "Courses", 3),
            tx(300_000, LocalDate.of(2026, 9, 1), "Salaire", 4), tx(-290_000, LocalDate.of(2026, 9, 10), "Courses", 3),
            tx(300_000, LocalDate.of(2026, 10, 1), "Salaire", 4), tx(-330_000, LocalDate.of(2026, 10, 10), "Courses", 3),
            tx(50_000, LocalDate.of(2026, 10, 3), "From Livret", kind = TxKind.TRANSFER),          // virement interne : ignoré
            tx(-999_999, LocalDate.of(2026, 11, 5), "Mois en cours", 3),                           // mois en cours : ignoré
        )
        val h = Insights.report(wallets, cats, txs, emptyList(), today).health
        assertEquals(listOf(YearMonth.of(2026, 8), YearMonth.of(2026, 9), YearMonth.of(2026, 10)), h.monthly.map { it.month })
        assertEquals(listOf(-40_000L, 10_000L, -30_000L), h.monthly.map { it.netCents })
        assertEquals("août à octobre 2026", h.period)
        val advice = Insights.report(wallets, cats, txs, emptyList(), today).advice.first()
        assertEquals("Tu dépenses plus que tu ne gagnes", advice.title)
        assertTrue(advice.text.contains("août à octobre 2026"))
    }

    @Test fun petit_ecart_nest_pas_un_deficit() {
        val txs = (8..10).flatMap { m -> listOf(tx(300_000, LocalDate.of(2026, m, 1), "Salaire", 4), tx(-302_000, LocalDate.of(2026, m, 10), "Courses", 3)) }
        assertFalse(Insights.report(wallets, cats, txs, emptyList(), today).advice.any { it.title == "Tu dépenses plus que tu ne gagnes" })
        assertEquals("décembre 2025 à février 2026", Insights.periodLabel(listOf(YearMonth.of(2026, 2), YearMonth.of(2025, 12), YearMonth.of(2026, 1))))
    }

    @Test fun hausses_de_prix() {
        val txs = (5..10).map { m -> tx(-1_349, LocalDate.of(2026, m, 12), "Netflix.com", 2) } + tx(-1_499, LocalDate.of(2026, 11, 12), "Netflix.com", 2) +
            // assurance : légères variations puis hausse
            listOf(3_770L, 3_770L, 3_790L).mapIndexed { i, a -> tx(-a, LocalDate.of(2026, 8 + i, 5), "Coverd", 1) } + tx(-4_600, LocalDate.of(2026, 11, 5), "Coverd", 1) +
            // courses : montants qui varient, pas une hausse de prix
            listOf(5_000L, 5_000L, 5_000L, 6_500L).mapIndexed { i, a -> tx(-a, LocalDate.of(2026, 8 + i, 7), "Station Sauvage", 3) } +
            // abonnement stable : rien
            (6..11).map { m -> tx(-999, LocalDate.of(2026, m, 2), "Google One", 2) }
        val p = Insights.priceIncreases(txs, cats, today)
        assertEquals(listOf("COVERD", "NETFLIX"), p.map { it.key })
        val n = p.first { it.key == "NETFLIX" }
        assertEquals(1_349L, n.beforeCents); assertEquals(1_499L, n.afterCents); assertEquals(11, n.pct); assertEquals(1_800L, n.yearlyExtraCents)
        val alerts = Alerts.compute(wallets, cats, txs, emptyList(), emptyList(), emptyList(), today, 0)
        assertTrue(alerts.toString(), alerts.any { it.startsWith("Hausse de prix : Netflix.com passe de ${Money.format(1_349)} à ${Money.format(1_499)} (+11 %") })
    }
}
