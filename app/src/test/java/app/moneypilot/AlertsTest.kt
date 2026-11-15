package app.moneypilot

import app.moneypilot.data.backup.BackupContent
import app.moneypilot.data.backup.BackupFile
import app.moneypilot.data.backup.BackupMapper
import app.moneypilot.data.db.*
import app.moneypilot.domain.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AlertsTest {
    private val today = LocalDate.of(2026, 11, 15)
    private val wallets = listOf(WalletEntity(1, "Courant", WalletType.COURANT, 10_000))
    private val cats = listOf(CategoryEntity(1, "Loisirs", CategoryKind.EXPENSE))

    @Test fun alertes() {
        val txs = listOf(TransactionEntity(1, 1, -6_000, TxKind.EXPENSE, 1, "Ciné", "", today.toEpochDay()))
        val rules = listOf(
            RecurringRuleEntity(1, "Loyer", TxKind.EXPENSE, 30_000, null, 1, 16, LocalDate.of(2026, 1, 1).toEpochDay()),
            RecurringRuleEntity(2, "Netflix", TxKind.EXPENSE, 1_399, null, 1, 28, LocalDate.of(2026, 1, 1).toEpochDay()),
        )
        val links = listOf(BankLinkEntity(1, "u", 1, "Revolut", "x", "FR", "s", validUntilMillis = 3L * 86_400_000))
        val a = Alerts.compute(wallets, cats, txs, listOf(BudgetEntity(1, 1, 5_000)), rules, links, today, nowMillis = 0)
        assertTrue(a.any { it.startsWith("Budget Loisirs dépassé de 10,00") })
        assertTrue(a.any { it.startsWith("Loyer : 300,00") && it.endsWith("le 16/11") })
        assertTrue(a.none { it.startsWith("Netflix") })                       // le 28 : trop loin
        assertTrue(a.any { it.startsWith("Solde disponible (40,00") })        // 100 − 60 = 40 € < 313,99 € à payer
        assertTrue(a.any { it == "Accès bancaire Revolut à renouveler" })
        assertTrue(Alerts.compute(wallets, cats, emptyList(), emptyList(), emptyList(), emptyList(), today, 0).isEmpty())
    }

    @Test fun operation_sortie_d_un_virement_jamais_reappariee() {
        fun t(id: Long, w: Long, a: Long, label: String, note: String = "") =
            TransactionEntity(id, w, a, if (a < 0) TxKind.EXPENSE else TxKind.INCOME, null, label, note, 20_400, importSource = "BANK")
        val pair = listOf(t(1, 1, -5_000, "To Mickael R"), t(2, 2, 5_000, "Mickael Roth From Mickael R"))
        assertEquals(1, TransferDetector.detect(pair).size)
        val marked = listOf(pair[0].copy(note = TransferDetector.NO_TRANSFER_MARK), pair[1])
        assertEquals(0, TransferDetector.detect(marked).size)
        assertTrue(SavingsMoves.candidates(listOf(t(3, 1, -100, "To Compte d'épargne", TransferDetector.NO_TRANSFER_MARK))).isEmpty())
    }

    @Test fun reglages_dans_la_sauvegarde() {
        val c = BackupContent(wallets, cats, emptyList(), emptyList(), emptyList(), settings = mapOf("savings_wallet_id" to "7"))
        val json = BackupFile.json.encodeToString(BackupFile.serializer(), BackupMapper.toFile(c, "0.5.0", 1L))
        assertEquals("7", BackupMapper.toContent(BackupFile.json.decodeFromString(BackupFile.serializer(), json)).settings["savings_wallet_id"])
    }

    @Test fun apports_au_compte_joint() {
        val w = listOf(WalletEntity(1, "Perso", WalletType.COURANT, 0), WalletEntity(2, "MICKAEL & STEPHIE", WalletType.COURANT, 0))
        assertEquals(2L, JointShare.jointWallet(w)?.id)
        fun t(id: Long, a: Long, kind: TxKind, label: String) = TransactionEntity(id, 2, a, kind, null, label, "", today.toEpochDay())
        val txs = listOf(
            t(1, 168_200, TxKind.TRANSFER, "Mickael Roth From Mickael R"), t(2, 50_000, TxKind.INCOME, "Virement de : STEPHIE MARIE PONTHIEUX"),
            t(3, 18_700, TxKind.INCOME, "Paiement envoyé par MME STEPHIE PONTHIEUX"), t(4, 1_000, TxKind.INCOME, "Recharge sur Google Pay via *5852"),
            t(5, -30_000, TxKind.EXPENSE, "To Guy"),
        )
        val p = JointShare.contributions(txs, 2, StatsEngine.range(PeriodType.MONTH, today))
        assertEquals(listOf("Toi (depuis tes comptes)" to 168_200L, "Stephie" to 68_700L, "Recharges et autres" to 1_000L), p.map { it.who to it.cents })
    }
}
