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
)

data class ChatEntry(val question: String, val answer: String, val understood: Boolean)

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
    val categoryRules: StateFlow<List<CategoryRuleEntity>> = share(repo.categoryRules)
    val bankLinks: StateFlow<List<BankLinkEntity>> = share(repo.bankLinks)

    val month = MutableStateFlow(YearMonth.now())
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
            val a = QuestionEngine(wallets.value, categories.value, transactions.value, budgets.value, rules.value, LocalDate.now()).answer(t)
            chat.value = (listOf(ChatEntry(t, a.text, a.understood)) + chat.value).take(5)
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

    // ---------- Synchronisation bancaire automatique ----------

    /** Imports bancaires contenant des doublons probables, en attente de vérification. */
    val pendingReviews = MutableStateFlow<List<ImportSession>>(emptyList())
    val syncing = MutableStateFlow(false)

    /**
     * À l'ouverture : pour chaque compte relié et valide, synchronisé il y a plus de 6 h,
     * les NOUVELLES opérations sont enregistrées (comme Bankin) ; les doublons probables
     * attendent une vérification ; les virements entre vos comptes sont reconnus.
     * Respecte la limite de ~4 lectures par jour imposée par beaucoup de banques.
     */
    /** Portefeuille d'épargne configuré (0 = aucun), fourni par l'activité. */
    var savingsWalletId: () -> Long = { 0L }

    fun autoSync(bank: app.moneypilot.data.bank.BankService, force: Boolean = false) {
        if (!bank.isConfigured || syncing.value) return
        viewModelScope.launch {
            syncing.value = true
            var added = 0
            val reviews = mutableListOf<ImportSession>()
            val now = System.currentTimeMillis()
            try {
                for (l in repo.bankLinksNow()) {
                    if (l.validUntilMillis < now) continue
                    if (!force && l.lastSyncMillis != null && now - l.lastSyncMillis < 6 * 3_600_000L) continue
                    try {
                        val f = bank.fetch(l)
                        val plan = repo.planImport(l.walletId, f.lines, "BANK")
                        val fresh = plan.filter { it.status == ImportPlanner.Status.NEW }.map { it.line.externalId }.toSet()
                        // On n'importe que les nouveautés ; les doublons probables NE sont PAS rapprochés ici.
                        val auto = plan.filter { it.status != ImportPlanner.Status.POSSIBLE_DUPLICATE }
                        added += repo.applyImport(l.walletId, auto, fresh, "BANK").inserted
                        repo.applyMccCodes(l.walletId, f.lines)
                        repo.saveBankLink(l.copy(lastSyncMillis = now, lastBankBalanceCents = f.bankBalanceCents ?: l.lastBankBalanceCents))
                        val dups = plan.filter { it.status == ImportPlanner.Status.POSSIBLE_DUPLICATE }
                        if (dups.isNotEmpty()) reviews += ImportSession("À vérifier : ${l.bankName}", l.walletId, "BANK", dups, l.id, f.bankBalanceCents)
                    } catch (e: Exception) {
                        toast("${l.bankName} : ${e.message ?: "synchronisation impossible"}")
                    }
                }
                repo.trashZeroAmount()
                val dups = repo.trashImportDuplicates()
                if (dups > 0) toast("$dups doublon(s) d'import mis à la corbeille")
                val sw = savingsWalletId()
                val savings = if (sw > 0 && wallets.value.any { it.id == sw }) repo.convertSavingsMoves(sw) else 0
                val transfers = repo.autoDetectTransfers() + savings
                // Solde affiché = solde de la banque (l'historique ne remonte pas à l'ouverture du compte).
                repo.bankLinksNow().forEach { l -> l.lastBankBalanceCents?.let { repo.alignWalletOnBank(l.walletId, it) } }
                pendingReviews.value = reviews
                if (added > 0 || transfers > 0) {
                    toast(buildString {
                        if (added > 0) append("$added nouvelle(s) opération(s) bancaire(s)")
                        if (transfers > 0) { if (isNotEmpty()) append(", "); append("$transfers virement(s) entre vos comptes reconnu(s)") }
                    })
                } else if (force) toast("Comptes à jour")
            } finally {
                syncing.value = false
            }
        }
    }

    /** Nettoyage manuel ou au démarrage : doublons d'import puis mouvements d'épargne. */
    fun cleanup(showNothing: Boolean = false) {
        viewModelScope.launch {
            repo.ensureDefaultCategories()
            repo.trashZeroAmount()
            repo.recategorizeUncategorized()
            val d = repo.trashImportDuplicates()
            val sw = savingsWalletId()
            val s = if (sw > 0 && wallets.value.any { it.id == sw }) repo.convertSavingsMoves(sw) else 0
            val t = repo.autoDetectTransfers()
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
                        val (c, n) = repo.applyMccCodes(l.walletId, bank.fetchHistory(l)); coded += c; done += n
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
