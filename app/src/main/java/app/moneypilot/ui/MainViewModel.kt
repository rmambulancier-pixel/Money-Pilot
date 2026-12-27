package app.moneypilot.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.moneypilot.data.Repository
import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.CategoryRuleEntity
import app.moneypilot.data.db.GoalEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.QuestionEngine
import app.moneypilot.domain.QuickEntryParser
import app.moneypilot.domain.WalletType
import app.moneypilot.domain.importing.ImportPlanner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/** Brouillon issu de la saisie rapide, de la voix ou d'un partage : toujours validé à l'écran. */
data class TxDraft(
    val expense: Boolean,
    val amountCents: Long?,
    val dateEpochDay: Long,
    val label: String,
    val categoryId: Long?,
    val walletId: Long?,
)

/** Écrans empilés au-dessus des onglets (formulaires, sous-pages). */
sealed interface Route {
    data class TxEditor(val txId: Long? = null, val expense: Boolean = true, val draft: TxDraft? = null) : Route
    data class TransferEditor(val groupId: String? = null) : Route
    data class WalletEditor(val walletId: Long? = null) : Route
    data class RuleEditor(val ruleId: Long? = null) : Route
    data class GoalEditor(val goalId: Long? = null) : Route
    data class Recap(val month: YearMonth) : Route
    data object Schedule : Route
    data object Categorize : Route
    data object Coach : Route
    data object Forecast : Route
    data object Report : Route
    data object Cycle : Route
    data object Savings : Route
    data object Boutique : Route
    data object Plan : Route
    data object Foyer : Route
    data object Prevoir : Route
    data class PrevoirEditor(val id: Long? = null, val modele: app.moneypilot.domain.APrevoir.Proposition? = null) : Route
    data object Alerts : Route
    data object Investments : Route
    data object Subscriptions : Route
    data object People : Route
    data object LiveOps : Route
    data object LocalAi : Route
    data object Goals : Route
    data object Wallets : Route
    data object Categories : Route
    data object Trash : Route
    data object Backup : Route
    data object Security : Route
    data object About : Route
    data object Import : Route
    data object ImportPreview : Route
    data object Bank : Route
    data class BankWeb(val url: String) : Route
}

enum class Tab(val label: String) { HOME("Accueil"), OPERATIONS("Opérations"), STATS("Stats"), BUDGETS("Budgets"), MORE("Plus") }

/** Import en cours (fichier ou banque), affiché dans l'écran d'aperçu avant validation. */
data class ImportSession(
    val title: String,
    val walletId: Long,
    val source: String,
    val plan: List<ImportPlanner.PlannedLine>,
    val bankLinkId: Long? = null,
    val bankBalanceCents: Long? = null,
    /** Empreinte du relevé de Coffre d'où viennent ces lignes : retenue une fois l'import validé. */
    val coffreSha: String? = null,
)

data class ChatEntry(val question: String, val answer: String, val understood: Boolean, val byAi: Boolean = false)

class MainViewModel(val repo: Repository) : ViewModel() {

    private fun <T> share(flow: Flow<List<T>>): StateFlow<List<T>> =
        flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val wallets: StateFlow<List<WalletEntity>> = share(repo.wallets)
    val categories: StateFlow<List<CategoryEntity>> = share(repo.categories)
    val transactions: StateFlow<List<TransactionEntity>> = share(repo.transactions)
    val deleted: StateFlow<List<TransactionEntity>> = share(repo.deletedTransactions)
    val budgets: StateFlow<List<BudgetEntity>> = share(repo.budgets)
    val rules: StateFlow<List<RecurringRuleEntity>> = share(repo.rules)
    val goals: StateFlow<List<GoalEntity>> = share(repo.goals)
    val coffrePayments: StateFlow<List<app.moneypilot.data.db.CoffrePaymentEntity>> = share(repo.coffrePayments)
    val categoryRules: StateFlow<List<CategoryRuleEntity>> = share(repo.categoryRules)
    val bankLinks: StateFlow<List<BankLinkEntity>> = share(repo.bankLinks)

