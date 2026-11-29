package app.moneypilot.data.bank

import app.moneypilot.domain.PayCycle
import app.moneypilot.widget.BalanceWidget
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.moneypilot.MainActivity
import app.moneypilot.MoneyPilotApp
import app.moneypilot.R
import app.moneypilot.data.Repository
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.importing.ImportPlanner
import kotlinx.coroutines.sync.Mutex
import app.moneypilot.domain.Insights
import app.moneypilot.domain.MonthlyRecap
import java.time.LocalDate

/** Synchronisation bancaire : même code pour l'écran et pour le contrôle en arrière-plan. */
class SyncEngine(private val repo: Repository, private val bank: BankService) {

    data class Review(val title: String, val walletId: Long, val plan: List<ImportPlanner.PlannedLine>, val linkId: Long, val bankBalanceCents: Long?)
    data class Result(val added: Int = 0, val transfers: Int = 0, val duplicates: Int = 0, val reviews: List<Review> = emptyList(), val errors: List<String> = emptyList(),
        /** Opérations en attente par portefeuille ; null = aucun compte relu cette fois-ci. */
        val pending: Map<Long, List<app.moneypilot.domain.importing.ImportedLine>>? = null)

    /** [minAgeMillis] : âge minimal de la dernière synchro pour en relancer une (2 h à l'ouverture, 6 h en arrière-plan). */
    suspend fun run(savingsWalletId: Long, force: Boolean, minAgeMillis: Long = 2 * 3_600_000L, investWalletId: Long = 0L): Result {
        if (!bank.isConfigured || !LOCK.tryLock()) return Result()
        try {
            var added = 0
            val reviews = mutableListOf<Review>(); val errors = mutableListOf<String>()
            val pending = HashMap<Long, List<app.moneypilot.domain.importing.ImportedLine>>()
            val now = System.currentTimeMillis()
            for (l in repo.bankLinksNow()) {
                if (l.validUntilMillis < now) continue
                if (!force && l.lastSyncMillis != null && now - l.lastSyncMillis < minAgeMillis) continue
                // La banque a signalé sa limite de lectures : on attend avant de la solliciter à nouveau.
                if ((BACKOFF[l.id] ?: 0L) > now) { if (force) errors += "${l.bankName} : limite de lectures de la banque atteinte, réessaie plus tard"; continue }
                try {
                    val f = bank.fetch(l)
                    pending[l.walletId] = f.pending
                    val plan = repo.planImport(l.walletId, f.lines, "BANK")
                    val fresh = plan.filter { it.status == ImportPlanner.Status.NEW }.map { it.line.externalId }.toSet()
                    // Seules les nouveautés sont enregistrées ; les doublons probables attendent une vérification.
                    added += repo.applyImport(l.walletId, plan.filter { it.status != ImportPlanner.Status.POSSIBLE_DUPLICATE }, fresh, "BANK").inserted
                    repo.applyMccCodes(l.walletId, f.lines)
                    repo.saveBankLink(l.copy(lastSyncMillis = now, lastBankBalanceCents = f.bankBalanceCents ?: l.lastBankBalanceCents))
                    val dups = plan.filter { it.status == ImportPlanner.Status.POSSIBLE_DUPLICATE }
                    if (dups.isNotEmpty()) reviews += Review("À vérifier : ${l.bankName}", l.walletId, dups, l.id, f.bankBalanceCents)
                } catch (e: EnableBankingClient.ApiException) {
                    if (e.status == 429) { BACKOFF[l.id] = now + 6 * 3_600_000L; if (force) errors += "${l.bankName} : limite de lectures de la banque atteinte (environ 4 par jour hors utilisation), nouvel essai dans 6 h" }
                    else errors += "${l.bankName} : ${e.message ?: "synchronisation impossible"}"
                } catch (e: Exception) {
                    errors += "${l.bankName} : ${e.message ?: "synchronisation impossible"}"
                }
            }
            repo.trashZeroAmount()
            val duplicates = repo.trashImportDuplicates()
            val savings = if (savingsWalletId > 0 && repo.snapshot().wallets.any { it.id == savingsWalletId }) repo.convertSavingsMoves(savingsWalletId) else 0
            if (investWalletId > 0 && repo.snapshot().wallets.any { it.id == investWalletId }) repo.convertInvestMoves(investWalletId)
            val transfers = repo.autoDetectTransfers() + savings
            repo.linkRulesToTransactions()
            // Solde affiché = solde de la banque (l'historique ne remonte pas à l'ouverture du compte).
            repo.bankLinksNow().forEach { l -> l.lastBankBalanceCents?.let { repo.alignWalletOnBank(l.walletId, it) } }
            return Result(added, transfers, duplicates, reviews, errors, pending.takeIf { it.isNotEmpty() })
        } finally {
            LOCK.unlock()
        }
    }

