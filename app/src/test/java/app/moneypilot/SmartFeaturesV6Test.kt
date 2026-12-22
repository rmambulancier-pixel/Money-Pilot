package app.moneypilot

import app.moneypilot.data.db.LiveOpEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.AiPrompts
import app.moneypilot.domain.Cancellation
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.Projection
import app.moneypilot.domain.SavingsPilot
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import app.moneypilot.domain.importing.ImportedLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class SmartFeaturesV6Test {
    // ---------- Notifications Revolut ----------
    @Test fun notifications_paiement() {
        assertEquals(LiveOps.Parsed(-1250, "Carrefour"), LiveOps.parse("Carrefour", "Vous avez payé 12,50 € chez Carrefour"))
        assertEquals(-1250L, LiveOps.parse("💳 €12.50 at Tesco", null)!!.amountCents)
        assertEquals("Tesco", LiveOps.parse("💳 €12.50 at Tesco", null)!!.label)
        assertEquals(-123456L, LiveOps.parse("Leroy Merlin", "Paiement de 1 234,56 €")!!.amountCents)
        assertEquals("Leroy Merlin", LiveOps.parse("Leroy Merlin", "Paiement de 1 234,56 €")!!.label)
        assertEquals(-650L, LiveOps.parse("Boulangerie Paul", "-6,50 €")!!.amountCents)
    }

    @Test fun notifications_revenus_et_bruit() {
        val inc = LiveOps.parse("Camille vous a envoyé 50 €", null)!!
        assertEquals(5000L, inc.amountCents)
        assertEquals(2000L, LiveOps.parse("Paiement reçu", "Vous avez reçu 20,00 € de Sean")!!.amountCents)
        assertEquals("Sean", LiveOps.parse("Paiement reçu", "Vous avez reçu 20,00 € de Sean")!!.label)
        assertNull(LiveOps.parse("Paiement refusé", "Votre paiement de 45,00 € chez Amazon a été refusé"))
        assertNull(LiveOps.parse("Confirmez votre paiement", "Confirmez le paiement de 30 € chez Zalando"))
        assertNull(LiveOps.parse("Épargne", "10,00 € ajoutés à votre coffre Vacances"))
        assertNull(LiveOps.parse("Revolut", "Découvrez nos nouvelles cartes"))
    }

    @Test fun rapprochement_avec_la_banque() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 11, 19)
        fun at(d: LocalDate) = d.atTime(12, 0).toInstant(zone).toEpochMilli()
        val live = listOf(
            LiveOpEntity(1, at(today), -1250, "Carrefour", "", true),
            // Deuxième achat identique, une demi-heure plus tard. Dans le quart d'heure, ce serait la même notification reçue deux fois.
            LiveOpEntity(2, at(today) + 30 * 60_000, -1250, "Carrefour", "", true),
            LiveOpEntity(3, at(today.minusDays(2)), -3000, "Essence", "", true),
            LiveOpEntity(4, at(today), 0, "", "texte", false),
        )
        val txs = listOf(TransactionEntity(10, 1, -3000, TxKind.EXPENSE, null, "ESSO", "", today.minusDays(1).toEpochDay()))
        val pending = listOf(ImportedLine("p", today, -1250, "CARREFOUR"))
        val left = LiveOps.uncovered(live, txs, pending, today, zone)
        assertEquals(listOf(2L), left.map { it.id })
    }

    // ---------- Prévision ----------
    private var id = 100L
    private fun tx(w: Long, a: Long, d: LocalDate, label: String, kind: TxKind = if (a < 0) TxKind.EXPENSE else TxKind.INCOME) =
        TransactionEntity(id++, w, a, kind, null, label, "", d.toEpochDay())
    private val today = LocalDate.of(2026, 11, 19)
    private val wallets = listOf(WalletEntity(1, "Courant", WalletType.COURANT, 0), WalletEntity(2, "Livret", WalletType.EPARGNE, 0))
    private fun history(): List<TransactionEntity> = (5..10).flatMap { m ->
        listOf(tx(1, 200_000, LocalDate.of(2026, m, 28), "Salaire"), tx(1, -80_000, LocalDate.of(2026, m, 5), "Loyer"),
            tx(1, -1_499, LocalDate.of(2026, m, 12), "Netflix"))
    } + (0 until 180).map { tx(1, -1_500, today.minusDays(180L - it), "Courses $it") } +   // 15 € par jour sur 6 mois, libellés variés
        listOf(tx(1, -80_000, LocalDate.of(2026, 11, 5), "Loyer"), tx(1, -1_499, LocalDate.of(2026, 11, 12), "Netflix"))

    @Test fun prevision_mouvements_mensuels() {
        val txs = history()
        val flows = Projection.monthlyFlows(1, txs, today)
        assertEquals(setOf("+SALAIRE", "-LOYER", "-NETFLIX"), flows.map { it.key }.toSet())
        assertEquals(28, flows.first { it.key == "+SALAIRE" }.dayOfMonth)
        val f = Projection.forecast(wallets, txs, emptyList(), today).single()
        assertEquals(61, f.points.size)
        val start = f.points.first().balanceCents
        // Le 28/11 : salaire ; loyer et Netflix de novembre déjà passés, donc pas recomptés.
        val nov28 = f.points.first { it.date == LocalDate.of(2026, 11, 28) }.balanceCents
        assertEquals(start - 9 * 1_500 + 200_000, nov28)
        // Le 5/12 : loyer de décembre.
        val dec4 = f.points.first { it.date == LocalDate.of(2026, 12, 4) }.balanceCents
        val dec5 = f.points.first { it.date == LocalDate.of(2026, 12, 5) }.balanceCents
        assertEquals(dec4 - 80_000 - 1_500, dec5)
    }

    @Test fun prevision_echeance_saisie_et_negatif() {
        val txs = listOf(tx(1, 50_000, today.minusDays(60), "Depot"), tx(1, -45_000, today.minusDays(1), "Achat"))
        val rule = RecurringRuleEntity(1, "Credit auto", TxKind.EXPENSE, 20_000, null, 1, 25, today.minusDays(100).toEpochDay())
        val f = Projection.forecast(wallets, txs, listOf(rule), today).single()
        assertEquals(LocalDate.of(2026, 11, 25), f.firstNegative!!.date)
    }

    @Test fun pilote_epargne() {
        val txs = history() + tx(1, 200_000, today.minusDays(1), "Salaire novembre")
        val s = SavingsPilot.suggest(wallets, txs, Projection.household(wallets, txs, emptyList(), today), today)
        assertNotNull(s)
        assertEquals(20_000L, s!!.targetCents)            // 10 % de 2 000 €
        assertTrue(s.amountCents in 0..20_000)
        assertEquals(0L, s.amountCents % 1000)
        // Sans paie récente : rien à proposer.
        assertNull(SavingsPilot.suggest(wallets, history(), Projection.household(wallets, history(), emptyList(), today), today))
    }

    // ---------- Résiliation et IA ----------
    @Test fun lettre_resiliation() {
        val l = Cancellation.letter("Orange", Cancellation.Kind.TELECOM, null, today)
        assertTrue(l.contains("Objet : résiliation"))
        assertTrue(Cancellation.isTelecom("Orange Sa-orange"))
        assertTrue(Cancellation.letter("MAIF", Cancellation.Kind.INSURANCE, null, today).contains("L113-15-2"))
    }

    @Test fun reponse_ia_vers_categorie() {
        val cats = listOf("Alimentation", "Restaurants et sorties", "Transport", "Télécom et abonnements")
        assertEquals("Transport", AiPrompts.matchCategory("Transport.", cats))
        assertEquals("Restaurants et sorties", AiPrompts.matchCategory("restaurants et sorties", cats))
        assertEquals("Télécom et abonnements", AiPrompts.matchCategory("Catégorie : Telecom et abonnements", cats))
        assertNull(AiPrompts.matchCategory("Inconnu", cats))
        assertNull(AiPrompts.matchCategory("Vêtements", cats))
    }
}
