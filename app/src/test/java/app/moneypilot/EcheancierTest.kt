package app.moneypilot

import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.Echeancier
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Calendrier des prélèvements et alerte à J-3, compte par compte. Exemples inventés. */
class EcheancierTest {
    private val today = LocalDate.parse("2026-12-03")
    private val courant = WalletEntity(1, "Compte A", WalletType.COURANT, 0)
    private val epargne = WalletEntity(2, "Épargne", WalletType.EPARGNE, 0)
    private var nextId = 100L

    private fun tx(wallet: Long, cents: Long, label: String, date: LocalDate, cat: Long? = null) = TransactionEntity(
        nextId++, wallet, cents, if (cents < 0) TxKind.EXPENSE else TxKind.INCOME, cat, label, dateEpochDay = date.toEpochDay())

    /** Loyer de 600 € le 5 de chaque mois, de juin à novembre ; solde de départ réglé par [depot]. */
    private fun historique(depot: Long, loyerCeMois: Boolean = false): List<TransactionEntity> {
        val l = ArrayList<TransactionEntity>()
        l += tx(1, depot, "Dépôt initial", LocalDate.parse("2026-05-20"))
        for (m in 6..11) l += tx(1, -600_00, "PRLV SEPA FONCIERE EXEMPLE", LocalDate.of(2026, m, 5), cat = 7)
        if (loyerCeMois) l += tx(1, -600_00, "PRLV SEPA FONCIERE EXEMPLE", LocalDate.of(2026, 12, 2), cat = 7)
        return l
    }

    /** Dépôt qui laisse [solde] sur le compte aujourd'hui, après six loyers payés. */
    private fun depotPour(solde: Long) = solde + 6 * 600_00

    @Test fun loyerRepereAuJourHabituel() {
        val cal = Echeancier.calendrier(listOf(courant, epargne), historique(depotPour(1000_00)), emptyList(), today)
        val loyer = cal.filter { it.label.contains("FONCIERE") }
        assertEquals(LocalDate.parse("2026-12-05"), loyer.first().date)
        assertEquals(Echeancier.Source.REPEREE, loyer.first().source)
        assertEquals(600_00L, loyer.first().amountCents)
        assertEquals(5, loyer.first().jour)
        // Horizon de 31 jours, jusqu'au 3 janvier : le loyer du 5 janvier n'y est pas encore.
        assertEquals(listOf("2026-12-05"), loyer.map { it.date.toString() })
        // Le 11, six jours après le jour habituel sans prélèvement : seul janvier est attendu.
        val le11 = Echeancier.calendrier(listOf(courant), historique(depotPour(1000_00)), emptyList(), LocalDate.parse("2026-12-11"))
        assertEquals(listOf("2027-01-05"), le11.filter { it.label.contains("FONCIERE") }.map { it.date.toString() })
    }

    @Test fun dejaPasseCeMoisPasRepete() {
        val cal = Echeancier.calendrier(listOf(courant), historique(depotPour(1000_00), loyerCeMois = true), emptyList(), LocalDate.parse("2026-12-10"))
        assertEquals(listOf("2027-01-05"), cal.filter { it.label.contains("FONCIERE") }.map { it.date.toString() })
    }

    @Test fun echeanceSaisieRemplaceLeRepere() {
        val regle = RecurringRuleEntity(9, "Loyer foncière exemple", TxKind.EXPENSE, 600_00, 7, 1, 5, LocalDate.parse("2026-01-01").toEpochDay())
        val cal = Echeancier.calendrier(listOf(courant), historique(depotPour(1000_00)), listOf(regle), today)
        assertTrue(cal.none { it.source == Echeancier.Source.REPEREE })
        assertEquals(listOf(9L), cal.filter { it.date == LocalDate.parse("2026-12-05") }.map { it.ruleId })
    }

    @Test fun manqueSignaleAJ3() {
        val txs = historique(depotPour(400_00))
        val m = Echeancier.manques(listOf(courant), txs, emptyList(), today)
        assertEquals(1, m.size)
        assertEquals(200_00L, m.single().manqueCents)
        assertEquals(400_00L, m.single().soldeAvantCents)
        assertEquals("Compte A", m.single().walletName)
        // Assez d'argent : rien.
        assertTrue(Echeancier.manques(listOf(courant), historique(depotPour(600_00)), emptyList(), today).isEmpty())
        // Hors des 3 jours : rien.
        assertTrue(Echeancier.manques(listOf(courant), txs, emptyList(), LocalDate.parse("2026-12-01"), jours = 3).isEmpty())
    }