    val month = MutableStateFlow(YearMonth.now())
    private var monthChosen = false
    fun setMonth(m: YearMonth) { monthChosen = true; month.value = m }

    /** Réglage du cycle (posé par l'activité depuis AppSettings). */
    val cycleMode = MutableStateFlow(app.moneypilot.domain.PayCycle.Mode.AUTO)
    val cycleDay = MutableStateFlow(1)
    val cycle: StateFlow<app.moneypilot.domain.PayCycle.Config> =
        combine(repo.transactions, repo.categories, cycleMode, cycleDay) { t, c, mode, day ->
            app.moneypilot.domain.PayCycle.config(mode, day, t, c)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, app.moneypilot.domain.PayCycle.Config())

    /** Cycle en cours (nommé par son mois). */
    fun currentMonth(): YearMonth = app.moneypilot.domain.PayCycle.monthOf(LocalDate.now(), cycle.value)

    init {
        viewModelScope.launch {
            cycle.collect { if (!monthChosen) month.value = app.moneypilot.domain.PayCycle.monthOf(LocalDate.now(), it) }
        }
    }
    val tab = MutableStateFlow(Tab.HOME)
    val stack = MutableStateFlow<List<Route>>(emptyList())
    val importSession = MutableStateFlow<ImportSession?>(null)
    val chat = MutableStateFlow<List<ChatEntry>>(emptyList())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    fun push(r: Route) { stack.value = stack.value + r }
    fun pop() { stack.value = stack.value.dropLast(1) }
    fun replaceTop(r: Route) { stack.value = stack.value.dropLast(1) + r }
    fun selectTab(t: Tab) { stack.value = emptyList(); tab.value = t }

    fun toast(msg: String) { _messages.tryEmit(msg) }

