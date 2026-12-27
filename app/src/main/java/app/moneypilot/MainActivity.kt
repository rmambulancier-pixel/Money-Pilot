package app.moneypilot

import app.moneypilot.domain.PayCycle
import app.moneypilot.widget.BalanceWidget
import app.moneypilot.diag.Diagnostics
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.moneypilot.data.Repository
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.Tab
import app.moneypilot.data.bank.BankService
import app.moneypilot.ui.components.MpIcons
import app.moneypilot.ui.screens.BoutiqueScreen
import app.moneypilot.ui.screens.PlanScreen
import app.moneypilot.ui.screens.AboutScreen
import app.moneypilot.ui.screens.PayCycleScreen
import app.moneypilot.ui.screens.SavingsPlanScreen
import app.moneypilot.ui.screens.AlertsScreen
import app.moneypilot.ui.screens.CategorizeScreen
import app.moneypilot.ui.screens.CoachScreen
import app.moneypilot.ui.screens.ForecastScreen
import app.moneypilot.ui.screens.FoyerScreen
import app.moneypilot.ui.screens.PrevoirEditorScreen
import app.moneypilot.ui.screens.PrevoirScreen
import app.moneypilot.ui.screens.InvestmentsScreen
import app.moneypilot.ui.screens.ReportScreen
import app.moneypilot.ui.screens.PeopleScreen
import app.moneypilot.ui.screens.SubscriptionsScreen
import app.moneypilot.ui.screens.LiveOpsScreen
import app.moneypilot.ui.screens.LocalAiScreen
import app.moneypilot.ui.screens.BankScreen
import app.moneypilot.ui.screens.BankWebScreen
import app.moneypilot.ui.screens.GoalEditorScreen
import app.moneypilot.ui.screens.GoalsScreen
import app.moneypilot.ui.screens.ImportPreviewScreen
import app.moneypilot.ui.screens.ImportScreen
import app.moneypilot.ui.screens.RecapScreen
import app.moneypilot.ui.screens.StatsScreen
import app.moneypilot.ui.screens.BackupScreen
import app.moneypilot.ui.screens.BudgetsScreen
import app.moneypilot.ui.screens.CategoriesScreen
import app.moneypilot.ui.screens.HomeScreen
import app.moneypilot.ui.screens.MoreScreen
import app.moneypilot.ui.screens.OperationsScreen
import app.moneypilot.ui.screens.RuleEditorScreen
import app.moneypilot.ui.screens.ScheduleScreen
import app.moneypilot.ui.screens.SecurityScreen
import app.moneypilot.ui.screens.TransferEditorScreen
import app.moneypilot.ui.screens.TrashScreen
import app.moneypilot.ui.screens.TxEditorScreen
import app.moneypilot.ui.screens.WalletEditorScreen
import app.moneypilot.ui.screens.WalletsScreen
import app.moneypilot.ui.theme.MoneyPilotTheme
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// FragmentActivity (et non ComponentActivity) : obligatoire pour BiometricPrompt.
class MainActivity : FragmentActivity() {
    companion object {
        const val ACTION_EXPENSE = "app.moneypilot.action.EXPENSE"
        const val ACTION_INCOME = "app.moneypilot.action.INCOME"
        const val ACTION_SAVINGS = "app.moneypilot.action.SAVINGS"
        const val ACTION_ASK = "app.moneypilot.action.ASK"
        const val ACTION_ALERTS = "app.moneypilot.action.ALERTS"
        const val ACTION_BOUTIQUE = "app.moneypilot.action.BOUTIQUE"
        const val ACTION_PLAN = "app.moneypilot.action.PLAN"
        const val ACTION_FOYER = "app.moneypilot.action.FOYER"
        const val ACTION_PREVOIR = "app.moneypilot.action.PREVOIR"
        const val ACTION_OPERATIONS = "app.moneypilot.action.OPERATIONS"
        private val SHORTCUT_ACTIONS = setOf(ACTION_EXPENSE, ACTION_INCOME, ACTION_SAVINGS, ACTION_ASK, ACTION_ALERTS, ACTION_OPERATIONS, ACTION_BOUTIQUE, ACTION_PLAN, ACTION_FOYER, ACTION_PREVOIR)
    }


