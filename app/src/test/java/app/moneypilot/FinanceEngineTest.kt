package app.moneypilot

import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FinanceEngineTest {

    private val courant = WalletEntity(id = 1, name = "Courant", type = WalletType.COURANT, initialBalanceCents = 100_000)
    private val epargne = WalletEntity(id = 2, name = "Livret", type = WalletType.EPARGNE, initialBalanceCents = 500_000)
    private val especes = WalletEntity(id = 3, name = "Espèces", type = WalletType.ESPECES, initialBalanceCents = 0)
    private val wallets = listOf(courant, epargne, especes)
    private val nov = YearMonth.of(2026, 11)

    private var nextId = 1L
    private fun tx(wallet: Long, amount: Long, kind: TxKind, date: LocalDate, cat: Long? = null,
                   group: String? = null, rule: Long? = null, deleted: Long? = null) =
        TransactionEntity(id = nextId++, walletId = wallet, amountCents = amount, kind = kind, categoryId = cat,
            label = "t", dateEpochDay = date.toEpochDay(), transferGroupId = group, recurringRuleId = rule, deletedAt = deleted)

    private fun transfer(from: Long, to: Long, amount: Long, date: LocalDate, g: String) = listOf(
        tx(from, -amount, TxKind.TRANSFER, date, group = g),
        tx(to, amount, TxKind.TRANSFER, date, group = g),
    )

    private val d = LocalDate.of(2026, 11, 10)

    @Test fun virement_ne_change_ni_revenus_ni_depenses_ni_total() {
        val txs = transfer(1, 2, 20_000, d, "g1")
        val s = FinanceEngine.monthSummary(txs, nov)
        assertEquals(0L, s.incomeCents)
        assertEquals(0L, s.expenseCents)
        assertEquals(600_000L, FinanceEngine.totalBalance(wallets, txs))
        assertEquals(80_000L, FinanceEngine.walletBalance(courant, txs))
        assertEquals(520_000L, FinanceEngine.walletBalance(epargne, txs))
    }

    @Test fun virement_vers_epargne_reduit_le_disponible() {
        val txs = transfer(1, 2, 20_000, d, "g1")
        // Disponible = courant + espèces, épargne exclue
        assertEquals(80_000L, FinanceEngine.availableBalance(wallets, txs))
    }

    @Test fun resume_mensuel_et_frontieres_de_mois() {
        val txs = listOf(
            tx(1, 250_000, TxKind.INCOME, LocalDate.of(2026, 11, 1)),
            tx(1, -4_550, TxKind.EXPENSE, LocalDate.of(2026, 11, 30)),
            tx(1, -999, TxKind.EXPENSE, LocalDate.of(2026, 10, 31)),   // octobre
            tx(1, -1_000, TxKind.EXPENSE, LocalDate.of(2026, 12, 1)),  // décembre
        )
        val s = FinanceEngine.monthSummary(txs, nov)
        assertEquals(250_000L, s.incomeCents)
        assertEquals(4_550L, s.expenseCents)
        assertEquals(245_450L, s.netCents)
    }

    @Test fun corbeille_exclue_de_tous_les_calculs() {
        val txs = listOf(
            tx(1, -10_000, TxKind.EXPENSE, d, cat = 5, deleted = 123L),
            tx(1, -2_000, TxKind.EXPENSE, d, cat = 5),
        )
        assertEquals(2_000L, FinanceEngine.monthSummary(txs, nov).expenseCents)
        assertEquals(98_000L, FinanceEngine.walletBalance(courant, txs))
        assertEquals(mapOf<Long?, Long>(5L to 2_000L), FinanceEngine.expensesByCategory(txs, nov))
    }

    @Test fun budgets() {
        val txs = listOf(
            tx(1, -30_000, TxKind.EXPENSE, d, cat = 5),
            tx(3, -5_000, TxKind.EXPENSE, d, cat = 5),
            tx(1, -1_000, TxKind.EXPENSE, d, cat = 6),
        )
        val st = FinanceEngine.budgetStatuses(listOf(BudgetEntity(1, 5, 30_000), BudgetEntity(2, 6, 10_000)), txs, nov)
        val alim = st.first { it.categoryId == 5L }
        assertEquals(35_000L, alim.spentCents)
        assertTrue(alim.exceeded)
        assertEquals(-5_000L, alim.remainingCents)
        val other = st.first { it.categoryId == 6L }
        assertFalse(other.exceeded)
        assertEquals(0.1f, other.ratio, 0.0001f)
    }

    private fun rule(id: Long, kind: TxKind, amount: Long, day: Int, start: LocalDate, end: LocalDate? = null, active: Boolean = true) =
        RecurringRuleEntity(id = id, label = "r$id", kind = kind, amountCents = amount, categoryId = null, walletId = 1,
            dayOfMonth = day, startEpochDay = start.toEpochDay(), endEpochDay = end?.toEpochDay(), active = active)

    @Test fun jour_31_ramene_au_dernier_jour_du_mois() {
        val r = rule(1, TxKind.EXPENSE, 50_000, 31, LocalDate.of(2026, 1, 1))
        assertEquals(LocalDate.of(2026, 2, 28), FinanceEngine.occurrenceDate(r, YearMonth.of(2026, 2)))
        assertEquals(LocalDate.of(2028, 2, 29), FinanceEngine.occurrenceDate(r, YearMonth.of(2028, 2)))
        assertEquals(LocalDate.of(2026, 4, 30), FinanceEngine.occurrenceDate(r, YearMonth.of(2026, 4)))
    }

    @Test fun debut_fin_et_inactivite() {
        val credit = rule(1, TxKind.EXPENSE, 20_000, 5, LocalDate.of(2026, 3, 10), end = LocalDate.of(2026, 12, 5))
        assertNull("le 5 mars précède le début", FinanceEngine.occurrenceDate(credit, YearMonth.of(2026, 3)))
        assertEquals(LocalDate.of(2026, 4, 5), FinanceEngine.occurrenceDate(credit, YearMonth.of(2026, 4)))
        assertEquals(LocalDate.of(2026, 12, 5), FinanceEngine.occurrenceDate(credit, YearMonth.of(2026, 12)))
        assertNull(FinanceEngine.occurrenceDate(credit, YearMonth.of(2027, 1)))
        assertNull(FinanceEngine.occurrenceDate(credit.copy(active = false), YearMonth.of(2026, 6)))
    }

    @Test fun reste_a_vivre_previsionnel() {
        val loyer = rule(10, TxKind.EXPENSE, 60_000, 5, LocalDate.of(2026, 1, 1))
        val netflix = rule(11, TxKind.EXPENSE, 1_399, 20, LocalDate.of(2026, 1, 1))
        val salaire = rule(12, TxKind.INCOME, 210_000, 28, LocalDate.of(2026, 1, 1))
        val txs = listOf(
            // loyer payé, lié à la règle
            tx(1, -60_000, TxKind.EXPENSE, LocalDate.of(2026, 11, 5), rule = 10),
            tx(1, -15_000, TxKind.EXPENSE, LocalDate.of(2026, 11, 8)),
            tx(1, 30_000, TxKind.INCOME, LocalDate.of(2026, 11, 2)),
        )
        val f = FinanceEngine.forecast(txs, listOf(loyer, netflix, salaire), nov)
        assertEquals(30_000L - 75_000L, f.realCents)
        assertEquals(1_399L, f.pendingExpenseCents)
        assertEquals(210_000L, f.pendingIncomeCents)
        assertEquals(-45_000L + 210_000L - 1_399L, f.projectedCents)
    }

    @Test fun echeance_payee_puis_mise_a_la_corbeille_redevient_due() {
        val loyer = rule(10, TxKind.EXPENSE, 60_000, 5, LocalDate.of(2026, 1, 1))
        val paid = listOf(tx(1, -60_000, TxKind.EXPENSE, LocalDate.of(2026, 11, 5), rule = 10, deleted = 1L))
        assertFalse(FinanceEngine.isPaid(loyer, nov, paid))
    }

    @Test fun prochaines_echeances_sur_deux_mois() {
        val r = rule(1, TxKind.EXPENSE, 1_000, 3, LocalDate.of(2026, 1, 1))
        val up = FinanceEngine.upcoming(listOf(r), emptyList(), LocalDate.of(2026, 11, 14))
        assertEquals(listOf(LocalDate.of(2026, 11, 3), LocalDate.of(2026, 12, 3)), up.map { it.date })
    }

    @Test fun controle_integrite_des_virements() {
        val ok = transfer(1, 2, 5_000, d, "ok")
        assertTrue(FinanceEngine.brokenTransferGroups(ok).isEmpty())
        val unbalanced = listOf(tx(1, -5_000, TxKind.TRANSFER, d, group = "x"), tx(2, 4_000, TxKind.TRANSFER, d, group = "x"))
        assertEquals(listOf("x"), FinanceEngine.brokenTransferGroups(unbalanced))
        val orphan = listOf(tx(1, -5_000, TxKind.TRANSFER, d, group = "y"))
        assertEquals(listOf("y"), FinanceEngine.brokenTransferGroups(orphan))
        val halfDeleted = listOf(tx(1, -5_000, TxKind.TRANSFER, d, group = "z", deleted = 1L), tx(2, 5_000, TxKind.TRANSFER, d, group = "z"))
        assertEquals(listOf("z"), FinanceEngine.brokenTransferGroups(halfDeleted))
    }

    @Test fun portefeuille_archive_exclu_du_total_mais_solde_conserve() {
        val archived = especes.copy(archived = true, initialBalanceCents = 3_000)
        val ws = listOf(courant, epargne, archived)
        assertEquals(600_000L, FinanceEngine.totalBalance(ws, emptyList()))
        assertEquals(3_000L, FinanceEngine.walletBalance(archived, emptyList()))
    }
}