    /** Exécute une écriture et affiche un message ; les erreurs ne font jamais planter l'app. */
    fun run(success: String? = null, then: () -> Unit = {}, block: suspend Repository.() -> Unit) {
        viewModelScope.launch {
            try {
                repo.block()
                success?.let { toast(it) }
                then()
            } catch (e: Exception) {
                toast("Erreur : ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Point d'entrée unique de la barre « Saisir ou demander » (clavier, voix, partage) :
     * une question reçoit une réponse calculée, une saisie ouvre un brouillon à valider.
     */
    fun submitQuickInput(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (QuestionEngine.isQuestion(t)) {
            val a = QuestionEngine(wallets.value, categories.value, transactions.value, budgets.value, rules.value, LocalDate.now(),
                app.moneypilot.domain.PayCycle.range(currentMonth(), cycle.value, LocalDate.now()), cycle.value, tableau.value).answer(t)
            chat.value = (listOf(ChatEntry(t, a.text, a.understood)) + chat.value).take(5)
            if (!a.understood) askAi(t)
            return
        }
        viewModelScope.launch {
            val d = QuickEntryParser.parse(t, LocalDate.now())
            val cat = if (d.label.isNotBlank()) repo.categorizer().guess(d.label, d.expense) else null
            val ws = wallets.value.filter { !it.archived }
            val wallet = if (d.cashWallet) ws.firstOrNull { it.type == WalletType.ESPECES } else null
            push(Route.TxEditor(expense = d.expense, draft = TxDraft(d.expense, d.amountCents, d.date.toEpochDay(), d.label, cat, wallet?.id)))
        }
    }

    fun clearChat() { chat.value = emptyList() }

    /** Question que les règles de l'app ne comprennent pas : l'IA du téléphone répond à partir des totaux calculés. */
    private fun askAi(q: String) {
        val model = ai ?: return
        viewModelScope.launch {
            if (model.refresh() != app.moneypilot.data.ai.LocalAi.State.AVAILABLE) return@launch
            replaceAnswer(q, "L'IA du téléphone réfléchit…", true)
            val ctx = app.moneypilot.domain.AiPrompts.context(wallets.value, categories.value, transactions.value, rules.value, LocalDate.now(),
                tableau.value?.situation, settings?.foyer ?: app.moneypilot.domain.Foyer(), tableau.value)
            val text = try { model.ask(app.moneypilot.domain.AiPrompts.question(ctx, q)) } catch (e: Throwable) { "L'IA du téléphone n'a pas pu répondre (${e.message ?: "erreur"})." }
            replaceAnswer(q, text.ifBlank { "Pas de réponse de l'IA du téléphone." }, true)
        }
    }

    private fun replaceAnswer(q: String, text: String, byAi: Boolean) {
        chat.value = chat.value.map { if (it.question == q) it.copy(answer = text, understood = true, byAi = byAi) else it }
    }

    // ---------- IA du téléphone : suggestions de catégories ----------
    val aiSuggestions = MutableStateFlow<Map<String, String?>>(emptyMap())
    val aiRunning = MutableStateFlow(false)

    fun aiCategorize(groups: List<Pair<String, String>>, categoryNames: List<String>) {
        val model = ai ?: return
        if (aiRunning.value) return
        viewModelScope.launch {
            aiRunning.value = true
            try {
                if (model.refresh() != app.moneypilot.data.ai.LocalAi.State.AVAILABLE) { toast("IA du téléphone indisponible : voir Plus → IA du téléphone"); return@launch }
                for ((key, label) in groups) {
                    if (aiSuggestions.value.containsKey(key)) continue
                    val ans = try { model.ask(app.moneypilot.domain.AiPrompts.categorize(label, categoryNames), maxTokens = 12, temperature = 0f) }
                        catch (e: Throwable) { toast("IA : ${e.message ?: "erreur"}"); break }
                    aiSuggestions.value = aiSuggestions.value + (key to app.moneypilot.domain.AiPrompts.matchCategory(ans, categoryNames))
                }
            } finally { aiRunning.value = false }
        }
    }

    // ---------- Paiements en direct ----------
    val liveOps: StateFlow<List<app.moneypilot.data.db.LiveOpEntity>> = share(repo.liveOps)

    // ---------- Synchronisation bancaire automatique ----------

    /** Imports bancaires contenant des doublons probables, en attente de vérification. */
    val pendingReviews = MutableStateFlow<List<ImportSession>>(emptyList())
    /** Paiements en attente chez la banque (pas encore comptabilisés), par portefeuille. */
    val pendingOps = MutableStateFlow<Map<Long, List<app.moneypilot.domain.importing.ImportedLine>>>(emptyMap())

    /**
     * Prévision du solde, calculée une seule fois pour tous les écrans. Pendant une synchro ou un rangement, la base change
     * plusieurs fois de suite : on attend qu'elle se stabilise (0,6 s) et on abandonne un calcul devenu périmé.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val forecasts: StateFlow<List<app.moneypilot.domain.Projection.WalletForecast>> =
        combine(repo.wallets, repo.transactions, repo.rules, pendingOps, combine(repo.liveOps, repo.bankLinks) { l, k -> l to k }) { w, t, r, p, (l, k) -> ForecastInput(w, t, r, p, l, k) }
            .debounce(600)
            .mapLatest { i -> withContext(Dispatchers.Default) { app.moneypilot.ui.screens.computeForecasts(i.w, i.t, i.r, i.p, i.l, i.k) } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(60_000), emptyList())

    // ---------- Combien reste-t-il ----------

    private val reglages = MutableStateFlow(0)
    /** À appeler après avoir changé un réglage qui compte dans le calcul (prélèvement écarté, plan du mois). */
    fun reglagesModifies() { reglages.value++ }

    private class Donnees(
        val w: List<WalletEntity>, val t: List<TransactionEntity>, val r: List<RecurringRuleEntity>, val c: List<CategoryEntity>,
        val cycle: app.moneypilot.domain.PayCycle.Mode, val jour: Int,
        val attente: Map<Long, List<app.moneypilot.domain.importing.ImportedLine>>, val direct: List<app.moneypilot.data.db.LiveOpEntity>,
        val prevues: List<app.moneypilot.data.db.PlannedExpenseEntity>, val coffre: List<app.moneypilot.data.db.CoffrePaymentEntity>,
        val liens: List<app.moneypilot.data.db.BankLinkEntity>,
    )

    private val donnees: Flow<Donnees> = combine(
        combine(repo.wallets, repo.transactions, repo.rules, repo.categories) { w, t, r, c -> arrayOf(w, t, r, c) },
        combine(cycleMode, cycleDay, reglages) { m, d, _ -> m to d }, pendingOps, repo.liveOps,
        combine(repo.planned, repo.coffrePayments, repo.bankLinks) { p, c, l -> Triple(p, c, l) },
    ) { base, (mode, jour), attente, direct, (prevues, coffre, liens) ->
        @Suppress("UNCHECKED_CAST")
        Donnees(base[0] as List<WalletEntity>, base[1] as List<TransactionEntity>, base[2] as List<RecurringRuleEntity>, base[3] as List<CategoryEntity>, mode, jour, attente, direct, prevues, coffre, liens)
    }

    private fun calculer(d: Donnees, epargne: Long?): app.moneypilot.domain.Tableau.Resultat {
        val today = LocalDate.now()
        val attente = d.attente.values.flatten()
        val direct = app.moneypilot.domain.LiveOps.enCours(d.direct, d.t, d.attente, d.liens, today)
        val plan = app.moneypilot.domain.PlanDuMois.decode(settings?.planDuMois.orEmpty())
        return app.moneypilot.domain.Tableau.calculer(d.w, d.t, d.r, d.c, app.moneypilot.domain.PayCycle.config(d.cycle, d.jour, d.t, d.c), today,
            direct.sumOf { it.amountCents }, attente.sumOf { it.amountCents }, settings?.echeancierExclus.orEmpty(),
            epargne ?: app.moneypilot.domain.Tableau.epargneRestante(plan, d.w, d.t, today), d.prevues, d.coffre, settings?.prevoirEpargne ?: true,
            app.moneypilot.domain.LiveOps.horsSolde(direct, d.liens).sumOf { it.amountCents })
    }

    /** Ce qu'il reste, calculé une seule fois pour l'accueil, le budget du foyer, le plan et les questions. Null tant que rien n'est lu. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val tableau: StateFlow<app.moneypilot.domain.Tableau.Resultat?> = donnees
        .mapLatest { d -> sansPlanter { calculer(d, null) }.takeIf { d.w.isNotEmpty() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(60_000), null)

    /** Le même calcul avec une épargne au choix (plan du mois, avant validation). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun tableauAvec(epargneCents: Long): Flow<app.moneypilot.domain.Tableau.Resultat?> =
        donnees.mapLatest { d -> sansPlanter { calculer(d, epargneCents) }.takeIf { d.w.isNotEmpty() } }

    /** Hors du fil d'affichage. Une donnée imprévue laisse l'écran sans chiffre et une trace au diagnostic, jamais un arrêt de l'app. */
    private suspend fun <T> sansPlanter(calcul: () -> T): T? = withContext(Dispatchers.Default) {
        runCatching(calcul).onFailure { app.moneypilot.diag.Diagnostics.error("budget du foyer", it.javaClass.simpleName) }.getOrNull()
    }

    private class ForecastInput(
        val w: List<WalletEntity>, val t: List<TransactionEntity>, val r: List<RecurringRuleEntity>,
        val p: Map<Long, List<app.moneypilot.domain.importing.ImportedLine>>, val l: List<app.moneypilot.data.db.LiveOpEntity>,
        val k: List<app.moneypilot.data.db.BankLinkEntity>,
    )
    val syncing = MutableStateFlow(false)

    /**
     * À l'ouverture : pour chaque compte relié et valide, synchronisé il y a plus de 6 h,
     * les NOUVELLES opérations sont enregistrées (comme Bankin) ; les doublons probables
     * attendent une vérification ; les virements entre vos comptes sont reconnus.
     * Respecte la limite de ~4 lectures par jour imposée par beaucoup de banques.
     */
    /** Portefeuille d'épargne configuré (0 = aucun), fourni par l'activité. */
    var savingsWalletId: () -> Long = { 0L }
    var investWalletId: () -> Long = { 0L }
    /** Réglages, fournis par l'activité (soldes saisis, échange avec Étal). */
    var settings: app.moneypilot.AppSettings? = null
    /** Contexte de l'application, pour lire Étal (Vinted Assistant) quand l'échange est activé. */
    var appContext: android.content.Context? = null
    /** Dernière activité lue dans Étal (ventes, commandes fournisseurs), null si pas d'échange. */
    val etal = MutableStateFlow<app.moneypilot.domain.Echange.Activite?>(null)
    /** Prévient l'activité après une synchro (paiements en attente), pour le widget. */
    var onSynced: (Map<Long, List<app.moneypilot.domain.importing.ImportedLine>>) -> Unit = {}
    /** IA du téléphone, fournie par l'activité. */
    var ai: app.moneypilot.data.ai.LocalAi? = null

    fun autoSync(bank: app.moneypilot.data.bank.BankService, force: Boolean = false) {
        if (!bank.isConfigured || syncing.value) return
        viewModelScope.launch {
            syncing.value = true
            try {
                val t0 = System.nanoTime()
                val r = app.moneypilot.data.bank.SyncEngine(repo, bank).run(savingsWalletId(), force, investWalletId = investWalletId())
                app.moneypilot.diag.Diagnostics.record("synchro bancaire", (System.nanoTime() - t0) / 1_000_000)
                r.errors.forEach { toast(it); app.moneypilot.diag.Diagnostics.error("synchro bancaire", it.replace(Regex("\\d{5,}"), "#")) }
                r.pending?.let { pendingOps.value = pendingOps.value + it }
                onSynced(pendingOps.value)
                pendingReviews.value = r.reviews.map { ImportSession(it.title, it.walletId, "BANK", it.plan, it.linkId, it.bankBalanceCents) }
                if (r.duplicates > 0) toast("${r.duplicates} doublon(s) d'import mis à la corbeille")
                // Nouvelles opérations : rangement (soldes impossibles, achats pour la revente) sans attendre le prochain démarrage.
                if (r.added > 0 || r.transfers > 0) cleanup()
                if (r.added > 0 || r.transfers > 0) {
                    toast(listOfNotNull(
                        if (r.added > 0) "${r.added} nouvelle(s) opération(s) bancaire(s)" else null,
                        if (r.transfers > 0) "${r.transfers} virement(s) entre vos comptes reconnu(s)" else null,
                    ).joinToString(", "))
                } else if (force) toast("Comptes à jour")
            } finally {
                syncing.value = false
            }
        }
    }

    /** Nettoyage manuel ou au démarrage : doublons d'import puis mouvements d'épargne. */
    /** Empreinte des données au dernier rangement (fournie par l'activité) : inchangée → rien à refaire. */
    var cleanupSignature: () -> String = { "" }
    var saveCleanupSignature: (String) -> Unit = {}

    fun cleanup(showNothing: Boolean = false) {
        viewModelScope.launch(Dispatchers.Default) {
            val t0 = System.nanoTime()
            if (!showNothing && repo.dataSignature() == cleanupSignature()) {
                app.moneypilot.diag.Diagnostics.record("rangement au démarrage (rien de neuf, sauté)", (System.nanoTime() - t0) / 1_000_000)
                return@launch
            }
            repo.ensureDefaultCategories()
            repo.trashZeroAmount()
            repo.fixCategoryKinds()
            repo.recategorizeUncategorized()
            repo.reparseLiveOps()
            val d = repo.trashImportDuplicates()
            val sw = savingsWalletId()
            val s = if (sw > 0 && wallets.value.any { it.id == sw }) repo.convertSavingsMoves(sw) else 0
            val iw = investWalletId()
            if (iw > 0 && wallets.value.any { it.id == iw }) repo.convertInvestMoves(iw)
            val t = repo.autoDetectTransfers()
            repo.repairSwappedTransfers()
            repo.linkRulesToTransactions()
            repo.prettifyRuleLabels()
            repo.classifyEmployerPayments()
            repo.fixImpossibleNegatives(settings?.walletAnchors ?: emptyMap())
            syncEtal()
            syncMesHeures()
            app.moneypilot.diag.Diagnostics.record("rangement au démarrage (doublons, virements, catégories)", (System.nanoTime() - t0) / 1_000_000)
            saveCleanupSignature(repo.dataSignature())
            when {
                d > 0 || s > 0 || t > 0 -> toast(listOfNotNull(
                    if (t > 0) "$t virement(s) entre tes comptes reconnu(s)" else null,
                    if (d > 0) "$d doublon(s) mis à la corbeille" else null,
                    if (s > 0) "$s mouvement(s) d'épargne convertis en virements" else null,
                ).joinToString(", "))
                showNothing -> toast("Aucun doublon trouvé")
            }
        }
    }

    /**
     * Échange avec Étal (Vinted Assistant), s'il est activé : lit ses ventes et ses achats fournisseurs, puis classe
     * les paiements bancaires correspondants en « Achats pour la revente » (ils sortent des budgets du foyer).
     */
    suspend fun syncEtal() {
        val ctx = appContext ?: return
        if (settings?.echangeEtal != true) { etal.value = null; return }
        val a = app.moneypilot.exchange.EtalClient.read(ctx) ?: return
        etal.value = a
        (ctx.applicationContext as? app.moneypilot.MoneyPilotApp)?.marginCheck(a)
        val s = settings ?: return
        val before = s.etalDone
        val seen = repo.applyEtalPurchases(a, before)
        val fresh = seen.filter { it !in before }
        if (fresh.isNotEmpty()) s.etalDone = before + fresh
    }

    /** « Pas pour la boutique » : sortie de la catégorie, mémorisée, puis ouverte pour être reclassée. */
    fun leaveBoutique(id: Long) {
        settings?.let { it.etalDone = it.etalDone + id }
        run("Sorti de la boutique") { leaveBoutique(id) }
        push(Route.TxEditor(txId = id))
    }

    fun refreshEtal() { viewModelScope.launch(Dispatchers.IO) { syncEtal() } }

    /** Net attendu lu dans MesHeures (null : lien coupé, MesHeures absent ou pas encore en 40.2). */
    val mesHeures = MutableStateFlow<app.moneypilot.domain.SalaireAttendu.Document?>(null)

    fun syncMesHeures() {
        val ctx = appContext ?: return
        mesHeures.value = app.moneypilot.exchange.MesHeuresClient.read(ctx)
    }

    fun refreshMesHeures() { viewModelScope.launch(Dispatchers.IO) { syncMesHeures() } }

    // ---------- Coffre ----------

    /** Où en est le lien avec Coffre (null : pas encore demandé, ou coupé dans MoneyPilot). */
    val coffre = MutableStateFlow<app.moneypilot.exchange.CoffreClient.Etat?>(null)
    val coffreLecture = MutableStateFlow(false)
    private val coffreVerrou = kotlinx.coroutines.sync.Mutex()
    private var coffreDemande = 0L

    /** Hors du fil d'affichage : Coffre fermé met plusieurs secondes à répondre. Une seule lecture à la fois. */
    suspend fun syncCoffre() {
        val mp = appContext?.applicationContext as? app.moneypilot.MoneyPilotApp ?: return
        if (!coffreVerrou.tryLock()) return
        coffreLecture.value = true
        try {
            coffreDemande = System.currentTimeMillis()
            coffre.value = withContext(Dispatchers.IO) { runCatching { app.moneypilot.exchange.CoffreClient.synchroniser(mp, repo) }.getOrNull() }
        } finally { coffreLecture.value = false; coffreVerrou.unlock() }
    }

    /** Relit Coffre si la dernière demande date de plus de [minAgeMillis] : l'application y est démarrée à chaque fois. */
    fun refreshCoffre(minAgeMillis: Long = 0) {
        if (System.currentTimeMillis() - coffreDemande >= minAgeMillis) viewModelScope.launch { syncCoffre() }
    }

    /**
     * Ouvre les aperçus d'import, un compte après l'autre. Un relevé de Coffre ([sha]) dont tout est déjà dans MoneyPilot n'a rien
     * à montrer : il est rangé avec les relevés traités.
     */
    fun ouvrirApercus(sessions: List<ImportSession>, sha: String?) {
        val utiles = if (sha == null) sessions else sessions.filter { s -> s.plan.any { it.status != app.moneypilot.domain.importing.ImportPlanner.Status.ALREADY_IMPORTED } }
        if (utiles.isEmpty()) {
            if (sha != null && sessions.isNotEmpty()) { releveTraite(sha); toast("Toutes les opérations de ce relevé sont déjà dans MoneyPilot") }
            return
        }
        pendingReviews.value = pendingReviews.value + utiles.drop(1)
        importSession.value = utiles.first()
        push(Route.ImportPreview)
    }

    /** Relevé de Coffre repris, déjà connu ou écarté : il n'est plus proposé. */
    fun releveTraite(sha256: String) { settings?.let { it.coffreReleves = it.coffreReleves + sha256 } }

    fun merge(keep: WalletEntity, remove: WalletEntity) = run {
        val p = mergeWallets(keep.id, remove.id)
        bankLinksNow().filter { it.walletId == keep.id }.forEach { l -> l.lastBankBalanceCents?.let { alignWalletOnBank(keep.id, it) } }
        toast("« ${remove.name} » fusionné dans « ${keep.name} » : ${p.dropIds.size} doublon(s) supprimé(s), ${p.moveIds.size} opération(s) déplacée(s)")
    }

    /** Après validation d'un aperçu : enchaîne sur le compte suivant d'un relevé multi-comptes, sinon ferme. */
    fun nextReviewOrPop() {
        val next = pendingReviews.value.firstOrNull { it.source != "BANK" }
        if (next != null) {
            pendingReviews.value = pendingReviews.value - next
            importSession.value = next
        } else {
            importSession.value = null
            pop()
        }
    }

    /** Redemande l'historique à la banque et classe les opérations sans catégorie grâce aux codes d'activité. */
    fun rereadMerchantCodes(bank: app.moneypilot.data.bank.BankService) {
        if (!bank.isConfigured || syncing.value) { if (!bank.isConfigured) toast("Aucune banque reliée"); return }
        viewModelScope.launch {
            syncing.value = true
            var coded = 0; var done = 0
            try {
                for (l in repo.bankLinksNow().filter { it.validUntilMillis > System.currentTimeMillis() }) {
                    try {
                        val hist = bank.fetchHistory(l); repo.markCardRefunds(l.walletId, hist)
                        val (c, n) = repo.applyMccCodes(l.walletId, hist); coded += c; done += n
                    } catch (e: Exception) { toast("${l.bankName} : ${e.message ?: "lecture impossible"}") }
                }
                toast(if (coded == 0) "Ta banque ne transmet pas de code d'activité : rien à reclasser par ce moyen."
                    else "$done opération(s) reclassée(s) ($coded lignes portaient un code d'activité)")
            } finally { syncing.value = false }
        }
    }

    val lookupResults = MutableStateFlow<Map<String, app.moneypilot.data.bank.MerchantLookup.Suggestion?>>(emptyMap())
    val lookupRunning = MutableStateFlow(false)

    /** Recherche Internet : un marchand par seconde (règle d'usage du service), nom du marchand seul. */
    fun lookupMerchants(keys: List<String>, city: String) {
        if (lookupRunning.value) return
        viewModelScope.launch {
            lookupRunning.value = true
            val client = app.moneypilot.data.bank.MerchantLookup()
            try {
                for (k in keys) {
                    if (lookupResults.value.containsKey(k)) continue
                    val r = try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { client.lookup(k, city) }
                    } catch (e: Exception) { toast(e.message ?: "Recherche impossible"); break }
                    lookupResults.value = lookupResults.value + (k to r)
                    kotlinx.coroutines.delay(1100)
                }
            } finally { lookupRunning.value = false }
        }
    }

    fun openReview(session: ImportSession) {
        pendingReviews.value = pendingReviews.value - session
        importSession.value = session
        push(Route.ImportPreview)
    }
}
