package app.moneypilot

import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletMerge
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Test

class WalletMergeTest {
    private fun t(id: Long, w: Long, amount: Long, label: String, day: Long, ext: String) =
        TransactionEntity(id, w, amount, if (amount < 0) TxKind.EXPENSE else TxKind.INCOME, null, label, "", day, externalId = ext, importSource = "BANK")

    private val txs = listOf(
        t(1, 3, -2199, "Google One", 1, "eb:A1"), t(2, 3, -145, "Merling", 1, "eb:A2"), t(3, 3, -145, "Merling", 1, "eb:A3"), t(4, 3, 704, "From Compte d'épargne", 1, "eb:A4"),
        // reconnexion : mêmes opérations, autres références, + une nouvelle
        t(11, 5, -2199, "Google One", 1, "eb:B1"), t(12, 5, -145, "Merling", 1, "eb:B2"), t(13, 5, -145, "Merling", 1, "eb:B3"), t(14, 5, 704, "From Compte d'épargne", 1, "eb:B4"),
        t(15, 5, -999, "Nouvelle", 2, "eb:B5"),
    )
    private val wallets = listOf(
        WalletEntity(3, "Mickael Roth", WalletType.COURANT, 0), WalletEntity(5, "Mickael Roth", WalletType.COURANT, 0),
        WalletEntity(7, "Autre", WalletType.COURANT, 0),
    )

    @Test fun detection_et_choix_du_portefeuille_relie_le_plus_recent() {
        val links = listOf(
            BankLinkEntity(1, "u-old", 3, "Revolut", "x", "FR76 •••• 7538", "s1", validUntilMillis = 100),
            BankLinkEntity(2, "u-new", 5, "Revolut", "x", "FR76 •••• 7538", "s2", validUntilMillis = 200),
        )
        val s = WalletMerge.suggestions(wallets, txs, links)
        assertEquals(1, s.size)
        assertEquals(5L, s[0].keep.id)
        assertEquals(3L, s[0].remove.id)
        assertEquals(4, s[0].overlap)
    }

    @Test fun plan_ecarte_les_doublons_un_a_un() {
        val p = WalletMerge.plan(keep = 5, remove = 3, txs = txs)
        assertEquals(listOf(1L, 2L, 3L, 4L), p.dropIds)
        assertEquals(emptyList<Long>(), p.moveIds)
        val p2 = WalletMerge.plan(keep = 3, remove = 5, txs = txs)
        assertEquals(listOf(15L), p2.moveIds)
    }

    @Test fun noms_lisibles() {
        assertEquals("Revolut Joint", WalletMerge.friendlyName("Revolut", "MICKAEL LOUIS ROTH & STEPHIE MARIE-ANTOI"))
        assertEquals("Revolut Personnel", WalletMerge.friendlyName("Revolut", "Mickael Roth"))
        assertEquals("Compte de dépôt", WalletMerge.friendlyName("BNP", "Compte de dépôt"))
    }
}
