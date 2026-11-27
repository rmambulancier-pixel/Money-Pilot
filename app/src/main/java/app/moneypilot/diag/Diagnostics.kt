package app.moneypilot.diag

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Journal technique local : durées des traitements, erreurs, dernier plantage.
 * Aucun montant ni libellé d'opération n'y est écrit. Rien n'est envoyé : l'utilisateur décide de partager le rapport.
 */
object Diagnostics {
    data class Event(val at: Long, val name: String, val ms: Long?, val detail: String?)

    private const val MAX = 200
    private val events = ArrayDeque<Event>()
    @Volatile var appStartNanos: Long = 0L
    /** Création de l'écran principal : le processus peut tourner depuis des heures (lecture des notifications, widget). */
    @Volatile var activityStartNanos: Long = 0L
    @Volatile private var startupRecorded = false
    private const val CRASH_FILE = "dernier-plantage.txt"

    @Synchronized private fun add(e: Event) {
        events.addLast(e)
        while (events.size > MAX) events.removeFirst()
    }

    fun record(name: String, ms: Long) = add(Event(System.currentTimeMillis(), name, ms, null))
    fun error(name: String, detail: String) = add(Event(System.currentTimeMillis(), name, null, detail.take(300)))
    @Synchronized fun snapshot(): List<Event> = events.toList()

    inline fun <T> time(name: String, block: () -> T): T {
        val t0 = System.nanoTime()
        try { return block() } finally { record(name, (System.nanoTime() - t0) / 1_000_000) }
    }

    /** Appelé au premier affichage de l'écran principal. */
    fun markStartupDone() {
        if (startupRecorded || activityStartNanos == 0L) return
        startupRecorded = true
        record("ouverture de l'app (écran créé → affiché)", (System.nanoTime() - activityStartNanos) / 1_000_000)
    }

    /** Garde la trace d'un plantage pour le prochain lancement, puis laisse Android fermer l'app normalement. */
    fun installCrashHandler(ctx: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val dir = ctx.noBackupFilesDir
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                File(dir, CRASH_FILE).writeText("Fil : ${thread.name}\nHeure : ${fmt(System.currentTimeMillis())}\n\n$sw".take(20_000))
            }
            previous?.uncaughtException(thread, e)
        }
    }

    fun lastCrash(ctx: Context): String? = File(ctx.noBackupFilesDir, CRASH_FILE).takeIf { it.exists() }?.readText()
    fun clearCrash(ctx: Context) { File(ctx.noBackupFilesDir, CRASH_FILE).delete() }

    fun fmt(millis: Long): String = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
}
