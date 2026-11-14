package app.moneypilot.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Gestion de la clé de la base chiffrée, SANS EncryptedSharedPreferences (déprécié).
 *
 * Principe ("key wrapping") :
 *  1. Une phrase secrète aléatoire de 32 octets chiffre la base (SQLCipher).
 *  2. Cette phrase secrète est elle-même chiffrée en AES-256-GCM par une clé
 *     générée DANS l'Android Keystore (puce StrongBox du Pixel si disponible).
 *     Cette clé n'est pas exportable : elle ne sort jamais du matériel.
 *  3. Seule la phrase secrète chiffrée est écrite sur disque (fichier db.key.enc).
 *
 * Conséquence assumée : une copie de la base ou du fichier de clé vers un autre appareil
 * est inutilisable. C'est pour cela que la sauvegarde utilisateur est chiffrée par mot de passe,
 * et que la sauvegarde automatique Android est désactivée dans le manifeste.
 */
class DbKeyManager(private val context: Context) {

    class KeyUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private val keyFile = AtomicFile(File(context.noBackupFilesDir, "db.key.enc"))

    fun keyFileExists(): Boolean = keyFile.baseFile.exists()

    /**
     * Retourne la phrase secrète de la base, en la créant au premier lancement.
     * @throws KeyUnavailableException si une base existe mais que sa clé est perdue ou illisible
     *         (on ne l'écrase JAMAIS en silence).
     */
    fun getOrCreatePassphrase(databaseExists: Boolean): ByteArray {
        if (keyFileExists()) return readPassphrase()
        if (databaseExists) {
            throw KeyUnavailableException(
                "La base de données existe mais sa clé est introuvable. " +
                    "Restaurez une sauvegarde après réinitialisation."
            )
        }
        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        writePassphrase(passphrase)
        return passphrase
    }

    /** Efface la clé (utilisé uniquement par la réinitialisation explicite de l'app). */
    fun deleteKey() {
        keyFile.delete()
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            ks.deleteEntry(KEY_ALIAS)
        }
    }

    private fun readPassphrase(): ByteArray {
        try {
            val data = keyFile.readFully()
            require(data.size > 1 + IV_SIZE) { "fichier de clé tronqué" }
            require(data[0] == FORMAT_VERSION) { "version de fichier de clé inconnue" }
            val iv = data.copyOfRange(1, 1 + IV_SIZE)
            val ct = data.copyOfRange(1 + IV_SIZE, data.size)
            val key = loadWrappingKey() ?: throw KeyUnavailableException("Clé matérielle absente du Keystore.")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(ct)
        } catch (e: KeyUnavailableException) {
            throw e
        } catch (e: Exception) {
            throw KeyUnavailableException("Impossible de déchiffrer la clé de la base.", e)
        }
    }

    private fun writePassphrase(passphrase: ByteArray) {
        val key = loadWrappingKey() ?: generateWrappingKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        check(iv.size == IV_SIZE) { "IV inattendu" }
        val ct = cipher.doFinal(passphrase)
        val out = keyFile.startWrite()
        try {
            out.write(byteArrayOf(FORMAT_VERSION))
            out.write(iv)
            out.write(ct)
            keyFile.finishWrite(out)
        } catch (e: Exception) {
            keyFile.failWrite(out)
            throw e
        }
    }

    private fun loadWrappingKey(): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun generateWrappingKey(): SecretKey {
        fun spec(strongBox: Boolean) = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        return try {
            gen.init(spec(strongBox = true))
            gen.generateKey()
        } catch (e: StrongBoxUnavailableException) {
            gen.init(spec(strongBox = false))
            gen.generateKey()
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "moneypilot.db.wrap.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
        private const val FORMAT_VERSION: Byte = 1
    }
}
