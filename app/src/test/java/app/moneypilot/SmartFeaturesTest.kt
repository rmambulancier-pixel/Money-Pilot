package app.moneypilot

import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.GoalEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.Categorizer
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.DateRange
import app.moneypilot.domain.PeriodType
import app.moneypilot.domain.QuestionEngine
import app.moneypilot.domain.QuickEntryParser
import app.moneypilot.domain.StatsEngine
import app.moneypilot.domain.Text
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class SmartFeaturesTest {

    private val today = LocalDate.of(2026, 11, 14) // samedi
    private val cats = listOf(
        CategoryEntity(1, "Alimentation", CategoryKind.EXPENSE, essential = true),
        CategoryEntity(2, "Transport", CategoryKind.EXPENSE, essential = true),
        CategoryEntity(3, "Loisirs", CategoryKind.EXPENSE),
        CategoryEntity(4, "Télécom et abonnements", CategoryKind.EXPENSE, essential = true),
        CategoryEntity(5, "Salaire", CategoryKind.INCOME),
        CategoryEntity(6, "Logement", CategoryKind.EXPENSE, essential = true),
    )
    private val byName = cats.associate { it.name to it.id }

    // ---------------- Catégorisation ----------------

    @Test fun cle_marchand() {
        assertEquals("CARREFOUR MARKET", Text.merchantKey("CB CARREFOUR MARKET 12/11 CARTE 4974XXXX1234"))
        assertEquals("FREE MOBILE", Text.merchantKey("PRLV SEPA FREE MOBILE ECH/151126"))
        assertEquals("BOULANGERIE ANGE", Text.merchantKey("Paiement par carte Boulangerie Ange Mont-de-Marsan"))
    }

    @Test fun categorisation_par_mots_cles() {
        val c = Categorizer(byName, emptyList())
        assertEquals(1L, c.guess("CB LECLERC 13/11", expense = true))
        assertEquals(2L, c.guess("CB TOTAL ACCESS 0412", expense = true))
        assertEquals(4L, c.guess("PRLV SEPA NETFLIX.COM", expense = true))
        assertEquals(6L, c.guess("Loyer novembre", expense = true))
        assertEquals(5L, c.guess("VIR SALAIRE NOVEMBRE", expense = false))
        assertNull(c.guess("XYZ INCONNU", expense = true))
    }

    @Test fun les_regles_apprises_priment() {
        // L'utilisateur a classé "CARREFOUR" en Loisirs : sa règle gagne sur le mot-clé intégré.
        val c = Categorizer(byName, listOf("CARREFOUR" to 3L))
        assertEquals(3L, c.guess("CB CARREFOUR CITY", expense = true))
    }

    // ---------------- Saisie rapide ----------------

    @Test fun saisie_simple() {
        val d = QuickEntryParser.parse("12,50 courses Carrefour hier", today)
        assertTrue(d.expense)
        assertEquals(1250L, d.amountCents)
        assertEquals(today.minusDays(1), d.date)
        assertEquals("Courses Carrefour", d.label)
    }

    @Test fun saisie_variantes() {
        assertEquals(6000L, QuickEntryParser.parse("essence 60€", today).amountCents)
        assertEquals(1250L, QuickEntryParser.parse("12€50 boulangerie", today).amountCents)
        assertEquals(123456L, QuickEntryParser.parse("1 234,56 loyer", today).amountCents)
        val salaire = QuickEntryParser.parse("salaire 2100", today)
        assertFalse(salaire.expense)
        assertEquals(210000L, salaire.amountCents)
        assertFalse(QuickEntryParser.parse("+50 remboursement Paul", today).expense)
        assertTrue(QuickEntryParser.parse("20 tabac espèces", today).cashWallet)
    }

    @Test fun saisie_dates() {
        assertEquals(LocalDate.of(2026, 11, 10), QuickEntryParser.parse("mardi 15 pizza", today).date)
        assertEquals(LocalDate.of(2026, 11, 3), QuickEntryParser.parse("pharmacie 8,40 le 3", today).date)
        // le 20 est dans le futur : on prend le 20 du mois précédent
        assertEquals(LocalDate.of(2026, 10, 20), QuickEntryParser.parse("garage 300 le 20", today).date)
        assertEquals(LocalDate.of(2026, 11, 2), QuickEntryParser.parse("02/11 Amazon 25", today).date)
        assertEquals(25_00L, QuickEntryParser.parse("02/11 Amazon 25", today).amountCents)
        assertEquals(today.minusDays(2), QuickEntryParser.parse("avant-hier 9 ciné", today).date)
    }

    @Test fun saisie_depuis_sms_bancaire() {
        val d = QuickEntryParser.parse("Votre compte a été débité de 45,90 EUR (CB LECLERC)", today)
        assertTrue(d.expense)
        assertEquals(4590L, d.amountCents)
        assertTrue(d.label.contains("LECLERC"))
        val c = QuickEntryParser.parse("Votre compte a été crédité de 1 850,00 EUR VIR SALAIRE", today)
        assertFalse(c.expense)
        assertEquals(185000L, c.amountCents)
    }

    @Test fun saisie_sans_montant() {
        assertNull(QuickEntryParser.parse("courses", today).amountCents)
    }

    // ---------------- Questions ----------------

    private val wallets = listOf(
        WalletEntity(1, "Compte courant", WalletType.COURANT, 100_000),
        WalletEntity(2, "Livret A", WalletType.EPARGNE, 300_000),
    )
    private var id = 1L
    private fun tx(amount: Long, kind: TxKind, date: LocalDate, cat: Long?, wallet: Long = 1, rule: Long? = null) =
        TransactionEntity(id++, wallet, amount, kind, cat, "t", "", date.toEpochDay(), recurringRuleId = rule)

    private val txs = listOf(
        tx(210_000, TxKind.INCOME, LocalDate.of(2026, 11, 1), 5),
        tx(-8_000, TxKind.EXPENSE, LocalDate.of(2026, 11, 3), 1),
        tx(-4_550, TxKind.EXPENSE, LocalDate.of(2026, 11, 12), 1),
        tx(-6_000, TxKind.EXPENSE, LocalDate.of(2026, 11, 13), 2),
        tx(-2_500, TxKind.EXPENSE, LocalDate.of(2026, 11, 14), 3),
        tx(-60_000, TxKind.EXPENSE, LocalDate.of(2026, 11, 5), 6, rule = 1),
        tx(-10_000, TxKind.EXPENSE, LocalDate.of(2026, 10, 8), 1),
        tx(-3_000, TxKind.EXPENSE, LocalDate.of(2026, 10, 9), 3),
    )
    private val rules = listOf(
        RecurringRuleEntity(1, "Loyer", TxKind.EXPENSE, 60_000, 6, 1, 5, LocalDate.of(2026, 1, 1).toEpochDay()),
        RecurringRuleEntity(2, "Netflix", TxKind.EXPENSE, 1_399, 4, 1, 20, LocalDate.of(2026, 1, 1).toEpochDay()),
    )
    private val engine = QuestionEngine(wallets, cats, txs, listOf(BudgetEntity(1, 1, 20_000)), rules, today)

    @Test fun detection_question() {
        assertTrue(QuestionEngine.isQuestion("Combien j'ai dépensé ce mois"))
        assertTrue(QuestionEngine.isQuestion("courses ?"))
        assertFalse(QuestionEngine.isQuestion("12,50 courses carrefour"))
    }

    @Test fun depenses_du_mois_et_par_categorie() {
        val a = engine.answer("Combien j'ai dépensé ce mois ?")
        assertTrue(a.understood)
        assertTrue(a.text, a.text.contains("810,50"))
        val b = engine.answer("Combien en courses le mois dernier ?")
        assertTrue(b.text, b.text.contains("100,00") && b.text.contains("alimentation"))
        val c = engine.answer("combien j'ai dépensé en octobre")
        assertTrue(c.text, c.text.contains("130,00"))
    }

    @Test fun budget_reste_a_vivre_par_jour() {
        assertTrue(engine.answer("Il me reste combien en budget alimentation ?").text.contains("74,50"))
        // Revenus du mois 2100 − 810,50 − Netflix 13,99 = 1275,51 ; le reste des comptes (870 €) est une réserve, gardée.
        val r = engine.answer("Quel est mon reste à vivre ?").text
        assertTrue(r, r.contains("1 275,51") && r.contains("13,99") && r.contains("870,00"))
        // 17 jours restants (14 → 30 inclus) : 127551 / 17 = 7503
        assertTrue(engine.answer("Combien je peux dépenser par jour ?").text.contains("75,03"))
    }

    @Test fun solde_et_inconnu() {
        assertTrue(engine.answer("Solde du livret ?").text.contains("3 000,00"))
        assertFalse(engine.answer("Quelle est la météo ?").understood)
    }

    @Test fun comparaison_a_date_egale() {
        // Du 1er au 14 : novembre 810,50 ; octobre (1er au 14) 130,00
        val t = engine.answer("Comparé au mois dernier ?").text
        assertTrue(t, t.contains("810,50") && t.contains("130,00") && t.contains("+523 %"))
    }

    // ---------------- Stats ----------------

    @Test fun periodes() {
        val w = StatsEngine.range(PeriodType.WEEK, today)
        assertEquals(LocalDate.of(2026, 11, 9), w.start)
        assertEquals(LocalDate.of(2026, 11, 15), w.end)
        val y = StatsEngine.previous(PeriodType.YEAR, today)
        assertEquals(LocalDate.of(2025, 1, 1), y.start)
    }

    @Test fun barres_et_besoins_envies() {
        val bars = StatsEngine.spendingBars(txs, PeriodType.WEEK, today, today)
        assertEquals(7, bars.size)
        assertEquals(4_550L, bars[3].cents) // jeudi 12
        assertTrue(bars[5].current)          // samedi 14
        val month = StatsEngine.range(PeriodType.MONTH, today)
        val nw = StatsEngine.needsWants(txs, cats, month)
        assertEquals(78_550L, nw.needsCents)
        assertEquals(2_500L, nw.wantsCents)
        val year = StatsEngine.spendingBars(txs, PeriodType.YEAR, today, today)
        assertEquals(12, year.size)
        assertEquals(13_000L, year[9].cents)
    }

    @Test fun sur_par_jour_jamais_negatif() {
        assertEquals(0L, StatsEngine.safePerDay(-5_000, today))
        assertEquals(1_000L, StatsEngine.safePerDay(17_000, today))
    }

    @Test fun bilan_du_mois() {
        val r = StatsEngine.recap(txs, cats, listOf(BudgetEntity(1, 1, 20_000)), YearMonth.of(2026, 11))
        assertEquals(81_050L, r.totals.expenseCents)
        assertEquals(13_000L, r.previousTotals.expenseCents)
        assertEquals(6L, r.topCategory?.categoryId)
        assertEquals(1L, r.biggestRise?.categoryId)   // alimentation 100 → 125,50
        assertEquals(3L, r.biggestDrop?.categoryId)   // loisirs 30 → 25
        assertEquals(1, r.budgetsKept)
        assertEquals(-60_000L, r.largestExpense?.amountCents)
    }

    @Test fun objectif_epargne() {
        val g = GoalEntity(1, "Voyage", 120_000, walletId = null, savedCents = 30_000, deadlineEpochDay = LocalDate.of(2027, 4, 30).toEpochDay())
        val p = StatsEngine.goalProgress(g, wallets, txs, today)
        assertEquals(30_000L, p.savedCents)
        // reste 900 € sur 6 mois (nov → avril) = 150 €
        assertEquals(15_000L, p.monthlyNeededCents)
        val linked = StatsEngine.goalProgress(g.copy(walletId = 2), wallets, txs, today)
        assertEquals(300_000L, linked.savedCents)
        assertTrue(linked.reached)
    }

    @Test fun plage_de_dates() {
        val r = DateRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))
        assertEquals(30L, r.days)
        assertTrue(LocalDate.of(2026, 11, 30) in r)
    }

    @Test fun categorisation_revolut() {
        val c = Categorizer(mapOf("Virements envoyés" to 20L, "Virements reçus" to 21L, "Frais bancaires" to 22L, "Alimentation" to 1L), emptyList())
        assertEquals(20L, c.guess("To Sergine Weidmann", expense = true))
        assertEquals(20L, c.guess("Virement à : ENOLA PONTHIEUX", expense = true))
        assertEquals(21L, c.guess("Paiement envoyé par GERALD DIRGALA", expense = false))
        assertEquals(22L, c.guess("Frais d'abonnement Metal", expense = true))
        assertEquals(1L, c.guess("E.Leclerc", expense = true))
    }

    @Test fun groupes_a_categoriser_et_regle_sur_libelle_code() {
        val list = listOf(
            TransactionEntity(1, 1, -2799, TxKind.EXPENSE, null, "Hetm192 4710907 Hetm192", "", 1),
            TransactionEntity(2, 1, -1500, TxKind.EXPENSE, null, "Sean", "", 1),
            TransactionEntity(3, 1, -1500, TxKind.EXPENSE, null, "Sean", "", 2),
        )
        val g = app.moneypilot.domain.Uncategorized.groups(list)
        assertEquals(listOf(listOf(2L, 3L), listOf(1L)), g.map { it.ids })
        assertEquals("HETM192 4710907 HETM192", g[1].key)
        // la règle apprise sur un libellé fait de codes reconnaît la prochaine opération identique
        assertEquals(9L, Categorizer(emptyMap(), listOf(g[1].key to 9L)).guess("Hetm192 4710907 Hetm192", expense = true))
    }
}
