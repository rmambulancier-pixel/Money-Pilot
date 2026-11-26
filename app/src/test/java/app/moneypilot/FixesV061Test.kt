package app.moneypilot

import app.moneypilot.data.db.LiveOpEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.Categorizer
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.Insights
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.Text
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.importing.ImportedLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class FixesV061Test {
    private val today = LocalDate.of(2026, 11, 26)

    @Test fun notifications_qui_ne_sont_pas_des_paiements() {
        assertNull(LiveOps.parse("Revolut", "Solde inférieur à +30,00 €"))
        assertNull(LiveOps.parse("Solde bas", "Votre solde est inférieur à 30,00 €"))
        assertNull(LiveOps.parse("Arrondis", "Mettez de côté à chaque dépense de 1 €"))
        val p = LiveOps.parse("Compte joint", "Paiement de 150,00 € chez Petrolec Sud")!!
        assertEquals(-15000L, p.amountCents); assertEquals("Petrolec Sud", p.label); assertTrue(LiveOps.isJointHint(p.account))
        assertEquals("compte joint" to "Petrolec Sud", LiveOps.splitAccount("Compte joint · Petrolec Sud"))
        assertEquals(null to "YouPrice", LiveOps.splitAccount("YouPrice"))
    }

    @Test fun preautorisation_carburant_et_decalage_de_date() {
        val zone = ZoneOffset.UTC
        fun at(d: LocalDate) = d.atTime(20, 0).toInstant(zone).toEpochMilli()
        val live = listOf(
            LiveOpEntity(1, at(LocalDate.of(2026, 11, 21)), -15000, "Compte joint · Petrolec Sud", "", true),
            LiveOpEntity(2, at(LocalDate.of(2026, 11, 25)), -699, "Compte joint · YouPrice", "", true),
            LiveOpEntity(3, at(LocalDate.of(2026, 11, 25)), -1999, "Fnac", "", true),
        )
        val txs = listOf(
            TransactionEntity(10, 2, -9015, TxKind.EXPENSE, null, "Petrolec Sud", "", LocalDate.of(2026, 11, 21).toEpochDay()),
            TransactionEntity(11, 2, -699, TxKind.EXPENSE, null, "You Price", "", LocalDate.of(2026, 11, 23).toEpochDay()),
        )
        assertEquals(listOf(3L), LiveOps.uncovered(live, txs, emptyList<ImportedLine>(), today, zone).map { it.id })
    }

    @Test fun regle_apprise_respecte_le_sens() {
        val c = Categorizer(mapOf("Virements envoyés" to 20L, "Virements reçus" to 21L), listOf("STEPHIE PONTHIEUX" to 21L), expenseCategoryIds = setOf(20L))
        assertEquals(21L, c.guess("Stephie Ponthieux From Stephie P", expense = false))
        assertEquals(20L, c.guess("Stephie Ponthieux To STEPHIE MARIE", expense = true))
    }

    @Test fun mots_cles_corriges() {
        val names = listOf("Retraits d'espèces", "Crédits", "Loisirs", "Télécom et abonnements", "Restaurants et sorties", "Alimentation", "Épargne et investissements", "Virements envoyés")
        val c = Categorizer(names.withIndex().associate { it.value to it.index.toLong() + 1 }, emptyList())
        fun g(l: String) = names[(c.guess(l, true) ?: 0L).toInt() - 1]
        assertEquals("Retraits d'espèces", g("Cash at Credit Agricole"))
        assertEquals("Loisirs", g("Disney Packages"))
        assertEquals("Loisirs", g("Euro Disney Associes"))
        assertEquals("Télécom et abonnements", g("Disney Plus"))
        assertEquals("Restaurants et sorties", g("Mc Donald's 64 Pau"))
        assertEquals("Restaurants et sorties", g("Mcdonald S 2083364 Mcdonald's"))
        assertEquals("Épargne et investissements", g("To investment account"))
        // « REMBOURSEMENT » contient « BOURSE » : ce n'est pas un placement.
        assertEquals("Virements envoyés", g("Gérald Dirgala Remboursement 1/5 To Gérald Dirgala"))
    }

    @Test fun echeances_libelle_proche_et_non_retrouvees() {
        assertTrue(Text.sameMerchant("Google One", "Google Google*one 18m"))
        assertFalse(Text.sameMerchant("Google One", "Google Play Apps"))
        val rule = RecurringRuleEntity(1, "CAISSE PRIMAIRE D ASSURANCE", TxKind.EXPENSE, 6_000, null, 1, 6, LocalDate.of(2026, 1, 1).toEpochDay())
        assertEquals(1, FinanceEngine.missed(listOf(rule), emptyList(), today).size)
        assertEquals(0L, FinanceEngine.forecast(emptyList(), listOf(rule), YearMonth.from(today), today).pendingExpenseCents)
        assertEquals(6_000L, FinanceEngine.forecast(emptyList(), listOf(rule), YearMonth.from(today)).pendingExpenseCents)
        assertTrue(FinanceEngine.upcoming(listOf(rule), emptyList(), today, hideMissed = true).none { YearMonth.from(it.date) == YearMonth.from(today) })
    }

    @Test fun abonnement_en_double() {
        var id = 1L
        fun tx(a: Long, d: LocalDate) = TransactionEntity(id++, 1, a, TxKind.EXPENSE, null, "Google One", "", d.toEpochDay())
        val txs = (7..10).map { tx(-999, LocalDate.of(2026, it, 12)) } + tx(-999, LocalDate.of(2026, 11, 12)) + tx(-2199, LocalDate.of(2026, 11, 14))
        val p = Insights.priceIncreases(txs, emptyList(), today).single()
        assertTrue(p.duplicate)
    }
}
