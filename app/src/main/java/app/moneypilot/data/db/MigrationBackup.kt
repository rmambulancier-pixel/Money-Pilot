package app.moneypilot.data.db

import android.content.Context
import java.io.File

/**
 * Sauvegarde automatique avant migration : la première ouverture par une version qui porte la base en version
 * [VERSION] copie d'abord le fichier de la base et ses journaux (« moneypilot.db.avant-v4 », toujours chiffrés par
 * SQLCipher, dans le dossier privé de l'application). La copie n'est jamais effacée automatiquement : remise en place
 * des fichiers = retour exact à l'état d'avant. Un marqueur évite de recopier à chaque ouverture ; une nouvelle
 * installation (pas de base) n'a rien à copier.
 */
object MigrationBackup {
    const val VERSION = 4
    private val SUFFIXES = listOf("", "-wal", "-shm")

    fun marker(dir: File) = File(dir, "${AppDatabase.FILE_NAME}.v$VERSION")
    fun copyOf(dir: File, suffix: String = "") = File(dir, "${AppDatabase.FILE_NAME}$suffix.avant-v$VERSION")

    fun beforeOpen(context: Context) { context.getDatabasePath(AppDatabase.FILE_NAME).parentFile?.let(::beforeOpen) }
    fun afterOpen(context: Context) { context.getDatabasePath(AppDatabase.FILE_NAME).parentFile?.let(::afterOpen) }

    /** Retourne vrai si une copie a été faite. */
    fun beforeOpen(dir: File): Boolean {
        val db = File(dir, AppDatabase.FILE_NAME)
        if (!db.exists() || marker(dir).exists() || copyOf(dir).exists()) return false
        SUFFIXES.forEach { s -> File(dir, AppDatabase.FILE_NAME + s).takeIf { it.exists() }?.copyTo(copyOf(dir, s), overwrite = false) }
        return true
    }

    fun afterOpen(dir: File) { runCatching { marker(dir).createNewFile() } }
}
