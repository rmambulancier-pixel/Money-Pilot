package app.moneypilot.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.moneypilot.MainActivity
import app.moneypilot.MoneyPilotApp
import app.moneypilot.R
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.SafeToSpend
import app.moneypilot.domain.StatsEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * Widget d'écran d'accueil : sûr à dépenser par jour et disponible hors épargne.
 * Calculé sur le téléphone depuis la base chiffrée, rien n'est envoyé ni stocké en clair.
 * Le verrouillage de l'app ne protège pas l'écran d'accueil : les montants peuvent être masqués (Plus → Sécurité).
 */
class BalanceWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        scope.launch {
            try { render(context.applicationContext, manager, ids) } finally { pending.finish() }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Redessine tous les widgets posés (après une synchro, en quittant l'app…). Sans effet s'il n'y en a aucun. */
        fun refresh(context: Context) {
            val ctx = context.applicationContext
            val manager = AppWidgetManager.getInstance(ctx)
            val ids = manager.getAppWidgetIds(ComponentName(ctx, BalanceWidget::class.java))
            if (ids.isEmpty()) return
            scope.launch { runCatching { render(ctx, manager, ids) } }
        }

        private suspend fun render(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
            val app = ctx as MoneyPilotApp
            val views = RemoteViews(ctx.packageName, R.layout.widget_balance)
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            views.setOnClickPendingIntent(R.id.widget_root, open)
            val repo = app.repository().getOrNull()
            if (repo == null) {
                views.setTextViewText(R.id.widget_per_day, "—")
                views.setTextViewText(R.id.widget_caption, "Ouvre MoneyPilot")
                views.setTextViewText(R.id.widget_available, "")
            } else {
                val s = repo.snapshot()
                val today = LocalDate.now()
                val bankPending = app.bankPending.values.flatten()
                val live = LiveOps.uncovered(repo.liveOpsSince(System.currentTimeMillis() - 11 * 86_400_000L), s.transactions, bankPending, today)
                val cfg = app.settings.cycleConfig(s.transactions, s.categories)
                val period = PayCycle.range(PayCycle.monthOf(today, cfg), cfg, today)
                val safe = SafeToSpend.compute(s.wallets, s.transactions, s.rules, period, today, cfg,
                    live.sumOf { it.amountCents }, bankPending.sumOf { it.amountCents }, s.categories)
                val available = FinanceEngine.availableBalance(s.wallets, s.transactions)
                val show = app.settings.widgetShowAmounts
                fun m(c: Long) = if (show) Money.format(c) else "•••• €"
                views.setTextViewText(R.id.widget_per_day, m(safe.shownCents))
                views.setTextViewText(R.id.widget_caption, when (safe.mode) {
                    SafeToSpend.Mode.PER_DAY -> "sûr par jour pendant ${safe.daysLeft} j"
                    SafeToSpend.Mode.UNTIL_PAY -> if (safe.next?.late == true) "à tenir, paie en retard" else "à tenir jusqu'à la paie"
                    SafeToSpend.Mode.RESERVE -> "sur ta réserve, échéances déduites"
                    SafeToSpend.Mode.NOTHING -> "plus rien de sûr à dépenser"
                })
                val t = LocalTime.now()
                views.setTextViewText(R.id.widget_available, "Disponible ${m(available)} · ${"%02dh%02d".format(t.hour, t.minute)}")
            }
            manager.updateAppWidget(ids, views)
        }
    }
}
