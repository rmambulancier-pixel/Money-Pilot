package app.moneypilot.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.moneypilot.MainActivity
import app.moneypilot.R

/** Widget de saisie : trois boutons qui ouvrent directement la bonne page (aucun montant affiché). */
class QuickWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.widget_quick)
        fun open(action: String, code: Int) = PendingIntent.getActivity(context, code,
            Intent(context, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        views.setOnClickPendingIntent(R.id.quick_expense, open(MainActivity.ACTION_EXPENSE, 11))
        views.setOnClickPendingIntent(R.id.quick_income, open(MainActivity.ACTION_INCOME, 12))
        views.setOnClickPendingIntent(R.id.quick_ask, open(MainActivity.ACTION_ASK, 13))
        manager.updateAppWidget(ids, views)
    }
}
