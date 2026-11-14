package app.moneypilot.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.moneypilot.data.Repository
import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth

/** Écrans empilés au-dessus des onglets (formulaires, sous-pages). */
sealed interface Route {
    data class TxEditor(val txId: Long? = null, val expense: Boolean = true) : Route
    data class TransferEditor(val groupId: String? = null) : Route
    data class WalletEditor(val walletId: Long? = null) : Route
    data class RuleEditor(val ruleId: Long? = null) : Route
    data object Wallets : Route
    data object Categories : Route
    data object Trash : Route
    data object Backup : Route
    data object Security : Route
    data object About : Route
}

enum class Tab(val label: String) { HOME("Accueil"), OPERATIONS("Opérations"), BUDGETS("Budgets"), SCHEDULE("Échéances"), MORE("Plus") }

class MainViewModel(val repo: Repository) : ViewModel() {

    private fun <T> Repository.share(flow: kotlinx.coroutines.flow.Flow<List<T>>): StateFlow<List<T>> =
        flow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val wallets: StateFlow<List<WalletEntity>> = repo.share(repo.wallets)
    val categories: StateFlow<List<CategoryEntity>> = repo.share(repo.categories)
    val transactions: StateFlow<List<TransactionEntity>> = repo.share(repo.transactions)
    val deleted: StateFlow<List<TransactionEntity>> = repo.share(repo.deletedTransactions)
    val budgets: StateFlow<List<BudgetEntity>> = repo.share(repo.budgets)
    val rules: StateFlow<List<RecurringRuleEntity>> = repo.share(repo.rules)

    val month = MutableStateFlow(YearMonth.now())
    val tab = MutableStateFlow(Tab.HOME)
    val stack = MutableStateFlow<List<Route>>(emptyList())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    fun push(r: Route) { stack.value = stack.value + r }
    fun pop() { stack.value = stack.value.dropLast(1) }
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
}
