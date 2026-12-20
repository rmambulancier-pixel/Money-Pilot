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

    /**
     * Retourne vrai si une copie a été faite. Copie atomique : chaque fichier est d'abord écrit en « .tmp », vérifié
     * (même taille), puis renommé ; le fichier principal est renommé en dernier, c'est lui qui atteste que la copie est
     * complète. Si la copie échoue (place, droits), l'exception remonte et la base n'est pas ouverte : pas de migration
     * sans sauvegarde. Une copie partielle d'une tentative précédente est refaite.
     */
    fun beforeOpen(dir: File): Boolean {
        val db = File(dir, AppDatabase.FILE_NAME)
        if (!db.exists() || marker(dir).exists() || copyOf(dir).exists()) return false
        val sources = SUFFIXES.map { s -> s to File(dir, AppDatabase.FILE_NAME + s) }.filter { it.second.exists() }
        val tmps = sources.map { (s, _) -> File(copyOf(dir, s).path + ".tmp") }
        try {
            sources.zip(tmps).forEach { (src, tmp) ->
                src.second.copyTo(tmp, overwrite = true)
                if (tmp.length() != src.second.length()) throw java.io.IOException("Copie incomplète de ${src.second.name}")
            }
            // Journaux d'abord, fichier principal en dernier.
            sources.zip(tmps).sortedBy { it.first.first.isEmpty() }.forEach { (src, tmp) ->
                val dest = copyOf(dir, src.first)
                dest.delete()
                if (!tmp.renameTo(dest)) throw java.io.IOException("Renommage impossible : ${dest.name}")
            }
        } catch (e: Exception) {
            tmps.forEach { it.delete() }
            throw java.io.IOException("Sauvegarde avant migration impossible, base laissée intacte", e)
        }
        return true
    }

    fun afterOpen(dir: File) { runCatching { marker(dir).createNewFile() } }
}
