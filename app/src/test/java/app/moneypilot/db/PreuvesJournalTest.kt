package app.moneypilot.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.moneypilot.data.Repository
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.Preuves
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Journal des transmissions sur une vraie base Room : doublon, correction, reprise, identifiant. Exemples inventés. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PreuvesJournalTest {
    private lateinit var db: AppDatabase
    private lateinit var repo: Repository
    private val depuis = LocalDate.parse("2025-12-01")
    private val now = "2026-12-20T17:30:00+01:00"
    private fun day(d: String) = LocalDate.parse(d).toEpochDay()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
        repo = Repository(db)
        runBlocking {
            db.wallets().insert(WalletEntity(1, "Compte courant", WalletType.COURANT, 0))
            db.transactions().insert(TransactionEntity(10, 1, 12_50, TxKind.INCOME, null, "MANGOPAY VINTED 1234567", dateEpochDay = day("2026-12-02")))
            db.transactions().insert(TransactionEntity(11, 1, 23_00, TxKind.INCOME, null, "EBAY S.A R.L.", dateEpochDay = day("2026-12-03")))
            db.transactions().insert(TransactionEntity(12, 1, -40_00, TxKind.EXPENSE, null, "Boulangerie", dateEpochDay = day("2026-12-03")))
        }
    }

    @After fun tearDown() = db.close()

    @Test fun parcoursComplet() = runBlocking {
        val d1 = repo.echangeMouvements(0, depuis, now)
        assertEquals(listOf("nouveau", "nouveau"), d1.evenements.map { it.type })
        assertEquals(setOf(10L, 11L), d1.evenements.map { it.id }.toSet())
        assertTrue(d1.journal.isNotEmpty())
        assertFalse(d1.reprise)
        assertFalse("numéro long masqué", d1.evenements.first { it.id == 10L }.mouvement!!.libelle.contains("1234567"))

        // Deuxième lecture : rien de nouveau, mêmes numéros, même journal.
        val d2 = repo.echangeMouvements(d1.dernierSeq, depuis, now)
        assertTrue(d2.evenements.isEmpty())
        assertEquals(d1.dernierSeq, d2.dernierSeq)
        assertEquals(d1.journal, d2.journal)

        // Reclassement : correction explicite qui cite l'événement remplacé.
        val first = d1.evenements.first { it.id == 11L }
        db.transactions().update(db.transactions().getAll().first { it.id == 11L }.copy(label = "EBAY REMBOURSEMENT", amountCents = -23_00, kind = TxKind.EXPENSE))
        val d3 = repo.echangeMouvements(d2.dernierSeq, depuis, now)
        assertEquals(1, d3.evenements.size)
        assertEquals("correction", d3.evenements.single().type)
        assertEquals(first.seq, d3.evenements.single().remplace)
        assertEquals(Preuves.Nature.REMBOURSEMENT, d3.evenements.single().mouvement!!.nature)

        // Totaux de contrôle de décembre : seule la vente Vinted reste une vente reçue.
        val vinted = d3.totaux.first { it.plateforme == "Vinted" && it.mois == "2026-12" }
        assertEquals(12_50L, vinted.recu)
        assertEquals(1, vinted.ventes)
        assertEquals(0L, d3.totaux.first { it.plateforme == "eBay" }.recu)

        // Étal en avance sur le journal (base effacée ou nouveau téléphone) : reprise signalée.
        assertTrue(repo.echangeMouvements(d3.dernierSeq + 50, depuis, now).reprise)
    }

    @Test fun journalVideSansIdentifiant() = runBlocking {
        db.transactions().deleteAll()
        val d = repo.echangeMouvements(0, depuis, now)
        assertEquals("", d.journal)
        assertEquals(0L, d.dernierSeq)
        assertTrue(d.evenements.isEmpty() && d.totaux.isEmpty())
    }
}
