package app.moneypilot

import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.DateRange
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.Projection
import app.moneypilot.domain.SavingsPlan
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import app.moneypilot.domain.XlsxExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class V0100Test {
    private val today = LocalDate.parse("2026-11-29")
    private val wallets = listOf(WalletEntity(1, "Courant", WalletType.COURANT, 100_000), WalletEntity(2, "Livret", WalletType.EPARGNE, 50_000))
    private val cats = listOf(
        CategoryEntity(1, "Restaurants", CategoryKind.EXPENSE), CategoryEntity(2, "Logement", CategoryKind.EXPENSE),
        CategoryEntity(3, "Salaire", CategoryKind.INCOME), CategoryEntity(4, "Alimentation", CategoryKind.EXPENSE),
    )
    private var nextId = 1L
    private fun tx(d: LocalDate, cents: Long, cat: Long?, label: String, kind: TxKind = if (cents > 0) TxKind.INCOME else TxKind.EXPENSE) =
        TransactionEntity(nextId++, 1, cents, kind, cat, label, dateEpochDay = d.toEpochDay())

    /** Six mois : salaire, loyer, restaurants qui montent sur les 3 derniers mois, frais bancaires, boulangerie fréquente. */
    private fun history(): List<TransactionEntity> {
        val l = ArrayList<TransactionEntity>()
        for (k in 1..6L) {
            val m = java.time.YearMonth.from(today).minusMonths(k)
            l += tx(m.atDay(28), 2_000_00, 3, "VIR SALAIRE")
            l += tx(m.atDay(5), -600_00, 2, "LOYER")
            l += tx(m.atDay(10), -(if (k <= 3) 200_00L else 90_00L), 1, "RESTAURANT LE PORT")
            l += tx(m.atDay(12), -8_50, null, "FRAIS COMMISSION INTERVENTION")
            for (d in 1L..20L) if (d % 4 == 0L) l += tx(m.atDay(d.toInt()), -4_30, 4, "BOULANGERIE DU MARCHE")
        }
        // Récent (90 jours) : plus de passages à la boulangerie.
        for (d in 0 until 90 step 2) l += tx(today.minusDays(d.toLong()), -3_90, 4, "BOULANGERIE DU MARCHE")
        return l
    }

    @Test fun planDEconomies() {
        val plan = SavingsPlan.build(wallets, cats, history(), today, lowestCents = 150_000, salaryDays = listOf(today.minusDays(1)))
        val titles = plan.ideas.map { it.title }
        val resto = plan.ideas.first { it.title == "Restaurants" }
        assertEquals(110_00, resto.monthlyCents) // 200 € récents contre 90 € déjà faits
        assertTrue(plan.ideas.any { it.title == "Frais bancaires" && it.certain })
        assertTrue(titles.any { it.startsWith("Petites dépenses") })
        assertTrue("le loyer n'est pas une piste", titles.none { it == "Logement" })
        assertTrue(plan.ideas.any { it.section == SavingsPlan.Section.SAVE && it.title == "Argent qui dort" })
        assertTrue(plan.spendLessCents >= 110_00)
        // Le salaire de 2 000 € autorise la piste prime d'activité.
        assertTrue(titles.contains("Prime d'activité"))
    }

    @Test fun pasDePisteSansHistorique() {
        val plan = SavingsPlan.build(wallets, cats, listOf(tx(today, -10_00, 1, "X")), today)
        assertEquals(0L, plan.spendLessCents)
    }

    @Test fun remboursementDeduitDeLaCategorie() {
        val d = today.minusDays(3)
        val achat = tx(d, -100_00, 1, "RESTAURANT")
        // Remboursement lié : dépense positive dans la même catégorie.
        val rembourse = tx(d.plusDays(1), 30_00, 1, "REMBOURSEMENT", TxKind.EXPENSE)
        val r = DateRange(d.minusDays(1), today)
        val s = FinanceEngine.monthSummary(listOf(achat, rembourse), r)
        assertEquals(0L, s.incomeCents)
        assertEquals(70_00, s.expenseCents)
        assertEquals(70_00L, FinanceEngine.expensesByCategory(listOf(achat, rembourse), r)[1L])
    }

    @Test fun classeurExcelValide() {
        val bytes = XlsxExport.build(history().take(30) + tx(today, -5_00, null, "A & B <test> \"quote\""), wallets, cats)
        val names = ArrayList<String>()
        val f = DocumentBuilderFactory.newInstance()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                names += e.name
                val content = z.readBytes()
                if (e.name.endsWith(".xml") || e.name.endsWith(".rels")) f.newDocumentBuilder().parse(ByteArrayInputStream(content)) // XML bien formé
                if (e.name == "xl/worksheets/sheet1.xml") assertTrue(String(content).contains("A &amp; B &lt;test&gt;"))
            }
        }
        assertTrue(names.containsAll(listOf("[Content_Types].xml", "xl/workbook.xml", "xl/styles.xml", "xl/worksheets/sheet1.xml", "xl/worksheets/sheet3.xml")))
    }

    @Test fun notificationDeVerificationIgnoree() {
        assertNull(LiveOps.parse("Vérifiez un paiement", "Vous êtes en train d’effectuer un paiement par carte en ligne de €0 à Google. Appuyez ici pour le vérifier."))
    }

    @Test fun previsionRapide() {
        // 3 000 opérations sur un an, 3 comptes : la prévision (avec rejeu) doit rester bien en dessous de la seconde.
        val rnd = java.util.Random(7)
        val ws = listOf(WalletEntity(1, "A", WalletType.COURANT, 0), WalletEntity(2, "B", WalletType.COURANT, 0), WalletEntity(3, "C", WalletType.COURANT, 0))
        val labels = (1..300).map { "MARCHAND NUMERO ${('A' + it % 26)}${('A' + it / 26)} PARIS" }
        val txs = (0 until 3000).map { i ->
            TransactionEntity(i + 1L, 1L + i % 3, -(100L + rnd.nextInt(8000)), TxKind.EXPENSE, null, labels[rnd.nextInt(labels.size)],
                dateEpochDay = today.minusDays(rnd.nextInt(365).toLong()).toEpochDay())
        } + (1..12).map { k -> TransactionEntity(5000L + k, 1, 2_500_00, TxKind.INCOME, null, "SALAIRE", dateEpochDay = today.minusMonths(k.toLong()).withDayOfMonth(28).toEpochDay()) }
        Projection.forecast(ws, txs, emptyList(), today) // chauffe
        val t0 = System.nanoTime()
        Projection.forecast(ws, txs, emptyList(), today)
        Projection.household(ws, txs, emptyList(), today)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("prévision en $ms ms", ms < 1500)
    }

    @Test fun libellesLisibles() {
        assertEquals("Caisse Primaire d'Assurance", app.moneypilot.domain.Text.prettyLabel("CAISSE PRIMAIRE D ASSURANCE Référence : XYZ0000000001"))
        assertEquals("Spotify", app.moneypilot.domain.Text.prettyLabel("Spotify P12a3b456c"))
        assertEquals("Orange SA", app.moneypilot.domain.Text.prettyLabel("ORANGE SA Votre abonnement fibre (facture: XXXXX1234A1) Oran"))
        assertEquals("Boulangerie Ville", app.moneypilot.domain.Text.prettyLabel("Boulangerie Ville Fr0 Boulangerie M"))
    }

    @Test fun magasinPasEcheance() {
        // Un magasin fréquenté une fois par mois à des dates variables n'est pas une échéance ; un abonnement le 3 du mois, si.
        val l = ArrayList<TransactionEntity>()
        val days = listOf(2, 19, 11, 27, 6, 15)
        for (k in 0..5L) {
            val m = java.time.YearMonth.from(today).minusMonths(k)
            l += tx(m.atDay(days[k.toInt()]), -20_60, null, "MAGASIN DU COIN")
            l += tx(m.atDay(3), -11_99, null, "STREAMING PLUS")
        }
        val rec = app.moneypilot.domain.Insights.recurring(l, today, cats).map { it.label }
        assertTrue(rec.contains("Streaming Plus"))
        assertFalse(rec.any { it.contains("Magasin", ignoreCase = true) })
        val rule = app.moneypilot.data.db.RecurringRuleEntity(1, "MAGASIN DU COIN", TxKind.EXPENSE, 20_60, null, 1, 5, today.minusYears(1).toEpochDay())
        assertEquals(1, app.moneypilot.domain.Insights.suspiciousRules(listOf(rule), l, cats, today).size)
    }

    @Test fun alertesStructurees() {
        val budgets = listOf(app.moneypilot.data.db.BudgetEntity(1, 1, 50_00))
        val txs = listOf(tx(today.minusDays(1), -80_00, 1, "RESTAURANT"))
        val list = app.moneypilot.domain.Alerts.list(wallets, cats, txs, budgets, emptyList(), emptyList(), today, 0L)
        val b = list.first { it.kind == app.moneypilot.domain.Alerts.Kind.BUDGET }
        assertEquals("Budget Restaurants dépassé", b.title)
        assertEquals(30_00L, b.amountCents)
        assertEquals("1 budget dépassé", app.moneypilot.domain.Alerts.summary(listOf(b)))
    }
}
