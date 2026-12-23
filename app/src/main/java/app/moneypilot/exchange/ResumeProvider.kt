package app.moneypilot.exchange

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import app.moneypilot.MoneyPilotApp
import app.moneypilot.domain.Echange
import app.moneypilot.domain.Resume
import app.moneypilot.widget.SafeNow
import java.time.OffsetDateTime

/**
 * Ligne MoneyPilot pour Centre et Étal (Coffre#28), contrat version 1 (docs/echange-etal.md) :
 * content://app.moneypilot.resume/ligne, un curseur d'une ligne, colonne `json`.
 *
 * Lisible uniquement par Étal et par Centre (paquet et certificat vérifiés), en lecture seule. Chaque lecteur a son
 * interrupteur : échange avec Étal, lien avec Centre. Quand la ligne change, Centre est prévenu par une diffusion
 * vide (fr.centre.app.action.REFRESH, réservée à son paquet) et vient la relire. Ne publie que le montant sûr par jour,
 * le disponible et son échéance, arrondis à l'euro, avec la date des données, ou un état gris sans montant : échange avec
 * Étal coupé, montants masqués, base fermée, aucun compte. Les détails ne sont envoyés qu'à Centre. Jamais un chiffre
 * inventé ; le calcul reste dans MoneyPilot.
 */
class ResumeProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context ?: return null
        val reader = reader(ctx, callingPackage) ?: throw SecurityException("Réservé à Étal et à Centre")
        if (uri.lastPathSegment != "ligne") return null
        val app = ctx.applicationContext as MoneyPilotApp
        val ligne = when {
            reader == Reader.ETAL && !app.settings.echangeEtal -> Resume.indisponible(Resume.Etat.DESACTIVE)
            reader == Reader.CENTRE && !app.settings.lienCentre -> Resume.indisponible(Resume.Etat.DESACTIVE_CENTRE)
            else -> kotlinx.coroutines.runBlocking { SafeNow.ligne(app) }
        }
        return MatrixCursor(arrayOf("json")).apply { addRow(arrayOf(Resume.json(ligne, OffsetDateTime.now(), avecDetails = reader == Reader.CENTRE))) }
    }

    enum class Reader { ETAL, CENTRE }

    companion object {
        /** Lecteur autorisé d'après le paquet appelant et son certificat, ou null. */
        fun reader(ctx: android.content.Context, pkg: String?): Reader? = when (pkg) {
            Echange.ETAL_PACKAGE -> Reader.ETAL.takeIf { Signatures.trusted(ctx, pkg, Echange.ETAL_CERT_SHA256) }
            Echange.CENTRE_PACKAGE -> Reader.CENTRE.takeIf { Signatures.trusted(ctx, pkg, Echange.CENTRE_CERT_SHA256) }
            else -> null
        }
    }

    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Lecture seule")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Lecture seule")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Lecture seule")
}
