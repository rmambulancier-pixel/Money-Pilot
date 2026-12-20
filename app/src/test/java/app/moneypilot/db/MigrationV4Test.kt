package app.moneypilot.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.data.db.EtalJournalEntity
import app.moneypilot.data.db.MigrationBackup
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Migration 3 → 4 (journal des transmissions à Étal, Coffre#34) : additive, données conservées, copie avant. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MigrationV4Test {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun migrationAdditiveSansPerte() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val name = "migration-v4.db"
        val file = ctx.getDatabasePath(name).also { it.parentFile?.mkdirs(); it.delete() }
        // Base en version 3, construite à partir du schéma exporté de la version 3.
        val schema = JSONObject(File("schemas/app.moneypilot.data.db.AppDatabase/3.json").readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                val table = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                e.optJSONArray("indices")?.let { idx -> for (k in 0 until idx.length()) db.execSQL(idx.getJSONObject(k).getString("createSql").replace("\${TABLE_NAME}", table)) }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO wallets (id, name, type, initial_balance_cents, archived, created_at) VALUES (1, 'Compte courant', 'COURANT', 0, 0, 0)")
            db.execSQL("INSERT INTO transactions (id, wallet_id, amount_cents, kind, category_id, label, note, date_epoch_day, deleted_at, created_at, updated_at) " +
                "VALUES (7, 1, 1250, 'INCOME', NULL, 'MANGOPAY VINTED', '', 20425, NULL, 0, 0)")
            db.version = 3
        }

        val room = Room.databaseBuilder(ctx, AppDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            room.openHelper.writableDatabase // migration et vérification du schéma par Room
            runBlocking {
                val txs = room.transactions().getAll()
                assertEquals(1, txs.size)
                assertEquals(7L, txs.single().id)
                assertEquals(1250L, txs.single().amountCents)
                assertEquals(1, room.wallets().getAll().size)
                val j = room.etalJournal()
                assertEquals(0L, j.lastSeq())
                j.insert(EtalJournalEntity(mouvementId = 7, type = "nouveau", json = "{}"))
                j.insert(EtalJournalEntity(mouvementId = 7, type = "correction", remplace = 1, json = "{}"))
                assertEquals(listOf(2L), j.latest().map { it.seq })
                assertEquals(listOf(2L), j.after(1, 10).map { it.seq })
            }
        } finally { room.close() }
    }

    @Test fun copieAvantMigrationUneSeuleFois() {
        val dir = tmp.newFolder()
        assertFalse("nouvelle installation : rien à copier", MigrationBackup.beforeOpen(dir))
        val db = File(dir, AppDatabase.FILE_NAME).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        File(dir, AppDatabase.FILE_NAME + "-wal").writeBytes(byteArrayOf(4))
        assertTrue(MigrationBackup.beforeOpen(dir))
        assertArrayEquals(byteArrayOf(1, 2, 3), MigrationBackup.copyOf(dir).readBytes())
        assertArrayEquals(byteArrayOf(4), MigrationBackup.copyOf(dir, "-wal").readBytes())
        MigrationBackup.afterOpen(dir)
        db.writeBytes(byteArrayOf(9))
        assertFalse("déjà migrée : pas de nouvelle copie", MigrationBackup.beforeOpen(dir))
        assertArrayEquals("la copie d'origine n'est jamais écrasée", byteArrayOf(1, 2, 3), MigrationBackup.copyOf(dir).readBytes())
    }

    @Test fun installationNeuveMarqueeSansCopie() {
        val dir = tmp.newFolder()
        MigrationBackup.beforeOpen(dir)
        File(dir, AppDatabase.FILE_NAME).writeBytes(byteArrayOf(1)) // créée par Room à l'ouverture
        MigrationBackup.afterOpen(dir)
        assertFalse(MigrationBackup.beforeOpen(dir))
        assertFalse(MigrationBackup.copyOf(dir).exists())
    }

    @Test fun copieRateeNeLaissePasDeSauvegardeEtBloqueLaMigration() {
        val dir = tmp.newFolder()
        File(dir, AppDatabase.FILE_NAME).writeBytes(byteArrayOf(1, 2, 3))
        File(dir, AppDatabase.FILE_NAME + "-wal").writeBytes(byteArrayOf(4))
        // Destination du journal occupée par un dossier non vide : le renommage échoue.
        File(MigrationBackup.copyOf(dir, "-wal"), "x").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(0)) }
        val e = runCatching { MigrationBackup.beforeOpen(dir) }.exceptionOrNull()
        assertTrue(e is java.io.IOException)
        assertFalse("pas de copie principale : la copie n'est pas considérée comme faite", MigrationBackup.copyOf(dir).exists())
        assertFalse(File(MigrationBackup.copyOf(dir).path + ".tmp").exists())
        assertArrayEquals("base intacte", byteArrayOf(1, 2, 3), File(dir, AppDatabase.FILE_NAME).readBytes())
    }

    @Test fun copiePartielleDUneTentativePrecedenteRefaite() {
        val dir = tmp.newFolder()
        File(dir, AppDatabase.FILE_NAME).writeBytes(byteArrayOf(1, 2, 3))
        File(MigrationBackup.copyOf(dir).path + ".tmp").writeBytes(byteArrayOf(1))   // reste d'un arrêt brutal
        assertTrue(MigrationBackup.beforeOpen(dir))
        assertArrayEquals(byteArrayOf(1, 2, 3), MigrationBackup.copyOf(dir).readBytes())
        assertFalse(File(MigrationBackup.copyOf(dir).path + ".tmp").exists())
    }
}
