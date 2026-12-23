package app.moneypilot.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.data.db.MigrationBackup
import app.moneypilot.data.db.PlannedExpenseEntity
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Migration 4 → 5 (dépenses à prévoir, paiements de Coffre) : additive, données conservées, copie avant. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MigrationV5Test {
    @get:Rule val tmp = TemporaryFolder()

    private fun schema(v: Int) = JSONObject(File("schemas/app.moneypilot.data.db.AppDatabase/$v.json").readText()).getJSONObject("database")
    private fun tables(v: Int) = schema(v).getJSONArray("entities").let { a -> (0 until a.length()).map(a::getJSONObject).associate { it.getString("tableName") to it.getString("createSql") } }

    @Test fun migrationAdditiveSansPerte() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val name = "migration-v5.db"
        val file = ctx.getDatabasePath(name).also { it.parentFile?.mkdirs(); it.delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema(4).getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i); val table = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                e.optJSONArray("indices")?.let { idx -> for (k in 0 until idx.length()) db.execSQL(idx.getJSONObject(k).getString("createSql").replace("\${TABLE_NAME}", table)) }
            }
            val setup = schema(4).getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO wallets (id, name, type, initial_balance_cents, archived, created_at) VALUES (1, 'Compte courant', 'COURANT', 12345, 0, 0)")
            db.execSQL("INSERT INTO transactions (id, wallet_id, amount_cents, kind, category_id, label, note, date_epoch_day, deleted_at, created_at, updated_at) " +
                "VALUES (7, 1, -1250, 'EXPENSE', NULL, 'EXEMPLE', '', 20425, NULL, 0, 0)")
            db.execSQL("INSERT INTO goals (id, name, target_cents, wallet_id, saved_cents, deadline_epoch_day, archived) VALUES (3, 'Vacances', 50000, NULL, 1000, NULL, 0)")
            db.version = 4
        }
        val room = Room.databaseBuilder(ctx, AppDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            room.openHelper.writableDatabase // migration et vérification du schéma par Room
            runBlocking {
                assertEquals(12_345L, room.wallets().getAll().single().initialBalanceCents)
                assertEquals(-1_250L, room.transactions().getAll().single().amountCents)
                assertEquals("Vacances", room.goals().getAll().single().name)
                assertTrue(room.planned().getAll().isEmpty())
                val noel = PlannedExpenseEntity(name = "Noël", amountCents = 300_00, dateEpochDay = 21_000)
                room.planned().upsert(noel)
                room.planned().upsert(room.planned().getAll().single().copy(paidCents = 40_00))
                assertEquals("modifiée, pas doublée", 40_00L, room.planned().getAll().single().paidCents)
                room.coffrePayments().insertAll(listOf(CoffrePaymentEntity("coffre-1", "Cantine", 21_001, null)))
                assertEquals(null, room.coffrePayments().getAll().single().amountCents)
            }
        } finally { room.close() }
    }

    /** Aucune table existante n'est touchée : l'ancienne base reste lisible telle quelle dans la copie d'avant migration. */
    @Test fun seulementDeuxTablesDePlus() {
        val avant = tables(4); val apres = tables(5)
        assertEquals(setOf("planned_expenses", "coffre_payments"), apres.keys - avant.keys)
        assertEquals(avant, apres.filterKeys { it in avant })
    }

    @Test fun copieDeLaVersion4SansToucherALaPrecedente() {
        val dir = tmp.newFolder()
        // Téléphone déjà passé par la migration précédente : sa copie et son marqueur sont là.
        val ancienne = File(dir, "${AppDatabase.FILE_NAME}.avant-v4").apply { writeBytes(byteArrayOf(4)) }
        File(dir, "${AppDatabase.FILE_NAME}.v4").writeBytes(ByteArray(0))
        File(dir, AppDatabase.FILE_NAME).writeBytes(byteArrayOf(1, 2, 3))
        assertTrue("base en version 4 : copiée avant la migration", MigrationBackup.beforeOpen(dir))
        assertEquals("${AppDatabase.FILE_NAME}.avant-v5", MigrationBackup.copyOf(dir).name)
        assertArrayEquals(byteArrayOf(1, 2, 3), MigrationBackup.copyOf(dir).readBytes())
        assertArrayEquals("la copie précédente reste", byteArrayOf(4), ancienne.readBytes())
    }
}
