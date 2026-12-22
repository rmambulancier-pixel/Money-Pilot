package app.moneypilot.domain

import java.math.BigDecimal

/**
 * Tous les montants de l'application sont des centimes entiers (Long).
 * Aucun Double/Float n'intervient jamais dans un calcul financier.
 */
object Money {

    /** Plafond de saisie : 999 999 999,99 €. */
    const val MAX_CENTS: Long = 99_999_999_999L

    private const val NBSP = ' '          // espace insécable (avant €)
    private const val NNBSP = ' '         // espace fine insécable (milliers)
    private const val MINUS = '−'         // vrai signe moins

    private val AMOUNT_REGEX = Regex("^\\d+(\\.\\d{1,2})?$")

    /**
     * Convertit une saisie utilisateur en centimes.
     * Accepte : "12", "12,5", "12.50", "1 234,56", "1 234,56 €".
     * Refuse : vide, négatif, plus de 2 décimales, plusieurs séparateurs, dépassement.
     * Retourne null si la saisie est invalide.
     */
    fun parseEurosToCents(input: String): Long? {
        val cleaned = input
            .trim()
            .replace("€", "")
            .filterNot { it == ' ' || it == NBSP || it == NNBSP }
            .replace(',', '.')
        if (!AMOUNT_REGEX.matches(cleaned)) return null
        return try {
            val cents = BigDecimal(cleaned).movePointRight(2).longValueExact()
            if (cents > MAX_CENTS) null else cents
        } catch (e: ArithmeticException) {
            null
        }
    }

    /**
     * Format français : "1 234,56 €" (espace fine pour les milliers, insécable avant €).
     * [signed] = true ajoute "+" aux montants positifs.
     */
    /** À l'euro près (« 1 174 € »), pour les graphiques et les tuiles où les centimes encombrent. */
    fun formatWhole(cents: Long, signed: Boolean = false): String {
        val rounded = Math.round(cents / 100.0) * 100
        val f = format(rounded, signed)
        return f.substring(0, f.lastIndexOf(',')) + NBSP + "€"
    }

    fun format(cents: Long, signed: Boolean = false): String {
        val negative = cents < 0
        // Long.MIN_VALUE n'a pas d'opposé : impossible avec MAX_CENTS, on borne par sécurité.
        val abs = if (cents == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(cents)
        val euros = abs / 100
        val rest = (abs % 100).toInt()
        val grouped = euros.toString().reversed().chunked(3).joinToString(NNBSP.toString()).reversed()
        val sign = when {
            negative -> MINUS.toString()
            signed && cents > 0 -> "+"
            else -> ""
        }
        return "$sign$grouped,${rest.toString().padStart(2, '0')}$NBSP€"
    }

    private val MONTANT = Regex("""[+\u2212-]?\d[\d \u00A0\u202F]*(?:,\d{2})?[ \u00A0\u202F]?€""")

    /** Remplace les montants d'une phrase par « •••• € » : titres visibles sur l'écran verrouillé. */
    fun masquer(s: String): String = MONTANT.replace(s, "••••$NBSP€")

    /** Valeur à pré-remplir dans un champ d'édition : "1234,56". */
    fun toInput(cents: Long): String {
        val abs = kotlin.math.abs(cents)
        return "${abs / 100},${(abs % 100).toString().padStart(2, '0')}"
    }
}
