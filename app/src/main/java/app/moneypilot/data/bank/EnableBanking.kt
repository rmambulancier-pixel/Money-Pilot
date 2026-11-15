package app.moneypilot.data.bank

import app.moneypilot.domain.importing.ImportedLine
import app.moneypilot.domain.importing.parseSignedAmount
import app.moneypilot.domain.importing.sha1
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

/**
 * Client minimal de l'API Enable Banking (agrégateur DSP2 agréé).
 *
 * - Un seul hôte est contacté : api.enablebanking.com, en HTTPS uniquement.
 * - Authentification : JWT RS256 signé localement avec la clé privée de TON application
 *   Enable Banking (mode « comptes personnels »). Aucun serveur intermédiaire.
 * - Lecture seule : comptes, soldes, opérations. Aucune initiation de paiement n'est codée.
 */
class EnableBankingClient(
    private val applicationId: String,
    private val privateKey: PrivateKey,
    private val http: Http = Http.Default,
) {
    class ApiException(val status: Int, val code: String?, message: String) : IOException(message)

    /** Abstraction HTTP pour pouvoir tester sans réseau. */
    fun interface Http {
        fun request(method: String, url: String, headers: Map<String, String>, body: String?): Pair<Int, String>

        companion object {
            val Default = Http { method, url, headers, body ->
                val conn = URL(url).openConnection() as HttpsURLConnection
                try {
                    conn.requestMethod = method
                    conn.connectTimeout = 20_000
                    conn.readTimeout = 60_000
                    conn.instanceFollowRedirects = false
                    headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                    if (body != null) {
                        conn.doOutput = true
                        conn.outputStream.use { it.write(body.toByteArray()) }
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    data class Aspsp(val name: String, val country: String, val maxConsentSeconds: Long, val beta: Boolean)
    data class Account(val uid: String, val iban: String?, val name: String?, val currency: String?)
    data class Session(val sessionId: String, val accounts: List<Account>, val validUntil: Instant?)

    companion object {
        const val BASE = "https://api.enablebanking.com"
        private val json = Json { ignoreUnknownKeys = true }

        /** Lit une clé privée PEM PKCS#8 (« BEGIN PRIVATE KEY »), format fourni par Enable Banking. */
        fun parsePrivateKey(pem: String): PrivateKey {
            if (pem.contains("BEGIN RSA PRIVATE KEY")) {
                throw IllegalArgumentException("Clé au format PKCS#1 : convertissez-la en PKCS#8 (« BEGIN PRIVATE KEY »).")
            }
            val b64 = pem.lines().filter { !it.startsWith("-----") }.joinToString("").replace(Regex("\\s"), "")
            require(b64.isNotEmpty()) { "Fichier de clé vide ou illisible." }
            val der = Base64.getDecoder().decode(b64)
            return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
        }

        private fun b64url(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        fun buildJwt(appId: String, key: PrivateKey, nowSeconds: Long, ttlSeconds: Long = 3600): String {
            val header = """{"typ":"JWT","alg":"RS256","kid":"$appId"}"""
            val payload = """{"iss":"enablebanking.com","aud":"api.enablebanking.com","iat":$nowSeconds,"exp":${nowSeconds + ttlSeconds}}"""
            val signingInput = b64url(header.toByteArray()) + "." + b64url(payload.toByteArray())
            val sig = Signature.getInstance("SHA256withRSA").apply { initSign(key); update(signingInput.toByteArray()) }.sign()
            return signingInput + "." + b64url(sig)
        }

        private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
        private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject

        fun parseAspsps(body: String): List<Aspsp> =
            json.parseToJsonElement(body).jsonObject["aspsps"]?.jsonArray?.map { e ->
                val o = e.jsonObject
                Aspsp(
                    name = o["name"].str() ?: "?",
                    country = o["country"].str() ?: "",
                    maxConsentSeconds = (o["maximum_consent_validity"] as? JsonPrimitive)?.longOrNull ?: 7_776_000L,
                    beta = (o["beta"] as? JsonPrimitive)?.contentOrNull == "true",
                )
            }.orEmpty().sortedBy { it.name.lowercase() }

        fun parseSession(body: String): Session {
            val o = json.parseToJsonElement(body).jsonObject
            val accounts = (o["accounts"] as? JsonArray).orEmpty().map { e ->
                val a = e.jsonObject
                Account(
                    uid = a["uid"].str() ?: throw IOException("Compte sans identifiant"),
                    iban = a.obj("account_id")?.get("iban").str(),
                    name = a["name"].str() ?: a["product"].str(),
                    currency = a["currency"].str(),
                )
            }
            val validUntil = o.obj("access")?.get("valid_until").str()?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
            return Session(o["session_id"].str() ?: throw IOException("Réponse sans session_id"), accounts, validUntil)
        }

        /**
         * Convertit la réponse /transactions en lignes d'import.
         * Seules les opérations comptabilisées (BOOK) sont gardées : les « à venir » changent encore.
         */
        fun parseTransactions(body: String, accountUid: String, pending: Boolean = false): Pair<List<ImportedLine>, String?> {
            val o = json.parseToJsonElement(body).jsonObject
            val list = (o["transactions"] as? JsonArray).orEmpty().mapNotNull { e ->
                val t = e.jsonObject
                val status = t["status"].str()
                if (pending) { if (status != "PDNG") return@mapNotNull null } else if (status != null && status != "BOOK") return@mapNotNull null
                val amtObj = t.obj("transaction_amount") ?: return@mapNotNull null
                if ((amtObj["currency"].str() ?: "EUR") != "EUR") return@mapNotNull null
                val raw = parseSignedAmount(amtObj["amount"].str() ?: return@mapNotNull null) ?: return@mapNotNull null
                if (raw == 0L) return@mapNotNull null // validations à 0 € (ex. accès d'un service tiers) : pas des opérations
                val abs = kotlin.math.abs(raw)
                val signed = when (t["credit_debit_indicator"].str()) {
                    "DBIT" -> -abs
                    "CRDT" -> abs
                    else -> raw
                }
                val date = listOf("booking_date", "value_date", "transaction_date")
                    .firstNotNullOfOrNull { k -> t[k].str()?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } }
                    ?: return@mapNotNull null
                val party = if (signed < 0) t.obj("creditor")?.get("name").str() else t.obj("debtor")?.get("name").str()
                val info = (t["remittance_information"] as? JsonArray)?.mapNotNull { it.str() }.orEmpty()
                val label = (listOfNotNull(party) + info).distinct().joinToString(" ").replace(Regex("\\s+"), " ").trim().ifBlank { "Opération bancaire" }
                val ref = t["entry_reference"].str()
                // Identifiant indépendant de la session : il reste le même après un renouvellement d'accès
                // (l'unicité est garantie par portefeuille dans la base).
                val ext = "eb:" + (ref ?: sha1("$date|$signed|$label"))
                ImportedLine(ext, date, signed, label, t["merchant_category_code"].str())
            }
            return list to o["continuation_key"].str()
        }

        fun parseBalance(body: String): Long? {
            val arr = (json.parseToJsonElement(body).jsonObject["balances"] as? JsonArray).orEmpty().map { it.jsonObject }
            // Préférence : solde comptable clôturé, puis disponible, puis le premier.
            val pref = listOf("CLBD", "ITBD", "XPCD", "CLAV", "ITAV")
            val best = pref.firstNotNullOfOrNull { type -> arr.firstOrNull { it["balance_type"].str() == type } } ?: arr.firstOrNull()
            return best?.obj("balance_amount")?.get("amount").str()?.let { parseSignedAmount(it) }
        }

        fun maskIban(iban: String?): String =
            iban?.replace(" ", "")?.let { if (it.length > 8) it.take(4) + " •••• " + it.takeLast(4) else it } ?: "—"
    }

    private fun call(method: String, path: String, body: String? = null): String {
        val now = Instant.now().epochSecond
        val headers = buildMap {
            put("Authorization", "Bearer " + buildJwt(applicationId, privateKey, now))
            put("Accept", "application/json")
            if (body != null) put("Content-Type", "application/json")
        }
        // Pas d'en-têtes PSU inventés (adresse IP fictive) : beaucoup de banques limitent alors
        // la lecture à 4 synchronisations par jour, ce qui suffit pour un usage personnel.
        val (code, text) = http.request(method, BASE + path, headers, body)
        if (code !in 200..299) {
            val err = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            val errCode = err?.get("error").str() ?: err?.get("code").str()
            val msg = err?.get("message").str() ?: err?.get("detail").str() ?: "Erreur HTTP $code"
            throw ApiException(code, errCode, msg)
        }
        return text
    }

    fun listAspsps(country: String = "FR"): List<Aspsp> =
        parseAspsps(call("GET", "/aspsps?country=$country&psu_type=personal"))

    /** Démarre l'autorisation : renvoie l'URL de la banque où l'utilisateur s'authentifie. */
    fun startAuth(aspsp: Aspsp, redirectUrl: String, state: String, validUntil: Instant): String {
        val body = buildJsonObject {
            put("access", buildJsonObject { put("valid_until", OffsetDateTime.ofInstant(validUntil, ZoneOffset.UTC).toString()) })
            put("aspsp", buildJsonObject { put("name", aspsp.name); put("country", aspsp.country) })
            put("state", state)
            put("redirect_url", redirectUrl)
            put("psu_type", "personal")
            put("language", "fr")
        }.toString()
        val o = json.parseToJsonElement(call("POST", "/auth", body)).jsonObject
        return o["url"].str() ?: throw IOException("Réponse sans URL d'autorisation")
    }

    fun createSession(code: String): Session =
        parseSession(call("POST", "/sessions", buildJsonObject { put("code", code) }.toString()))

    /** Opérations « en attente » vues lors du dernier appel à [transactions] (affichage seulement, jamais enregistrées). */
    var pendingSeen: MutableList<ImportedLine> = mutableListOf()
        private set

    fun balance(accountUid: String): Long? = parseBalance(call("GET", "/accounts/$accountUid/balances"))

    /** Toutes les opérations depuis [from], pages comprises (on suit continuation_key jusqu'au bout). */
    /**
     * [longest] = true : demande à la banque tout l'historique disponible (stratégie « longest »).
     * À utiliser juste après l'autorisation : beaucoup de banques ne donnent l'historique complet
     * que pendant l'heure qui suit, puis seulement 90 jours.
     */
    fun transactions(accountUid: String, from: LocalDate, longest: Boolean = false): List<ImportedLine> {
        val out = mutableListOf<ImportedLine>()
        pendingSeen = mutableListOf()
        var key: String? = null
        var guard = 0
        do {
            val q = buildString {
                append("/accounts/$accountUid/transactions?date_from=$from")
                if (longest) append("&strategy=longest")
                if (key != null) append("&continuation_key=" + URLEncoder.encode(key, "UTF-8"))
            }
            val body = call("GET", q)
            val (lines, next) = parseTransactions(body, accountUid)
            out += lines
            pendingSeen += parseTransactions(body, accountUid, pending = true).first
            key = next
        } while (key != null && ++guard < 200)
        return out
    }
}
