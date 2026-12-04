package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.DateRange
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.SafeToSpend
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class V0120Test {
    private val cats = listOf(CategoryEntity(1, "Salaire", CategoryKind.INCOME), CategoryEntity(2, "Courses", CategoryKind.EXPENSE))
    private var id = 1L
    private fun tx(d: String, cents: Long, cat: Long) = TransactionEntity(id++, 1, cents, if (cents > 0) TxKind.INCOME else TxKind.EXPENSE, cat, "x",
        dateEpochDay = LocalDate.parse(d).toEpochDay())
    private fun rent(day: Int) = RecurringRuleEntity(9, "Loyer", TxKind.EXPENSE, 500_00, null, 1, day, LocalDate.parse("2026-01-01").toEpochDay())

    /** Compte à 0 € en début d'historique : le solde est la somme des opérations + le solde initial donné. */
    private fun wallet(initial: Long) = listOf(WalletEntity(1, "Courant", WalletType.COURANT, initial))

    @Test fun parJourEnMilieuDePeriode() {
        val today = LocalDate.parse("2026-11-13")
        val txs = listOf(tx("2026-10-03", 2_000_00, 1), tx("2026-11-03", 2_000_00, 1), tx("2026-11-05", -500_00, 2))
        val cfg = PayCycle.Config(PayCycle.Mode.AUTO, 1, PayCycle.detectPaydays(txs, cats))
        val period = PayCycle.range(PayCycle.monthOf(today, cfg), cfg, today)
        assertEquals(DateRange(LocalDate.parse("2026-11-03"), LocalDate.parse("2026-12-02")), period)
        // Budget : 2 000 − 500 − loyer du 20 (500) = 1 000 €. Trésorerie : beaucoup plus. On garde 1 000 €.
        val s = SafeToSpend.compute(wallet(10_000_00), txs, listOf(rent(20)), period, today, cfg)
        assertEquals(SafeToSpend.Mode.PER_DAY, s.mode)
        assertEquals(1_000_00L, s.totalCents)
        assertEquals(1_000_00L / 20, s.shownCents) // 20 jours du 13/11 au 2/12
    }

    @Test fun paieEnRetardMontreLeTotalATenir() {
        val today = LocalDate.parse("2026-12-04")
        val txs = listOf(tx("2026-10-03", 2_000_00, 1), tx("2026-11-03", 2_000_00, 1), tx("2026-11-10", -700_00, 2))
        val cfg = PayCycle.Config(PayCycle.Mode.AUTO, 1, PayCycle.detectPaydays(txs, cats))
        val period = PayCycle.range(PayCycle.monthOf(today, cfg), cfg, today)
        val s = SafeToSpend.compute(wallet(0), txs, emptyList(), period, today, cfg)
        assertEquals(SafeToSpend.Mode.UNTIL_PAY, s.mode)
        assertTrue(s.next!!.late)
        assertEquals(1_300_00L, s.shownCents) // et non 1 300 € « par jour »
    }

    @Test fun reserveQuandLesRevenusSontDepenses() {
        val today = LocalDate.parse("2026-11-20")
        val txs = listOf(tx("2026-11-03", 1_000_00, 1), tx("2026-11-10", -1_200_00, 2))
        val cfg = PayCycle.Config(PayCycle.Mode.CALENDAR)
        val period = PayCycle.calendar(java.time.YearMonth.of(2026, 11))
        val s = SafeToSpend.compute(wallet(3_000_00), txs, emptyList(), period, today, cfg)
        assertEquals(SafeToSpend.Mode.RESERVE, s.mode)
        assertEquals(2_800_00L, s.shownCents)
    }

    @Test fun rienQuandLesEcheancesDepassentLesComptes() {
        val today = LocalDate.parse("2026-11-20")
        val txs = listOf(tx("2026-11-03", 1_000_00, 1), tx("2026-11-10", -1_200_00, 2))
        val s = SafeToSpend.compute(wallet(0), txs, listOf(rent(25)), PayCycle.calendar(java.time.YearMonth.of(2026, 11)), today, PayCycle.Config(PayCycle.Mode.CALENDAR))
        assertEquals(SafeToSpend.Mode.NOTHING, s.mode)
        assertEquals(0L, s.shownCents)
    }

    @Test fun montantALEuroPres() {
        assertEquals("1\u202F175\u00A0€", Money.formatWhole(1_174_60))
        assertEquals("−3 €", Money.formatWhole(-3_27))
    }
}
