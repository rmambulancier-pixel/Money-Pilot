package app.moneypilot.ui.screens

import app.moneypilot.ui.components.screenBg
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.data.db.GoalEntity
import app.moneypilot.domain.Money
import app.moneypilot.domain.PeriodType
import app.moneypilot.domain.StatsEngine
import app.moneypilot.domain.WalletType
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.components.AmountField
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.CategoryPalette
import app.moneypilot.ui.components.ConfirmDialog
import app.moneypilot.ui.components.DateField
import app.moneypilot.ui.components.Dropdown
import app.moneypilot.ui.components.FR
import app.moneypilot.ui.components.MpIcons
import app.moneypilot.ui.components.Pill
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.SpendingBarChart
import app.moneypilot.ui.components.SplitBar
import app.moneypilot.ui.components.fr
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import java.time.LocalDate
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.time.format.DateTimeFormatter

// ======================= STATISTIQUES =======================

@Composable
fun StatsScreen(vm: MainViewModel) {
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val links by vm.bankLinks.collectAsStateWithLifecycle()
    var type by rememberSaveable { mutableStateOf(PeriodType.MONTH) }
    var anchorDay by rememberSaveable { mutableStateOf(LocalDate.now().toEpochDay()) }
    val anchor = LocalDate.ofEpochDay(anchorDay)
    val today = LocalDate.now()

    val cycleCfg by vm.cycle.collectAsStateWithLifecycle()
    val cycleMonth = remember(anchorDay, cycleCfg) { app.moneypilot.domain.PayCycle.monthOf(anchor, cycleCfg, today) }
    val r = remember(type, anchorDay, cycleCfg) {
        if (type == PeriodType.MONTH) app.moneypilot.domain.PayCycle.range(cycleMonth, cycleCfg, today) else StatsEngine.range(type, anchor)
    }
    val prev = remember(type, anchorDay, cycleCfg) {
        if (type == PeriodType.MONTH) app.moneypilot.domain.PayCycle.range(cycleMonth.minusMonths(1), cycleCfg, today) else StatsEngine.previous(type, anchor)
    }
    val totals = remember(txs, r) { StatsEngine.totals(txs, r) }
    val prevTotals = remember(txs, prev) { StatsEngine.totals(txs, prev) }
    val bars = remember(txs, type, r) { StatsEngine.spendingBars(txs, type, anchor, today, if (type == PeriodType.MONTH) r else null) }
    val lines = remember(txs, r, prev) { StatsEngine.categoryBreakdown(txs, r, prev) }
    val nw = remember(txs, cats, r) { StatsEngine.needsWants(txs, cats, r) }
    val catName = remember(cats) { cats.associate { it.id to it.name } }
    val change = StatsEngine.changePct(totals.expenseCents, prevTotals.expenseCents)
    val avgPerDay = if (r.days > 0) totals.expenseCents / minOf(r.days, (today.toEpochDay() - r.start.toEpochDay() + 1).coerceIn(1, r.days)) else 0

    val title = when (type) {
        PeriodType.WEEK -> "Semaine du ${r.start.dayOfMonth}/${r.start.monthValue}"
        PeriodType.MONTH -> cycleMonth.fr() + app.moneypilot.domain.PayCycle.label(r).let { if (it.isEmpty()) "" else " ($it)" }
        PeriodType.YEAR -> anchor.year.toString()
    }
    val prevLabel = when (type) { PeriodType.WEEK -> "la semaine d'avant"; PeriodType.MONTH -> "le mois d'avant"; PeriodType.YEAR -> "l'année d'avant" }

    LazyColumn(Modifier.fillMaxSize().screenBg()) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                PeriodType.entries.forEachIndexed { i, t ->
                    SegmentedButton(type == t, { type = t; anchorDay = LocalDate.now().toEpochDay() },
                        SegmentedButtonDefaults.itemShape(i, PeriodType.entries.size)) { Text(t.label) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = { anchorDay = StatsEngine.shift(type, anchor, -1).toEpochDay() }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Précédent")
                }
                Text(title, style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { anchorDay = StatsEngine.shift(type, anchor, 1).toEpochDay() }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Suivant")
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("DÉPENSES", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Money.format(totals.expenseCents), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.padding(6.dp))
                    change?.takeIf { it in -100..999 }?.let {
                        Pill(if (it >= 0) "+$it % vs $prevLabel" else "$it % vs $prevLabel", if (it > 0) expenseColor() else incomeColor())
                    }
                }
                Text("Moyenne ${Money.format(avgPerDay)} par jour", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Text(when (type) {
                    PeriodType.WEEK -> "Dépenses par jour de la semaine"
                    PeriodType.MONTH -> "Dépenses par tranche de 7 jours depuis le début de la période. La barre claire est la tranche en cours."
                    PeriodType.YEAR -> "Dépenses par mois"
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SpendingBarChart(bars)
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                StatCol("Entrées", Money.format(totals.incomeCents), incomeColor())
                StatCol("Sorties", Money.format(totals.expenseCents), expenseColor())
                StatCol("Épargné", Money.format(totals.netCents, signed = true), if (totals.netCents >= 0) incomeColor() else expenseColor(),
                    totals.savingsRatePct?.let { "$it % des revenus" })
            }
        }
        if (nw.total > 0) {
            item {
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Besoins / envies", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(6.dp))
                        SplitBar(listOf(
                            nw.needsCents to MaterialTheme.colorScheme.primary,
                            nw.wantsCents to MaterialTheme.colorScheme.tertiary,
                            nw.uncategorizedCents to MaterialTheme.colorScheme.outline,
                        ))
                        Spacer(Modifier.height(6.dp))
                        Text("Besoins ${Money.format(nw.needsCents)} · Envies ${Money.format(nw.wantsCents)} (${nw.wantsPct} %)" +
                            if (nw.uncategorizedCents > 0) " · Sans catégorie ${Money.format(nw.uncategorizedCents)}" else "",
                            style = MaterialTheme.typography.bodySmall)
                        Text("Une catégorie se classe en besoin ou envie dans Plus → Catégories.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        val joint = app.moneypilot.domain.JointShare.jointWallet(wallets, links)
        val parts = joint?.let { app.moneypilot.domain.JointShare.contributions(txs, it.id, r) }.orEmpty()
        if (joint != null && parts.isEmpty()) item {
            Text("Aucun versement sur « ${joint.name.take(28)} » pendant cette période.", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (joint != null && parts.isNotEmpty()) item {
            val total = parts.sumOf { it.cents }
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text("Qui alimente « ${joint.name.take(28)} »", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    SplitBar(parts.mapIndexed { i, p -> p.cents to CategoryPalette[i % CategoryPalette.size] })
                    Spacer(Modifier.height(6.dp))
                    parts.take(5).forEach { p ->
                        Text("${p.who} : ${Money.format(p.cents)} (${p.cents * 100 / total} %, ${p.count} versement${if (p.count > 1) "s" else ""})",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Total versé sur la période : ${Money.format(total)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (type == PeriodType.MONTH) {
            item {
                FilledTonalButton(onClick = { vm.push(Route.Recap(YearMonth.from(anchor))) },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Icon(MpIcons.Sparkle, null); Spacer(Modifier.padding(4.dp)); Text("Bilan de ${YearMonth.from(anchor).fr().lowercase()}")
                }
            }
        }
        if (lines.isNotEmpty()) {
            item { SectionTitle("Par catégorie") }
            item {
                SplitBar(lines.map { l -> l.cents to app.moneypilot.ui.components.CategoryStyle.color(l.categoryId?.let { catName[it] }) },
                    Modifier.padding(horizontal = 16.dp))
            }
            itemsIndexed(lines, key = { _, l -> "l${l.categoryId}" }) { i, l ->
                val pct = if (totals.expenseCents > 0) (l.cents * 100 / totals.expenseCents) else 0
                ListItem(
                    modifier = if (l.categoryId == null) Modifier.clickable { vm.push(Route.Categorize) } else Modifier,
                    leadingContent = { app.moneypilot.ui.components.CategoryBadge(l.categoryId?.let { catName[it] }, 40.dp) },
                    headlineContent = { Text(l.categoryId?.let { catName[it] } ?: "Sans catégorie") },
                    supportingContent = { Text("$pct % · ${l.count} opération${if (l.count > 1) "s" else ""}" + if (l.categoryId == null) " · appuyer pour classer" else "") },
                    trailingContent = {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Money.format(l.cents), style = MaterialTheme.typography.titleSmall)
                            l.changePct?.takeIf { it in -100..999 }?.let { c ->
                                Text(if (c >= 0) "+$c %" else "$c %", style = MaterialTheme.typography.labelSmall,
                                    color = if (c > 0) expenseColor() else incomeColor())
                            }
                        }
                    },
                )
            }
        } else item {
            Text("Aucune dépense sur cette période.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun StatCol(title: String, value: String, color: androidx.compose.ui.graphics.Color, sub: String? = null) {
    Column {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, color = color, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        sub?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

// ======================= BILAN DU MOIS =======================

@Composable
fun RecapScreen(vm: MainViewModel, route: Route.Recap) {
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val budgets by vm.budgets.collectAsStateWithLifecycle()
    val r = remember(txs, cats, budgets, route.month) { StatsEngine.recap(txs, cats, budgets, route.month) }
    val name = remember(cats) { cats.associate { it.id to it.name } }
    fun cat(id: Long?) = id?.let { name[it] } ?: "Sans catégorie"
    val prevName = route.month.minusMonths(1).fr().lowercase()

    data class Slide(val kicker: String, val title: String, val body: String)
    val slides = buildList {
        add(Slide("DÉPENSES", Money.format(r.totals.expenseCents),
            r.expenseChangePct?.let { (if (it >= 0) "+$it %" else "$it %") + " par rapport à $prevName (${Money.format(r.previousTotals.expenseCents)})." }
                ?: "Premier mois suivi : pas encore de comparaison."))
        r.totals.savingsRatePct?.let {
            add(Slide("ÉPARGNE", Money.format(r.totals.netCents, signed = true),
                if (r.totals.netCents >= 0) "Tu as mis de côté $it % de tes revenus (${Money.format(r.totals.incomeCents)})."
                else "Tu as dépensé plus que tes revenus (${Money.format(r.totals.incomeCents)})."))
        }
        r.topCategory?.let { add(Slide("PREMIER POSTE", cat(it.categoryId), "${Money.format(it.cents)} sur ${it.count} opérations.")) }
        r.biggestRise?.let { add(Slide("EN HAUSSE", cat(it.categoryId), "${Money.format(it.previousCents)} → ${Money.format(it.cents)} (+${it.changePct} %).")) }
        r.biggestDrop?.let { add(Slide("EN BAISSE", cat(it.categoryId), "${Money.format(it.previousCents)} → ${Money.format(it.cents)}. Bien joué.")) }
        r.largestExpense?.let { t ->
            add(Slide("PLUS GROSSE DÉPENSE", Money.format(-t.amountCents), "${t.label} le ${LocalDate.ofEpochDay(t.dateEpochDay).format(DateTimeFormatter.ofPattern("d MMMM", FR))}."))
        }
        if (r.budgetsTotal > 0) add(Slide("BUDGETS", "${r.budgetsKept} sur ${r.budgetsTotal}", "budget${if (r.budgetsTotal > 1) "s" else ""} respecté${if (r.budgetsKept > 1) "s" else ""}."))
        if (r.needsWants.total > 0) add(Slide("BESOINS / ENVIES", "${100 - r.needsWants.wantsPct} % / ${r.needsWants.wantsPct} %",
            "Besoins ${Money.format(r.needsWants.needsCents)}, envies ${Money.format(r.needsWants.wantsCents)}."))
    }
    var page by rememberSaveable(route.month.toString()) { mutableStateOf(0) }
    var aiText by remember(route.month) { mutableStateOf<String?>(null) }
    val aiScope = androidx.compose.runtime.rememberCoroutineScope()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()

    Scaffold(topBar = { BackTopBar("Bilan de ${route.month.fr().lowercase()}", vm::pop) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(20.dp)) {
            if (r.operationCount == 0) {
                Text("Aucune opération ce mois-là.", style = MaterialTheme.typography.bodyLarge)
                return@Column
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                slides.indices.forEach { i ->
                    LinearProgressIndicator(progress = { if (i <= page) 1f else 0f }, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(32.dp))
            val s = slides[page.coerceIn(0, slides.lastIndex)]
            Text("${page + 1} / ${slides.size} · ${s.kicker}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            Text(s.title, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text(s.body, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            if (aiText != null) Text(aiText!!, style = MaterialTheme.typography.bodyMedium)
            else if (vm.ai != null) TextButton(onClick = {
                aiText = "L'IA du téléphone rédige…"
                aiScope.launch {
                    val ai = vm.ai!!
                    aiText = if (ai.refresh() != app.moneypilot.data.ai.LocalAi.State.AVAILABLE) "IA du téléphone indisponible : voir Plus → IA du téléphone."
                    else try {
                        val end = route.month.atEndOfMonth().let { if (it.isAfter(LocalDate.now())) LocalDate.now() else it }
                        ai.ask(app.moneypilot.domain.AiPrompts.monthReview(app.moneypilot.domain.AiPrompts.context(wallets, cats, txs, rules, end), route.month), maxTokens = 250)
                            .ifBlank { "Pas de réponse." } + "\n(Rédigé par l'IA du téléphone : les chiffres des cartes font foi.)"
                    } catch (e: Throwable) { "Erreur de l'IA : ${e.message}" }
                }
            }) { Text("Faire rédiger le bilan par l'IA du téléphone") }
            Spacer(Modifier.weight(1f))
            Text("${r.operationCount} opérations ce mois-ci.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = page > 0, onClick = { page-- }) { Text("Précédent") }
                if (page < slides.lastIndex) Button(onClick = { page++ }) { Text("Suivant") }
                else Button(onClick = vm::pop) { Text("Terminer") }
            }
        }
    }
}

// ======================= OBJECTIFS =======================

@Composable
fun GoalsScreen(vm: MainViewModel) {
    val goals by vm.goals.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    var deposit by remember { mutableStateOf<GoalEntity?>(null) }

    Scaffold(
        topBar = { BackTopBar("Objectifs d'épargne", vm::pop) },
        floatingActionButton = { FloatingActionButton(onClick = { vm.push(Route.GoalEditor()) }) { Icon(Icons.Filled.Add, "Nouvel objectif") } },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().screenBg().padding(pad)) {
            if (goals.isEmpty()) item {
                Text("Aucun objectif. Un objectif peut suivre le solde d'un livret, ou les sommes que vous y mettez à la main.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(goals, key = { it.id }) { g ->
                val p = StatsEngine.goalProgress(g, wallets, txs, today)
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clickable { vm.push(Route.GoalEditor(g.id)) },
                    colors = if (p.reached) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()) {
                    Column(Modifier.padding(14.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(g.name + if (g.archived) " (archivé)" else "", style = MaterialTheme.typography.titleMedium)
                            Text("${(p.ratio * 100).toInt()} %", style = MaterialTheme.typography.titleMedium)
                        }
                        LinearProgressIndicator(progress = { p.ratio }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        Text("${Money.format(p.savedCents)} sur ${Money.format(g.targetCents)}" +
                            if (p.reached) " · objectif atteint" else " · reste ${Money.format(p.remainingCents)}",
                            style = MaterialTheme.typography.bodyMedium)
                        p.monthlyNeededCents?.takeIf { !p.reached }?.let {
                            Text("À mettre de côté : ${Money.format(it)} par mois jusqu'au ${LocalDate.ofEpochDay(g.deadlineEpochDay!!).fr()}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        g.walletId?.let { wid ->
                            Text("Suit le solde de « ${wallets.firstOrNull { it.id == wid }?.name ?: "?"} »",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } ?: TextButton(onClick = { deposit = g }) { Text("Ajouter ou retirer une somme") }
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
    deposit?.let { g ->
        var amount by remember(g.id) { mutableStateOf("") }
        var withdraw by remember(g.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { deposit = null },
            title = { Text(g.name) },
            text = {
                Column {
                    AmountField(amount, { amount = it })
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(withdraw, { withdraw = it }); Text("C'est un retrait") }
                    Text("Ceci met à jour l'objectif seulement : pour déplacer réellement l'argent, faites un virement.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val c = Money.parseEurosToCents(amount)
                    if (c == null || c <= 0) { vm.toast("Montant invalide"); return@TextButton }
                    val updated = g.copy(savedCents = (g.savedCents + if (withdraw) -c else c).coerceAtLeast(0))
                    vm.run("Objectif mis à jour") { saveGoal(updated) }
                    deposit = null
                }) { Text("Valider") }
            },
            dismissButton = { TextButton(onClick = { deposit = null }) { Text("Annuler") } },
        )
    }
}

@Composable
fun GoalEditorScreen(vm: MainViewModel, route: Route.GoalEditor) {
    val goals by vm.goals.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val existing = goals.firstOrNull { it.id == route.goalId }
    var init by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    var walletId by rememberSaveable { mutableStateOf<Long?>(null) }
    var hasDeadline by rememberSaveable { mutableStateOf(false) }
    var deadline by rememberSaveable { mutableStateOf(LocalDate.now().plusMonths(12).toEpochDay()) }
    var archived by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(existing) {
        if (init) return@LaunchedEffect
        if (route.goalId != null && existing == null) return@LaunchedEffect
        existing?.let {
            name = it.name; target = Money.toInput(it.targetCents); walletId = it.walletId
            hasDeadline = it.deadlineEpochDay != null; it.deadlineEpochDay?.let { d -> deadline = d }; archived = it.archived
        }
        init = true
    }
    data class WalletChoice(val id: Long?, val label: String)
    val choices = listOf(WalletChoice(null, "Aucun (je saisis les sommes à la main)")) +
        wallets.filter { !it.archived || it.id == walletId }.sortedBy { if (it.type == WalletType.EPARGNE) 0 else 1 }.map { WalletChoice(it.id, it.name) }
    val cents = Money.parseEurosToCents(target)

    Scaffold(topBar = {
        BackTopBar(if (route.goalId == null) "Nouvel objectif" else "Modifier l'objectif", vm::pop) {
            if (existing != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Supprimer") }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("Nom (ex. Voyage, Fonds d'urgence)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            AmountField(target, { target = it }, label = "Montant visé (€)")
            Dropdown("Suivre le solde de", choices, choices.firstOrNull { it.id == walletId }, { it.label }, { walletId = it.id }, Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(hasDeadline, { hasDeadline = it }); Text("Date cible") }
            if (hasDeadline) DateField(LocalDate.ofEpochDay(deadline), { deadline = it.toEpochDay() }, label = "Atteindre avant le")
            if (existing != null) Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(archived, { archived = it }); Text("Archivé") }
            Button(
                enabled = init && name.isNotBlank() && cents != null && cents > 0,
                onClick = {
                    val g = (existing ?: GoalEntity(name = "", targetCents = 0)).copy(
                        name = name.trim(), targetCents = cents!!, walletId = walletId,
                        deadlineEpochDay = if (hasDeadline) deadline else null, archived = archived,
                    )
                    vm.run("Objectif enregistré", then = vm::pop) { saveGoal(g) }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Enregistrer") }
        }
    }
    if (confirmDelete && existing != null) {
        ConfirmDialog("Supprimer « ${existing.name} » ?", "L'argent n'est pas touché : seul l'objectif disparaît.", "Supprimer",
            onConfirm = { vm.run("Objectif supprimé", then = vm::pop) { deleteGoal(existing.id) } }, onDismiss = { confirmDelete = false })
    }
}
