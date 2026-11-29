package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.DateRange
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.StatsEngine
import app.moneypilot.domain.TxKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class PayCycleTest {
    private val cats = listOf(CategoryEntity(id = 1, name = "Salaire", kind = CategoryKind.INCOME), CategoryEntity(id = 2, name = "Alimentation", kind = CategoryKind.EXPENSE))
    private fun tx(d: String, cents: Long, cat: Long? = 1) = TransactionEntity(walletId = 1, amountCents = cents,
        kind = if (cents > 0) TxKind.INCOME else TxKind.EXPENSE, categoryId = cat, label = "x", dateEpochDay = LocalDate.parse(d).toEpochDay())

    private val pay = listOf(tx("2026-08-28", 2_000_00), tx("2026-09-26", 2_000_00), tx("2026-10-28", 2_050_00), tx("2026-11-27", 2_000_00))

    @Test fun detecteLesPaies() {
        val p = PayCycle.detectPaydays(pay + tx("2026-10-03", 30_00), cats)
        assertEquals(listOf("2026-08-28", "2026-09-26", "2026-10-28", "2026-11-27").map(LocalDate::parse), p)
    }

    @Test fun salaireEnDeuxFoisDonneUneSeulePaie() {
        val split = listOf(tx("2026-10-28", 1_200_00), tx("2026-10-30", 900_00), tx("2026-11-27", 1_200_00), tx("2026-11-28", 900_00))
        assertEquals(listOf(LocalDate.parse("2026-10-28"), LocalDate.parse("2026-11-27")), PayCycle.detectPaydays(split, cats))
    }

    @Test fun cycleNommeParSonMois() {
        val today = LocalDate.parse("2026-11-29")
        val cfg = PayCycle.Config(PayCycle.Mode.AUTO, 1, PayCycle.detectPaydays(pay, cats))
        assertEquals(YearMonth.of(2026, 12), PayCycle.monthOf(today, cfg))
        val r = PayCycle.range(YearMonth.of(2026, 12), cfg, today)
        assertEquals(LocalDate.parse("2026-11-27"), r.start)
        assertEquals(LocalDate.parse("2026-12-26"), r.end)
        val nov = PayCycle.range(YearMonth.of(2026, 11), cfg, today)
        assertEquals(DateRange(LocalDate.parse("2026-10-28"), LocalDate.parse("2026-11-26")), nov)
    }

    @Test fun salaireEnRetardAllongeLeCycle() {
        val today = LocalDate.parse("2026-12-29") // paie attendue le 27/12, pas arrivée
        val cfg = PayCycle.Config(PayCycle.Mode.AUTO, 1, PayCycle.detectPaydays(pay, cats))
        val m = PayCycle.monthOf(today, cfg)
        val r = PayCycle.range(m, cfg, today)
        assertTrue(today in r)
        assertEquals(LocalDate.parse("2026-11-27"), r.start)
    }

    @Test fun sansSalaireMoisCivil() {
        val cfg = PayCycle.Config(PayCycle.Mode.AUTO, 1, emptyList())
        assertEquals(PayCycle.calendar(YearMonth.of(2026, 11)), PayCycle.range(YearMonth.of(2026, 11), cfg, LocalDate.parse("2026-11-29")))
    }

    @Test fun jourFixe() {
        val today = LocalDate.parse("2026-11-29")
        val fixed = PayCycle.Config(PayCycle.Mode.FIXED, 25)
        assertEquals(YearMonth.of(2026, 12), PayCycle.monthOf(today, fixed))
        assertEquals(DateRange(LocalDate.parse("2026-11-25"), LocalDate.parse("2026-12-24")), PayCycle.range(YearMonth.of(2026, 12), fixed, today))
        val five = PayCycle.Config(PayCycle.Mode.FIXED, 5)
        assertEquals(DateRange(LocalDate.parse("2026-11-05"), LocalDate.parse("2026-12-04")), PayCycle.range(YearMonth.of(2026, 11), five, today))
    }

    @Test fun calculsSurLeCycle() {
        val r = DateRange(LocalDate.parse("2026-11-27"), LocalDate.parse("2026-12-26"))
        val txs = pay + tx("2026-11-28", -40_00, 2) + tx("2026-11-20", -99_00, 2)
        val s = FinanceEngine.monthSummary(txs, r)
        assertEquals(2_000_00, s.incomeCents)
        assertEquals(40_00, s.expenseCents)
        val rent = RecurringRuleEntity(id = 9, label = "Loyer", kind = TxKind.EXPENSE, amountCents = 600_00, categoryId = null, walletId = 1, dayOfMonth = 5,
            startEpochDay = LocalDate.parse("2026-01-01").toEpochDay())
        val occ = FinanceEngine.occurrences(listOf(rent), txs, r)
        assertEquals(listOf(LocalDate.parse("2026-12-05")), occ.map { it.date })
        val f = FinanceEngine.forecast(txs, listOf(rent), r, LocalDate.parse("2026-11-29"))
        assertEquals(2_000_00 - 40_00 - 600_00, f.projectedCents)
        // 28 jours du 29/11 au 26/12
        assertEquals(f.projectedCents / 28, StatsEngine.safePerDay(f.projectedCents, LocalDate.parse("2026-11-29"), r.end))
    }

    @Test fun libelles() {
        assertEquals("du 27 nov. au 26 déc.", PayCycle.label(DateRange(LocalDate.parse("2026-11-27"), LocalDate.parse("2026-12-26"))))
        assertEquals("", PayCycle.label(PayCycle.calendar(YearMonth.of(2026, 2))))
    }
}