    companion object {
        private val LOCK = Mutex()
        private val BACKOFF = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    }
}

object Notifier {
    private const val CHANNEL = "alerts"

    fun allowed(ctx: Context) =
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun notify(ctx: Context, lines: List<String>, id: Int = 1, title: String? = null) {
        if (lines.isEmpty() || !allowed(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Alertes MoneyPilot", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title ?: if (lines.size == 1) "MoneyPilot" else "MoneyPilot : ${lines.size} points à surveiller")
            .setContentText(lines.first())
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .setContentIntent(pi).setAutoCancel(true)
            // Sur l'écran verrouillé, le détail (montants) est masqué.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
        nm.notify(id, n)
    }
}

/** Toutes les 8 h environ : synchro bancaire si elle est activée, puis alertes. Aucune écriture hors de ces deux tâches. */
class CheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as MoneyPilotApp
        val repo = app.repository().getOrNull() ?: return Result.success()
        return try {
            var added = 0
            val bank = BankService(app)
            if (app.settings.autoBankSync && bank.isConfigured) {
                val r = runCatching { SyncEngine(repo, bank).run(app.settings.savingsWalletId, force = false, minAgeMillis = 6 * 3_600_000L, investWalletId = app.settings.investWalletId) }.getOrNull()
                added = r?.added ?: 0
                r?.pending?.let { p -> app.bankPending = p }
            }
            val s = repo.snapshot()
            val alerts = Alerts.compute(s.wallets, s.categories, s.transactions, s.budgets, s.rules, s.links, LocalDate.now(), System.currentTimeMillis(), cycleConfig(app.settings, s.transactions, s.categories))
            val signature = LocalDate.now().toString() + "|" + alerts.joinToString("|")
            val lines = (if (added > 0) listOf("$added nouvelle(s) opération(s) bancaire(s)") else emptyList()) + alerts
            // Une même liste d'alertes n'est notifiée qu'une fois par jour.
            if (added > 0 || (alerts.isNotEmpty() && signature != app.settings.lastAlertSignature)) Notifier.notify(app, lines)
            app.settings.lastAlertSignature = signature
            // Bilan du mois écoulé, une fois, dans les premiers jours du mois.
            val today = LocalDate.now()
            val prev = java.time.YearMonth.from(today).minusMonths(1)
            if (today.dayOfMonth <= 3 && app.settings.lastRecapMonth != prev.toString()) {
                val lines = MonthlyRecap.lines(s.wallets, s.categories, s.transactions, s.budgets, prev, today)
                if (lines.isNotEmpty()) Notifier.notify(app, lines, id = 2, title = "Bilan de ${Insights.monthName(prev)}")
                app.settings.lastRecapMonth = prev.toString()
            }
            BalanceWidget.refresh(app)
            Result.success()
        } catch (e: Exception) {
            Result.success()
        }
    }
}

/** Réglage du cycle de paie (mêmes règles que l'écran). */
private fun cycleConfig(settings: app.moneypilot.AppSettings, t: List<app.moneypilot.data.db.TransactionEntity>, c: List<app.moneypilot.data.db.CategoryEntity>): PayCycle.Config {
    val mode = runCatching { PayCycle.Mode.valueOf(settings.payCycleMode) }.getOrDefault(PayCycle.Mode.AUTO)
    return PayCycle.Config(mode, settings.payCycleDay, if (mode == PayCycle.Mode.AUTO) PayCycle.detectPaydays(t, c) else emptyList())
}
