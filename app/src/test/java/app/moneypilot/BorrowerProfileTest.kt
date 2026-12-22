package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.BorrowerProfile
import app.moneypilot.domain.BorrowerProfile.Level
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class BorrowerProfileTest {
    private val today = LocalDate.of(2026, 11, 15)
    private var id = 1L
    private fun tx(amount: Long, date: LocalDate, label: String, cat: Long? = null, wallet: Long = 1, kind: TxKind? = null) =
        TransactionEntity(id++, wallet, amount, kind ?: if (amount < 0) TxKind.EXPENSE else TxKind.INCOME, cat, label, "", date.toEpochDay())
    private val cats = listOf(CategoryEntity(1, "Logement", CategoryKind.EXPENSE, essential = true), CategoryEntity(2, "Crédits", CategoryKind.EXPENSE, essential = true),
        CategoryEntity(3, "Salaire", CategoryKind.INCOME), CategoryEntity(4, "Loisirs", CategoryKind.EXPENSE))
    private val wallets = listOf(WalletEntity(1, "Courant", WalletType.COURANT, 50_000), WalletEntity(2, "Livret", WalletType.EPARGNE, 0))
    private fun months(extra: (Int) -> List<TransactionEntity> = { emptyList() }) = (8..10).flatMap { m ->
        listOf(tx(250_000, LocalDate.of(2026, m, 1), "Salaire", 3), tx(-60_000, LocalDate.of(2026, m, 5), "Loyer", 1),
            tx(-15_000, LocalDate.of(2026, m, 6), "Echeance pret auto", 2), tx(-100_000, LocalDate.of(2026, m, 15), "Courses", 4)) + extra(m)
    }

    @Test fun dossier_sain() {
        val p = BorrowerProfile.compute(wallets, cats, months(), today)
        assertEquals(3, p.months)
        assertEquals(30, p.debtRatioPct)                 // (600 + 150) / 2 500
        assertEquals(175_000L, p.remainingCents)
        assertEquals(0, p.overdraftDays)
        assertEquals(0, p.incidents)
        assertEquals("Dossier solide", p.verdict)
        assertEquals(6, p.good)
    }

    @Test fun fractionne_incident_et_jeux_comptes() {
        val p = BorrowerProfile.compute(wallets, cats, months { m ->
            listOf(tx(-20_000, LocalDate.of(2026, m, 8), "Alma 2/4 Darty", 4), tx(-800, LocalDate.of(2026, m, 9), "Commission d'intervention"),
                tx(-3_000, LocalDate.of(2026, m, 10), "FDJ Bourg en Bresse", 4))
        }, today)
        assertEquals(38, p.debtRatioPct)                  // (600 + 150 + 200) / 2 500
        assertEquals(3, p.incidents)
        assertEquals(Level.BAD, p.criteria.first { it.title == "Taux d'endettement" }.level)
        assertTrue(p.criteria.any { it.title == "Jeux d'argent" && it.level == Level.WATCH })
        assertEquals("Dossier fragile", p.verdict)
    }

    @Test fun jours_a_decouvert_et_virements_internes() {
        val txs = listOf(
            tx(-70_000, today.minusDays(10), "Garage"),                                   // 500 − 700 = −200
            tx(30_000, today.minusDays(7), "From Livret", kind = TxKind.TRANSFER),        // remonte à +100 : 3 jours sous zéro
            tx(-999_999, today.minusDays(9), "Achat", wallet = 2),                        // l'épargne ne compte pas
        )
        assertEquals(3, BorrowerProfile.overdraftDays(wallets, txs, today))
    }

    @Test fun sans_historique() {
        val p = BorrowerProfile.compute(wallets, cats, emptyList(), today)
        assertEquals(0, p.months); assertTrue(p.criteria.isEmpty())
    }
}
