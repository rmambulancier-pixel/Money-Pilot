package app.moneypilot.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Petits secrets (identifiant et clé privée Enable Banking) chiffrés par une clé du Keystore,
 * même principe que la clé de la base. Fichiers dans noBackupFilesDir : jamais sauvegardés.
 */
class SecretStore(context: Context) {
    private val dir = File(context.noBackupFilesDir, "secrets").apply { mkdirs() }

    private fun file(name: String) = AtomicFile(File(dir, "$name.enc"))

    fun put(name: String, value: ByteArray) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(value)
        val f = file(name)
        val out = f.startWrite()
        try {
            out.write(c.iv); out.write(ct); f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out); throw e
        }
    }

    fun get(name: String): ByteArray? {
        val f = file(name)
        if (!f.baseFile.exists()) return null
        return runCatching {
            val data = f.readFully()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
            c.doFinal(data.copyOfRange(12, data.size))
        }.getOrNull()
    }

    fun putString(name: String, value: String) = put(name, value.toByteArray())
    fun getString(name: String): String? = get(name)?.toString(Charsets.UTF_8)
    fun delete(name: String) { file(name).delete() }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    companion object {
        private const val ALIAS = "moneypilot.secrets.v1"
        const val EB_APP_ID = "eb_app_id"
        const val EB_PRIVATE_KEY = "eb_private_key"
        const val EB_REDIRECT_URL = "eb_redirect_url"
        const val EB_PENDING_STATE = "eb_pending_state"
        const val EB_PENDING_BANK = "eb_pending_bank"
    }
}
