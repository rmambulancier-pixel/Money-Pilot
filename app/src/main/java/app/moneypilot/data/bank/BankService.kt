package app.moneypilot.data.bank

import android.content.Context
import android.net.Uri
import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.security.SecretStore
import app.moneypilot.domain.importing.ImportedLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Orchestration de la connexion bancaire. Les identifiants Enable Banking sont stockés chiffrés
 * (SecretStore) ; les opérations récupérées passent par le même aperçu que l'import de fichier :
 * rien n'entre dans la base sans validation.
 */
class BankService(context: Context) {
    private val secrets = SecretStore(context.applicationContext)

    data class PendingAuth(val bankName: String)
    data class Fetched(val lines: List<ImportedLine>, val bankBalanceCents: Long?, val pending: List<ImportedLine> = emptyList())

    val isConfigured: Boolean
        get() = secrets.getString(SecretStore.EB_APP_ID) != null && secrets.getString(SecretStore.EB_PRIVATE_KEY) != null

    val applicationId: String? get() = secrets.getString(SecretStore.EB_APP_ID)
    val redirectUrl: String get() = secrets.getString(SecretStore.EB_REDIRECT_URL) ?: DEFAULT_REDIRECT

    /** Vérifie la clé avant de l'enregistrer : une clé illisible est refusée tout de suite. */
    fun saveConfig(appId: String, pem: String, redirect: String) {
        require(appId.isNotBlank()) { "Identifiant d'application manquant." }
        require(redirect.startsWith("https://")) { "L'adresse de retour doit commencer par https://" }
        EnableBankingClient.parsePrivateKey(pem)
        secrets.putString(SecretStore.EB_APP_ID, appId.trim())
        secrets.putString(SecretStore.EB_PRIVATE_KEY, pem)
        secrets.putString(SecretStore.EB_REDIRECT_URL, redirect.trim())
    }

    fun clearConfig() {
        listOf(SecretStore.EB_APP_ID, SecretStore.EB_PRIVATE_KEY, SecretStore.EB_REDIRECT_URL,
            SecretStore.EB_PENDING_STATE, SecretStore.EB_PENDING_BANK).forEach(secrets::delete)
    }

    private fun client(): EnableBankingClient {
        val id = secrets.getString(SecretStore.EB_APP_ID) ?: error("Connexion bancaire non configurée.")
        val pem = secrets.getString(SecretStore.EB_PRIVATE_KEY) ?: error("Clé privée absente.")
        return EnableBankingClient(id, EnableBankingClient.parsePrivateKey(pem))
    }

    suspend fun listBanks() = withContext(Dispatchers.IO) { client().listAspsps("FR") }

    /** Retourne l'URL de la banque. Un « state » aléatoire protège le retour contre la falsification. */
    suspend fun startAuth(bank: EnableBankingClient.Aspsp): String = withContext(Dispatchers.IO) {
        val state = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        secrets.putString(SecretStore.EB_PENDING_STATE, state)
        secrets.putString(SecretStore.EB_PENDING_BANK, bank.name)
        // Consentement : le maximum permis par la banque (souvent 180 jours), marge de 1 h.
        val validUntil = Instant.now().plusSeconds((bank.maxConsentSeconds - 3600).coerceAtLeast(86_400))
        client().startAuth(bank, redirectUrl, state, validUntil)
    }

    fun isCallback(url: String) = url.startsWith(redirectUrl)

    /** Termine l'autorisation à partir de l'adresse de retour (interceptée ou collée). */
    suspend fun completeAuth(callbackUrl: String): Pair<PendingAuth, EnableBankingClient.Session> = withContext(Dispatchers.IO) {
        val uri = Uri.parse(callbackUrl.trim())
        uri.getQueryParameter("error")?.let { err ->
            throw IllegalStateException("Autorisation refusée : ${uri.getQueryParameter("error_description") ?: err}")
        }
        val code = uri.getQueryParameter("code") ?: throw IllegalStateException("Adresse de retour sans code d'autorisation.")
        val expected = secrets.getString(SecretStore.EB_PENDING_STATE)
        if (expected == null || uri.getQueryParameter("state") != expected) {
            throw IllegalStateException("Retour de banque inattendu (state invalide). Recommencez la connexion.")
        }
        val bank = secrets.getString(SecretStore.EB_PENDING_BANK) ?: "Banque"
        val session = client().createSession(code)
        secrets.delete(SecretStore.EB_PENDING_STATE)
        PendingAuth(bank) to session
    }

    /**
     * Récupère les opérations d'un compte relié. Premier passage : tout l'historique disponible
     * (repli sur 90 jours si la banque refuse). Ensuite : depuis la dernière
     * synchronisation moins 10 jours, pour rattraper les opérations comptabilisées en retard.
     */
    suspend fun fetch(link: BankLinkEntity, today: LocalDate = LocalDate.now()): Fetched = withContext(Dispatchers.IO) {
        val c = client()
        val first = link.lastSyncMillis == null
        val lines = if (first) {
            // Première synchro (juste après l'autorisation) : tout l'historique que la banque accepte de donner.
            runCatching { c.transactions(link.accountUid, today.minusYears(5), longest = true) }
                .getOrElse { c.transactions(link.accountUid, today.minusDays(89)) }
        } else {
            val from = Instant.ofEpochMilli(link.lastSyncMillis!!).atZone(ZoneId.systemDefault()).toLocalDate().minusDays(10)
            c.transactions(link.accountUid, from)
        }
        val balance = runCatching { c.balance(link.accountUid) }.getOrNull()
        Fetched(lines, balance, c.pendingSeen.distinctBy { it.externalId })
    }

    /** Relit tout l'historique que la banque veut bien redonner (pour récupérer les codes d'activité). */
    suspend fun fetchHistory(link: BankLinkEntity, today: LocalDate = LocalDate.now()): List<ImportedLine> = withContext(Dispatchers.IO) {
        val c = client()
        runCatching { c.transactions(link.accountUid, today.minusYears(3), longest = true) }
            .getOrElse { c.transactions(link.accountUid, today.minusDays(89)) }
    }

    companion object {
        /** Adresse à déclarer dans le portail Enable Banking. Jamais chargée : l'app l'intercepte. */
        const val DEFAULT_REDIRECT = "https://localhost/moneypilot/callback"
    }
}
