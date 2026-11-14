package app.moneypilot.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        WalletEntity::class,
        CategoryEntity::class,
        TransactionEntity::class,
        BudgetEntity::class,
        RecurringRuleEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun wallets(): WalletDao
    abstract fun categories(): CategoryDao
    abstract fun transactions(): TransactionDao
    abstract fun budgets(): BudgetDao
    abstract fun rules(): RecurringRuleDao

    companion object {
        const val FILE_NAME = "moneypilot.db"

        fun databaseExists(context: Context): Boolean =
            context.getDatabasePath(FILE_NAME).exists()

        /**
         * Ouvre la base chiffrée SQLCipher (AES-256).
         * La phrase secrète vient de DbKeyManager (aléatoire, protégée par le Keystore).
         */
        fun open(context: Context, passphrase: ByteArray): AppDatabase {
            System.loadLibrary("sqlcipher")
            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, FILE_NAME)
                .openHelperFactory(factory)
                .addCallback(SeedCallback)
                // Les migrations futures seront écrites explicitement : jamais de destruction silencieuse.
                .build()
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
            expenses.forEach { db.execSQL("INSERT INTO categories (name, kind, archived) VALUES (?, 'EXPENSE', 0)", arrayOf(it)) }
            incomes.forEach { db.execSQL("INSERT INTO categories (name, kind, archived) VALUES (?, 'INCOME', 0)", arrayOf(it)) }
        }
    }
}
