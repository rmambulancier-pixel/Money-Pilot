package app.moneypilot.widget

import app.moneypilot.MoneyPilotApp
import app.moneypilot.data.Repository
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.PlanDuMois
import app.moneypilot.domain.Resume
import app.moneypilot.domain.SafeToSpend
import app.moneypilot.domain.Tableau
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Montant sûr de maintenant, calculé comme l'accueil (Tableau) : partagé par le grand widget, le widget compact, la ligne
 * publiée pour Étal et Centre, et les notifications, pour qu'ils affichent tous le même chiffre.
 */
object SafeNow {
    class Now(val snapshot: Repository.Snapshot, val tableau: Tableau.Resultat) {
        val safe: SafeToSpend.Result get() = tableau.safe
        val availableCents: Long get() = tableau.disponibleCents
    }

    suspend fun compute(app: MoneyPilotApp, repo: Repository, today: LocalDate = LocalDate.now()): Now {
        val s = repo.snapshot()
        val bankPending = app.bankPending.values.flatten()
        val live = LiveOps.enCours(repo.liveOpsSince(System.currentTimeMillis() - 11 * 86_400_000L), s.transactions, app.bankPending, s.links, today)
        val cfg = app.settings.cycleConfig(s.transactions, s.categories)
        val epargne = Tableau.epargneRestante(PlanDuMois.decode(app.settings.planDuMois), s.wallets, s.transactions, today)
        return Now(s, Tableau.calculer(s.wallets, s.transactions, s.rules, s.categories, cfg, today,
            live.sumOf { it.amountCents }, bankPending.sumOf { it.amountCents }, app.settings.echeancierExclus, epargne,
            s.planned, s.coffre, app.settings.prevoirEpargne, LiveOps.horsSolde(live, s.links).sumOf { it.amountCents }))
    }

    /**
     * Ligne résumé (Centre, Étal, widget compact). Jamais de chiffre inventé :
     * base fermée, aucun compte ou montants masqués donnent une ligne grise sans montant.
     */
    suspend fun ligne(app: MoneyPilotApp): Resume.Ligne {
        if (!app.settings.widgetShowAmounts) return Resume.indisponible(Resume.Etat.MASQUE)
        val repo = app.repository().getOrNull() ?: return Resume.indisponible(Resume.Etat.INDISPONIBLE)
        return runCatching {
            val today = LocalDate.now()
            val now = compute(app, repo, today)
            val s = now.snapshot
            val zone = ZoneId.systemDefault()
            if (s.wallets.isEmpty()) Resume.indisponible(Resume.Etat.AUCUN_COMPTE)
            else Resume.ligne(now.safe, today, now.tableau.situation).copy(donneesDu = Resume.donneesDu(s.wallets, s.links, zone),
                details = Resume.details(now.tableau, s.wallets, s.links, Instant.now(), zone))
        }.getOrElse { Resume.indisponible(Resume.Etat.INDISPONIBLE) }
    }
}
