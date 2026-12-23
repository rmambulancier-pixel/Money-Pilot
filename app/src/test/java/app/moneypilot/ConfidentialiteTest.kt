package app.moneypilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Le dépôt peut devenir public : aucun identifiant réel dans les sources, les tests ni la documentation. Un IBAN dont la clé
 * est juste est tenu pour réel ; les exemples prennent une clé fausse (FR76 suivi de zéros).
 */
class ConfidentialiteTest {
    private val racine = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    /** Exemple public des banques, à clé juste. */
    private val exemples = setOf("FR7630004000031234567890143")
    private val iban = Regex("""\b(?:FR|LT|DE|BE|ES|IT|LU|MC)\d{2}(?: ?[0-9A-Z]{4}){3,7}(?: ?[0-9A-Z]{1,3})?\b""")
    private val courriel = Regex("""[A-Za-z0-9._%+-]+@([A-Za-z0-9.-]+\.[A-Za-z]{2,})""")
    private val portable = Regex("""(?<!\d)(?:\+33 ?|0)[67](?:[ .-]?\d{2}){4}(?!\d)""")

    private fun cleJuste(i: String) = (i.drop(4) + i.take(4)).map { it.digitToInt(36).toString() }.joinToString("").toBigInteger().mod(97.toBigInteger()).toInt() == 1

    private fun fichiers() = racine.walkTopDown().onEnter { it.name !in setOf(".git", ".gradle", ".idea", ".kotlin", "build", "local") }
        .filter { it.isFile && it.extension in setOf("kt", "kts", "md", "xml", "json", "yml", "csv", "txt", "ofx", "properties") }

    @Test fun aucunIbanACleJuste() {
        val trouves = fichiers().flatMap { f -> iban.findAll(f.readText()).map { it.value.replace(" ", "") }.filter { it !in exemples && cleJuste(it) }.map { "${it.take(4)}…${it.takeLast(3)} dans ${f.name}" } }
        assertEquals(emptyList<String>(), trouves.toList())
        assertTrue(cleJuste("FR7630004000031234567890143")); assertFalse(cleJuste("FR7600000000000000000000011"))
    }

    @Test fun aucunCourrielNiPortable() {
        val trouves = fichiers().flatMap { f ->
            val t = f.readText()
            courriel.findAll(t).filter { m -> m.groupValues[1].lowercase().split('.').none { it == "example" || it == "exemple" } }.map { "courriel dans ${f.name}" } +
                portable.findAll(t).map { "portable dans ${f.name}" }
        }
        assertEquals(emptyList<String>(), trouves.toList())
    }
}
