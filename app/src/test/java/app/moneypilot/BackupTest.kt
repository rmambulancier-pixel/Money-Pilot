package app.moneypilot

import app.moneypilot.data.backup.BackupContent
import app.moneypilot.data.backup.BackupCrypto
import app.moneypilot.data.backup.BackupFile
import app.moneypilot.data.backup.BackupMapper
import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.PlannedExpenseEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupTest {

    private val fast = 2_000 // itérations réduites pour la vitesse des tests

    @Test fun chiffrement_aller_retour() {
        val plain = "données {\"montant\": 1234} éàç".toByteArray()
        val enc = BackupCrypto.encrypt(plain, "motdepasse-solide".toCharArray(), fast)
        assertArrayEquals(plain, BackupCrypto.decrypt(enc, "motdepasse-solide".toCharArray()))
    }

    @Test fun deux_chiffrements_different_sel_et_iv() {
        val a = BackupCrypto.encrypt("x".toByteArray(), "pwd-pwd-pwd".toCharArray(), fast)
        val b = BackupCrypto.encrypt("x".toByteArray(), "pwd-pwd-pwd".toCharArray(), fast)
        assert(!a.contentEquals(b))
    }

    @Test fun mauvais_mot_de_passe() {
        val enc = BackupCrypto.encrypt("secret".toByteArray(), "bon-mot-de-passe".toCharArray(), fast)
        assertThrows(BackupCrypto.WrongPasswordException::class.java) {
            BackupCrypto.decrypt(enc, "mauvais-mot-de-passe".toCharArray())
        }
    }

    @Test fun alteration_detectee_y_compris_dans_l_en_tete() {
        val enc = BackupCrypto.encrypt("secret".toByteArray(), "bon-mot-de-passe".toCharArray(), fast)
        val bodyTampered = enc.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertThrows(BackupCrypto.WrongPasswordException::class.java) { BackupCrypto.decrypt(bodyTampered, "bon-mot-de-passe".toCharArray()) }
        // octet du sel (position 10) : authentifié par AAD, la clé dérivée change aussi
        val headerTampered = enc.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertThrows(BackupCrypto.WrongPasswordException::class.java) { BackupCrypto.decrypt(headerTampered, "bon-mot-de-passe".toCharArray()) }
    }

    @Test fun fichier_etranger_refuse() {
        assertThrows(BackupCrypto.InvalidBackupException::class.java) {
            BackupCrypto.decrypt(ByteArray(100) { 7 }, "x".toCharArray())
        }
    }

    private fun sample(): BackupContent {
        val w = listOf(
            WalletEntity(1, "Courant", WalletType.COURANT, 10_000, false, 1L),
            WalletEntity(2, "Livret", WalletType.EPARGNE, 0, false, 1L),
        )
        val c = listOf(CategoryEntity(1, "Alimentation", CategoryKind.EXPENSE), CategoryEntity(2, "Salaire", CategoryKind.INCOME))
        val r = listOf(RecurringRuleEntity(1, "Loyer", TxKind.EXPENSE, 60_000, 1, 1, 5, 20_000, null, true))
        val t = listOf(
            TransactionEntity(1, 1, -4_550, TxKind.EXPENSE, 1, "Courses", "", 20_400),
            TransactionEntity(2, 1, 250_000, TxKind.INCOME, 2, "Paie", "", 20_401),
            TransactionEntity(3, 1, -10_000, TxKind.TRANSFER, null, "Épargne", "", 20_402, "g1"),
            TransactionEntity(4, 2, 10_000, TxKind.TRANSFER, null, "Épargne", "", 20_402, "g1"),
            TransactionEntity(5, 1, -60_000, TxKind.EXPENSE, 1, "Loyer", "", 20_403, recurringRuleId = 1, deletedAt = 99L),
        )
        return BackupContent(w, c, t, listOf(BudgetEntity(1, 1, 40_000)), r)
    }

    @Test fun sauvegarde_complete_aller_retour() {
        val content = sample()
        val json = BackupFile.json.encodeToString(BackupFile.serializer(), BackupMapper.toFile(content, "0.2.0", 1L))
        val enc = BackupCrypto.encrypt(json.toByteArray(), "mot-de-passe-long".toCharArray(), fast)
        val dec = BackupCrypto.decrypt(enc, "mot-de-passe-long".toCharArray()).toString(Charsets.UTF_8)
        val back = BackupMapper.toContent(BackupFile.json.decodeFromString(BackupFile.serializer(), dec))
        assertEquals(content, back)
    }

    @Test fun sauvegarde_incoherente_refusee_avant_toute_ecriture() {
        val bad = sample().let { it.copy(transactions = it.transactions.filter { t -> t.id != 4L }) } // virement orphelin
        val file = BackupMapper.toFile(bad, "0.2.0", 1L)
        assertThrows(BackupCrypto.InvalidBackupException::class.java) { BackupMapper.toContent(file) }

        val wrongWallet = sample().let { it.copy(transactions = it.transactions + TransactionEntity(9, 42, -1, TxKind.EXPENSE, null, "x", "", 1)) }
        assertThrows(BackupCrypto.InvalidBackupException::class.java) { BackupMapper.toContent(BackupMapper.toFile(wrongWallet, "0.2.0", 1L)) }

        val wrongSign = sample().let { it.copy(transactions = it.transactions + TransactionEntity(9, 1, 500, TxKind.EXPENSE, null, "x", "", 1)) }
        assertThrows(BackupCrypto.InvalidBackupException::class.java) { BackupMapper.toContent(BackupMapper.toFile(wrongSign, "0.2.0", 1L)) }
    }

    /** Dépenses à prévoir (0.24.0) : sauvegardées et restaurées ; une sauvegarde plus ancienne se lit toujours. */
    @Test fun depenses_a_prevoir_aller_retour() {
        val l = listOf(PlannedExpenseEntity(4, "Noël", 300_00, 21_000, true, 40_00, null, 280_00),
            PlannedExpenseEntity(9, "Assurance chat", 240_00, 21_100, false, 0, "ASSUREUR CHAT", null))
        val f = BackupMapper.toFile(sample().copy(planned = l), "0.24.0", 1L)
        val json = BackupFile.json.encodeToString(BackupFile.serializer(), f)
        assertEquals(l, BackupMapper.toContent(BackupFile.json.decodeFromString(BackupFile.serializer(), json)).planned)
        val ancienne = json.replace(Regex(""","planned":\[.*?]"""), "")
        assertEquals(false, "planned" in ancienne)
        assertEquals(emptyList<PlannedExpenseEntity>(), BackupMapper.toContent(BackupFile.json.decodeFromString(BackupFile.serializer(), ancienne)).planned)
        listOf(l + l[0].copy(name = "Doublon"), listOf(l[0].copy(amountCents = 0)), listOf(l[0].copy(paidCents = -1))).forEach {
            assertThrows(BackupCrypto.InvalidBackupException::class.java) { BackupMapper.toContent(BackupMapper.toFile(sample().copy(planned = it), "0.24.0", 1L)) }
        }
    }

    @Test fun version_future_refusee() {
        val f = BackupMapper.toFile(sample(), "9.9", 1L).copy(format = 99)
        assertThrows(BackupCrypto.InvalidBackupException::class.java) { BackupMapper.toContent(f) }
    }

    @Test fun sauvegarde_v0_2_toujours_lisible() {
        // Fichier produit par la v0.2 (format 1) : pas d'objectifs, pas de règles, pas d'external_id.
        val v1 = """{"format":1,"appVersion":"0.2.0","createdAtMillis":1,
            "wallets":[{"id":1,"name":"Courant","type":"COURANT","initialBalanceCents":0,"archived":false,"createdAt":1}],
            "categories":[{"id":1,"name":"Alimentation","kind":"EXPENSE","archived":false}],
            "transactions":[{"id":1,"walletId":1,"amountCents":-500,"kind":"EXPENSE","categoryId":1,"label":"x","note":"",
              "dateEpochDay":20000,"transferGroupId":null,"recurringRuleId":null,"deletedAt":null,"createdAt":1,"updatedAt":1}],
            "budgets":[],"rules":[]}"""
        val c = BackupMapper.toContent(BackupFile.json.decodeFromString(BackupFile.serializer(), v1))
        assertEquals(1, c.transactions.size)
        assertEquals(null, c.transactions[0].externalId)
        assertEquals(0, c.goals.size)
    }
}
