package app.moneypilot

import android.app.Application
import android.content.Context
import app.moneypilot.data.Repository
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.data.security.DbKeyManager

class MoneyPilotApp : Application() {

    /** Réglages non sensibles (aucun montant ici). */
    val settings by lazy { AppSettings(this) }

    /** État du verrouillage, conservé à travers les rotations d'écran. */
    var unlocked = false
    var lastBackgroundAt = 0L

    private var repositoryResult: Result<Repository>? = null

    /**
     * Ouvre la base chiffrée au premier appel. En cas d'échec (clé perdue),
     * on renvoie l'erreur à l'écran au lieu de recréer une base vide en silence.
     */
    @Synchronized
    fun repository(): Result<Repository> {
        repositoryResult?.let { return it }
        val r = runCatching {
            val keys = DbKeyManager(this)
            val pass = keys.getOrCreatePassphrase(AppDatabase.databaseExists(this))
            Repository(AppDatabase.open(this, pass))
        }
        repositoryResult = r
        return r
    }

    /** Réinitialisation complète, uniquement sur action explicite et confirmée. */
    @Synchronized
    fun wipeEverything() {
        repositoryResult?.getOrNull()?.let { runCatching { it.close() } }
        repositoryResult = null
        deleteDatabase(AppDatabase.FILE_NAME)
        DbKeyManager(this).deleteKey()
    }
}

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var lockEnabled: Boolean
        get() = prefs.getBoolean("lock_enabled", true)
        set(v) = prefs.edit().putBoolean("lock_enabled", v).apply()

    /** Bloque captures d'écran et aperçu dans les applications récentes. */
    var secureScreen: Boolean
        get() = prefs.getBoolean("secure_screen", true)
        set(v) = prefs.edit().putBoolean("secure_screen", v).apply()

    /** Délai avant reverrouillage après passage en arrière-plan. */
    var relockDelaySeconds: Int
        get() = prefs.getInt("relock_delay", 30)
        set(v) = prefs.edit().putInt("relock_delay", v).apply()

    /** Synchronisation bancaire automatique à l'ouverture (au plus toutes les 6 h). */
    var autoBankSync: Boolean
        get() = prefs.getBoolean("auto_bank_sync", true)
        set(v) = prefs.edit().putBoolean("auto_bank_sync", v).apply()

    /** Portefeuille qui reçoit les mouvements « vers/depuis compte d'épargne » (0 = non configuré). */
    var savingsWalletId: Long
        get() = prefs.getLong("savings_wallet_id", 0L)
        set(v) = prefs.edit().putLong("savings_wallet_id", v).apply()

    /** Ville ajoutée aux recherches de marchands sur Internet (ex. « Mont-de-Marsan »). */
    var lookupCity: String
        get() = prefs.getString("lookup_city", "") ?: ""
        set(v) = prefs.edit().putString("lookup_city", v).apply()

    var lastBackupAt: Long
        get() = prefs.getLong("last_backup_at", 0L)
        set(v) = prefs.edit().putLong("last_backup_at", v).apply()
}
