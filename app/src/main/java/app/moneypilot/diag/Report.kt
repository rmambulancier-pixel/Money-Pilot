package app.moneypilot.diag

import app.moneypilot.domain.Money
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import app.moneypilot.BuildConfig
import app.moneypilot.MoneyPilotApp
import app.moneypilot.data.ai.LocalAi
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.domain.TxKind
import app.moneypilot.widget.LiveNotificationService
import java.time.LocalDate
import java.time.YearMonth

/**
 * Rapport à transmettre pour un incident ou une évolution. Contenu : version, téléphone, réglages, volumes, durées,
 * erreurs, dernier plantage. Jamais de montant, de libellé, de nom de compte ni d'identifiant bancaire,
 * sauf les notifications Revolut non comprises si l'utilisateur coche la case (pour améliorer leur lecture).
 */
object Report {
    suspend fun build(ctx: Context, includeUnparsedNotifications: Boolean, userNote: String): String {
        val app = ctx.applicationContext as MoneyPilotApp
        val s = app.settings
        val sb = StringBuilder()
        fun line(k: String, v: Any?) = sb.append("$k : $v\n")
        sb.append("RAPPORT MONEYPILOT\nCréé le ${Diagnostics.fmt(System.currentTimeMillis())}\n\n")
        if (userNote.isNotBlank()) sb.append("Ce qui se passe (écrit par l'utilisateur) :\n${userNote.trim()}\n\n")
        sb.append("== Application et téléphone ==\n")
        line("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        line("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        line("Appareil", "${Build.MANUFACTURER} ${Build.MODEL}")
        line("Base de données", "${ctx.getDatabasePath(AppDatabase.FILE_NAME).length() / 1024} Ko")
        sb.append("\n== Réglages ==\n")
        line("Verrouillage", s.lockEnabled); line("Captures bloquées", s.secureScreen); line("Synchro auto", s.autoBankSync)
        line("Montants dans le widget", s.widgetShowAmounts)
        line("Paiements en direct activés", LiveNotificationService.isEnabled(ctx))
        line("Notifications autorisées", NotificationManagerCompat.from(ctx).areNotificationsEnabled())
        line("IA du téléphone", runCatching { app.ai.refresh() }.getOrNull()?.let { if (it == LocalAi.State.ERROR) "$it, ${app.ai.lastError}" else it } ?: "inconnu")
        line("Épargne configurée", s.savingsWalletId > 0); line("Placements configurés", s.investWalletId > 0)
        val repo = app.repository().getOrNull()
        if (repo == null) {
            sb.append("\nBase illisible : ${app.repository().exceptionOrNull()?.javaClass?.simpleName}\n")
        } else {
            val snap = repo.snapshot()
            val live = repo.liveOpsSince(0)
            val today = LocalDate.now()
            sb.append("\n== Volumes (aucun montant) ==\n")
            line("Portefeuilles", snap.wallets.groupingBy { it.type.name }.eachCount())
            line("Opérations actives", snap.transactions.size)
            line("dont ce mois", snap.transactions.count { YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) == YearMonth.from(today) })
            line("Par type", snap.transactions.groupingBy { it.kind.name }.eachCount())
            line("Sans catégorie", snap.transactions.count { it.categoryId == null && it.kind != TxKind.TRANSFER })
            line("Catégories", snap.categories.size); line("Budgets", snap.budgets.size); line("Échéances", snap.rules.size)
            line("Notifications Revolut lues", "${live.count { it.parsed }} comprises, ${live.count { !it.parsed }} non comprises")
            sb.append("\n== Banque ==\n")
            snap.links.forEach { l ->
                line("Accès", "synchro il y a ${l.lastSyncMillis?.let { (System.currentTimeMillis() - it) / 60_000 }?.let { "$it min" } ?: "jamais"}, " +
                    "valide encore ${(l.validUntilMillis - System.currentTimeMillis()) / 86_400_000} j")
            }
            if (snap.links.isEmpty()) sb.append("Aucun accès bancaire.\n")
            if (includeUnparsedNotifications) {
                sb.append("\n== Notifications Revolut des 15 derniers jours (texte brut, ajouté à ta demande) ==\n")
                val since = System.currentTimeMillis() - 15 * 86_400_000L
                live.filter { it.postedAt >= since }.sortedBy { it.postedAt }.take(60).forEach {
                    val how = if (it.parsed) "lu : ${Money.format(it.amountCents, signed = true)} « ${it.label} »" else "non compris"
                    sb.append("- [$how] ${it.raw}\n")
                }
            }
        }
        sb.append("\n== Durées et erreurs récentes ==\n")
        val ev = Diagnostics.snapshot()
        if (ev.isEmpty()) sb.append("Rien d'enregistré depuis le lancement.\n")
        ev.groupBy { it.name }.forEach { (name, l) ->
            val ms = l.mapNotNull { it.ms }
            if (ms.isNotEmpty()) sb.append("$name : ${ms.size} fois, moyenne ${ms.average().toLong()} ms, max ${ms.max()} ms\n")
            l.filter { it.detail != null }.takeLast(5).forEach { sb.append("ERREUR $name (${Diagnostics.fmt(it.at)}) : ${it.detail}\n") }
        }
        sb.append("\n== Dernier plantage ==\n")
        sb.append(Diagnostics.lastCrash(ctx) ?: "Aucun.\n")
        return sb.toString()
    }
}
