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
import java.time.OffsetDateTime

/** Ligne résumé (Centre, Étal, widget compact ; Coffre#28). Exemples inventés. */
class V0160Test {
    private val today = LocalDate.parse("2026-12-09")
    private val nb = '\u00A0'
    private val fine = '\u202F'

    private fun safe(mode: SafeToSpend.Mode, shown: Long, total: Long, cash: Long = total, days: Int = 23, late: Boolean = false) =
        SafeToSpend.Result(mode, shown, total, total, cash, days, 0, PayCycle.NextPay(today.plusDays(days.toLong()), late))

    @Test fun titreAvecEcheance() {
        val l = Resume.ligne(safe(SafeToSpend.Mode.PER_DAY, 18_26, 420_99), today)
        assertEquals("18${nb}€/j sûr · 420${nb}€ jusqu'au 31 déc.", l.principal)
        assertEquals("", l.statut)                                              // rythme du foyer inconnu : rien d'inventé
        assertEquals(Resume.Ton.NORMAL, l.ton)
    }

    @Test fun titreJamaisPlusLongQue36() {
        for (jours in 1..60) for (total in listOf(3_00L, 420_00L, 1_420_00L, 9_999_00L, 38_750_00L, 250_000_00L)) for (m in SafeToSpend.Mode.entries) for (late in listOf(false, true)) {
            val l = Resume.ligne(safe(m, total / jours, total, days = jours, late = late), today)
            assertTrue("${l.principal.length} : ${l.principal}", l.principal.length <= Resume.TITRE_MAX)
        }
        // Montants plus grands : la date passe en chiffres plutôt que d'être coupée.
        assertEquals("152${nb}€/j sûr · 3${fine}500${nb}€ jusqu'au 31/12", Resume.ligne(safe(SafeToSpend.Mode.PER_DAY, 152_00, 3_500_00), today).principal)
    }

    @Test fun arrondiPrudentEtMilliers() {
        assertEquals("1${fine}250${nb}€", Resume.euros(1250_99))
        assertEquals("0${nb}€", Resume.euros(99))
        assertEquals("−2${nb}€", Resume.euros(-1_50))
    }

    @Test fun aTenirJusquALaPaie() {
        val l = Resume.ligne(safe(SafeToSpend.Mode.UNTIL_PAY, 95_00, 95_00, days = 3), today)
        assertEquals("95${nb}€ à tenir jusqu'au 11 déc.", l.principal)
        assertEquals(Resume.Ton.NORMAL, l.ton)
        val late = Resume.ligne(safe(SafeToSpend.Mode.UNTIL_PAY, 95_00, 95_00, days = 1, late = true), today)
        assertEquals("95${nb}€ à tenir · paie en retard", late.principal)
        assertEquals("attendue le 10 déc.", late.statut)
        assertEquals(Resume.Ton.ORANGE, late.ton)
    }

    @Test fun reserveEtRienDeSur() {
        val r = Resume.ligne(safe(SafeToSpend.Mode.RESERVE, 300_00, -20_00, cash = 300_00), today)
        assertEquals("0${nb}€/j sûr · réserve 300${nb}€", r.principal)
        assertEquals(Resume.Ton.ORANGE, r.ton)
        val n = Resume.ligne(safe(SafeToSpend.Mode.NOTHING, 0, -50_00, cash = -10_00), today)
        assertEquals("0${nb}€/j sûr jusqu'au 31 déc.", n.principal)
        assertEquals("prélèvements au-dessus des comptes", n.statut)
        assertEquals(Resume.Ton.ROUGE, n.ton)
    }

    @Test fun etatsHonnetesSansMontant() {
        for (e in Resume.Etat.values()) {
            val l = Resume.indisponible(e)
            assertEquals(Resume.Ton.GRIS, l.ton)
            assertTrue(l.principal.isNotBlank())
            assertFalse("aucun chiffre dans « ${l.principal} »", l.principal.any { it.isDigit() })
            assertTrue(l.principal.length <= Resume.TITRE_MAX)
        }
    }

    @Test fun documentContratVersion1() {
        val l = Resume.ligne(safe(SafeToSpend.Mode.PER_DAY, 18_00, 420_00), today)
        val o = Json.parseToJsonElement(Resume.json(l, OffsetDateTime.parse("2026-12-09T14:05:33.123+01:00"))).jsonObject
        assertEquals(1, o["version"]!!.jsonPrimitive.int)
        assertEquals("2026-12-09T14:05:33+01:00", o["genere"]!!.jsonPrimitive.content)
        assertEquals(l.principal, o["principal"]!!.jsonPrimitive.content)
        assertEquals(l.statut, o["statut"]!!.jsonPrimitive.content)
        assertEquals("normal", o["ton"]!!.jsonPrimitive.content)
        assertEquals(setOf("version", "genere", "principal", "statut", "ton"), o.keys)  // champs facultatifs omis quand ils sont inconnus
        assertEquals("gris", Json.parseToJsonElement(Resume.json(Resume.indisponible(Resume.Etat.MASQUE), OffsetDateTime.now()))
            .jsonObject["ton"]!!.jsonPrimitive.content)
    }

    @Test fun autoriteDuContrat() = assertEquals("app.moneypilot.resume", Resume.AUTHORITY)
}
