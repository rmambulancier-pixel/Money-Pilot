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
 * Ligne MoneyPilot du centre de commandement d'Étal (Coffre#28), contrat version 1 de docs/centre-commandement.md
 * d'Étal : content://app.moneypilot.resume/ligne, un curseur d'une ligne, colonne `json`.
 *
 * Lisible uniquement par Étal (paquet et certificat vérifiés), en lecture seule. Ne publie que le montant sûr par jour
 * et le disponible jusqu'à la fin de la période, arrondis à l'euro, ou un état gris sans montant : échange avec Étal
 * coupé, montants masqués, base fermée, aucun compte. Jamais un chiffre inventé ; le calcul reste dans MoneyPilot.
 */
class ResumeProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context ?: return null
        if (callingPackage != Echange.ETAL_PACKAGE || !Signatures.trusted(ctx, callingPackage, Echange.ETAL_CERT_SHA256)) {
            throw SecurityException("Réservé à Étal")
        }
        if (uri.lastPathSegment != "ligne") return null
        val app = ctx.applicationContext as MoneyPilotApp
        val ligne = if (!app.settings.echangeEtal) Resume.indisponible(Resume.Etat.DESACTIVE)
            else kotlinx.coroutines.runBlocking { SafeNow.ligne(app) }
        return MatrixCursor(arrayOf("json")).apply { addRow(arrayOf(Resume.json(ligne, OffsetDateTime.now()))) }
    }

    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Lecture seule")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Lecture seule")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Lecture seule")
}
