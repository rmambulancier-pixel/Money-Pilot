package app.moneypilot.data.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Chiffrement des fichiers de sauvegarde (.mpbk) par MOT DE PASSE,
 * indépendant du téléphone : restaurable sur un autre appareil si le Pixel casse.
 *
 * Format (tous les entiers en big-endian) :
 *   "MPBK" (4) | version (1) | itérations PBKDF2 (4) | sel (16) | IV (12) | données AES-256-GCM
 * L'en-tête complet est authentifié (AAD) : toute altération est détectée.
 * Les données sont du JSON compressé gzip avant chiffrement.
 *
 * Dérivation : PBKDF2-HMAC-SHA256, 600 000 itérations (recommandation OWASP actuelle),
 * disponible nativement sur Android sans bibliothèque tierce.
 */
object BackupCrypto {

    class WrongPasswordException : Exception("Mot de passe incorrect ou fichier altéré.")
    class InvalidBackupException(message: String) : Exception(message)

    private val MAGIC = byteArrayOf('M'.code.toByte(), 'P'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
    private const val VERSION: Byte = 1
    const val DEFAULT_ITERATIONS = 600_000
    private const val MIN_ITERATIONS = 1_000          // les tests unitaires utilisent peu d'itérations
    private const val MAX_ITERATIONS = 10_000_000
    private const val SALT_SIZE = 16
    private const val IV_SIZE = 12
    private const val HEADER_SIZE = 4 + 1 + 4 + SALT_SIZE + IV_SIZE

    fun encrypt(plain: ByteArray, password: CharArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS)
        val rnd = SecureRandom()
        val salt = ByteArray(SALT_SIZE).also { rnd.nextBytes(it) }
        val iv = ByteArray(IV_SIZE).also { rnd.nextBytes(it) }
        val header = ByteBuffer.allocate(HEADER_SIZE)
            .put(MAGIC).put(VERSION).putInt(iterations).put(salt).put(iv)
            .array()
        val key = deriveKey(password, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        val ct = cipher.doFinal(gzip(plain))
        return header + ct
    }

    fun decrypt(data: ByteArray, password: CharArray): ByteArray {
        if (data.size < HEADER_SIZE + 16) throw InvalidBackupException("Fichier trop court : ce n'est pas une sauvegarde MoneyPilot.")
        val buf = ByteBuffer.wrap(data)
        val magic = ByteArray(4).also { buf.get(it) }
        if (!magic.contentEquals(MAGIC)) throw InvalidBackupException("Ce fichier n'est pas une sauvegarde MoneyPilot.")
        val version = buf.get()
        if (version != VERSION) throw InvalidBackupException("Version de sauvegarde non prise en charge ($version).")
        val iterations = buf.int
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw InvalidBackupException("En-tête de sauvegarde invalide.")
        val salt = ByteArray(SALT_SIZE).also { buf.get(it) }
        val iv = ByteArray(IV_SIZE).also { buf.get(it) }
        val header = data.copyOfRange(0, HEADER_SIZE)
        val ct = data.copyOfRange(HEADER_SIZE, data.size)
        val key = deriveKey(password, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        val compressed = try {
            cipher.doFinal(ct)
        } catch (e: AEADBadTagException) {
            throw WrongPasswordException()
        }
        return gunzip(compressed)
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun gzip(b: ByteArray): ByteArray =
        ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(b) } }.toByteArray()

    private fun gunzip(b: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes() }
}
