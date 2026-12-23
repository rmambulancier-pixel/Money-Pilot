package app.moneypilot.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        WalletEntity::class,
        CategoryEntity::class,
        TransactionEntity::class,
        BudgetEntity::class,
        RecurringRuleEntity::class,
        GoalEntity::class,
        CategoryRuleEntity::class,
        BankLinkEntity::class,
        LiveOpEntity::class,
        EtalJournalEntity::class,
        PlannedExpenseEntity::class,
        CoffrePaymentEntity::class,
    ],
    version = 5,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2, spec = AppDatabase.V1toV2::class), AutoMigration(from = 2, to = 3),
        // 3 → 4 : ajout de la table etal_journal, rien d'autre ; copie de la base avant (MigrationBackup).
        AutoMigration(from = 3, to = 4),
        // 4 → 5 : ajout des tables planned_expenses et coffre_payments, rien d'autre ; copie de la base avant.
        AutoMigration(from = 4, to = 5)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun wallets(): WalletDao
    abstract fun categories(): CategoryDao
    abstract fun transactions(): TransactionDao
    abstract fun budgets(): BudgetDao
    abstract fun rules(): RecurringRuleDao
    abstract fun goals(): GoalDao
    abstract fun categoryRules(): CategoryRuleDao
    abstract fun bankLinks(): BankLinkDao
    abstract fun liveOps(): LiveOpDao
    abstract fun etalJournal(): EtalJournalDao
    abstract fun planned(): PlannedExpenseDao
    abstract fun coffrePayments(): CoffrePaymentDao

    /** Migration 1 → 2 : colonnes et tables ajoutées par Room, puis marquage des catégories « besoin ». */
    class V1toV2 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            ESSENTIAL_DEFAULTS.forEach {
                db.execSQL("UPDATE categories SET essential = 1 WHERE name = ? AND kind = 'EXPENSE'", arrayOf(it))
            }
        }
    }

    companion object {
        const val FILE_NAME = "moneypilot.db"

        /** Catégories par défaut considérées comme des besoins (le reste = envies). */
        val ESSENTIAL_DEFAULTS = listOf(
            "Alimentation", "Logement", "Énergie", "Transport", "Santé",
            "Télécom et abonnements", "Assurances", "Crédits", "Impôts et taxes",
        )

        fun databaseExists(context: Context): Boolean =
            context.getDatabasePath(FILE_NAME).exists()

        /**
         * Ouvre la base chiffrée SQLCipher (AES-256).
         * La phrase secrète vient de DbKeyManager (aléatoire, protégée par le Keystore).
         */
        fun open(context: Context, passphrase: ByteArray): AppDatabase {
            System.loadLibrary("sqlcipher")
            val factory = SupportOpenHelperFactory(passphrase)
            // Copie de la base telle quelle (toujours chiffrée) avant la migration vers la version de MigrationBackup.
            MigrationBackup.beforeOpen(context)
            val db = Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, FILE_NAME)
                .openHelperFactory(factory)
                .addCallback(SeedCallback)
                // Les migrations futures seront écrites explicitement : jamais de destruction silencieuse.
                .build()
            // Ouverture immédiate : la migration s'exécute ici, et la copie n'est marquée faite qu'après sa réussite.
            db.openHelper.writableDatabase
            MigrationBackup.afterOpen(context)
            return db
        }
    }

    /** Données de départ, insérées une seule fois à la création de la base. */
    private object SeedCallback : Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            val now = System.currentTimeMillis()
            db.execSQL(
                "INSERT INTO wallets (name, type, initial_balance_cents, archived, created_at) VALUES " +
                    "('Compte courant', 'COURANT', 0, 0, $now), ('Espèces', 'ESPECES', 0, 0, $now)"
            )
            val expenses = listOf(
                "Alimentation", "Logement", "Énergie", "Transport", "Santé",
                "Télécom et abonnements", "Assurances", "Crédits", "Impôts et taxes",
                "Loisirs", "Habillement", "Cadeaux", "Divers",
            )
            val incomes = listOf("Salaire", "Prestations sociales", "Remboursements", "Ventes", "Autres revenus")
            expenses.forEach {
                val essential = if (it in ESSENTIAL_DEFAULTS) 1 else 0
                db.execSQL("INSERT INTO categories (name, kind, archived, essential) VALUES (?, 'EXPENSE', 0, $essential)", arrayOf(it))
            }
            incomes.forEach { db.execSQL("INSERT INTO categories (name, kind, archived, essential) VALUES (?, 'INCOME', 0, 0)", arrayOf(it)) }
        }
    }
}
