package app.moneypilot

import app.moneypilot.data.bank.EnableBankingClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.time.LocalDate
import java.util.Base64

class EnableBankingTest {

    private val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
    private val pem = "-----BEGIN PRIVATE KEY-----\n" +
        Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(kp.private.encoded) +
        "\n-----END PRIVATE KEY-----\n"

    @Test fun jwt_rs256_verifiable() {
        val key = EnableBankingClient.parsePrivateKey(pem)
        val jwt = EnableBankingClient.buildJwt("app-123", key, nowSeconds = 1_800_000_000)
        val parts = jwt.split(".")
        assertEquals(3, parts.size)
        val dec = Base64.getUrlDecoder()
        val header = String(dec.decode(parts[0]))
        val payload = String(dec.decode(parts[1]))
        assertTrue(header.contains("\"alg\":\"RS256\"") && header.contains("\"kid\":\"app-123\""))
        assertTrue(payload.contains("\"aud\":\"api.enablebanking.com\"") && payload.contains("\"exp\":1800003600"))
        val ok = Signature.getInstance("SHA256withRSA").apply {
            initVerify(kp.public); update("${parts[0]}.${parts[1]}".toByteArray())
        }.verify(dec.decode(parts[2]))
        assertTrue(ok)
    }

    @Test fun cle_pkcs1_refusee_clairement() {
        assertThrows(IllegalArgumentException::class.java) {
            EnableBankingClient.parsePrivateKey("-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----")
        }
    }

    @Test fun session_et_comptes() {
        val s = EnableBankingClient.parseSession(
            """{"session_id":"s-1","accounts":[{"uid":"u-1","account_id":{"iban":"FR7630004000031234567890143"},"name":"Compte chèques","currency":"EUR"}],
               "aspsp":{"name":"BNP Paribas","country":"FR"},"psu_type":"personal","access":{"valid_until":"2027-05-13T10:00:00.000000+00:00"}}"""
        )
        assertEquals("s-1", s.sessionId)
        assertEquals("u-1", s.accounts[0].uid)
        assertEquals("FR76 •••• 0143", EnableBankingClient.maskIban(s.accounts[0].iban))
        assertTrue(s.validUntil != null)
    }

    @Test fun transactions_book_seulement_et_signe() {
        val body = """{"transactions":[
            {"entry_reference":"R1","transaction_amount":{"amount":"45.90","currency":"EUR"},"credit_debit_indicator":"DBIT","status":"BOOK",
             "booking_date":"2026-11-12","creditor":{"name":"LECLERC"},"remittance_information":["CB 12/11"]},
            {"entry_reference":"R2","transaction_amount":{"amount":"2100.00","currency":"EUR"},"credit_debit_indicator":"CRDT","status":"BOOK",
             "booking_date":"2026-11-01","debtor":{"name":"EMPLOYEUR SAS"},"remittance_information":["SALAIRE NOVEMBRE"]},
            {"entry_reference":"R3","transaction_amount":{"amount":"9.99","currency":"EUR"},"credit_debit_indicator":"DBIT","status":"PDNG","booking_date":"2026-11-14"},
            {"transaction_amount":{"amount":"5.00","currency":"USD"},"credit_debit_indicator":"DBIT","status":"BOOK","booking_date":"2026-11-10"}
            ],"continuation_key":"next-page"}"""
        val (lines, next) = EnableBankingClient.parseTransactions(body, "u-1")
        assertEquals(2, lines.size)
        assertEquals(-4590L, lines[0].amountCents)
        assertEquals("LECLERC CB 12/11", lines[0].label)
        assertEquals("eb:R1", lines[0].externalId)
        assertEquals(210000L, lines[1].amountCents)
        assertEquals(LocalDate.of(2026, 11, 1), lines[1].date)
        assertEquals("next-page", next)
    }

    @Test fun derniere_page() {
        val (lines, next) = EnableBankingClient.parseTransactions("""{"transactions":[],"continuation_key":null}""", "u")
        assertTrue(lines.isEmpty())
        assertNull(next)
    }

