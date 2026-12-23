package app.moneypilot.exchange

import android.content.Context
import android.net.Uri
import app.moneypilot.MoneyPilotApp
import app.moneypilot.data.Repository
import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.domain.Coffre
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * Lecture de Coffre, seulement s'il est signé par sa clé. À appeler hors du fil principal : Coffre fermé met plusieurs
 * secondes à ouvrir sa base. Rien ne lui est écrit.
 */
object CoffreClient {
    enum class Etat(val phrase: String) {
        OK("Lien actif."),
        COUPE("Lien coupé dans Coffre. Pour l'ouvrir : Coffre, Réglages, Autres applications, MoneyPilot."),
        ABSENT("Coffre n'est pas installé sur ce téléphone."),
        INCONNU("L'application Coffre installée n'est pas signée par sa clé : MoneyPilot ne lui demande rien."),
        ANCIEN("Ce Coffre ne partage rien encore : il faut la version 2.1 ou une plus récente."),
        ILLISIBLE("Coffre n'a pas répondu comme prévu. MoneyPilot réessaiera à la prochaine ouverture."),
    }

    class Reponse<T>(val etat: Etat, val valeur: T? = null)

    fun installe(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(Coffre.PACKAGE, 0); true }.getOrDefault(false)

    /** Paquet, certificat, et fournisseur bien tenu par Coffre : une autre application ne peut pas répondre à sa place. */
    fun verifier(ctx: Context): Etat = when {
        !installe(ctx) -> Etat.ABSENT
        !Signatures.trusted(ctx, Coffre.PACKAGE, Coffre.CERT_SHA256) -> Etat.INCONNU
        ctx.packageManager.resolveContentProvider(Coffre.AUTHORITY, 0)?.packageName != Coffre.PACKAGE -> Etat.ANCIEN
        else -> Etat.OK
    }

    fun paiements(ctx: Context) = lire(ctx, "paiements", Coffre::paiements)
    fun releves(ctx: Context) = lire(ctx, "documents", Coffre::releves)

    private const val REESSAI_MS = 2_000L

    private fun <T> lire(ctx: Context, table: String, analyser: (String) -> T?): Reponse<T> {
        val etat = verifier(ctx)
        if (etat != Etat.OK) return Reponse(etat)
        val r = interroger(ctx, table, analyser)
        // Coffre fermé peut dépasser le délai qu'il se donne pour s'ouvrir : le second appel le trouve prêt.
        return if (r.etat == Etat.ILLISIBLE) { Thread.sleep(REESSAI_MS); interroger(ctx, table, analyser) } else r
    }

    /** Coffre refuse par une SecurityException : l'utilisateur n'a pas activé le lien, ou l'a coupé. */
    internal fun <T> interroger(ctx: Context, table: String, analyser: (String) -> T?): Reponse<T> = try {
        val json = ctx.contentResolver.query(Uri.parse("content://${Coffre.AUTHORITY}/$table"), null, null, null, null)?.use { c ->
            val i = c.getColumnIndex("json")
            if (i >= 0 && c.moveToFirst()) c.getString(i) else null
        }
        json?.let(analyser)?.let { Reponse(Etat.OK, it) } ?: Reponse(Etat.ILLISIBLE)
    } catch (e: SecurityException) { Reponse(Etat.COUPE) } catch (e: Exception) { Reponse(Etat.ILLISIBLE) }

    /** Le document déchiffré par Coffre, si son empreinte est bien celle annoncée. */
    fun document(ctx: Context, r: Coffre.Releve): Reponse<ByteArray> {
        val etat = verifier(ctx)
        return if (etat == Etat.OK) telecharger(ctx, r) else Reponse(etat)
    }

    internal fun telecharger(ctx: Context, r: Coffre.Releve): Reponse<ByteArray> = try {
        val b = ctx.contentResolver.openInputStream(Uri.parse(r.uri))?.use(::borner)
        if (b != null && empreinte(b) == r.sha256) Reponse(Etat.OK, b) else Reponse(Etat.ILLISIBLE)
    } catch (e: SecurityException) { Reponse(Etat.COUPE) } catch (e: Exception) { Reponse(Etat.ILLISIBLE) }

    private fun borner(flux: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val tampon = ByteArray(64 * 1024)
        while (true) {
            val n = flux.read(tampon)
            if (n < 0) return out.toByteArray()
            out.write(tampon, 0, n)
            if (out.size() > Coffre.TAILLE_MAX) return null
        }
    }

    fun empreinte(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /**
     * Relit les paiements à faire et remplace la liste connue : un paiement disparu est fait ou supprimé. Lien coupé, d'un côté
     * ou de l'autre, ou Coffre absent : plus rien n'est gardé. Réponse illisible : la dernière liste reste. Null : lien coupé ici.
     */
    suspend fun synchroniser(app: MoneyPilotApp, repo: Repository): Etat? {
        val r = if (app.settings.lienCoffre) paiements(app) else null
        // Le lien a pu être coupé ici pendant la lecture.
        if (r == null || !app.settings.lienCoffre) { repo.replaceCoffrePayments(emptyList()); return null }
        appliquer(r, repo)
        return r.etat
    }

    internal suspend fun appliquer(r: Reponse<List<CoffrePaymentEntity>>, repo: Repository) = when (r.etat) {
        Etat.OK -> repo.replaceCoffrePayments(r.valeur.orEmpty())
        Etat.ILLISIBLE -> Unit
        else -> repo.replaceCoffrePayments(emptyList())
    }
}
