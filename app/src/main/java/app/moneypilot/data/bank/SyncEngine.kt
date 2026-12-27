package app.moneypilot.data.bank

import app.moneypilot.exchange.CoffreClient
import app.moneypilot.exchange.EtalClient
import app.moneypilot.exchange.MesHeuresClient
import app.moneypilot.domain.SavingsPilot
import app.moneypilot.domain.Projection
import app.moneypilot.domain.PlanDuMois
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.Rythme
import app.moneypilot.widget.BalanceWidget
import app.moneypilot.widget.SafeNow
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
import app.moneypilot.domain.APrevoir
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.importing.ImportPlanner
import kotlinx.coroutines.sync.Mutex
import app.moneypilot.domain.Insights
import app.moneypilot.domain.Money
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
                    repo.markCardRefunds(l.walletId, f.lines)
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
    private const val URGENT = "urgent"
    private const val CHANNEL = "alerts"
    private const val OPS = "operations"
    private const val RECAP = "recap"
    private const val MARGIN = "marge"
    private const val HOME = "foyer"
    private const val GROUP = "moneypilot"
    private const val BRAND = 0xFF0A5C63.toInt()

    fun allowed(ctx: Context) =
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun channels(nm: NotificationManager) {
        nm.createNotificationChannel(NotificationChannel(URGENT, "Alertes urgentes (découvert, accès bancaire)", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Points à surveiller (budgets, hausses, doublons)", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(OPS, "Nouvelles opérations", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(RECAP, "Bilans", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(MARGIN, "Bénéfice net de la boutique (orange et rouge)", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(HOME, "Budget du foyer (point de la semaine, argent qui ne tient pas, dépenses à prévoir)", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun open(ctx: Context, action: String?, code: Int) = PendingIntent.getActivity(ctx, code,
        Intent(ctx, MainActivity::class.java).setAction(action ?: Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Sur l'écran verrouillé : seulement le titre, montants masqués. */
    private fun publicVersion(ctx: Context, channel: String, title: String) = Notification.Builder(ctx, channel)
        .setSmallIcon(R.drawable.ic_notification).setColor(BRAND).setContentTitle(app.moneypilot.domain.Money.masquer(title))
        .setContentText("Déverrouille pour voir le détail").build()

    private fun builder(ctx: Context, channel: String, title: String, text: String, lines: List<String>, summary: String?, action: String?, code: Int) =
        Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_notification).setColor(BRAND)
            .setContentTitle(title).setContentText(text)
            .setStyle(Notification.InboxStyle().also { st -> lines.take(7).forEach { st.addLine(it) }; summary?.let { st.setSummaryText(it) } })
            .setContentIntent(open(ctx, action, code)).setAutoCancel(true).setGroup(GROUP)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(publicVersion(ctx, channel, title))

    /** Alertes : seules les nouvelles (absentes de la dernière notification) déclenchent un envoi. */
    fun notifyAlerts(ctx: Context, alerts: List<Alerts.Alert>, previousKeys: Set<String>): Set<String> {
        val keys = alerts.map { it.key }.toSet()
        val fresh = alerts.filter { it.key !in previousKeys }
        if (fresh.isEmpty() || !allowed(ctx)) return keys
        val nm = ctx.getSystemService(NotificationManager::class.java); channels(nm)
        val urgent = alerts.any { it.level == Alerts.Level.URGENT && it.key !in previousKeys }
        val title = if (fresh.size == 1) fresh.first().title else "${alerts.size} points à surveiller"
        val text = if (fresh.size == 1) fresh.first().detail else Alerts.summary(alerts)
        val lines = alerts.map { (if (it.key !in previousKeys) "• " else "  ") + it.title }
        val n = builder(ctx, if (urgent) URGENT else CHANNEL, title, text, lines, if (fresh.size < alerts.size) "${fresh.size} nouvelle(s)" else null,
            MainActivity.ACTION_ALERTS, 21)
            .addAction(Notification.Action.Builder(null, "Voir les alertes", open(ctx, MainActivity.ACTION_ALERTS, 22)).build())
            .build()
        nm.notify(1, n)
        return keys
    }

    /**
     * Bénéfice net de la boutique sous la cible ou le plancher : une notification par appel, la plus grave en titre,
     * les autres en lignes. Ouvre la Boutique. Retourne vrai si elle a pu être envoyée.
     */
    fun notifyMargin(ctx: Context, alerts: List<app.moneypilot.domain.NetMargin.Alert>): Boolean {
        if (alerts.isEmpty() || !allowed(ctx)) return false
        val nm = ctx.getSystemService(NotificationManager::class.java); channels(nm)
        val sorted = alerts.sortedBy { if (it.level == app.moneypilot.domain.NetMargin.Level.RED) 0 else 1 }
        val first = sorted.first()
        val n = builder(ctx, MARGIN, first.title, first.text, sorted.map { it.title }, if (sorted.size > 1) "${sorted.size} alertes" else null,
            MainActivity.ACTION_BOUTIQUE, 51)
            .setColor(if (first.level == app.moneypilot.domain.NetMargin.Level.RED) 0xFFE53935.toInt() else 0xFFFB8C00.toInt())
            .setStyle(Notification.BigTextStyle().bigText((listOf(first.text) + sorted.drop(1).map { "• ${it.title}" }).joinToString("\n")))
            .build()
        nm.notify(5, n)
        return true
    }

    /** Paie reçue : invitation à poser le plan du mois (ouvre l'écran du plan). */
    fun notifyPlan(ctx: Context, paieCents: Long): Boolean {
        if (!allowed(ctx)) return false
        val nm = ctx.getSystemService(NotificationManager::class.java); channels(nm)
        val n = builder(ctx, RECAP, "Paie reçue : pose ton plan du mois",
            "${app.moneypilot.domain.Money.format(paieCents)} arrivés. Charges, épargne et vie courante en deux gestes.", emptyList(), null,
            MainActivity.ACTION_PLAN, 52).build()
        nm.notify(6, n)
        return true
    }

    /**
     * Budget du foyer : argent qui ne tient pas jusqu'à la paie (id 7), point de la semaine (id 8) ou dépense à prévoir (id 9).
     * L'écran verrouillé ne dit que « Budget du foyer ».
     */
    fun notifyFoyer(ctx: Context, id: Int, title: String, text: String, action: String = MainActivity.ACTION_FOYER): Boolean {
        if (!allowed(ctx)) return false
        val nm = ctx.getSystemService(NotificationManager::class.java); channels(nm)
        nm.notify(id, builder(ctx, HOME, title, text, emptyList(), null, action, 50 + id)
            .setStyle(Notification.BigTextStyle().bigText(text)).setPublicVersion(publicVersion(ctx, HOME, "Budget du foyer")).build())
        return true
    }

    /** Nouvelles opérations reçues de la banque : libellé et montant de chacune. */
    fun notifyNewOps(ctx: Context, ops: List<app.moneypilot.data.db.TransactionEntity>) {
        if (ops.isEmpty() || !allowed(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java); channels(nm)
        val sorted = ops.sortedByDescending { it.dateEpochDay }
        val lines = sorted.map { "${it.label.take(28)}   ${app.moneypilot.domain.Money.format(it.amountCents, signed = true)}" }
        val out = -ops.filter { it.amountCents < 0 && it.kind != app.moneypilot.domain.TxKind.TRANSFER }.sumOf { it.amountCents }
        val inc = ops.filter { it.amountCents > 0 && it.kind != app.moneypilot.domain.TxKind.TRANSFER }.sumOf { it.amountCents }
        val title = if (ops.size == 1) sorted.first().label.take(40) else "${ops.size} nouvelles opérations"
        val text = if (ops.size == 1) app.moneypilot.domain.Money.format(sorted.first().amountCents, signed = true)
            else listOfNotNull(if (out > 0) "sorties ${app.moneypilot.domain.Money.format(out)}" else null, if (inc > 0) "entrées ${app.moneypilot.domain.Money.format(inc)}" else null).joinToString(", ")
        nm.notify(3, builder(ctx, OPS, title, text, lines, if (ops.size > 7) "et ${ops.size - 7} autre(s)" else null, MainActivity.ACTION_OPERATIONS, 31).build())
    }

    fun notify(ctx: Context, lines: List<String>, id: Int = 1, title: String? = null) {
        if (lines.isEmpty() || !allowed(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java); channels(nm)
        val n = Notification.Builder(ctx, if (id == 2) RECAP else CHANNEL)
            .setSmallIcon(R.drawable.ic_notification).setColor(BRAND)
            .setContentTitle(title ?: if (lines.size == 1) "MoneyPilot" else "MoneyPilot : ${lines.size} points à surveiller")
            .setContentText(lines.first())
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .setContentIntent(open(ctx, null, 40 + id)).setAutoCancel(true).setGroup(GROUP)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(publicVersion(ctx, if (id == 2) RECAP else CHANNEL, title ?: "MoneyPilot"))
            .build()
        nm.notify(id, n)
    }
}

/** Toutes les 8 h environ : synchro bancaire si elle est activée, puis alertes. Aucune écriture hors de ces deux tâches. */
class CheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as MoneyPilotApp
        val repo = app.repository().getOrNull() ?: return Result.success()
        val started = System.currentTimeMillis()
        return try {
            var added = 0
            val bank = BankService(app)
            if (app.settings.autoBankSync && bank.isConfigured) {
                val r = runCatching { SyncEngine(repo, bank).run(app.settings.savingsWalletId, force = false, minAgeMillis = 6 * 3_600_000L, investWalletId = app.settings.investWalletId) }.getOrNull()
                added = r?.added ?: 0
                r?.pending?.let { p -> app.bankPending = p }
            }
            runCatching { CoffreClient.synchroniser(app, repo) }
            val s = repo.snapshot()
            val paie = MesHeuresClient.read(app)
            val tableau = runCatching { SafeNow.compute(app, repo).tableau }.getOrNull()
            val rythme = tableau?.situation
            val alerts = Alerts.list(s.wallets, s.categories, s.transactions, s.budgets, s.rules, s.links, LocalDate.now(), System.currentTimeMillis(), app.settings.cycleConfig(s.transactions, s.categories), paie, app.settings.echeancierExclus, rythme, tableau?.possibles.orEmpty(), tableau?.prevoir, s.coffre)
            rythme?.let { notifierFoyer(app, alerts, it) }
            tableau?.prevoir?.let { notifierPrevoir(app, it) }
            // Paie reçue et pas encore de plan pour elle : une notification, une fois par paie.
            runCatching {
                val today0 = LocalDate.now()
                val pilote = SavingsPilot.suggest(s.wallets, s.transactions,
                    Projection.household(s.wallets, s.transactions, s.rules, today0, 30), today0)
                val plan = PlanDuMois.decode(app.settings.planDuMois)
                if (pilote != null && plan?.paie != pilote.paydayDate.toString() && app.settings.planNotifie != pilote.paydayDate.toString()) {
                    if (Notifier.notifyPlan(app, pilote.paydayCents)) app.settings.planNotifie = pilote.paydayDate.toString()
                }
            }
            // Nouvelles opérations bancaires de cette synchro, détaillées.
            if (added > 0) Notifier.notifyNewOps(app, s.transactions.filter { it.importSource == "BANK" && it.createdAt >= started && it.deletedAt == null })
            // Une alerte n'est notifiée qu'à son apparition (ou le lendemain si elle est toujours là).
            val previous = app.settings.lastAlertSignature.let { sig ->
                if (sig.startsWith(LocalDate.now().toString() + "|")) sig.substringAfter('|').split('\u0001').toSet() else emptySet()
            }
            // Le rythme du foyer et les dépenses à prévoir ont leur propre notification : pas de rappel chaque jour.
            val keys = Notifier.notifyAlerts(app, alerts.filter { it.kind != Alerts.Kind.RHYTHM && it.kind != Alerts.Kind.PLANNED }, previous)
            app.settings.lastAlertSignature = LocalDate.now().toString() + "|" + keys.joinToString("\u0001")
            // Bilan du mois écoulé, une fois, dans les premiers jours du mois.
            val today = LocalDate.now()
            val prev = java.time.YearMonth.from(today).minusMonths(1)
            if (today.dayOfMonth <= 3 && app.settings.lastRecapMonth != prev.toString()) {
                val lines = MonthlyRecap.lines(s.wallets, s.categories, s.transactions, s.budgets, prev, today)
                if (lines.isNotEmpty()) Notifier.notify(app, lines, id = 2, title = "Bilan de ${Insights.monthName(prev)}")
                app.settings.lastRecapMonth = prev.toString()
            }
            // Étal relié : bénéfice net des ventes récentes, alerte orange ou rouge.
            if (app.settings.echangeEtal) EtalClient.read(app)?.let { a -> app.marginCheck(a) }
            BalanceWidget.refresh(app)
            Result.success()
        } catch (e: Exception) {
            Result.success()
        }
    }

    /** Dépense à prévoir : deux semaines avant, puis trois jours avant (APrevoir.aNotifier). */
    private fun notifierPrevoir(app: MoneyPilotApp, b: APrevoir.Bilan) {
        val today = LocalDate.now()
        val deja = app.settings.prevoirNotifiees
        val (cle, e) = APrevoir.aNotifier(b, deja, today) ?: return
        val titre = "${e.name} ${APrevoir.quand(APrevoir.date(e), today)} : ${Money.formatWhole(APrevoir.reste(e))}"
        // Seules les clés encore utiles sont gardées.
        if (Notifier.notifyFoyer(app, 9, titre, APrevoir.conseil(b, e, today), MainActivity.ACTION_PREVOIR))
            app.settings.prevoirNotifiees = deja.filter { k -> b.depenses.any { "${it.id}:${it.dateEpochDay}" == k.substringBeforeLast(':') } }.toSet() + cle
    }

    /** Budget du foyer : argent qui ne tiendra pas jusqu'à la paie, et point de la semaine. Règles d'envoi : Alerts. */
    private fun notifierFoyer(app: MoneyPilotApp, alerts: List<Alerts.Alert>, s: Rythme.Situation) {
        val alerte = alerts.firstOrNull { it.kind == Alerts.Kind.RHYTHM }
        val marque = Alerts.rythmeANotifier(s, app.settings.rythmeNotifie)
        if (alerte != null && marque != null && Notifier.notifyFoyer(app, 7, alerte.title, alerte.detail)) app.settings.rythmeNotifie = marque
        val semaine = if (app.settings.pointSemaine) Alerts.semaineANotifier(s, app.settings.semaineNotifiee) else null
        if (semaine != null && Notifier.notifyFoyer(app, 8, "Budget de la semaine", listOfNotNull(Rythme.phraseSemaine(s), Rythme.phrase(s)).joinToString(" ")))
            app.settings.semaineNotifiee = semaine
    }
}