    @Test fun renteeLaVeilleCompteLeJourMemeNon() {
        val txs = historique(depotPour(400_00))
        val veille = RecurringRuleEntity(20, "Salaire", TxKind.INCOME, 300_00, null, 1, 4, LocalDate.parse("2026-01-01").toEpochDay())
        assertTrue(Echeancier.manques(listOf(courant), txs, listOf(veille), today).isEmpty())
        val memeJour = veille.copy(dayOfMonth = 5)
        assertEquals(200_00L, Echeancier.manques(listOf(courant), txs, listOf(memeJour), today).single().manqueCents)
    }

    @Test fun retardToleréCinqJours() {
        // Le 8, loyer habituel du 5 pas encore passé : attendu aujourd'hui, en retard.
        val le8 = LocalDate.parse("2026-12-08")
        val l = Echeancier.calendrier(listOf(courant), historique(depotPour(1000_00)), emptyList(), le8).first { it.label.contains("FONCIERE") }
        assertEquals(le8, l.date)
        assertTrue(l.enRetard)
        // Le 12 : plus de 5 jours de retard, on n'attend plus que janvier.
        val le12 = LocalDate.parse("2026-12-12")
        val c = Echeancier.calendrier(listOf(courant), historique(depotPour(1000_00)), emptyList(), le12).filter { it.label.contains("FONCIERE") }
        assertEquals(listOf("2027-01-05"), c.map { it.date.toString() })
    }

    @Test fun epargneIgnoree() {
        val txs = (6..11).map { tx(2, -50_00, "VIREMENT PROGRAMME EXEMPLE", LocalDate.of(2026, it, 4)) } + tx(2, 1000_00, "Dépôt", LocalDate.parse("2026-05-01"))
        assertTrue(Echeancier.calendrier(listOf(epargne), txs, emptyList(), today).isEmpty())
    }

    @Test fun repereEnEcheance() {
        val txs = historique(depotPour(1000_00))
        val l = Echeancier.calendrier(listOf(courant), txs, emptyList(), today).first()
        val r = Echeancier.enEcheance(l, txs, today)
        assertEquals(TxKind.EXPENSE, r.kind)
        assertEquals(600_00L, r.amountCents)
        assertEquals(5, r.dayOfMonth)
        assertEquals(7L, r.categoryId)
        assertEquals(1L, r.walletId)
        assertNull(r.endEpochDay)
    }

    @Test fun alerteUrgenteDansLaListe() {
        val a = Alerts.list(listOf(courant), emptyList(), historique(depotPour(400_00)), emptyList(), emptyList(), emptyList(), today, 0L)
            .filter { it.key.startsWith("manque:") }
        assertEquals(1, a.size)
        assertEquals(Alerts.Level.URGENT, a.single().level)
        assertTrue(a.single().title.startsWith("Il manquera 200"))
        assertTrue(a.single().title.endsWith("sur Compte A le 5/12"))
        assertFalse(a.single().detail.isBlank())
    }

    private val courses = app.moneypilot.data.db.CategoryEntity(30, "Courses", app.moneypilot.domain.CategoryKind.EXPENSE)

    @Test fun achatEnMagasinMensuelPasUnPrelevement() {
        // Même magasin, même montant, le même jour chaque mois, classé en courses : pas un prélèvement.
        val txs = historique(depotPour(1000_00)) + (6..11).map { tx(1, -25_41, "MAGASIN EXEMPLE 4884126", LocalDate.of(2026, it, 4), cat = 30) }
        val cal = Echeancier.calendrier(listOf(courant), txs, emptyList(), today, listOf(courses))
        assertTrue(cal.none { it.label.contains("MAGASIN") })
        assertTrue(cal.any { it.label.contains("FONCIERE") })
        // Sans catégories connues, le même achat serait repéré : la catégorie fait la différence.
        assertTrue(Echeancier.calendrier(listOf(courant), txs, emptyList(), today).any { it.label.contains("MAGASIN") })
    }

    @Test fun ignorerUnRepereLeRetireDuCalendrierEtDesManques() {
        val txs = historique(depotPour(400_00))
        val cle = Echeancier.exclusion("-" + app.moneypilot.domain.Text.merchantKey("PRLV SEPA FONCIERE EXEMPLE"), 1)
        assertTrue(Echeancier.calendrier(listOf(courant), txs, emptyList(), today, exclus = setOf(cle)).isEmpty())
        assertTrue(Echeancier.manques(listOf(courant), txs, emptyList(), today, exclus = setOf(cle)).isEmpty())
        // Une autre clé (autre compte) ne change rien.
        assertEquals(1, Echeancier.manques(listOf(courant), txs, emptyList(), today, exclus = setOf(Echeancier.exclusion("-X", 1))).size)
    }
}
