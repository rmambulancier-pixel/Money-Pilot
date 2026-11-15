package app.moneypilot

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.TransferDetector
import app.moneypilot.domain.TxKind
import org.junit.Assert.assertEquals
import org.junit.Test

class TransferDetectorTest {
    private fun t(id: Long, wallet: Long, amount: Long, day: Long, label: String, src: String? = "BANK", kind: TxKind? = null) =
        TransactionEntity(id, wallet, amount, kind ?: if (amount < 0) TxKind.EXPENSE else TxKind.INCOME, null, label, "", 20_400 + day, importSource = src)

    @Test fun virement_courant_vers_livret_reconnu() {
        val txs = listOf(
            t(1, 1, -20_000, 0, "VIR SEPA VERS LIVRET A"),
            t(2, 2, 20_000, 1, "VIREMENT RECU"),
            t(3, 1, -20_000, 0, "CB LECLERC"),           // même montant mais pas un virement
            t(4, 3, 20_000, 0, "SALAIRE"),               // pas de mot-clé, mais la paire 1-2 est plus proche
        )
        assertEquals(listOf(TransferDetector.Pair(1, 2)), TransferDetector.detect(txs))
    }

    @Test fun pas_de_fusion_sans_indice() {
        val txs = listOf(t(1, 1, -5_000, 0, "CB RESTAURANT"), t(2, 2, 5_000, 0, "REMBOURSEMENT PAUL"))
        assertEquals(emptyList<TransferDetector.Pair>(), TransferDetector.detect(txs))
    }

    @Test fun meme_compte_ou_saisie_manuelle_exclus() {
        val txs = listOf(
            t(1, 1, -1_000, 0, "VIR X"), t(2, 1, 1_000, 0, "VIR X"),             // même portefeuille
            t(3, 1, -2_000, 0, "VIR Y", src = null), t(4, 2, 2_000, 0, "VIR Y"), // saisie manuelle
            t(5, 1, -3_000, 0, "VIR Z"), t(6, 2, 3_000, 5, "VIR Z"),             // 5 jours d'écart
        )
        assertEquals(emptyList<TransferDetector.Pair>(), TransferDetector.detect(txs))
    }

    @Test fun libelles_revolut_personnel_vers_joint() {
        val txs = listOf(
            t(1, 1, -50_000, 0, "To MICKAEL LOUIS ROTH & STEPHIE MARIE-ANTOI"),
            t(2, 2, 50_000, 0, "Mickael Roth From Mickael R"),
            t(3, 1, -2_000, 0, "To Compte d'épargne"),        // épargne : jamais appariée ici
            t(4, 2, 2_000, 0, "Mickael Roth From Mickael R"),
        )
        assertEquals(listOf(TransferDetector.Pair(1, 2)), TransferDetector.detect(txs))
    }

    @Test fun versement_du_conjoint_jamais_apparie() {
        val txs = listOf(
            t(1, 1, -10_000, 0, "To Sergine Weidmann"),
            t(2, 2, 10_000, 0, "Stephie P From Stephie P"),
            t(3, 1, -30_000, 0, "Virement à : MICKAEL LOUIS ROTH & STEPHIE PONTHIEUX"),
            t(4, 2, 30_000, 0, "Virement de : STEPHIE MARIE-ANTOINETTE PONTHIEUX"),
        )
        assertEquals(emptyList<TransferDetector.Pair>(), TransferDetector.detect(txs))
    }
}
