package app.moneypilot

import app.moneypilot.domain.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {

    @Test fun parse_formats_courants() {
        assertEquals(1200L, Money.parseEurosToCents("12"))
        assertEquals(1250L, Money.parseEurosToCents("12,5"))
        assertEquals(1250L, Money.parseEurosToCents("12.50"))
        assertEquals(1L, Money.parseEurosToCents("0,01"))
        assertEquals(123456L, Money.parseEurosToCents("1 234,56"))
        assertEquals(123456L, Money.parseEurosToCents("1 234,56 €"))
        assertEquals(1999L, Money.parseEurosToCents(" 19,99 € "))
    }

    @Test fun parse_pas_d_erreur_flottante() {
        // 0,1 + 0,2 en Double donnerait 0,30000000000000004
        assertEquals(10L, Money.parseEurosToCents("0,10"))
        assertEquals(20L, Money.parseEurosToCents("0,20"))
        assertEquals(1999999L, Money.parseEurosToCents("19999,99"))
    }

    @Test fun parse_refuse_les_saisies_invalides() {
        assertNull(Money.parseEurosToCents(""))
        assertNull(Money.parseEurosToCents("abc"))
        assertNull(Money.parseEurosToCents("-5"))
        assertNull(Money.parseEurosToCents("12,345"))
        assertNull(Money.parseEurosToCents("1,2,3"))
        assertNull(Money.parseEurosToCents("12,"))
        assertNull(Money.parseEurosToCents(",5"))
        assertNull(Money.parseEurosToCents("1e5"))
        assertNull(Money.parseEurosToCents("9999999999999"))
    }

    @Test fun format_francais() {
        assertEquals("0,00 €", Money.format(0))
        assertEquals("0,05 €", Money.format(5))
        assertEquals("12,50 €", Money.format(1250))
        assertEquals("1 234,56 €", Money.format(123456))
        assertEquals("1 000 000,00 €", Money.format(100_000_000))
        assertEquals("−12,50 €", Money.format(-1250))
        assertEquals("+12,50 €", Money.format(1250, signed = true))
        assertEquals("−12,50 €", Money.format(-1250, signed = true))
    }

    @Test fun aller_retour_saisie() {
        for (c in listOf(1L, 99L, 100L, 123456L, Money.MAX_CENTS)) {
            assertEquals(c, Money.parseEurosToCents(Money.toInput(c)))
        }
    }
}
