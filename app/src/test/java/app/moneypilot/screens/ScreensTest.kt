package app.moneypilot.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.moneypilot.AppSettings
import app.moneypilot.data.Repository
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.screens.BudgetsScreen
import app.moneypilot.ui.screens.HomeScreen
import app.moneypilot.ui.screens.MoreScreen
import app.moneypilot.ui.screens.OperationsScreen
import app.moneypilot.ui.screens.PayCycleScreen
import app.moneypilot.ui.screens.StatsScreen
import app.moneypilot.ui.theme.MoneyPilotTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Rendu des vrais écrans avec des données fictives (aucune donnée réelle).
 * Lancer : ./gradlew testDebugUnitTest --tests '*ScreensTest*' -Pscreens=true
 * Images : app/build/screens/
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w411dp-h1900dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private fun setup(heavy: Boolean = false): Pair<MainViewModel, AppSettings> {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        runBlocking { seed(db, heavy) }
        val vm = MainViewModel(Repository(db))
        // Le ViewModel tourne sur le fil principal de Robolectric : on le fait avancer au lieu de le bloquer.
        val end = System.currentTimeMillis() + 20_000
        while (vm.cycle.value.paydays.isEmpty() && System.currentTimeMillis() < end) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(50)
        }
        vm.setMonth(vm.currentMonth())
        val settings = AppSettings(ctx).apply { lastBackupAt = if (heavy) 0L else System.currentTimeMillis() }
        if (heavy) vm.pendingOps.value = mapOf(1L to listOf(
            app.moneypilot.domain.importing.ImportedLine("p1", LocalDate.now(), -23_40, "STATION TOTAL"),
            app.moneypilot.domain.importing.ImportedLine("p2", LocalDate.now(), -8_90, "BOULANGERIE DU MARCHE"),
        ))
        return vm to settings
    }

    private fun shot(name: String, dark: Boolean, content: @Composable () -> Unit) {
        compose.setContent {
            MoneyPilotTheme(dark = dark) {
                androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
            }
        }
        repeat(4) {
            compose.mainClock.advanceTimeBy(1000)
            @Suppress("DEPRECATION") org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
            Thread.sleep(400); compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("build/screens/$name.png")
    }

    private fun run(name: String, heavy: Boolean = false, content: @Composable (MainViewModel, AppSettings) -> Unit) {
        assumeTrue(System.getProperty("screens") == "true")
        val (vm, s) = setup(heavy)
        shot(name, dark = System.getProperty("screens.dark") == "true") { content(vm, s) }
    }

    @Test fun accueil() = run("accueil") { vm, s -> HomeScreen(vm, s.lastBackupAt, true, s) {} }
    @Test fun operations() = run("operations") { vm, _ -> OperationsScreen(vm) }
    @Test fun stats() = run("stats") { vm, _ -> StatsScreen(vm) }
    @Test fun budgets() = run("budgets") { vm, _ -> BudgetsScreen(vm) }
    @Test fun plus() = run("plus") { vm, _ -> MoreScreen(vm) }
    @Test fun cycle() = run("cycle") { vm, s -> PayCycleScreen(vm, s) }
    /** Cas chargé : paie en retard, budgets dépassés, sauvegarde absente, opérations à classer, paiements pas encore passés. */
    @Test fun accueilCharge() = run("accueil-charge", heavy = true) { vm, s -> HomeScreen(vm, s.lastBackupAt, true, s) {} }
    @Test fun budgetsCharge() = run("budgets-charge", heavy = true) { vm, _ -> BudgetsScreen(vm) }
    @Test fun operationsCharge() = run("operations-charge", heavy = true) { vm, _ -> OperationsScreen(vm) }
    @Test fun alertes() = run("alertes") { vm, _ -> app.moneypilot.ui.screens.AlertsScreen(vm) }
    @Test fun echeances() = run("echeances") { vm, _ -> app.moneypilot.ui.screens.ScheduleScreen(vm) }
    @Test fun economies() = run("economies") { vm, _ -> app.moneypilot.ui.screens.SavingsPlanScreen(vm) }
    /** Boutique reliée à Étal : 8 mois de ventes fictives, commandes fournisseurs, stock. */
    @Test fun boutique() = run("boutique") { vm, _ ->
        androidx.compose.runtime.LaunchedEffect(Unit) { vm.etal.value = sampleEtal() }
        app.moneypilot.ui.screens.BoutiqueScreen(vm)
    }

    private fun sampleEtal(): app.moneypilot.domain.Echange.Activite {
        val today = LocalDate.now()
        val ventes = ArrayList<app.moneypilot.domain.Echange.Vente>()
        var id = 1L
        listOf(3, 5, 4, 7, 6, 9, 13, 5).forEachIndexed { i, n ->
            val m = java.time.YearMonth.from(today).minusMonths((7 - i).toLong())
            repeat(n) { k ->
                val d = m.atDay(minOf(1 + k * 2, if (i == 7) today.dayOfMonth else 28))
                ventes += app.moneypilot.domain.Echange.Vente(id++, d.toString(), 900L + (k % 4) * 250, if (k % 5 == 0) 120 else 0, 260, 15,
                    if (k % 6 == 5) "eBay" else "Vinted")
            }
        }
        val commandes = (0..3).map { i -> app.moneypilot.domain.Echange.Commande(i.toLong(), today.minusMonths((7 - 2 * i).toLong()).withDayOfMonth(5).toString(), "Nihaojewelry", 60_00L + i * 15_00) }
        return app.moneypilot.domain.Echange.Activite(ventes = ventes, commandes = commandes, stock = app.moneypilot.domain.Echange.Stock(46, 119_60, 31))
    }

    private suspend fun seed(db: AppDatabase, heavy: Boolean = false) {
        val today = LocalDate.now()
        val courant = db.wallets().insert(WalletEntity(name = "Compte courant", type = WalletType.COURANT, initialBalanceCents = 84_000))
        val epargne = db.wallets().insert(WalletEntity(name = "Livret A", type = WalletType.EPARGNE, initialBalanceCents = 320_000))
        db.wallets().insert(WalletEntity(name = "Espèces", type = WalletType.ESPECES, initialBalanceCents = 4_500))
        val c = HashMap<String, Long>()
        listOf("Alimentation", "Logement", "Énergie", "Transport", "Télécom et abonnements", "Assurances", "Loisirs", "Restaurants", "Santé", "Divers")
            .forEach { c[it] = db.categories().insert(CategoryEntity(name = it, kind = CategoryKind.EXPENSE, essential = it in setOf("Logement", "Énergie", "Assurances", "Santé"))) }
        listOf("Salaire", "Remboursements").forEach { c[it] = db.categories().insert(CategoryEntity(name = it, kind = CategoryKind.INCOME)) }

        val start = today.minusMonths(6).toEpochDay()
        val rLoyer = db.rules().insert(RecurringRuleEntity(label = "Loyer", kind = TxKind.EXPENSE, amountCents = 650_00, categoryId = c["Logement"], walletId = courant, dayOfMonth = 5, startEpochDay = start))
        val rSalaire = db.rules().insert(RecurringRuleEntity(label = "Salaire", kind = TxKind.INCOME, amountCents = 2_150_00, categoryId = c["Salaire"], walletId = courant, dayOfMonth = 28, startEpochDay = start))
        val rNetflix = db.rules().insert(RecurringRuleEntity(label = "Netflix", kind = TxKind.EXPENSE, amountCents = 13_49, categoryId = c["Télécom et abonnements"], walletId = courant, dayOfMonth = 12, startEpochDay = start))
        db.rules().insert(RecurringRuleEntity(label = "Supermarché Ville Fr0 Supermarché M", kind = TxKind.EXPENSE, amountCents = 52_00, categoryId = c["Alimentation"], walletId = courant, dayOfMonth = 7, startEpochDay = start))
        val txs = ArrayList<TransactionEntity>()
        fun add(d: LocalDate, cents: Long, cat: String?, label: String, wallet: Long = courant, rule: Long? = null) {
            if (d.isAfter(today)) return
            txs += TransactionEntity(walletId = wallet, amountCents = cents, kind = if (cents > 0) TxKind.INCOME else TxKind.EXPENSE,
                categoryId = cat?.let { c[it] }, label = label, dateEpochDay = d.toEpochDay(), recurringRuleId = rule)
        }
        // Paie le 28 (fictive), sur quatre mois.
        for (k in 6 downTo 0) {
            val m = java.time.YearMonth.from(today).minusMonths(k.toLong())
            // Cas chargé : paie autour du 3, celle de ce mois-ci n'est pas encore arrivée.
            if (heavy) { if (k >= 1) add(today.minusMonths(k.toLong()).minusDays(1), 2_150_00, "Salaire", "VIR SALAIRE EMPLOYEUR") }
            else add(m.atDay(28), 2_150_00, "Salaire", "VIR SALAIRE EMPLOYEUR", rule = rSalaire)
            add(m.atDay(5), -650_00, "Logement", "LOYER", rule = rLoyer)
            add(m.atDay(8), -72_40, "Énergie", "ELECTRICITE")
            add(m.atDay(10), -19_99, "Télécom et abonnements", "FORFAIT MOBILE")
            add(m.atDay(12), -13_49, "Télécom et abonnements", "NETFLIX", rule = rNetflix)
            add(m.atDay(15), -48_20, "Assurances", "ASSURANCE AUTO")
            var seedRnd = m.monthValue * 7
            for (d in 1..m.lengthOfMonth() step 3) {
                seedRnd = (seedRnd * 31 + 17) % 97
                add(m.atDay(d), -(18_00L + seedRnd * 70), "Alimentation", if (seedRnd % 2 == 0) "CARREFOUR" else "LIDL")
            }
            add(m.atDay(9), -62_30, "Transport", "STATION TOTAL")
            add(m.atDay(22), -58_10, "Transport", "STATION TOTAL")
            add(m.atDay(14), if (k <= 3) -95_00 else -34_50, "Restaurants", "RESTAURANT")
            add(m.atDay(16), -8_00, "Divers", "FRAIS COMMISSION")
            add(m.atDay(20), -45_00, "Loisirs", "CINEMA")
        }
        add(today.minusDays(1), -27_80, "Restaurants", "PIZZERIA")
        add(today, -64_90, "Restaurants", "BRASSERIE DU PORT")
        add(today, -15_99, "Télécom et abonnements", "NETFLIX")
        add(today, -12_40, "Alimentation", "BOULANGERIE")
        if (heavy) {
            listOf("PAYPAL EUROPE", "SUMUP BOUTIQUE", "VIR INST M DUPONT", "CB MAGASIN 12", "AMAZON MKTP", "PRLV SEPA DIVERS").forEachIndexed { i, l ->
                add(today.minusDays(i.toLong() + 1), -(9_90L + i * 7_00), null, l)
            }
            add(today.minusDays(2), -120_00, "Transport", "GARAGE DU CENTRE")
            add(today.minusDays(3), -80_00, "Divers", "CADEAU ANNIVERSAIRE")
            // v0.12.1 : remboursement à rattacher, petits virements d'arrondi vers l'épargne.
            add(today, 120_00, "Remboursements", "REMBOURSEMENT GARAGE M DUPONT")
            listOf(42L, 160L, 68L, 40L, 102L).forEachIndexed { i, cents ->
                val g = "arrondi$i"
                txs += TransactionEntity(walletId = courant, amountCents = -cents, kind = TxKind.TRANSFER, categoryId = null, label = "To Livret A",
                    dateEpochDay = today.minusDays(1).toEpochDay(), transferGroupId = g)
                txs += TransactionEntity(walletId = epargne, amountCents = cents, kind = TxKind.TRANSFER, categoryId = null, label = "To Livret A",
                    dateEpochDay = today.minusDays(1).toEpochDay(), transferGroupId = g)
            }
        }
        db.transactions().insertAll(txs)
        db.budgets().upsert(BudgetEntity(categoryId = c["Alimentation"]!!, monthlyLimitCents = 520_00))
        db.budgets().upsert(BudgetEntity(categoryId = c["Restaurants"]!!, monthlyLimitCents = 80_00))
        db.budgets().upsert(BudgetEntity(categoryId = c["Loisirs"]!!, monthlyLimitCents = 60_00))
        if (heavy) {
            db.budgets().upsert(BudgetEntity(categoryId = c["Transport"]!!, monthlyLimitCents = 100_00))
            db.budgets().upsert(BudgetEntity(categoryId = c["Divers"]!!, monthlyLimitCents = 30_00))
        }
        check(epargne > 0)
    }
}
