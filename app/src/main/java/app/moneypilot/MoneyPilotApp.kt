package app.moneypilot

import android.app.Application
import android.content.Context
import app.moneypilot.data.Repository
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.data.security.DbKeyManager

open class MoneyPilotApp : Application() {

    /**
     * Bénéfice net reçu d'Étal : notifie tout de suite les ventes récentes et le mois en orange ou rouge, une fois par
     * niveau (anti-doublon). Si la notification n'a pas pu partir (permission refusée), rien n'est retenu : elle
     * partira dès que possible. Retourne les alertes calculées.
     */
    fun marginCheck(a: app.moneypilot.domain.Echange.Activite): List<app.moneypilot.domain.NetMargin.Alert> {
        val (alerts, memory) = app.moneypilot.domain.NetMargin.alerts(a, settings.marginParams, java.time.LocalDate.now(), settings.marginAlerted)
        if (alerts.isEmpty() || app.moneypilot.data.bank.Notifier.notifyMargin(this, alerts)) settings.marginAlerted = memory
        return alerts
    }

    override fun onCreate() {
        app.moneypilot.diag.Diagnostics.appStartNanos = System.nanoTime()
        super.onCreate()
        app.moneypilot.diag.Diagnostics.installCrashHandler(this)
        programmerControle()
    }

