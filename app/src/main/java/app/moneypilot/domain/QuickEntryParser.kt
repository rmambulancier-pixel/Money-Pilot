package app.moneypilot.domain

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Transforme une phrase libre (tapée, dictée ou partagée depuis un SMS bancaire)
 * en BROUILLON d'opération. Rien n'est enregistré : l'écran de saisie s'ouvre pré-rempli.
 *
 * Exemples : "12,50 courses Carrefour hier", "essence 60€", "salaire 2100",
 * "Votre compte a été débité de 45,90 EUR (CB LECLERC)".
 */
object QuickEntryParser {

    data class Draft(
        val expense: Boolean,
        val amountCents: Long?,
        val date: LocalDate,
        val label: String,
        val cashWallet: Boolean,
    )

    private val AMOUNT = Regex("(?<![\\d/.,])(\\d{1,3}(?:[ \\u00A0\\u202F]\\d{3})+|\\d+)(?:([.,])(\\d{1,2}))?(?![\\d/])\\s*(?:€|EUR\\b|euros?\\b)?", RegexOption.IGNORE_CASE)
    private val EURO_CENTS = Regex("(\\d+)\\s*€\\s*(\\d{1,2})(?!\\d)")
    private val DATE_DMY = Regex("\\b(\\d{1,2})/(\\d{1,2})(?:/(\\d{2,4}))?\\b")
    private val DAY_OF_MONTH = Regex("\\ble\\s+(\\d{1,2})(?:er)?\\b", RegexOption.IGNORE_CASE)

    private val INCOME_WORDS = listOf(
        "salaire", "paie", "paye", "remboursement", "rembourse", "remboursé", "reçu", "recu", "crédité", "credite",
        "prime", "caf", "allocation", "vente", "vendu", "gagné", "gagne", "revenu", "virement reçu", "versement reçu",
    )
    private val EXPENSE_HINTS = listOf("débité", "debite", "payé", "paye par carte", "dépense", "achat", "prélevé", "preleve")
    private val CASH_WORDS = listOf("espèces", "especes", "liquide", "cash")

    private val WEEKDAYS = mapOf(
        "lundi" to DayOfWeek.MONDAY, "mardi" to DayOfWeek.TUESDAY, "mercredi" to DayOfWeek.WEDNESDAY,
        "jeudi" to DayOfWeek.THURSDAY, "vendredi" to DayOfWeek.FRIDAY, "samedi" to DayOfWeek.SATURDAY,
        "dimanche" to DayOfWeek.SUNDAY,
    )
    private val STOP_WORDS = setOf(
        "de", "du", "des", "pour", "en", "au", "aux", "à", "a", "le", "la", "les", "un", "une", "j'ai", "jai", "ai",
        "dépensé", "depense", "dépense", "payé", "paye", "acheté", "achete", "euros", "euro", "eur", "€", "chez",
        "aujourd'hui", "aujourdhui", "hier", "avant-hier", "avant", "ce", "matin", "soir", "midi", "et",
        "votre", "compte", "a", "été", "ete", "débité", "debite", "crédité", "credite", "par", "carte", "cb", "montant", "op", "opération",
    )

    fun parse(input: String, today: LocalDate): Draft {
        var text = input.trim()
        val lower = text.lowercase()

        // --- Date ---
        var date = today
        var dateMatched: String? = null
        when {
            "avant-hier" in lower || "avant hier" in lower -> { date = today.minusDays(2); dateMatched = if ("avant-hier" in lower) "avant-hier" else "avant hier" }
            Regex("\\bhier\\b").containsMatchIn(lower) -> { date = today.minusDays(1); dateMatched = "hier" }
            else -> {
                val wd = WEEKDAYS.entries.firstOrNull { Regex("\\b${it.key}\\b").containsMatchIn(lower) }
                if (wd != null) {
                    var d = today
                    while (d.dayOfWeek != wd.value) d = d.minusDays(1)
                    date = d; dateMatched = wd.key
                } else {
                    DATE_DMY.find(text)?.let { m ->
                        val day = m.groupValues[1].toInt()
                        val month = m.groupValues[2].toInt()
                        val yearRaw = m.groupValues[3]
                        val year = when {
                            yearRaw.isEmpty() -> today.year
                            yearRaw.length == 2 -> 2000 + yearRaw.toInt()
                            else -> yearRaw.toInt()
                        }
                        runCatching { LocalDate.of(year, month, day) }.getOrNull()?.let { d ->
                            date = if (yearRaw.isEmpty() && d.isAfter(today)) d.minusYears(1) else d
                            text = text.replace(m.value, " ")
                        }
                    } ?: DAY_OF_MONTH.find(text)?.let { m ->
                        val day = m.groupValues[1].toInt()
                        if (day in 1..31) {
                            var d = today.withDayOfMonth(minOf(day, today.lengthOfMonth()))
                            if (d.isAfter(today)) d = today.minusMonths(1).let { p -> p.withDayOfMonth(minOf(day, p.lengthOfMonth())) }
                            date = d
                            text = text.replace(m.value, " ")
                        }
                    }
                }
            }
        }

        // --- Montant ---
        var amount: Long? = null
        EURO_CENTS.find(text)?.let { m ->
            amount = Money.parseEurosToCents("${m.groupValues[1]},${m.groupValues[2]}")
            text = text.replace(m.value, " ")
        }
        if (amount == null) {
            fun numberOf(m: MatchResult): String =
                m.groupValues[1] + (if (m.groupValues[3].isNotEmpty()) "," + m.groupValues[3] else "")
            AMOUNT.findAll(text).firstOrNull { m -> Money.parseEurosToCents(numberOf(m)) != null }?.let { m ->
                amount = Money.parseEurosToCents(numberOf(m))
                text = text.replaceRange(m.range, " ")
            }
        }

        // --- Sens ---
        val explicitPlus = input.trimStart().startsWith("+")
        val incomeWord = INCOME_WORDS.any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(lower) }
        val expenseWord = EXPENSE_HINTS.any { lower.contains(it) }
        val expense = !(explicitPlus || (incomeWord && !expenseWord))

        val cash = CASH_WORDS.any { Regex("\\b$it\\b").containsMatchIn(lower) }

        // --- Libellé ---
        val dateWord = dateMatched
        val words = text
            .replace(Regex("[()\\[\\]+:;,]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .filter { w ->
                val l = w.lowercase().trim('.', '!', '?')
                l !in STOP_WORDS && l != dateWord && l !in CASH_WORDS && l.none { c -> c.isDigit() } && l.length > 1
            }
        val label = words.joinToString(" ").trim('.', ' ')
            .replaceFirstChar { it.titlecase() }
            .take(80)

        return Draft(expense = expense, amountCents = amount, date = date, label = label, cashWallet = cash)
    }
}
