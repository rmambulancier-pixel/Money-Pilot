package app.moneypilot.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.data.db.PlannedExpenseEntity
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

    private fun setup(heavy: Boolean = false, famille: Boolean = false): Pair<MainViewModel, AppSettings> {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        runBlocking { if (famille) seedFamille(db) else seed(db, heavy) }
        val vm = MainViewModel(Repository(db))
        // Le ViewModel tourne sur le fil principal de Robolectric : on le fait avancer au lieu de le bloquer.
        val end = System.currentTimeMillis() + 20_000
        while (vm.cycle.value.paydays.isEmpty() && System.currentTimeMillis() < end) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(50)
        }
        vm.setMonth(vm.currentMonth())
        val settings = AppSettings(ctx).apply { lastBackupAt = if (heavy) 0L else System.currentTimeMillis() }
        vm.settings = settings
        if (famille) settings.foyer = app.moneypilot.domain.Foyer(2, 3, 1)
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

    private fun run(name: String, heavy: Boolean = false, famille: Boolean = false, content: @Composable (MainViewModel, AppSettings) -> Unit) {
        assumeTrue(System.getProperty("screens") == "true")
        val (vm, s) = setup(heavy, famille)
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
    /** Foyer fictif serré : paie au début du mois, compte commun, courses concentrées après la paie. */
    @Test fun accueilFamille() = run("accueil-famille", famille = true) { vm, s -> HomeScreen(vm, s.lastBackupAt, true, s) {} }
    @Test fun foyer() = run("foyer", famille = true) { vm, s -> app.moneypilot.ui.screens.FoyerScreen(vm, s) }
    @Test fun foyerASaisir() = run("foyer-a-saisir") { vm, s -> app.moneypilot.ui.screens.FoyerScreen(vm, s) }
    @Test fun plan() = run("plan", famille = true) { vm, _ -> app.moneypilot.ui.screens.PlanScreen(vm) }
    @Test fun echeancesFamille() = run("echeances-famille", famille = true) { vm, _ -> app.moneypilot.ui.screens.ScheduleScreen(vm) }
    @Test fun alertesFamille() = run("alertes-famille", famille = true) { vm, _ -> app.moneypilot.ui.screens.AlertsScreen(vm) }
    @Test fun prevoir() = run("prevoir", famille = true) { vm, s -> app.moneypilot.ui.screens.PrevoirScreen(vm, s) }
    @Test fun prevoirVide() = run("prevoir-vide") { vm, s -> app.moneypilot.ui.screens.PrevoirScreen(vm, s) }
    @Test fun prevoirEditeur() = run("prevoir-editeur", famille = true) { vm, _ ->
        app.moneypilot.ui.screens.PrevoirEditorScreen(vm, app.moneypilot.ui.Route.PrevoirEditor(modele = app.moneypilot.domain.APrevoir.Proposition("facture:x", app.moneypilot.domain.APrevoir.Genre.FACTURE,
            "Garage Exemple", "", 284_00, LocalDate.now().plusMonths(8), "GARAGE EXEMPLE")))
    }
    @Test fun relevesCoffre() = run("releves-coffre") { vm, s ->
        val l = listOf(app.moneypilot.domain.Coffre.Releve("a".repeat(64), "", "application/pdf", 0, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), "Banque Exemple"),
            app.moneypilot.domain.Coffre.Releve("b".repeat(64), "", "application/pdf", 0, LocalDate.of(2026, 8, 12), LocalDate.of(2026, 9, 11), null),
            app.moneypilot.domain.Coffre.Releve("c".repeat(64), "", "application/pdf", 0, null, null, null))
        s.coffreReleves = setOf("c".repeat(64))
        androidx.compose.foundation.layout.Column(Modifier.padding(androidx.compose.ui.unit.Dp(16f))) {
            app.moneypilot.ui.screens.ListeReleves(vm, s, false, app.moneypilot.exchange.CoffreClient.Reponse(app.moneypilot.exchange.CoffreClient.Etat.OK, l), {}) {}
            app.moneypilot.ui.screens.ListeReleves(vm, s, false, app.moneypilot.exchange.CoffreClient.Reponse(app.moneypilot.exchange.CoffreClient.Etat.COUPE), {}) {}
        }
    }
    @Test fun securiteCoffre() = run("securite-coffre", famille = true) { vm, s ->
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        org.robolectric.Shadows.shadowOf(ctx.packageManager).installPackage(android.content.pm.PackageInfo().apply { packageName = app.moneypilot.domain.Coffre.PACKAGE })
        vm.coffre.value = if (System.getProperty("screens.dark") == "true") app.moneypilot.exchange.CoffreClient.Etat.OK else app.moneypilot.exchange.CoffreClient.Etat.COUPE
        app.moneypilot.ui.screens.SecurityScreen(vm, s, true, {}) {}
    }
    /** Widget compact 4 × 1 : le titre le plus long (36 caractères) reste entier, le statut est au-dessus. */
    @Test fun widgetCompact() = run("widget-compact") { _, _ ->
        androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(androidx.compose.ui.unit.Dp(12f))) {
            listOf(Triple("18\u00A0€/j sûr · 420\u00A0€ jusqu'au 31 janv.", "à sec le 28/01 au rythme habituel", app.moneypilot.domain.Resume.Ton.ROUGE),
                Triple("152\u00A0€/j sûr · 3\u202F500\u00A0€ jusqu'au 31/12", "tient au rythme habituel", app.moneypilot.domain.Resume.Ton.NORMAL),
                Triple("montants masqués", "", app.moneypilot.domain.Resume.Ton.GRIS)).forEach { (titre, statut, ton) ->
                androidx.compose.ui.viewinterop.AndroidView({ c ->
                    android.view.LayoutInflater.from(c).inflate(app.moneypilot.R.layout.widget_compact, null).apply {
                        findViewById<android.widget.TextView>(app.moneypilot.R.id.mc_main).text = titre
                        findViewById<android.widget.TextView>(app.moneypilot.R.id.mc_status).apply { text = statut; setTextColor(app.moneypilot.widget.CompactWidget.color(ton)) }
                    }
                }, Modifier.size(androidx.compose.ui.unit.Dp(320f), androidx.compose.ui.unit.Dp(64f)))
            }
        }
    }
    /** Boutique reliée à Étal : 8 mois de ventes fictives, commandes fournisseurs, stock. */
    @Test fun boutique() = run("boutique") { vm, _ ->
        androidx.compose.runtime.LaunchedEffect(Unit) { vm.etal.value = sampleEtal() }
        app.moneypilot.ui.screens.BoutiqueScreen(vm)
    }

    // ---- Tous les autres écrans : une image par page, pour relire et comparer avant chaque livraison. ----
    private fun ctx() = ApplicationProvider.getApplicationContext<Context>()
    private fun banque() = app.moneypilot.data.bank.BankService(ctx())

    @Test fun coach() = run("coach", famille = true) { vm, _ -> app.moneypilot.ui.screens.CoachScreen(vm) }
    @Test fun prevision() = run("prevision", famille = true) { vm, _ -> app.moneypilot.ui.screens.ForecastScreen(vm) }
    @Test fun classer() = run("classer", heavy = true) { vm, s -> app.moneypilot.ui.screens.CategorizeScreen(vm, banque(), s) }
    @Test fun placements() = run("placements", famille = true) { vm, s -> app.moneypilot.ui.screens.InvestmentsScreen(vm, s) }
    @Test fun abonnements() = run("abonnements", famille = true) { vm, _ -> app.moneypilot.ui.screens.SubscriptionsScreen(vm) }
    @Test fun proches() = run("proches", famille = true) { vm, _ -> app.moneypilot.ui.screens.PeopleScreen(vm) }
    @Test fun paiementsDirects() = run("paiements-directs") { vm, _ -> app.moneypilot.ui.screens.LiveOpsScreen(vm) }
    @Test fun ia() = run("ia") { vm, _ -> app.moneypilot.ui.screens.LocalAiScreen(vm) }
    @Test fun objectifs() = run("objectifs", famille = true) { vm, _ -> app.moneypilot.ui.screens.GoalsScreen(vm) }
    @Test fun objectifEditeur() = run("objectif-editeur") { vm, _ -> app.moneypilot.ui.screens.GoalEditorScreen(vm, app.moneypilot.ui.Route.GoalEditor()) }
    @Test fun bilan() = run("bilan", famille = true) { vm, _ -> app.moneypilot.ui.screens.RecapScreen(vm, app.moneypilot.ui.Route.Recap(java.time.YearMonth.now().minusMonths(1))) }
    @Test fun comptes() = run("comptes", famille = true) { vm, _ -> app.moneypilot.ui.screens.WalletsScreen(vm) }
    @Test fun compteEditeur() = run("compte-editeur") { vm, _ -> app.moneypilot.ui.screens.WalletEditorScreen(vm, app.moneypilot.ui.Route.WalletEditor()) }
    @Test fun categories() = run("categories", famille = true) { vm, _ -> app.moneypilot.ui.screens.CategoriesScreen(vm) }
    @Test fun corbeille() = run("corbeille") { vm, _ -> app.moneypilot.ui.screens.TrashScreen(vm) }
    @Test fun sauvegarde() = run("sauvegarde") { vm, s -> app.moneypilot.ui.screens.BackupScreen(vm, s) }
    @Test fun aPropos() = run("a-propos") { vm, _ -> app.moneypilot.ui.screens.AboutScreen(vm) }
    @Test fun importer() = run("import") { vm, _ -> app.moneypilot.ui.screens.ImportScreen(vm) }
    @Test fun importApercu() = run("import-apercu") { vm, _ ->
        fun l(n: Int, cents: Long, label: String, statut: app.moneypilot.domain.importing.ImportPlanner.Status) =
            app.moneypilot.domain.importing.ImportPlanner.PlannedLine(app.moneypilot.domain.importing.ImportedLine("e$n", LocalDate.now().minusDays(n.toLong()), cents, label), statut)
        val st = app.moneypilot.domain.importing.ImportPlanner.Status.entries
        vm.importSession.value = app.moneypilot.ui.ImportSession("releve-exemple.csv", 1L, "csv",
            listOf(l(1, -42_10, "SUPERMARCHE EXEMPLE", st.first()), l(2, -8_90, "BOULANGERIE EXEMPLE", st.first()), l(3, -63_00, "STATION EXEMPLE", st.last()), l(4, 1_640_00, "VIR EMPLOYEUR EXEMPLE", st.first())))
        app.moneypilot.ui.screens.ImportPreviewScreen(vm)
    }
    @Test fun banqueEcran() = run("banque") { vm, s -> app.moneypilot.ui.screens.BankScreen(vm, banque(), s) }
    @Test fun operationEditeur() = run("operation-editeur", famille = true) { vm, _ -> app.moneypilot.ui.screens.TxEditorScreen(vm, app.moneypilot.ui.Route.TxEditor()) }
    @Test fun virementEditeur() = run("virement-editeur", famille = true) { vm, _ -> app.moneypilot.ui.screens.TransferEditorScreen(vm, app.moneypilot.ui.Route.TransferEditor()) }
    @Test fun echeanceEditeur() = run("echeance-editeur") { vm, _ -> app.moneypilot.ui.screens.RuleEditorScreen(vm, app.moneypilot.ui.Route.RuleEditor()) }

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

    private suspend fun seedFamille(db: AppDatabase) {
        val today = LocalDate.now()
        val perso = db.wallets().insert(WalletEntity(name = "Compte perso", type = WalletType.COURANT, initialBalanceCents = 4_000))
        val commun = db.wallets().insert(WalletEntity(name = "Compte commun", type = WalletType.COURANT, initialBalanceCents = 75_000))
        val livret = db.wallets().insert(WalletEntity(name = "Livret", type = WalletType.EPARGNE, initialBalanceCents = 4_000))
        val c = HashMap<String, Long>()
        listOf("Alimentation", "Logement", "Énergie", "Transport", "Télécom et abonnements", "Assurances", "Loisirs", "Santé", "Enfants et famille", "Animaux", app.moneypilot.domain.Echange.RESALE_CATEGORY)
            .forEach { c[it] = db.categories().insert(CategoryEntity(name = it, kind = CategoryKind.EXPENSE)) }
        listOf("Salaire", "Virements reçus").forEach { c[it] = db.categories().insert(CategoryEntity(name = it, kind = CategoryKind.INCOME)) }
        val txs = ArrayList<TransactionEntity>()
        fun add(d: LocalDate, cents: Long, cat: String, label: String, wallet: Long = commun) {
            if (d.isAfter(today)) return
            txs += TransactionEntity(walletId = wallet, amountCents = cents, kind = if (cents > 0) TxKind.INCOME else TxKind.EXPENSE, categoryId = c[cat], label = label, dateEpochDay = d.toEpochDay())
        }
        for (k in 7 downTo 0) {
            val m = java.time.YearMonth.from(today).minusMonths(k.toLong())
            val paie = m.atDay(4)
            add(paie, 1_640_00, "Salaire", "VIR SALAIRE EMPLOYEUR EXEMPLE", perso)
            if (!paie.plusDays(1).isAfter(today)) {
                txs += TransactionEntity(walletId = perso, amountCents = -1_605_00, kind = TxKind.TRANSFER, categoryId = null, label = "Vers compte commun", dateEpochDay = paie.plusDays(1).toEpochDay(), transferGroupId = "c$k")
                txs += TransactionEntity(walletId = commun, amountCents = 1_605_00, kind = TxKind.TRANSFER, categoryId = null, label = "Vers compte commun", dateEpochDay = paie.plusDays(1).toEpochDay(), transferGroupId = "c$k")
            }
            add(m.atDay(6), -512_00, "Logement", "PRLV SEPA LOYER EXEMPLE")
            add(m.atDay(9), -74_90, "Énergie", "PRLV SEPA ELECTRICITE EXEMPLE")
            add(m.atDay(24), -13_49, "Télécom et abonnements", "STREAMING EXEMPLE", perso)
            add(m.atDay(26), -10_99, "Télécom et abonnements", "MUSIQUE EXEMPLE", perso)
            // Deux voitures chez le même assureur, le même jour.
            add(m.atDay(28), -39_99, "Assurances", "ASSUREUR AUTO--EX111 RQ202600$k Assureur")
            add(m.atDay(28), -27_50, "Assurances", "ASSUREUR AUTO--EX222 RQ202600$k Assureur")
            // Mobile : un mois sauté puis une facture double, et plus rien depuis l'avant-dernier mois.
            if (k != 4 && k > 1) add(m.atDay(14), if (k == 3) -45_98 else -22_99, "Télécom et abonnements", "MOBILE EXEMPLE Forfait")
            // Fibre : le dernier prélèvement est revenu sur le compte.
            add(m.atDay(10), -34_99, "Télécom et abonnements", "OPERATEUR EXEMPLE Fibre")
            if (k == 0) add(m.atDay(18), 34_99, "Virements reçus", "Refund Operateur Exemple")
            add(m.atDay(12), 160_00 + k * 1_000L, "Virements reçus", "Virement de Sacha Exemple")
            // Gros plein de courses après la paie, puis de petits achats de plus en plus rares.
            listOf(5 to 188_00L, 7 to 96_50L, 8 to 64_20L, 11 to 121_80L, 13 to 57_40L, 15 to 83_10L, 18 to 42_60L, 21 to 38_90L, 25 to 27_30L)
                .forEach { (d, v) -> add(m.atDay(d), -(v + (m.monthValue * d * 13) % 900), "Alimentation", if (d % 2 == 0) "SUPERMARCHE EXEMPLE" else "HYPER EXEMPLE") }
            for (d in 5..28 step 2) add(m.atDay(d), -(4_20L + (d * 37 + m.monthValue * 11) % 800), "Alimentation", "BOULANGERIE EXEMPLE")
            listOf(6 to 68_00L, 17 to 61_00L).forEach { (d, v) -> add(m.atDay(d), -v, "Transport", "STATION EXEMPLE") }
            add(m.atDay(10), -74_00, "Loisirs", "PARC EXEMPLE")
            add(m.atDay(14), -52_00, "Santé", "PHARMACIE EXEMPLE")
        }
        add(today.minusDays(9), -36_40, app.moneypilot.domain.Echange.RESALE_CATEGORY, "GROSSISTE EXEMPLE", perso)
        add(today.minusMonths(4), -284_00, "Transport", "GARAGE EXEMPLE")
        add(today.minusMonths(5), -192_00, "Assurances", "ASSUREUR CHAT EXEMPLE")
        db.transactions().insertAll(txs)
        // Dépenses à prévoir, et paiements à faire notés dans Coffre.
        fun prevue(nom: String, euros: Long, d: LocalDate) = PlannedExpenseEntity(name = nom, amountCents = euros * 100, dateEpochDay = d.toEpochDay())
        db.planned().insertAll(listOf(prevue("Anniversaire de Sacha", 60, today.plusDays(9)), prevue("Vétérinaire", 90, today.plusDays(105)),
            prevue("Rentrée scolaire", 260, LocalDate.of(today.year + 1, 8, 25)), prevue("Noël", 350, LocalDate.of(today.year + 1, 12, 15)).copy(lastCents = 410_00)))
        db.coffrePayments().insertAll(listOf(CoffrePaymentEntity("coffre-1", "Cantine", today.plusDays(6).toEpochDay(), 47_60), CoffrePaymentEntity("coffre-2", "Facture d'eau", today.plusDays(8).toEpochDay(), null),
            CoffrePaymentEntity("coffre-3", "Facture Parc Exemple", today.minusDays(4).toEpochDay(), 74_00), CoffrePaymentEntity("coffre-4", "Taxe exemple", today.plusDays(140).toEpochDay(), 210_00)))
        check(livret > 0)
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
