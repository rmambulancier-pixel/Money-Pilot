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
import app.moneypilot.domain.Resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Widget compact 4 × 1 (Coffre#28), aux couleurs des compacts d'Étal et de MesHeures : fond Terre nuit, libellé sable,
 * texte blanc. Même ligne que celle publiée pour Centre et Étal : sûr par jour et disponible avec leur échéance, ou un
 * état gris sans montant. Le statut est en haut à droite, le titre prend toute la largeur. Calculé sur le téléphone.
 */
class CompactWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        scope.launch {
            try { render(context.applicationContext, manager, ids) } finally { pending.finish() }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun refresh(context: Context) {
            val ctx = context.applicationContext
            val manager = AppWidgetManager.getInstance(ctx)
            val ids = manager.getAppWidgetIds(ComponentName(ctx, CompactWidget::class.java))
            if (ids.isEmpty()) return
            scope.launch { runCatching { render(ctx, manager, ids) } }
        }

        /** Couleurs du centre de commandement d'Étal, pour que les lignes s'alignent d'une page à l'autre. */
        fun color(ton: Resume.Ton): Int = when (ton) {
            Resume.Ton.VERT -> 0xFF7DD69B.toInt()
            Resume.Ton.ORANGE -> 0xFFF5B54A.toInt()
            Resume.Ton.ROUGE -> 0xFFF2647A.toInt()
            Resume.Ton.GRIS -> 0x99FFFFFF.toInt()
            Resume.Ton.NORMAL -> 0xFFFFFFFF.toInt()
        }

        private suspend fun render(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
            val app = ctx as MoneyPilotApp
            val views = RemoteViews(ctx.packageName, R.layout.widget_compact)
            val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            views.setOnClickPendingIntent(R.id.mc_root, open)
            val l = SafeNow.ligne(app)
            views.setTextViewText(R.id.mc_main, l.principal)
            // Le texte principal reste blanc, sauf état sans montant (gris) ; l'état coloré passe par le statut.
            views.setTextColor(R.id.mc_main, if (l.ton == Resume.Ton.GRIS) color(Resume.Ton.GRIS) else color(Resume.Ton.NORMAL))
            views.setTextViewText(R.id.mc_status, l.statut.ifBlank { l.donneesDu?.let { "données du ${it.dayOfMonth}/%02d à %02dh%02d".format(it.monthValue, it.hour, it.minute) } ?: "" })
            views.setTextColor(R.id.mc_status, if (l.ton == Resume.Ton.NORMAL) 0xFFE8C9A0.toInt() else color(l.ton))
            manager.updateAppWidget(ids, views)
        }
    }
}
