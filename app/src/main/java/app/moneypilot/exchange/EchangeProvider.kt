package app.moneypilot.exchange

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import app.moneypilot.MoneyPilotApp
import app.moneypilot.domain.Echange
import app.moneypilot.domain.Preuves
import java.time.LocalDate
import java.time.OffsetDateTime

/** Une application tierce est-elle bien celle attendue : nom de paquet et certificat de signature. */
object Signatures {
    fun trusted(ctx: Context, pkg: String?, sha256Hex: String): Boolean {
        if (pkg == null) return false
        val digest = sha256Hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return runCatching { ctx.packageManager.hasSigningCertificate(pkg, digest, PackageManager.CERT_INPUT_SHA256) }.getOrDefault(false)
    }
}

/**
 * Document « banque » pour Étal : virements des plateformes et achats pour la revente, rien d'autre.
 * Lisible uniquement par Étal (paquet et certificat vérifiés), et seulement si l'utilisateur a activé l'échange.
 * En lecture seule. URI : content://app.moneypilot.echange/banque?depuis=AAAA-MM-JJ (version 1)
 * et content://app.moneypilot.echange/mouvements?apres=N (version 2, preuves bancaires).
 */
class EchangeProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context ?: return null
        if (!Signatures.trusted(ctx, callingPackage, Echange.ETAL_CERT_SHA256) || callingPackage != Echange.ETAL_PACKAGE) {
            throw SecurityException("Réservé à Étal")
        }
        val app = ctx.applicationContext as MoneyPilotApp
        val cursor = MatrixCursor(arrayOf("json", "etat"))
        if (!app.settings.echangeEtal) { cursor.addRow(arrayOf(null, "desactive")); return cursor }
        val path = uri.lastPathSegment
        if (path != "banque" && path != "mouvements") return null
        val repo = app.repository().getOrNull() ?: run { cursor.addRow(arrayOf(null, "indisponible")); return cursor }
        val now = OffsetDateTime.now().withNano(0).toString()
        if (path == "mouvements") {
            // Contrat version 2 : preuves bancaires, journal des transmissions lu à partir du numéro [apres].
            val apres = uri.getQueryParameter("apres")?.toLongOrNull() ?: 0L
            val doc = kotlinx.coroutines.runBlocking { repo.echangeMouvements(apres, LocalDate.now().minusMonths(13).withDayOfMonth(1), now) }
            cursor.addRow(arrayOf(Echange.json.encodeToString(Preuves.Document.serializer(), doc), "ok"))
            return cursor
        }
        val depuis = uri.getQueryParameter("depuis")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: LocalDate.now().minusMonths(13).withDayOfMonth(1)
        val doc = kotlinx.coroutines.runBlocking { repo.echangeBanque(depuis, now) }
        cursor.addRow(arrayOf(Echange.json.encodeToString(Echange.Banque.serializer(), doc), "ok"))
        return cursor
    }

    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Lecture seule")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Lecture seule")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Lecture seule")
}

/** Lecture du net attendu dans MesHeures : seulement si MesHeures est signé par sa clé et que le lien est actif. */
object MesHeuresClient {
    fun genuine(ctx: Context) =
        runCatching { ctx.packageManager.getPackageInfo(app.moneypilot.domain.SalaireAttendu.MESHEURES_PACKAGE, 0); true }.getOrDefault(false) &&
            Signatures.trusted(ctx, app.moneypilot.domain.SalaireAttendu.MESHEURES_PACKAGE, app.moneypilot.domain.SalaireAttendu.MESHEURES_CERT_SHA256)

    fun read(ctx: Context): app.moneypilot.domain.SalaireAttendu.Document? {
        val mp = ctx.applicationContext as? MoneyPilotApp ?: return null
        if (!mp.settings.lienMesHeures || !genuine(ctx)) return null
        return runCatching {
            ctx.contentResolver.query(Uri.parse("content://${app.moneypilot.domain.SalaireAttendu.MESHEURES_AUTHORITY}/paie"), null, null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let(app.moneypilot.domain.SalaireAttendu::parse) else null
            }
        }.getOrNull()
    }
}

/** Lecture du document « activite » d'Étal (ventes, commandes fournisseurs, fournitures, stock). */
object EtalClient {
    fun installed(ctx: Context): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(Echange.ETAL_PACKAGE, 0); true }.getOrDefault(false)

    /** Étal installé et signé par sa clé : sinon, on ne lui demande rien. */
    fun genuine(ctx: Context) = installed(ctx) && Signatures.trusted(ctx, Echange.ETAL_PACKAGE, Echange.ETAL_CERT_SHA256)

    /** Null si Étal est absent, pas encore à jour (pas d'échange), ou refuse. */
    fun read(ctx: Context): Echange.Activite? {
        if (!genuine(ctx)) return null
        return runCatching {
            ctx.contentResolver.query(Uri.parse("content://${Echange.ETAL_AUTHORITY}/activite"), null, null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let(Echange::parseActivite) else null
            }
        }.getOrNull()
    }
}
