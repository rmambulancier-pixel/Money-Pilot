package app.moneypilot.widget

import android.content.Intent
import app.moneypilot.MoneyPilotApp
import app.moneypilot.domain.Echange
import app.moneypilot.domain.Resume
import app.moneypilot.exchange.Signatures
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Prévient Centre quand la ligne résumé change : diffusion vide fr.centre.app.action.REFRESH, réservée au paquet
 * fr.centre.app, envoyée seulement si Centre est installé avec le bon certificat. Centre relit alors
 * content://app.moneypilot.resume/ligne ; aucune donnée ne passe par la diffusion.
 *
 * Appelé à chaque événement qui redessine les widgets (synchro, paiement en direct, sortie de l'app, réglages,
 * vérification toutes les 8 heures). L'heure de calcul ne compte pas comme un changement.
 */
object CentreNotifier {
    private val lock = Mutex()

    /** Ligne telle que Centre la lirait maintenant. */
    suspend fun ligne(app: MoneyPilotApp): Resume.Ligne =
        if (!app.settings.lienCentre) Resume.indisponible(Resume.Etat.DESACTIVE_CENTRE) else SafeNow.ligne(app)

    /** Vrai s'il faut prévenir : la clé diffère de la dernière signalée. */
    /** Base fermée (redémarrage) : pas une information nouvelle, on attend le prochain calcul. */
    fun changed(last: String, l: Resume.Ligne) =
        l != Resume.indisponible(Resume.Etat.INDISPONIBLE) && Resume.cle(l) != last

    fun intent() = Intent(Echange.CENTRE_REFRESH).setPackage(Echange.CENTRE_PACKAGE)

    suspend fun check(app: MoneyPilotApp) = lock.withLock {
        val l = ligne(app)
        if (!changed(app.settings.centreLastKey, l)) return@withLock
        app.settings.centreLastKey = Resume.cle(l)
        if (Signatures.trusted(app, Echange.CENTRE_PACKAGE, Echange.CENTRE_CERT_SHA256)) app.sendBroadcast(intent())
    }
}