    private val app get() = application as MoneyPilotApp
    private var locked by mutableStateOf(true)
    private var authError by mutableStateOf<String?>(null)
    /** Évite une double invite quand l'écran de code Android met l'activité en pause. */
    private var authInProgress = false
    private val bankService by lazy { BankService(this) }
    /** Texte partagé depuis une autre app (SMS bancaire, note) : transformé en brouillon. */
    private var sharedText by mutableStateOf<String?>(null)
    /** Raccourci d'icône ou widget de saisie : page à ouvrir (une fois l'app déverrouillée). */
    private var shortcut by mutableStateOf<String?>(null)
    /** Incrémenté à chaque retour au premier plan : déclenche la synchro bancaire si elle est due. */
    private var resumeTick by mutableStateOf(0)
    /** Base chiffrée : null tant qu'elle s'ouvre (hors du fil d'affichage). */
    private var base by mutableStateOf<Result<Repository>?>(null)
    private val notifPermission = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) Diagnostics.activityStartNanos = System.nanoTime()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applySecureFlag(app.settings.secureScreen)
        locked = needsLock()
        readShare(intent)

        // Keystore, SQLCipher et migration éventuelle prennent du temps : l'écran s'affiche sans les attendre, et la
        // demande d'empreinte vient pendant l'ouverture. Déjà ouverte (rotation, retour), elle est reprise aussitôt.
        base = app.repositoryDejaOuvert()
        if (base == null) lifecycleScope.launch { base = withContext(Dispatchers.IO) { app.repository() } }
        setContent {
            MoneyPilotTheme {
                Surface(Modifier.fillMaxSize()) {
                    val ouverte = base
                    val echec = ouverte?.exceptionOrNull()
                    when {
                        echec != null -> KeyErrorScreen(echec.message ?: echec.javaClass.simpleName) { wipeAndRestart() }
                        locked -> LockScreen(authError) { authenticate() }
                        ouverte != null -> AppRoot(ouverte.getOrThrow())
                        // Sinon : le fond du thème, le temps d'ouvrir la base.
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readShare(intent)
    }

    private fun readShare(i: Intent?) {
        if (i?.action in SHORTCUT_ACTIONS) shortcut = i?.action
        if (i?.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true) {
            i.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { sharedText = it.take(500) }
        }
    }

    override fun onStart() {
        super.onStart()
        resumeTick++
        if (needsLock()) {
            locked = true
            authenticate()
        }
    }

    override fun onResume() {
        super.onResume()
        Diagnostics.markStartupDone()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !authInProgress) app.lastBackgroundAt = SystemClock.elapsedRealtime()
        // En quittant l'app, le widget reprend les derniers chiffres.
        if (!isChangingConfigurations) BalanceWidget.refresh(this)
    }

    private fun deviceSecure(): Boolean =
        BiometricManager.from(this).canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

    private fun needsLock(): Boolean {
        if (!app.settings.lockEnabled || !deviceSecure()) return false
        if (!app.unlocked) return true
        val elapsed = SystemClock.elapsedRealtime() - app.lastBackgroundAt
        return app.lastBackgroundAt != 0L && elapsed > app.settings.relockDelaySeconds * 1000L
    }

    private fun authenticate() {
        if (!locked || authInProgress) return
        authInProgress = true
        authError = null
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                authInProgress = false
                app.unlocked = true
                app.lastBackgroundAt = 0L
                locked = false
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                authInProgress = false
                authError = errString.toString()
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Déverrouiller MoneyPilot")
            .setSubtitle("Vos données financières sont protégées")
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
    }

    fun applySecureFlag(enabled: Boolean) {
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun wipeAndRestart() {
        app.wipeEverything()
        app.settings.lastBackupAt = 0L
        val intent = packageManager.getLaunchIntentForPackage(packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(intent)
        finishAffinity()
        exitProcess(0)
    }

    @Composable
    private fun AppRoot(repo: Repository) {
        val vm: MainViewModel = viewModel(factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(repo) as T
        })
        val tab by vm.tab.collectAsStateWithLifecycle()
        val stack by vm.stack.collectAsStateWithLifecycle()
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
        LaunchedEffect(Unit) {
            vm.savingsWalletId = { app.settings.savingsWalletId }
            vm.cycleMode.value = runCatching { PayCycle.Mode.valueOf(app.settings.payCycleMode) }.getOrDefault(PayCycle.Mode.AUTO)
            vm.cycleDay.value = app.settings.payCycleDay
            vm.investWalletId = { app.settings.investWalletId }
            vm.settings = app.settings
            vm.reglagesModifies()
            vm.appContext = app
            vm.cleanupSignature = { app.settings.cleanupSignature }
            vm.saveCleanupSignature = { app.settings.cleanupSignature = it }
            vm.onSynced = { p -> app.bankPending = p; BalanceWidget.refresh(app) }
            if (vm.pendingOps.value.isEmpty() && app.bankPending.isNotEmpty()) vm.pendingOps.value = app.bankPending
            vm.ai = app.ai
            vm.cleanup()
        }
        LaunchedEffect(Unit) {
            if (android.os.Build.VERSION.SDK_INT >= 33 && !app.settings.notificationsAsked) {
                app.settings.notificationsAsked = true
                notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        LaunchedEffect(resumeTick, locked) {
            // Le jour a pu changer depuis la dernière ouverture : ce qu'il reste se recalcule même sans nouvelle opération.
            vm.reglagesModifies()
            if (!locked && app.settings.autoBankSync) vm.autoSync(bankService)
            if (!locked) vm.refreshCoffre(minAgeMillis = 15 * 60_000L)
        }
        LaunchedEffect(shortcut) {
            when (shortcut) {
                ACTION_EXPENSE -> vm.push(Route.TxEditor(expense = true))
                ACTION_INCOME -> vm.push(Route.TxEditor(expense = false))
                ACTION_SAVINGS -> vm.push(Route.Savings)
                ACTION_ASK -> vm.selectTab(Tab.HOME)
                ACTION_ALERTS -> vm.push(Route.Alerts)
                ACTION_BOUTIQUE -> vm.push(Route.Boutique)
                ACTION_PLAN -> vm.push(Route.Plan)
                ACTION_FOYER -> vm.push(Route.Foyer)
                ACTION_PREVOIR -> vm.push(Route.Prevoir)
                ACTION_OPERATIONS -> vm.selectTab(Tab.OPERATIONS)
            }
            shortcut = null
        }
        LaunchedEffect(sharedText) {
            sharedText?.let { vm.selectTab(Tab.HOME); vm.submitQuickInput(it); sharedText = null }
        }

        BackHandler(enabled = stack.isNotEmpty()) { vm.pop() }
        BackHandler(enabled = stack.isEmpty() && tab != Tab.HOME) { vm.selectTab(Tab.HOME) }

        val top = stack.lastOrNull()
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (top == null) {
                    NavigationBar {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(
                                selected = tab == t,
                                onClick = { vm.selectTab(t) },
                                icon = {
                                    Icon(
                                        when (t) {
                                            Tab.HOME -> Icons.Filled.Home
                                            Tab.OPERATIONS -> Icons.AutoMirrored.Filled.List
                                            Tab.STATS -> MpIcons.BarChart
                                            Tab.BUDGETS -> Icons.Filled.ShoppingCart
                                            Tab.MORE -> Icons.Filled.Menu
                                        },
                                        contentDescription = null,
                                    )
                                },
                                label = { Text(t.label) },
                            )
                        }
                    }
                }
            },
        ) { pad ->
            // Marges système déjà appliquées ici : sans les « consommer », la barre de titre des sous-écrans les ajoutait une 2e fois.
            Surface(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
                when (top) {
                    null -> when (tab) {
                        Tab.HOME -> HomeScreen(vm, app.settings.lastBackupAt, bankService.isConfigured, app.settings) { vm.autoSync(bankService, force = true) }
                        Tab.OPERATIONS -> OperationsScreen(vm)
                        Tab.STATS -> StatsScreen(vm)
                        Tab.BUDGETS -> BudgetsScreen(vm)
                        Tab.MORE -> MoreScreen(vm)
                    }
                    is Route.TxEditor -> TxEditorScreen(vm, top)
                    is Route.TransferEditor -> TransferEditorScreen(vm, top)
                    is Route.WalletEditor -> WalletEditorScreen(vm, top)
                    is Route.RuleEditor -> RuleEditorScreen(vm, top)
                    Route.Wallets -> WalletsScreen(vm)
                    Route.Categories -> CategoriesScreen(vm)
                    Route.Trash -> TrashScreen(vm)
                    Route.Backup -> BackupScreen(vm, app.settings)
                    Route.Security -> SecurityScreen(vm, app.settings, deviceSecure(), ::applySecureFlag) { wipeAndRestart() }
                    Route.About -> AboutScreen(vm)
                    Route.Schedule -> ScheduleScreen(vm)
                    Route.Categorize -> CategorizeScreen(vm, bankService, app.settings)
                    Route.Coach -> CoachScreen(vm)
                    Route.Forecast -> ForecastScreen(vm)
                    Route.Report -> ReportScreen(vm)
                    Route.Cycle -> PayCycleScreen(vm, app.settings)
                    Route.Savings -> SavingsPlanScreen(vm)
                    Route.Boutique -> BoutiqueScreen(vm)
                    Route.Plan -> PlanScreen(vm)
                    Route.Foyer -> FoyerScreen(vm, app.settings)
                    Route.Prevoir -> PrevoirScreen(vm, app.settings)
                    is Route.PrevoirEditor -> PrevoirEditorScreen(vm, top)
                    Route.Alerts -> AlertsScreen(vm)
                    Route.Investments -> InvestmentsScreen(vm, app.settings)
                    Route.Subscriptions -> SubscriptionsScreen(vm)
                    Route.People -> PeopleScreen(vm)
                    Route.LiveOps -> LiveOpsScreen(vm)
                    Route.LocalAi -> LocalAiScreen(vm)
                    Route.Goals -> GoalsScreen(vm)
                    is Route.GoalEditor -> GoalEditorScreen(vm, top)
                    is Route.Recap -> RecapScreen(vm, top)
                    Route.Import -> ImportScreen(vm)
                    Route.ImportPreview -> ImportPreviewScreen(vm)
                    Route.Bank -> BankScreen(vm, bankService, app.settings)
                    is Route.BankWeb -> BankWebScreen(vm, top, bankService)
                }
            }
        }
    }
}

@Composable
private fun LockScreen(error: String?, onUnlock: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(16.dp))
        Text("MoneyPilot est verrouillé", style = MaterialTheme.typography.titleLarge)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onUnlock) { Text("Déverrouiller") }
    }
}

@Composable
private fun KeyErrorScreen(message: String, onWipe: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Base de données inaccessible", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        Text(message, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            "Rien n'a été effacé. Si vous possédez une sauvegarde .mpbk, vous pouvez réinitialiser l'application puis la restaurer.",
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(24.dp))
        if (!confirm) OutlinedButton(onClick = { confirm = true }) { Text("Réinitialiser l'application") }
        else Button(onClick = onWipe) { Text("Confirmer : tout effacer") }
    }
}
