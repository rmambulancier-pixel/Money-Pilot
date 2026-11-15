package app.moneypilot

import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.DuplicateFinder
import app.moneypilot.domain.SavingsMoves
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.importing.ImportPlanner
import app.moneypilot.domain.importing.ImportedLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SavingsAndDuplicatesTest {
    private fun t(id: Long, amount: Long, label: String, created: Long, ext: String? = "eb:$id", day: Long = 20_406) =
        TransactionEntity(id, 1, amount, if (amount < 0) TxKind.EXPENSE else TxKind.INCOME, null, label, "", day,
            createdAt = created, externalId = ext, importSource = if (ext != null) "BANK" else null)

    @Test fun libelles_revolut() {
        assertTrue(SavingsMoves.matches("To Compte d'épargne"))
        assertTrue(SavingsMoves.matches("From Compte d'épargne"))
        assertTrue(SavingsMoves.matches("To Savings Account"))
        assertFalse(SavingsMoves.matches("Groupe Merling Torre"))
        assertFalse(SavingsMoves.matches("Google*google*one 01m"))
    }

    @Test fun doublons_entre_deux_imports_seulement() {
        val txs = listOf(
            // lot 1 : deux achats identiques réels le même jour
            t(1, -145, "Groupe Merling Torre", created = 1_000), t(2, -145, "Groupe Merling Torre", created = 1_500),
            t(3, -2199, "Google*google*one 01m", created = 1_000),
            // lot 2 (reconnexion, une heure plus tard) : mêmes opérations réimportées
            t(4, -145, "Groupe Merling Torre", created = 3_600_000), t(5, -145, "Groupe Merling Torre", created = 3_600_100),
            t(6, -2199, "Google*google*one 01m", created = 3_600_000),
        )
        assertEquals(listOf(4L, 5L, 6L), DuplicateFinder.extras(txs).map { it.id }.sorted())
    }

    @Test fun deux_achats_identiques_du_meme_lot_conserves() {
        val txs = listOf(t(1, -145, "Café", created = 1_000), t(2, -145, "Café", created = 1_200))
        assertTrue(DuplicateFinder.extras(txs).isEmpty())
    }

    @Test fun import_reconnu_malgre_nouvelle_reference() {
        val existing = listOf(t(1, -2199, "Google*google*one 01m", created = 1, ext = "eb:ANCIENNE"))
        val lines = listOf(
            ImportedLine("eb:NOUVELLE", LocalDate.ofEpochDay(20_406), -2199, "Google*google*one 01m"),
            ImportedLine("eb:AUTRE", LocalDate.ofEpochDay(20_406), -2199, "Google*google*one 01m"), // 2e abonnement réel
        )
        val plan = ImportPlanner.plan(lines, existing)
        assertEquals(1, plan.count { it.status == ImportPlanner.Status.ALREADY_IMPORTED })
        assertEquals(1, plan.count { it.status == ImportPlanner.Status.NEW })
    }
}