    /** Contrôle périodique en arrière-plan : synchro bancaire (si activée) et alertes. Remplacé dans les essais. */
    protected open fun programmerControle() {
        androidx.work.WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "moneypilot-check", androidx.work.ExistingPeriodicWorkPolicy.KEEP,
            androidx.work.PeriodicWorkRequestBuilder<app.moneypilot.data.bank.CheckWorker>(8, java.util.concurrent.TimeUnit.HOURS).build(),
        )
    }


    /** Réglages non sensibles (aucun montant ici). */
    val settings by lazy { AppSettings(this) }

    /** État du verrouillage, conservé à travers les rotations d'écran. */
    var unlocked = false
    var lastBackgroundAt = 0L

    /** Paiements en attente chez la banque vus à la dernière synchro, par portefeuille (mémoire seulement). */
    @Volatile var bankPending: Map<Long, List<app.moneypilot.domain.importing.ImportedLine>> = emptyMap()

    /** IA du téléphone (Gemini Nano), partagée par les écrans. */
    val ai by lazy { app.moneypilot.data.ai.LocalAi() }

    @Volatile private var repositoryResult: Result<Repository>? = null

    /** La base si elle est déjà ouverte, sans attendre ni bloquer ; null sinon. */
    fun repositoryDejaOuvert(): Result<Repository>? = repositoryResult

    /** Essais seulement : une base en mémoire à la place de la base chiffrée. */
    @androidx.annotation.VisibleForTesting
    fun poserBase(r: Result<Repository>) { repositoryResult = r }

    /**
     * Ouvre la base chiffrée au premier appel. En cas d'échec (clé perdue),
     * on renvoie l'erreur à l'écran au lieu de recréer une base vide en silence.
     */
    @Synchronized
    fun repository(): Result<Repository> {
        repositoryResult?.let { return it }
        val r = runCatching {
            val t0 = System.nanoTime()
            val keys = DbKeyManager(this)
            val pass = keys.getOrCreatePassphrase(AppDatabase.databaseExists(this))
            Repository(AppDatabase.open(this, pass)).also { app.moneypilot.diag.Diagnostics.record("ouverture de la base chiffrée", (System.nanoTime() - t0) / 1_000_000) }
        }
        r.exceptionOrNull()?.let { app.moneypilot.diag.Diagnostics.error("ouverture de la base", it.javaClass.simpleName + ": " + (it.message ?: "")) }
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
        settings.oublierDonnees()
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

    /** Ville ajoutée aux recherches de marchands sur Internet (ex. « Bourg-en-Bresse »). */
    var lookupCity: String
        get() = prefs.getString("lookup_city", "") ?: ""
        set(v) = prefs.edit().putString("lookup_city", v).apply()

    var notificationsAsked: Boolean
        get() = prefs.getBoolean("notif_asked", false)
        set(v) = prefs.edit().putBoolean("notif_asked", v).apply()

    var lastAlertSignature: String
        get() = prefs.getString("last_alert_sig", "") ?: ""
        set(v) = prefs.edit().putString("last_alert_sig", v).apply()

    /** Réglages inclus dans la sauvegarde chiffrée. */
    fun exportable(): Map<String, String> = mapOf(
        "savings_wallet_id" to savingsWalletId.toString(), "lookup_city" to lookupCity, "auto_bank_sync" to autoBankSync.toString(),
        "invest_wallet_id" to investWalletId.toString(), "invest_value_day" to investValueDay.toString(),
        "foyer" to app.moneypilot.domain.Foyer.encode(foyer), "point_semaine" to pointSemaine.toString(), "prevoir_epargne" to prevoirEpargne.toString(),
    )

    /**
     * Après « Effacer toutes les données » : ce qui décrivait ces données part avec elles (plan du mois, foyer, choix faits sur
     * des marchands, relevés déjà repris). Verrouillage, liens et préférences d'affichage restent. Écrit tout de suite : l'app se ferme juste après.
     */
    fun oublierDonnees() {
        prefs.edit().apply {
            listOf("centre_last_key", "cleanup_sig", "coffre_releves", "echeancier_exclus", "etal_done", "foyer", "invest_value_day", "invest_wallet_id", "last_alert_sig",
                "last_backup_at", "last_recap_month", "margin_alerted", "plan_du_mois", "plan_notifie", "prevoir_ignorees", "prevoir_notifiees", "refund_dismissed", "rythme_notifie",
                "savings_pilot_done", "savings_wallet_id", "semaine_notifiee", "wallet_anchors").forEach(::remove)
        }.commit()
    }

    fun importFrom(m: Map<String, String>) {
        m["savings_wallet_id"]?.toLongOrNull()?.let { savingsWalletId = it }
        m["lookup_city"]?.let { lookupCity = it }
        m["auto_bank_sync"]?.let { autoBankSync = it == "true" }
        m["invest_wallet_id"]?.toLongOrNull()?.let { investWalletId = it }
        m["invest_value_day"]?.toLongOrNull()?.let { investValueDay = it }
        m["foyer"]?.let { foyer = app.moneypilot.domain.Foyer.decode(it) }
        m["point_semaine"]?.let { pointSemaine = it == "true" }
        m["prevoir_epargne"]?.let { prevoirEpargne = it == "true" }
    }

    /** Le widget affiche les montants ; sinon « •••• € » (l'écran d'accueil n'est pas protégé par le verrouillage). */
    var widgetShowAmounts: Boolean
        get() = prefs.getBoolean("widget_show_amounts", true)
        set(v) = prefs.edit().putBoolean("widget_show_amounts", v).apply()

    /** Portefeuille qui reçoit les mouvements vers/depuis les placements (0 = non configuré). */
    var investWalletId: Long
        get() = prefs.getLong("invest_wallet_id", 0L)
        set(v) = prefs.edit().putLong("invest_wallet_id", v).apply()

    /** Date (epoch day) de la dernière mise à jour de la valeur des placements. */
    var investValueDay: Long
        get() = prefs.getLong("invest_value_day", 0L)
        set(v) = prefs.edit().putLong("invest_value_day", v).apply()

    /** Empreinte des données au dernier rangement automatique. */
    var cleanupSignature: String
        get() = prefs.getString("cleanup_sig", "") ?: ""
        set(v) = prefs.edit().putString("cleanup_sig", v).apply()

    /** Dernier mois (AAAA-MM) dont le bilan a été envoyé en notification. */
    var lastRecapMonth: String
        get() = prefs.getString("last_recap_month", "") ?: ""
        set(v) = prefs.edit().putString("last_recap_month", v).apply()

    /** Découpage des mois : CALENDAR, AUTO (de paie à paie) ou FIXED. */
    var payCycleMode: String
        get() = prefs.getString("pay_cycle_mode", "AUTO") ?: "AUTO"
        set(v) = prefs.edit().putString("pay_cycle_mode", v).apply()

    var payCycleDay: Int
        get() = prefs.getInt("pay_cycle_day", 1)
        set(v) = prefs.edit().putInt("pay_cycle_day", v).apply()

    fun cycleConfig(t: List<app.moneypilot.data.db.TransactionEntity>, c: List<app.moneypilot.data.db.CategoryEntity>): app.moneypilot.domain.PayCycle.Config {
        val mode = runCatching { app.moneypilot.domain.PayCycle.Mode.valueOf(payCycleMode) }.getOrDefault(app.moneypilot.domain.PayCycle.Mode.AUTO)
        return app.moneypilot.domain.PayCycle.config(mode, payCycleDay, t, c)
    }

    /** Mois (AAAA-MM) où la proposition du pilote d'épargne a été traitée. */
    var savingsPilotDone: String
        get() = prefs.getString("savings_pilot_done", "") ?: ""
        set(v) = prefs.edit().putString("savings_pilot_done", v).apply()

    var lastBackupAt: Long
        get() = prefs.getLong("last_backup_at", 0L)
        set(v) = prefs.edit().putLong("last_backup_at", v).apply()

    /** Jour du dernier solde saisi à la main, par portefeuille (« id:jour ») : la vérification des soldes impossibles part de là. */
    var walletAnchors: Map<Long, Long>
        get() = prefs.getString("wallet_anchors", "")!!.split(',').mapNotNull { p ->
            val (a, b) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            (a.toLongOrNull() ?: return@mapNotNull null) to (b.toLongOrNull() ?: return@mapNotNull null)
        }.toMap()
        set(v) = prefs.edit().putString("wallet_anchors", v.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()

    fun anchorWallet(id: Long, day: Long = java.time.LocalDate.now().toEpochDay()) { walletAnchors = walletAnchors + (id to day) }

    /** Paiements déjà rattachés une fois à la boutique par l'échange (on ne les y remet pas si l'utilisateur les en sort). */
    var etalDone: Set<Long>
        get() = prefs.getString("etal_done", "")!!.split(',').mapNotNull { it.toLongOrNull() }.toSet()
        set(v) = prefs.edit().putString("etal_done", v.sorted().takeLast(3000).joinToString(",")).apply()

    /** Calcul du bénéfice net de la boutique : cotisations (prudent 12,4 %), ACRE (9,3 %), impôt (0 par défaut). */
    var marginParams: app.moneypilot.domain.NetMargin.Params
        get() = app.moneypilot.domain.NetMargin.Params(
            acre = prefs.getBoolean("margin_acre", false),
            contributionRateBp = prefs.getInt("margin_contrib_bp", app.moneypilot.domain.NetMargin.NORMAL_RATE_BP),
            acreRateBp = prefs.getInt("margin_acre_bp", app.moneypilot.domain.NetMargin.ACRE_RATE_BP),
            taxRateBp = prefs.getInt("margin_tax_bp", 0),
        )
        set(v) = prefs.edit().putBoolean("margin_acre", v.acre).putInt("margin_contrib_bp", v.contributionRateBp)
            .putInt("margin_acre_bp", v.acreRateBp).putInt("margin_tax_bp", v.taxRateBp).apply()

    /** Dernier niveau notifié par clé (vente, mois), pour l'anti-doublon des alertes de bénéfice net. */
    var marginAlerted: Map<String, app.moneypilot.domain.NetMargin.Level>
        get() = prefs.getString("margin_alerted", "")!!.split(';').mapNotNull { e ->
            val k = e.substringBefore('=', ""); val l = e.substringAfter('=', "")
            runCatching { k.takeIf { it.isNotBlank() }?.let { it to app.moneypilot.domain.NetMargin.Level.valueOf(l) } }.getOrNull()
        }.toMap()
        set(v) = prefs.edit().putString("margin_alerted", v.entries.joinToString(";") { "${it.key}=${it.value.name}" }).apply()

    /** Lecture du net attendu dans MesHeures (salaire attendu comparé aux virements). Actif par défaut, coupable dans Sécurité. */
    var lienMesHeures: Boolean
        get() = prefs.getBoolean("lien_mesheures", true)
        set(v) = prefs.edit().putBoolean("lien_mesheures", v).apply()

    /** Prélèvements repérés que l'utilisateur a écartés (« Ignorer ») : Echeancier.exclusion(clé, compte). */
    var echeancierExclus: Set<String>
        get() = prefs.getStringSet("echeancier_exclus", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("echeancier_exclus", v).apply()

    /** Composition du foyer, saisie par l'utilisateur (nombres seulement, ni prénom ni date de naissance). */
    var foyer: app.moneypilot.domain.Foyer
        get() = app.moneypilot.domain.Foyer.decode(prefs.getString("foyer", "")!!)
        set(v) = prefs.edit().putString("foyer", app.moneypilot.domain.Foyer.encode(v)).apply()

    /** L'épargne compte comme déjà mise de côté pour les dépenses à prévoir. */
    var prevoirEpargne: Boolean
        get() = prefs.getBoolean("prevoir_epargne", true)
        set(v) = prefs.edit().putBoolean("prevoir_epargne", v).apply()

    /** Propositions écartées de « À prévoir » (APrevoir.Proposition.cle). */
    var prevoirIgnorees: Set<String>
        get() = prefs.getStringSet("prevoir_ignorees", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("prevoir_ignorees", v).apply()

    /** Dépenses à prévoir déjà notifiées (APrevoir.aNotifier). */
    var prevoirNotifiees: Set<String>
        get() = prefs.getStringSet("prevoir_notifiees", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("prevoir_notifiees", v).apply()

    /** Lecture de Coffre (paiements à faire, relevés rangés). Actif par défaut : l'accord se donne dans Coffre. Coupable dans Sécurité. */
    var lienCoffre: Boolean
        get() = prefs.getBoolean("lien_coffre", true)
        set(v) = prefs.edit().putBoolean("lien_coffre", v).apply()

    /** Empreintes des relevés de Coffre déjà repris ou écartés. */
    var coffreReleves: Set<String>
        get() = prefs.getStringSet("coffre_releves", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("coffre_releves", v).apply()

    /** Notification du lundi : l'enveloppe de la semaine. */
    var pointSemaine: Boolean
        get() = prefs.getBoolean("point_semaine", true)
        set(v) = prefs.edit().putBoolean("point_semaine", v).apply()

    /** Lundi de la dernière semaine dont le point a été envoyé. */
    var semaineNotifiee: String
        get() = prefs.getString("semaine_notifiee", "")!!
        set(v) = prefs.edit().putString("semaine_notifiee", v).apply()

    /** Dernière alerte de rythme envoyée (« début de période|verdict ») : une par période et par niveau. */
    var rythmeNotifie: String
        get() = prefs.getString("rythme_notifie", "")!!
        set(v) = prefs.edit().putString("rythme_notifie", v).apply()

    /** Date de la paie pour laquelle l'invitation au plan a été notifiée (une fois par paie). */
    var planNotifie: String
        get() = prefs.getString("plan_notifie", "")!!
        set(v) = prefs.edit().putString("plan_notifie", v).apply()

    /** Plan du mois validé (JSON de PlanDuMois.Valide), vide s'il n'y en a pas. */
    var planDuMois: String
        get() = prefs.getString("plan_du_mois", "")!!
        set(v) = prefs.edit().putString("plan_du_mois", v).apply()

    /** Lecture de la ligne résumé par Centre. Actif par défaut, coupable dans Plus, Sécurité. */
    var lienCentre: Boolean
        get() = prefs.getBoolean("lien_centre", true)
        set(v) = prefs.edit().putBoolean("lien_centre", v).apply()

    /** Clé de la dernière ligne signalée à Centre (Resume.cle), pour ne prévenir qu'en cas de changement. */
    var centreLastKey: String
        get() = prefs.getString("centre_last_key", "")!!
        set(v) = prefs.edit().putString("centre_last_key", v).apply()

    /** Échange avec Étal (Vinted Assistant), activé par l'utilisateur. */
    var echangeEtal: Boolean
        get() = prefs.getBoolean("echange_etal", false)
        set(v) = prefs.edit().putBoolean("echange_etal", v).apply()

    /** Rapprochements de remboursement refusés (« idRevenu:idDépense »), pour ne plus les proposer. */
    var refundDismissed: Set<String>
        get() = prefs.getString("refund_dismissed", "")!!.split(',').filter { it.isNotBlank() }.toSet()
        set(v) = prefs.edit().putString("refund_dismissed", v.toList().takeLast(200).joinToString(",")).apply()
}
