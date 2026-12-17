package app.moneypilot

import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.Resume
import app.moneypilot.domain.SafeToSpend
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime

/** v0.16.0 : ligne du centre de commandement d'Étal et widget compact (Coffre#28). Exemples inventés. */
class V0160Test {
    private val today = LocalDate.parse("2026-12-09")
    private val now = LocalTime.of(14, 5)
    private val nb = '\u00A0'
    private val fine = '\u202F'

    private fun safe(mode: SafeToSpend.Mode, shown: Long, total: Long, cash: Long = total, days: Int = 23, late: Boolean = false) =
        SafeToSpend.Result(mode, shown, total, total, cash, days, 0, PayCycle.NextPay(today.plusDays(days.toLong()), late))

    @Test fun parJourEtDisponible() {
        val l = Resume.ligne(safe(SafeToSpend.Mode.PER_DAY, 18_26, 420_99), today, now)
        assertEquals("18${nb}€/j sûr · 420${nb}€ dispo", l.principal)
        assertEquals("jusqu'au 31/12 · 14h05", l.statut)
        assertEquals(Resume.Ton.NORMAL, l.ton)
    }

    @Test fun arrondiPrudentEtMilliers() {
        assertEquals("1${fine}250${nb}€", Resume.euros(1250_99))
        assertEquals("0${nb}€", Resume.euros(99))
        assertEquals("−2${nb}€", Resume.euros(-1_50))
    }

    @Test fun aTenirJusquALaPaie() {
        val l = Resume.ligne(safe(SafeToSpend.Mode.UNTIL_PAY, 95_00, 95_00, days = 3), today, now)
        assertEquals("95${nb}€ à tenir jusqu'à la paie", l.principal)
        assertEquals(Resume.Ton.NORMAL, l.ton)
        val late = Resume.ligne(safe(SafeToSpend.Mode.UNTIL_PAY, 95_00, 95_00, days = 1, late = true), today, now)
        assertEquals("95${nb}€ à tenir · paie en retard", late.principal)
        assertEquals(Resume.Ton.ORANGE, late.ton)
    }

    @Test fun reserveEtRienDeSur() {
        val r = Resume.ligne(safe(SafeToSpend.Mode.RESERVE, 300_00, -20_00, cash = 300_00), today, now)
        assertEquals("0${nb}€/j sûr · réserve 300${nb}€", r.principal)
        assertEquals(Resume.Ton.ORANGE, r.ton)
        val n = Resume.ligne(safe(SafeToSpend.Mode.NOTHING, 0, -50_00, cash = -10_00), today, now)
        assertTrue(n.principal.startsWith("0${nb}€/j sûr"))
        assertEquals(Resume.Ton.ROUGE, n.ton)
    }

    @Test fun etatsHonnetesSansMontant() {
        for (e in Resume.Etat.values()) {
            val l = Resume.indisponible(e)
            assertEquals(Resume.Ton.GRIS, l.ton)
            assertTrue(l.principal.isNotBlank())
            assertFalse("aucun chiffre dans « ${l.principal} »", l.principal.any { it.isDigit() })
        }
    }

    @Test fun documentContratVersion1() {
        val l = Resume.ligne(safe(SafeToSpend.Mode.PER_DAY, 18_00, 420_00), today, now)
        val o = Json.parseToJsonElement(Resume.json(l, OffsetDateTime.parse("2026-12-09T14:05:33.123+01:00"))).jsonObject
        assertEquals(1, o["version"]!!.jsonPrimitive.int)
        assertEquals("2026-12-09T14:05:33+01:00", o["genere"]!!.jsonPrimitive.content)
        assertEquals(l.principal, o["principal"]!!.jsonPrimitive.content)
        assertEquals(l.statut, o["statut"]!!.jsonPrimitive.content)
        assertEquals("normal", o["ton"]!!.jsonPrimitive.content)
        assertEquals("gris", Json.parseToJsonElement(Resume.json(Resume.indisponible(Resume.Etat.MASQUE), OffsetDateTime.now()))
            .jsonObject["ton"]!!.jsonPrimitive.content)
    }

    @Test fun autoriteDuContrat() = assertEquals("app.moneypilot.resume", Resume.AUTHORITY)
}
