package app.moneypilot.widget

import app.moneypilot.MoneyPilotApp
import app.moneypilot.data.Repository
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.Resume
import app.moneypilot.domain.SafeToSpend
import java.time.LocalDate
import java.time.LocalTime

/**
 * Montant sûr de maintenant, calculé comme l'accueil : partagé par le grand widget, le widget compact
 * et la ligne publiée pour Étal, pour qu'ils affichent tous le même chiffre.
 */
object SafeNow {
    class Now(val snapshot: Repository.Snapshot, val safe: SafeToSpend.Result, val availableCents: Long)

    suspend fun compute(app: MoneyPilotApp, repo: Repository, today: LocalDate = LocalDate.now()): Now {
        val s = repo.snapshot()
        val bankPending = app.bankPending.values.flatten()
        val live = LiveOps.uncovered(repo.liveOpsSince(System.currentTimeMillis() - 11 * 86_400_000L), s.transactions, bankPending, today)
        val cfg = app.settings.cycleConfig(s.transactions, s.categories)
        val period = PayCycle.range(PayCycle.monthOf(today, cfg), cfg, today)
        val safe = SafeToSpend.compute(s.wallets, s.transactions, s.rules, period, today, cfg,
            live.sumOf { it.amountCents }, bankPending.sumOf { it.amountCents }, s.categories)
        return Now(s, safe, FinanceEngine.availableBalance(s.wallets, s.transactions))
    }

    /**
     * Ligne résumé (centre de commandement d'Étal, widget compact). Jamais de chiffre inventé :
     * base fermée, aucun compte ou montants masqués donnent une ligne grise sans montant.
     */
    suspend fun ligne(app: MoneyPilotApp): Resume.Ligne {
        if (!app.settings.widgetShowAmounts) return Resume.indisponible(Resume.Etat.MASQUE)
        val repo = app.repository().getOrNull() ?: return Resume.indisponible(Resume.Etat.INDISPONIBLE)
        return runCatching {
            val today = LocalDate.now()
            val now = compute(app, repo, today)
            if (now.snapshot.wallets.isEmpty()) Resume.indisponible(Resume.Etat.AUCUN_COMPTE)
            else Resume.ligne(now.safe, today, LocalTime.now())
        }.getOrElse { Resume.indisponible(Resume.Etat.INDISPONIBLE) }
    }
}