    @Test fun solde_prefere_comptable() {
        val b = """{"balances":[{"name":"x","balance_amount":{"amount":"1200.50","currency":"EUR"},"balance_type":"ITAV"},
                  {"name":"y","balance_amount":{"amount":"-35.10","currency":"EUR"},"balance_type":"CLBD"}]}"""
        assertEquals(-3510L, EnableBankingClient.parseBalance(b))
    }

    @Test fun pagination_suivie_jusqu_au_bout() {
        val calls = mutableListOf<String>()
        val http = EnableBankingClient.Http { _, url, headers, _ ->
            calls += url
            assertTrue(headers["Authorization"]!!.startsWith("Bearer "))
            if ("continuation_key" !in url) 200 to """{"transactions":[{"entry_reference":"A","transaction_amount":{"amount":"1.00","currency":"EUR"},"credit_debit_indicator":"DBIT","status":"BOOK","booking_date":"2026-11-01"}],"continuation_key":"k2"}"""
            else 200 to """{"transactions":[{"entry_reference":"B","transaction_amount":{"amount":"2.00","currency":"EUR"},"credit_debit_indicator":"DBIT","status":"BOOK","booking_date":"2026-11-02"}]}"""
        }
        val client = EnableBankingClient("app", EnableBankingClient.parsePrivateKey(pem), http)
        val lines = client.transactions("u-1", LocalDate.of(2026, 10, 1))
        assertEquals(2, lines.size)
        assertEquals(2, calls.size)
        assertTrue(calls.all { it.startsWith("https://api.enablebanking.com/accounts/u-1/transactions?date_from=2026-10-01") })
    }

    @Test fun erreur_api_lisible() {
        val http = EnableBankingClient.Http { _, _, _, _ -> 401 to """{"error":"EXPIRED_SESSION","message":"Session expired"}""" }
        val client = EnableBankingClient("app", EnableBankingClient.parsePrivateKey(pem), http)
        val e = assertThrows(EnableBankingClient.ApiException::class.java) { client.balance("u") }
        assertEquals("EXPIRED_SESSION", e.code)
        assertEquals(401, e.status)
    }

    @Test fun validations_a_zero_euro_ignorees() {
        val body = """{"transactions":[{"entry_reference":"Z","transaction_amount":{"amount":"0.00","currency":"EUR"},"credit_debit_indicator":"CRDT","status":"BOOK","booking_date":"2026-11-01","debtor":{"name":"MICKAEL LOUIS ROTH"},"remittance_information":["Alma"]}]}"""
        assertTrue(EnableBankingClient.parseTransactions(body, "u").first.isEmpty())
    }

    @Test fun operations_en_attente_lues_a_part() {
        val body = """{"transactions":[
            {"entry_reference":"P1","transaction_amount":{"amount":"50.29","currency":"EUR"},"credit_debit_indicator":"DBIT","status":"PDNG","booking_date":"2026-11-15","creditor":{"name":"Petrolec Sud"}},
            {"entry_reference":"B1","transaction_amount":{"amount":"1.00","currency":"EUR"},"credit_debit_indicator":"DBIT","status":"BOOK","booking_date":"2026-11-14"}]}"""
        assertEquals(listOf("eb:B1"), EnableBankingClient.parseTransactions(body, "u").first.map { it.externalId })
        val p = EnableBankingClient.parseTransactions(body, "u", pending = true).first
        assertEquals(-5029L, p.single().amountCents)
    }

    @Test fun export_csv() {
        val csv = app.moneypilot.domain.CsvExport.build(
            listOf(app.moneypilot.data.db.TransactionEntity(1, 1, -123456, app.moneypilot.domain.TxKind.EXPENSE, 2, "Garage \"Dupont\"; pneus", "", 20_407)),
            listOf(app.moneypilot.data.db.WalletEntity(1, "Courant", app.moneypilot.domain.WalletType.COURANT, 0)),
            listOf(app.moneypilot.data.db.CategoryEntity(2, "Transport", app.moneypilot.domain.CategoryKind.EXPENSE)))
        assertTrue(csv.lines()[1].startsWith("2025-11-15;\"Courant\";Dépense;\"Transport\";\"Garage \"\"Dupont\"\"; pneus\";-1234,56;"))
    }
}
