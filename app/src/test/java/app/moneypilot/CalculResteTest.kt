package app.moneypilot

import app.moneypilot.domain.CalculReste
import app.moneypilot.domain.SafeToSpend
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class CalculResteTest {
    /** Résultat construit comme dans SafeToSpend : postes au hasard, puis budget et comptes qui en découlent. */
    @Test fun lesLignesTombentToujoursJuste() {
        val r = Random(7)
        fun n(max: Long) = if (r.nextInt(3) == 0) 0L else r.nextLong(0, max)
        val vus = mutableSetOf<CalculReste.Base>()
        repeat(20_000) {
            val epargne = n(20_000); val prevu = n(20_000)
            val rentrees = n(50_000); val aPayer = n(200_000)
            val d = SafeToSpend.Detail(n(300_000), n(300_000), rentrees, aPayer, -n(5_000), -n(5_000), n(20_000), 0,
                r.nextLong(-50_000, 400_000), rentrees, aPayer)
            // Sur les comptes, seuls les paiements absents du solde de la banque sont retirés (tout ou partie de enDirect).
            val detail = d.copy(avanceComptes = if (r.nextBoolean()) d.avance else 0, enDirectComptes = if (r.nextBoolean()) d.enDirect else 0)
            val budget = detail.revenus - detail.depenses + rentrees - aPayer + detail.enDirect + detail.enAttente + detail.avance - epargne - prevu
            val cash = detail.comptes + detail.enDirectComptes + rentrees - aPayer - epargne - prevu + detail.avanceComptes
            // Les trois façons de choisir le total dans SafeToSpend.
            val total = when (r.nextInt(3)) {
                0 -> minOf(budget, cash)
                1 -> cash
                else -> minOf(cash, maxOf(budget, n(100_000)))
            }
            val mode = if (total > 0) SafeToSpend.Mode.PER_DAY else if (cash > 0) SafeToSpend.Mode.RESERVE else SafeToSpend.Mode.NOTHING
            val reste = (if (mode == SafeToSpend.Mode.PER_DAY) total else cash).coerceAtLeast(0)
            val safe = SafeToSpend.Result(mode, 0, total, budget, cash, 5, aPayer, null, null, detail)
            val c = CalculReste.de(safe, reste, epargne, prevu)
            assertEquals("somme des lignes, cas $it $safe", c.totalCents, c.lignes.sumOf { l -> l.cents })
            assertEquals("montant affiché, cas $it $safe", reste, c.totalCents.coerceAtLeast(0))
            vus += c.base
        }
        assertEquals(CalculReste.Base.entries.toSet(), vus)
    }
}
