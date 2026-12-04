package app.moneypilot.ui.screens

import app.moneypilot.ui.components.frShort
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.Money
import app.moneypilot.domain.TxKind
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.components.AmountField
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.ConfirmDialog
import app.moneypilot.ui.components.DateField
import app.moneypilot.ui.components.Dropdown
import app.moneypilot.ui.components.MonthSelector
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.fr
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun OperationsScreen(vm: MainViewModel) {
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val month by vm.month.collectAsStateWithLifecycle()
    val period = app.moneypilot.ui.components.rememberPeriod(vm, month)
    var walletFilter by rememberSaveable { mutableStateOf<Long?>(null) }

    val catName = remember(cats) { cats.associate { it.id to it.name } }
    val walletName = remember(wallets) { wallets.associate { it.id to it.name } }
    var query by rememberSaveable { mutableStateOf("") }
    val searching = query.trim().length >= 2
    val list = remember(txs, period, walletFilter, query, catName) {
        if (searching) {
            // Recherche sur tous les mois : libellé, note, catégorie ou montant (« 21,99 »).
            val q = app.moneypilot.domain.Text.fold(query)
            val amount = Money.parseEurosToCents(query.trim())
            txs.filter { t ->
                (walletFilter == null || t.walletId == walletFilter) && (
                    app.moneypilot.domain.Text.fold(t.label + " " + t.note + " " + (t.categoryId?.let { catName[it] } ?: "")).contains(q) ||
                        (amount != null && kotlin.math.abs(t.amountCents) == amount))
            }.take(300)
        } else txs.filter {
            val d = LocalDate.ofEpochDay(it.dateEpochDay)
            d in period && (walletFilter == null || it.walletId == walletFilter)
        }
    }
    // En vue « tous portefeuilles », un virement est affiché une seule fois (jambe débit).
    val shown = remember(list, walletFilter) {
        if (walletFilter != null) list else list.filter { it.kind != TxKind.TRANSFER || it.amountCents < 0 }
    }
    val summary = remember(list, searching) {
        if (searching) app.moneypilot.domain.StatsEngine.totals(list, app.moneypilot.domain.DateRange(LocalDate.MIN, LocalDate.MAX)).let { FinanceEngine.MonthSummary(it.incomeCents, it.expenseCents) }
        else FinanceEngine.monthSummary(list, period)
    }
    val byDay = remember(shown) { shown.groupBy { it.dateEpochDay } }
    // Les petits virements automatiques (arrondis, épargne programmée) peuvent être dix par jour : regroupés en une ligne.
    val legs = remember(txs) { txs.filter { it.kind == TxKind.TRANSFER && it.transferGroupId != null }.groupBy { it.transferGroupId!! } }
    val walletType = remember(wallets) { wallets.associate { it.id to it.type } }
    val blocksByDay = remember(byDay, legs, walletType) { byDay.mapValues { (day, rows) -> dayBlocks(day, rows, legs, walletType) } }
    var openGroups by remember { mutableStateOf(setOf<String>()) }
    // Sélection multiple : appui long sur une opération.
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var pickCategory by remember { mutableStateOf(false) }
    var confirmTrash by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    val txRow: @Composable (TransactionEntity) -> Unit = { t ->
        TxRow(t, catName, walletName, singleWallet = walletFilter != null, txs = txs, selected = t.id in selected,
            onLongClick = { selected = if (t.id in selected) selected - t.id else selected + t.id }) {
            when {
                selected.isNotEmpty() -> selected = if (t.id in selected) selected - t.id else selected + t.id
                t.kind == TxKind.TRANSFER -> vm.push(Route.TransferEditor(t.transferGroupId))
                else -> vm.push(Route.TxEditor(txId = t.id))
            }
        }
    }

    Scaffold(
        topBar = {
            if (selected.isNotEmpty()) app.moneypilot.ui.components.MpCard(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), container = MaterialTheme.colorScheme.primaryContainer, padding = 8.dp,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Filled.Close, "Annuler la sélection") }
                    Text("${selected.size} sélectionnée${if (selected.size > 1) "s" else ""}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    androidx.compose.material3.TextButton(onClick = { selected = shown.filter { it.kind != TxKind.TRANSFER }.map { it.id }.toSet() }) { Text("Tout") }
                    androidx.compose.material3.TextButton(onClick = { pickCategory = true }) { Text("Catégorie") }
                    IconButton(onClick = { confirmTrash = true }) { Icon(Icons.Filled.Delete, "Mettre à la corbeille") }
                }
            }
        },
        floatingActionButton = {
            if (selected.isEmpty()) FloatingActionButton(onClick = { vm.push(Route.TxEditor(expense = true)) }) {
                Icon(Icons.Filled.Add, contentDescription = "Nouvelle opération")
            }
        },
    ) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                OutlinedTextField(query, { query = it }, placeholder = { Text("Rechercher : marchand, catégorie, montant…") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            }
            if (!searching) item { MonthSelector(month, period, vm.currentMonth()) { vm.setMonth(it) } }
            else item { Text("${list.size} résultat(s) sur tout l'historique", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall) }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = walletFilter == null, onClick = { walletFilter = null }, label = { Text("Tous") })
                    wallets.filter { !it.archived }.forEach { w ->
                        FilterChip(selected = walletFilter == w.id, onClick = { walletFilter = w.id }, label = { Text(w.name) })
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SumChip("Entrées", summary.incomeCents, incomeColor(), Modifier.weight(1f))
                    SumChip("Sorties", summary.expenseCents, expenseColor(), Modifier.weight(1f))
                }
            }
            if (shown.isEmpty()) {
                item { Text(if (searching) "Aucun résultat." else "Aucune opération ce mois-ci.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            byDay.forEach { (day, rows) ->
                item(key = "d$day") { DayHeader(LocalDate.ofEpochDay(day), rows.filter { it.kind == TxKind.EXPENSE }.sumOf { it.amountCents }) }
                blocksByDay[day].orEmpty().forEach { b ->
                    when (b) {
                        is DayBlock.One -> item(key = b.t.id) { txRow(b.t) }
                        is DayBlock.Micro -> {
                            val open = b.key in openGroups
                            item(key = b.key) {
                                MicroRow(b, walletName, open) { openGroups = if (open) openGroups - b.key else openGroups + b.key }
                            }
                            if (open) b.list.forEach { t -> item(key = t.id) { txRow(t) } }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
    if (pickCategory) {
        val chosen = txs.filter { it.id in selected }
        val hasExpense = chosen.any { it.kind == TxKind.EXPENSE }
        val hasIncome = chosen.any { it.kind == TxKind.INCOME }
        val options = cats.filter { !it.archived && ((hasExpense && it.kind == CategoryKind.EXPENSE) || (hasIncome && it.kind == CategoryKind.INCOME)) }
            .sortedWith(compareBy({ it.kind }, { it.name }))
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pickCategory = false },
            title = { Text("Catégorie pour ${selected.size} opération${if (selected.size > 1) "s" else ""}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (hasExpense && hasIncome) Text("Une catégorie de dépense ne s'applique qu'aux dépenses, et inversement.", style = MaterialTheme.typography.bodySmall)
                    options.forEach { c ->
                        ListItem(headlineContent = { Text(c.name) },
                            supportingContent = { Text(if (c.kind == CategoryKind.EXPENSE) "Dépense" else "Revenu") },
                            modifier = Modifier.clickable {
                                pickCategory = false
                                val ids = selected.toList()
                                vm.run(then = { selected = emptySet() }) { val n = setCategoryMany(ids, c.id); vm.toast("$n opération(s) classée(s) en « ${c.name} »") }
                            })
                    }
                }
            },
            confirmButton = {},
            dismissButton = { androidx.compose.material3.TextButton(onClick = { pickCategory = false }) { Text("Annuler") } },
        )
    }
    if (confirmTrash) {
        ConfirmDialog(
            title = "Mettre ${selected.size} opération${if (selected.size > 1) "s" else ""} à la corbeille ?",
            text = "Elles pourront être restaurées depuis la corbeille. Un virement part avec ses deux lignes.",
            confirmLabel = "Mettre à la corbeille",
            onConfirm = { confirmTrash = false; val ids = selected.toList(); vm.run(then = { selected = emptySet() }) { val n = trashMany(ids); vm.toast("$n opération(s) à la corbeille") } },
            onDismiss = { confirmTrash = false },
        )
    }
}

/** En-tête de jour : « Aujourd'hui », « Hier » ou la date, avec le total dépensé ce jour-là. */
/** Une ligne de la liste du jour : une opération, ou un paquet de petits virements entre les deux mêmes comptes. */
private sealed interface DayBlock {
    class One(val t: TransactionEntity) : DayBlock
    /** [net] : ce qui est entré au total dans le compte [towardId] (l'épargne quand il y en a une). */
    class Micro(val key: String, val list: List<TransactionEntity>, val towardId: Long, val net: Long) : DayBlock
}

private const val MICRO_MAX_CENTS = 5_00L
private const val MICRO_MIN_COUNT = 3

private fun dayBlocks(day: Long, rows: List<TransactionEntity>, legs: Map<String, List<TransactionEntity>>,
                      walletType: Map<Long, app.moneypilot.domain.WalletType>): List<DayBlock> {
    fun other(t: TransactionEntity) = t.transferGroupId?.let { g -> legs[g]?.firstOrNull { it.id != t.id }?.walletId }
    val pairs = rows.filter { it.kind == TxKind.TRANSFER && kotlin.math.abs(it.amountCents) <= MICRO_MAX_CENTS && other(it) != null }
        .groupBy { setOf(it.walletId, other(it)!!) }.filterValues { it.size >= MICRO_MIN_COUNT }
    if (pairs.isEmpty()) return rows.map { DayBlock.One(it) }
    val inPair = pairs.values.flatten().associateBy({ it.id }, { setOf(it.walletId, other(it)!!) })
    val placed = HashSet<Set<Long>>()
    return rows.mapNotNull { t ->
        val k = inPair[t.id] ?: return@mapNotNull DayBlock.One(t)
        if (!placed.add(k)) return@mapNotNull null
        val list = pairs.getValue(k)
        val toward = k.firstOrNull { walletType[it] == app.moneypilot.domain.WalletType.EPARGNE } ?: k.last()
        DayBlock.Micro("m$day:${k.sorted().joinToString("-")}", list, toward, list.sumOf { if (it.walletId == toward) it.amountCents else -it.amountCents })
    }
}

@Composable
private fun MicroRow(b: DayBlock.Micro, walletName: Map<Long, String>, open: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text("${b.list.size} petits virements", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text("${walletName[b.towardId] ?: "Épargne"} : ${Money.format(b.net, signed = true)} au total · ${if (open) "masquer" else "voir le détail"}",
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailingContent = { Text(Money.format(b.net, signed = true), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall) },
        leadingContent = { app.moneypilot.ui.components.IconBadge(androidx.compose.material.icons.Icons.Rounded.Savings, androidx.compose.ui.graphics.Color(0xFF26A69A), 40.dp) },
        colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun DayHeader(d: LocalDate, spentCents: Long) {
    val today = LocalDate.now()
    val title = when (d) {
        today -> "Aujourd'hui"
        today.minusDays(1) -> "Hier"
        else -> d.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.FRENCH).replaceFirstChar { it.titlecase() } + " " + d.frShort() +
            if (d.year != today.year) " ${d.year}" else ""
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (spentCents != 0L) Text(Money.format(spentCents), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SumChip(label: String, cents: Long, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Row(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.10f)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(Money.format(cents), style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TxRow(
    t: TransactionEntity,
    catName: Map<Long, String>,
    walletName: Map<Long, String>,
    singleWallet: Boolean,
    txs: List<TransactionEntity>,
    selected: Boolean = false,
    onLongClick: () -> Unit = {},
    onClick: () -> Unit,
) {
    val sub = when (t.kind) {
        TxKind.TRANSFER -> {
            val other = txs.firstOrNull { it.transferGroupId == t.transferGroupId && it.id != t.id }
            val from = if (t.amountCents < 0) t.walletId else other?.walletId
            val to = if (t.amountCents < 0) other?.walletId else t.walletId
            "Virement : ${walletName[from] ?: "?"} → ${walletName[to] ?: "?"}"
        }
        else -> listOfNotNull(t.categoryId?.let { catName[it] } ?: "Sans catégorie", walletName[t.walletId]).joinToString(" · ")
    }
    val amountText = when {
        t.kind == TxKind.TRANSFER && !singleWallet -> Money.format(-t.amountCents)
        else -> Money.format(t.amountCents, signed = true)
    }
    // Seules les rentrées sont colorées : une liste toute rouge ne dit plus rien.
    val color = when {
        t.kind == TxKind.TRANSFER -> MaterialTheme.colorScheme.onSurfaceVariant
        t.amountCents >= 0 -> incomeColor()
        else -> MaterialTheme.colorScheme.onSurface
    }
    ListItem(
        headlineContent = { Text(app.moneypilot.domain.Text.prettyLabel(t.label).ifBlank { "(sans libellé)" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = { Text(amountText, color = color, style = MaterialTheme.typography.titleSmall) },
        leadingContent = {
            when {
                selected -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) }
                t.kind == TxKind.TRANSFER -> app.moneypilot.ui.components.IconBadge(Icons.Rounded.SwapHoriz, MaterialTheme.colorScheme.outline, 40.dp)
                else -> app.moneypilot.ui.components.CategoryBadge(t.categoryId?.let { catName[it] }, 40.dp)
            }
        },
        colors = androidx.compose.material3.ListItemDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surface),
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxEditorScreen(vm: MainViewModel, route: Route.TxEditor) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()

    var loaded by remember { mutableStateOf(route.txId == null) }
    var existing by remember { mutableStateOf<TransactionEntity?>(null) }
    var expense by rememberSaveable { mutableStateOf(route.expense) }
    var amount by rememberSaveable { mutableStateOf("") }
    var label by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var walletId by rememberSaveable { mutableStateOf<Long?>(null) }
    var dateDay by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var convertOpen by remember { mutableStateOf(false) }
    var refundOpen by remember { mutableStateOf(false) }

    var draftApplied by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(route.draft) {
        val d = route.draft ?: return@LaunchedEffect
        if (draftApplied) return@LaunchedEffect
        expense = d.expense
        d.amountCents?.let { amount = Money.toInput(it) }
        label = d.label
        categoryId = d.categoryId
        d.walletId?.let { walletId = it }
        dateDay = d.dateEpochDay
        draftApplied = true
    }

    LaunchedEffect(route.txId) {
        val id = route.txId ?: return@LaunchedEffect
        vm.repo.getTransaction(id)?.let { t ->
            existing = t
            expense = t.kind == TxKind.EXPENSE
            amount = Money.toInput(t.amountCents)
            label = t.label
            note = t.note
            categoryId = t.categoryId
            walletId = t.walletId
            dateDay = t.dateEpochDay
        }
        loaded = true
    }
    val activeWallets = wallets.filter { !it.archived || it.id == walletId }
    LaunchedEffect(activeWallets) { if (walletId == null) walletId = activeWallets.firstOrNull()?.id }

    val kindCats = cats.filter { it.kind == (if (expense) CategoryKind.EXPENSE else CategoryKind.INCOME) && (!it.archived || it.id == categoryId) }
    val cents = Money.parseEurosToCents(amount)
    val canSave = loaded && cents != null && cents > 0 && walletId != null

    Scaffold(topBar = {
        BackTopBar(if (route.txId != null) "Modifier l'opération" else if (route.draft != null) "Vérifier et enregistrer" else "Nouvelle opération", vm::pop) {
            if (existing != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Supprimer") }
        }
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(selected = expense, onClick = { if (!expense) { expense = true; categoryId = null } },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Dépense") }
                SegmentedButton(selected = !expense, onClick = { if (expense) { expense = false; categoryId = null } },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Revenu") }
            }
            existing?.importSource?.let { src ->
                Text(
                    "Opération importée (${if (src == "BANK") "banque" else src}). Changer sa catégorie apprend la règle pour les prochaines.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (existing?.let { it.kind == TxKind.EXPENSE && it.amountCents > 0 } == true) {
                Text("Remboursement lié : ce montant est déduit des dépenses de sa catégorie.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            AmountField(amount, { amount = it })
            OutlinedTextField(label, { label = it }, label = { Text("Libellé") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Dropdown("Catégorie", kindCats, kindCats.firstOrNull { it.id == categoryId }, { it.name }, { categoryId = it.id }, Modifier.fillMaxWidth())
            Dropdown("Portefeuille", activeWallets, activeWallets.firstOrNull { it.id == walletId }, { it.name }, { walletId = it.id }, Modifier.fillMaxWidth())
            DateField(LocalDate.ofEpochDay(dateDay), { dateDay = it.toEpochDay() })
            OutlinedTextField(note, { note = it }, label = { Text("Note (facultatif)") }, modifier = Modifier.fillMaxWidth())
            if (existing != null && activeWallets.size > 1) {
                androidx.compose.material3.OutlinedButton(onClick = { convertOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("C'est un virement entre mes comptes")
                }
            }
            if (existing != null && existing!!.amountCents > 0 && existing!!.kind == TxKind.INCOME) {
                androidx.compose.material3.OutlinedButton(onClick = { refundOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("C'est un remboursement d'une dépense")
                }
            }
            if (existing != null) {
                androidx.compose.material3.OutlinedButton(onClick = {
                    val t = existing!!
                    vm.replaceTop(Route.TxEditor(expense = t.kind == TxKind.EXPENSE, draft = app.moneypilot.ui.TxDraft(
                        expense = t.amountCents < 0, amountCents = kotlin.math.abs(t.amountCents), dateEpochDay = LocalDate.now().toEpochDay(),
                        label = t.label, categoryId = t.categoryId, walletId = t.walletId)))
                }, modifier = Modifier.fillMaxWidth()) { Text("Dupliquer (date du jour)") }
            }
            Button(
                enabled = canSave,
                onClick = {
                    vm.run(success = "Opération enregistrée", then = vm::pop) {
                        saveIncomeOrExpense(
                            id = existing?.id,
                            kind = if (expense) TxKind.EXPENSE else TxKind.INCOME,
                            walletId = walletId!!, amountCents = cents!!, categoryId = categoryId,
                            label = label, note = note, date = LocalDate.ofEpochDay(dateDay),
                            refund = expense && existing?.let { it.kind == TxKind.EXPENSE && it.amountCents > 0 } == true,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Enregistrer") }
        }
    }
    if (convertOpen && existing != null) {
        val t = existing!!
        val others = wallets.filter { !it.archived && it.id != t.walletId }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { convertOpen = false },
            title = { Text(if (t.amountCents < 0) "Virement vers quel compte ?" else "Virement depuis quel compte ?") },
            text = {
                Column {
                    Text("L'opération ne comptera plus comme ${if (t.amountCents < 0) "dépense" else "revenu"}. " +
                        "Si la ligne correspondante existe déjà sur l'autre compte, elle sera associée ; sinon elle sera créée.",
                        style = MaterialTheme.typography.bodySmall)
                    others.forEach { w ->
                        androidx.compose.material3.TextButton(onClick = {
                            convertOpen = false
                            vm.run(then = vm::pop) {
                                val matched = convertToTransfer(t.id, w.id)
                                vm.toast(if (matched) "Virement reconnu avec l'opération de « ${w.name} »" else "Virement créé vers « ${w.name} »")
                            }
                        }) { Text(w.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { androidx.compose.material3.TextButton(onClick = { convertOpen = false }) { Text("Annuler") } },
        )
    }
    if (refundOpen && existing != null) {
        val r = existing!!
        val all by vm.transactions.collectAsStateWithLifecycle()
        val candidates = remember(all, r) {
            val from = r.dateEpochDay - 120
            all.filter { it.kind == TxKind.EXPENSE && it.amountCents < 0 && it.dateEpochDay in from..r.dateEpochDay }
                .sortedWith(compareByDescending<TransactionEntity> { app.moneypilot.domain.Text.sameMerchant(it.label, r.label) || app.moneypilot.domain.Text.sameMerchant(r.label, it.label) }
                    .thenByDescending { -it.amountCents == r.amountCents }
                    .thenByDescending { it.dateEpochDay })
                .take(40)
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { refundOpen = false },
            title = { Text("Remboursement de quelle dépense ?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("La rentrée de ${Money.format(r.amountCents)} viendra en déduction de cette dépense, dans sa catégorie, au lieu de compter comme un revenu.",
                        style = MaterialTheme.typography.bodySmall)
                    candidates.forEach { e ->
                        val d = LocalDate.ofEpochDay(e.dateEpochDay)
                        ListItem(
                            headlineContent = { Text(e.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text("${d.dayOfMonth}/${d.monthValue} · ${Money.format(e.amountCents, signed = true)}") },
                            modifier = Modifier.clickable {
                                refundOpen = false
                                vm.run("Remboursement lié à « ${e.label.take(30)} »", then = vm::pop) { markAsRefund(r.id, e.id) }
                            },
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { androidx.compose.material3.TextButton(onClick = { refundOpen = false }) { Text("Annuler") } },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Supprimer cette opération ?",
            text = "Elle sera placée dans la corbeille et pourra être restaurée.",
            confirmLabel = "Mettre à la corbeille",
            onConfirm = { existing?.let { t -> vm.run("Opération mise à la corbeille", then = vm::pop) { moveToTrash(t) } } },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
fun TransferEditorScreen(vm: MainViewModel, route: Route.TransferEditor) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    var loaded by remember { mutableStateOf(route.groupId == null) }
    var legs by remember { mutableStateOf<List<TransactionEntity>>(emptyList()) }
    var fromId by rememberSaveable { mutableStateOf<Long?>(null) }
    var toId by rememberSaveable { mutableStateOf<Long?>(null) }
    var amount by rememberSaveable { mutableStateOf("") }
    var label by rememberSaveable { mutableStateOf("") }
    var dateDay by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(route.groupId) {
        val g = route.groupId ?: return@LaunchedEffect
        val l = vm.repo.getTransferLegs(g)
        legs = l
        l.firstOrNull { it.amountCents < 0 }?.let {
            fromId = it.walletId; amount = Money.toInput(it.amountCents); label = it.label; dateDay = it.dateEpochDay
        }
        l.firstOrNull { it.amountCents > 0 }?.let { toId = it.walletId }
        loaded = true
    }
    val active = wallets.filter { !it.archived || it.id == fromId || it.id == toId }
    val cents = Money.parseEurosToCents(amount)
    val sameWallet = fromId != null && fromId == toId
    val canSave = loaded && cents != null && cents > 0 && fromId != null && toId != null && !sameWallet

    Scaffold(topBar = {
        BackTopBar(if (route.groupId == null) "Nouveau virement" else "Modifier le virement", vm::pop) {
            if (legs.isNotEmpty()) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Supprimer") }
        }
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Un virement interne déplace de l'argent entre vos portefeuilles. Il ne compte ni comme revenu ni comme dépense.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Dropdown("Depuis", active, active.firstOrNull { it.id == fromId }, { it.name }, { fromId = it.id }, Modifier.fillMaxWidth())
            Dropdown("Vers", active, active.firstOrNull { it.id == toId }, { it.name }, { toId = it.id }, Modifier.fillMaxWidth())
            if (sameWallet) Text("Choisissez deux portefeuilles différents.", color = MaterialTheme.colorScheme.error)
            AmountField(amount, { amount = it })
            OutlinedTextField(label, { label = it }, label = { Text("Libellé (facultatif)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            DateField(LocalDate.ofEpochDay(dateDay), { dateDay = it.toEpochDay() })
            Button(
                enabled = canSave,
                onClick = {
                    vm.run("Virement enregistré", then = vm::pop) {
                        saveTransfer(route.groupId, fromId!!, toId!!, cents!!, label, LocalDate.ofEpochDay(dateDay))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Enregistrer") }
            if (route.groupId != null && legs.any { it.importSource != null }) {
                androidx.compose.material3.OutlinedButton(onClick = {
                    vm.run("Virement défait : les opérations sont rétablies", then = vm::pop) { splitTransfer(route.groupId) }
                }, modifier = Modifier.fillMaxWidth()) { Text("Ce n'est pas un virement interne") }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Supprimer ce virement ?",
            text = "Les deux mouvements (départ et arrivée) seront placés ensemble dans la corbeille.",
            confirmLabel = "Mettre à la corbeille",
            onConfirm = { legs.firstOrNull()?.let { t -> vm.run("Virement mis à la corbeille", then = vm::pop) { moveToTrash(t) } } },
            onDismiss = { confirmDelete = false },
        )
    }
}
