package app.moneypilot.widget

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import app.moneypilot.MoneyPilotApp
import app.moneypilot.domain.LiveOps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Lit les notifications de l'application Revolut, et UNIQUEMENT elles : toute autre notification est ignorée
 * dès la première ligne, sans être lue ni enregistrée. Le texte retenu reste dans la base chiffrée du téléphone.
 */
class LiveNotificationService : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != LiveOps.REVOLUT_PACKAGE) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return
        val app = applicationContext as MoneyPilotApp
        scope.launch {
            val repo = app.repository().getOrNull() ?: return@launch
            if (!LiveOps.worthKeeping(title, text)) return@launch
            val parsed = LiveOps.parse(title, text)
            val raw = listOfNotNull(title, text).joinToString(" · ")
            if (repo.recordLiveOp(raw, parsed)) BalanceWidget.refresh(app)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun isEnabled(ctx: Context): Boolean = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        fun component(ctx: Context) = ComponentName(ctx, LiveNotificationService::class.java)
    }
}
