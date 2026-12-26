package app.moneypilot.ui.screens

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.RecurringRuleEntity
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
import app.moneypilot.ui.components.frShort
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import java.time.LocalDate

// ======================= BUDGETS =======================

@Composable
fun BudgetsScreen(vm: MainViewModel) {
    val cats by vm.categories.collectAsStateWithLifecycle()
    val budgets by vm.budgets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val month by vm.month.collectAsStateWithLifecycle()
    val period = app.moneypilot.ui.components.rememberPeriod(vm, month)
    var editing by remember { mutableStateOf<CategoryEntity?>(null) }

    val spent = remember(txs, period) { FinanceEngine.expensesByCategory(txs, period) }
    val limits = remember(budgets) { budgets.associate { it.categoryId to it.monthlyLimitCents } }
    val expenseCats = cats.filter { it.kind == CategoryKind.EXPENSE && (!it.archived || limits.containsKey(it.id)) }
    val withBudget = expenseCats.filter { limits.containsKey(it.id) }
    val withoutBudget = expenseCats.filter { !limits.containsKey(it.id) }
    val totalLimit = withBudget.sumOf { limits[it.id] ?: 0L }
    val totalSpent = withBudget.sumOf { spent[it.id] ?: 0L }

    var showAll by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    // Avancement de la période : sert de repère « à ce stade, tu devrais en être à… ».
    val pace = remember(period, today) {
        if (today.isBefore(period.start)) 0f else if (today.isAfter(period.end)) 1f
        else (java.time.temporal.ChronoUnit.DAYS.between(period.start, today) + 1).toFloat() / period.days
    }
    val statuses = withBudget.map { c -> c to FinanceEngine.BudgetStatus(c.id, limits[c.id] ?: 0L, spent[c.id] ?: 0L) }
    // Ce qui explique un dépassement : une dépense inhabituelle, ou un plafond sous l'habitude.
    val notes = remember(txs, limits, period) {
        withBudget.associate { c ->
            val typical = app.moneypilot.domain.BudgetInsights.typicalMonthly(txs, c.id, today)
            c.id to BudgetNote(app.moneypilot.domain.BudgetInsights.unusual(txs, c.id, period), typical,
                app.moneypilot.domain.BudgetInsights.suggestedLimit(typical, limits[c.id] ?: 0L))
        }
    }
    val adjust: (CategoryEntity, Long) -> Unit = { c, cents -> vm.run("Plafond ${c.name} : ${Money.formatWhole(cents)}") { setBudget(c.id, cents) } }
    val over = statuses.filter { it.second.exceeded }.sortedByDescending { it.second.spentCents - it.second.limitCents }
    val ok = statuses.filter { !it.second.exceeded }.sortedByDescending { it.second.ratio }
    val unbudgetedSpent = withoutBudget.filter { (spent[it.id] ?: 0L) > 0 }.sortedByDescending { spent[it.id] ?: 0L }
    val unbudgetedRest = withoutBudget.filter { (spent[it.id] ?: 0L) <= 0 }

    app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
        item { MonthSelector(month, period, vm.currentMonth()) { vm.setMonth(it) } }
        if (withBudget.isEmpty()) item {
            app.moneypilot.ui.components.MpCard(Modifier.fillMaxWidth().padding(16.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    app.moneypilot.ui.components.Illustration(app.moneypilot.R.drawable.ill_target, 110.dp)
                    Text("Fixe-toi des plafonds", style = MaterialTheme.typography.titleMedium)
                    Text("Appuie sur une catégorie ci-dessous pour lui donner un budget mensuel. MoneyPilot te prévient avant le dépassement.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else item {
            BudgetSummary(totalSpent, totalLimit, over.size, withBudget.size, pace)
        }
        if (over.isNotEmpty()) {
            item { SectionTitle("Dépassés") }
            item { BudgetGroup(over, pace, notes, adjust) { editing = it } }
        }
        if (ok.isNotEmpty()) {
            item { SectionTitle("Dans les clous") }
            item { BudgetGroup(ok, pace, notes, adjust) { editing = it } }
        }
        item { SectionTitle("Sans budget") }
        item {
            app.moneypilot.ui.components.MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = 4.dp) {
                val list = unbudgetedSpent + if (showAll) unbudgetedRest else emptyList()
                list.forEachIndexed { i, c ->
                    if (i > 0) androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 68.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().clickable { editing = c }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        app.moneypilot.ui.components.CategoryBadge(c.name, 40.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.bodyLarge)
                            Text("Fixer un budget", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(Money.format(spent[c.id] ?: 0L), style = MaterialTheme.typography.titleSmall)
                    }
                }
                if (unbudgetedRest.isNotEmpty()) TextButton(onClick = { showAll = !showAll }, modifier = Modifier.padding(horizontal = 6.dp)) {
                    Text(if (showAll) "Masquer les catégories sans dépense" else if (unbudgetedRest.size == 1) "1 catégorie sans dépense sur la période" else "${unbudgetedRest.size} catégories sans dépense sur la période")
                }
            }
        }
    }

    editing?.let { c ->
        var value by remember(c.id) { mutableStateOf(limits[c.id]?.let { Money.toInput(it) } ?: "") }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Budget mensuel : ${c.name}") },
            text = {
                Column {
                    AmountField(value, { value = it }, label = "Plafond mensuel (€)")
                    Text("Laissez vide pour supprimer le budget.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cents = if (value.isBlank()) null else Money.parseEurosToCents(value)
                    if (value.isNotBlank() && cents == null) { vm.toast("Montant invalide"); return@TextButton }
                    vm.run(if (cents == null) "Budget supprimé" else "Budget enregistré") { setBudget(c.id, cents) }
                    editing = null
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Annuler") } },
        )
    }
}

/** Résumé : anneau dépensé / prévu, et le repère de l'avancement de la période. */
@Composable
private fun BudgetSummary(spent: Long, limit: Long, overCount: Int, count: Int, pace: Float) {
    val ratio = if (limit > 0) spent.toFloat() / limit else 0f
    val color = when {
        ratio > 1f -> expenseColor()
        ratio > pace + 0.05f -> androidx.compose.ui.graphics.Color(0xFFF59E0B)
        else -> incomeColor()
    }
    app.moneypilot.ui.components.MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
                app.moneypilot.ui.components.Donut(listOf(minOf(spent, limit) to color, (limit - spent).coerceAtLeast(0) to androidx.compose.ui.graphics.Color.Transparent),
                    Modifier.fillMaxSize(), thickness = 12.dp)
                Text("${(ratio * 100).toInt()} %", style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = color)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (spent > limit) "Dépassé de ${Money.formatWhole(spent - limit)}" else "Reste ${Money.formatWhole(limit - spent)}",
                    style = MaterialTheme.typography.titleMedium, color = if (spent > limit) expenseColor() else MaterialTheme.colorScheme.onSurface)
                Text("${Money.formatWhole(spent)} dépensés sur ${Money.formatWhole(limit)} prévus", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (overCount == 0) "Aucun budget dépassé" else "$overCount budget${if (overCount > 1) "s" else ""} dépassé${if (overCount > 1) "s" else ""} sur $count",
                    style = MaterialTheme.typography.bodySmall, color = if (overCount > 0) expenseColor() else incomeColor())
                Text("Le trait sur chaque barre marque l'avancement de la période (${(pace * 100).toInt()} %) : à sa gauche, tu es dans les temps.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Lecture d'une ligne de budget : dépenses inhabituelles de la période, coût habituel, plafond conseillé. */
private class BudgetNote(val unusual: List<app.moneypilot.data.db.TransactionEntity>, val typical: Long?, val suggested: Long?)

@Composable
private fun BudgetGroup(list: List<Pair<CategoryEntity, FinanceEngine.BudgetStatus>>, pace: Float, notes: Map<Long, BudgetNote>,
                        onAdjust: (CategoryEntity, Long) -> Unit, onEdit: (CategoryEntity) -> Unit) {
    app.moneypilot.ui.components.MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = 4.dp) {
        list.forEachIndexed { i, (c, s) ->
            if (i > 0) androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 68.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable { onEdit(c) }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                app.moneypilot.ui.components.CategoryBadge(c.name, 40.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f))
                        Text("${Money.formatWhole(s.spentCents)} / ${Money.formatWhole(s.limitCents)}", style = MaterialTheme.typography.labelLarge)
                    }
                    PaceBar(s.ratio, pace)
                    Text(if (s.exceeded) "Dépassé de ${Money.format(-s.remainingCents)}" else "Reste ${Money.format(s.remainingCents)}",
                        style = MaterialTheme.typography.bodySmall, color = if (s.exceeded) expenseColor() else MaterialTheme.colorScheme.onSurfaceVariant)
                    val n = notes[c.id]
                    if (n != null && n.unusual.isNotEmpty()) {
                        val odd = n.unusual.take(2)
                        val oddSum = -odd.sumOf { it.amountCents }
                        val many = odd.size > 1
                        Text(buildString {
                            append("dont ")
                            append(odd.joinToString(" et ") { "${app.moneypilot.domain.Text.prettyLabel(it.label)} ${Money.format(-it.amountCents)}" })
                            append(if (many) ", inhabituels" else ", inhabituel")
                            if (s.exceeded && s.spentCents - oddSum <= s.limitCents) append(if (many) " : sans eux, dans les clous" else " : sans lui, dans les clous")
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (n?.suggested != null && n.typical != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("D'habitude ${Money.formatWhole(n.typical)} par mois : plafond trop bas", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onAdjust(c, n.suggested) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                            Text("Passer à ${Money.formatWhole(n.suggested)}")
                        }
                    }
                }
            }
        }
    }
}

/** Barre de budget avec un trait à l'avancement de la période : à gauche du trait, tu es dans les temps. */
@Composable
private fun PaceBar(ratio: Float, pace: Float) {
    val fill = when {
        ratio > 1f -> expenseColor()
        ratio > pace + 0.05f -> androidx.compose.ui.graphics.Color(0xFFF59E0B)
        else -> incomeColor()
    }
    val track = MaterialTheme.colorScheme.surfaceVariant
    val tick = MaterialTheme.colorScheme.onSurfaceVariant
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        drawRoundRect(fill, size = androidx.compose.ui.geometry.Size(size.width * ratio.coerceIn(0f, 1f), size.height), cornerRadius = r)
        val x = size.width * pace.coerceIn(0f, 1f)
        drawLine(tick, androidx.compose.ui.geometry.Offset(x, -2f), androidx.compose.ui.geometry.Offset(x, size.height + 2f), strokeWidth = 2.dp.toPx())
    }
}

// ======================= ÉCHÉANCES =======================

@Composable
fun ScheduleScreen(vm: MainViewModel) {
    val rules by vm.rules.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val month by vm.month.collectAsStateWithLifecycle()
    val period = app.moneypilot.ui.components.rememberPeriod(vm, month)
    var paying by remember { mutableStateOf<FinanceEngine.Occurrence?>(null) }

    val occ = remember(rules, txs, period) { FinanceEngine.occurrences(rules, txs, period) }
    val forecast = remember(txs, rules, period) { FinanceEngine.forecast(txs, rules, period, java.time.LocalDate.now()) }
    val cats by vm.categories.collectAsStateWithLifecycle()
    val today = remember { java.time.LocalDate.now() }
    val catsCal by vm.categories.collectAsStateWithLifecycle()
    var exclus by remember { mutableStateOf(vm.settings?.echeancierExclus.orEmpty()) }
    val coffre by vm.coffrePayments.collectAsStateWithLifecycle()
    val lecture by vm.coffreLecture.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshCoffre(minAgeMillis = 5 * 60_000L) }
    val calendrier = remember(rules, txs, wallets, catsCal, exclus, coffre) { app.moneypilot.domain.Echeancier.calendrier(wallets, txs, rules, today, catsCal, exclus, coffre) }
    val manques = remember(rules, txs, wallets, catsCal, exclus, coffre) { app.moneypilot.domain.Echeancier.manques(wallets, txs, rules, today, cats = catsCal, exclus = exclus, coffre = coffre) }
    // Dépenses à prévoir des 31 prochains jours, et totaux d'ici la paie : les mêmes que sur l'accueil.
    val tableau by vm.tableau.collectAsStateWithLifecycle()
    val prevues = tableau?.prevoir?.dansLes(app.moneypilot.domain.Echeancier.HORIZON_JOURS, today).orEmpty()
    val ecartes = remember(rules, txs, wallets, catsCal, exclus, coffre) { app.moneypilot.domain.Echeancier.ecartes(wallets, txs, rules, today, catsCal, exclus, coffre) }
    val suspicious = remember(rules, txs, cats) { app.moneypilot.domain.Insights.suspiciousRules(rules, txs, cats, java.time.LocalDate.now()) }

    Scaffold(
        topBar = { BackTopBar("Échéances", vm::pop) },
        floatingActionButton = {
            FloatingActionButton(onClick = { vm.push(Route.RuleEditor()) }) { Icon(Icons.Filled.Add, "Nouvelle échéance") }
        },
    ) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item { MonthSelector(month, period, vm.currentMonth()) { vm.setMonth(it) } }
            item {
                // Mois en cours : tout ce qui est compté d'ici la paie, repéré ou noté dans Coffre compris. Autres mois : les échéances saisies.
                val t = tableau?.takeIf { month == vm.currentMonth() }
                val aPayer = t?.let { x -> x.echeances.filter { it.sortie }.sumOf { it.amountCents } + x.prevoir.avant.sumOf(app.moneypilot.domain.APrevoir::reste) } ?: forecast.pendingExpenseCents
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    app.moneypilot.ui.components.StatCard("Reste à payer", Money.format(aPayer), Modifier.weight(1f), color = expenseColor())
                    app.moneypilot.ui.components.StatCard("Reste à recevoir", Money.format(forecast.pendingIncomeCents), Modifier.weight(1f), color = incomeColor())
                }
            }
            item { SectionTitle("31 prochains jours") }
            if (calendrier.isEmpty() && prevues.isEmpty()) item {
                Text("Rien d'attendu sur les comptes courants.", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (calendrier.isNotEmpty() || prevues.isNotEmpty()) item {
                app.moneypilot.ui.components.MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = 4.dp) {
                    (calendrier.map { it.date to it } + prevues.map { app.moneypilot.domain.APrevoir.date(it) to it }).sortedBy { it.first }.forEach { (_, l) ->
                        if (l is app.moneypilot.data.db.PlannedExpenseEntity) app.moneypilot.ui.components.LignePrevue(l.name, "${app.moneypilot.domain.APrevoir.date(l).frShort()} · à prévoir",
                            Money.format(-app.moneypilot.domain.APrevoir.reste(l), signed = true), expenseColor(), actions = listOf("Modifier" to { vm.push(Route.PrevoirEditor(l.id)) }))
                        if (l !is app.moneypilot.domain.Echeancier.Ligne) return@forEach
                        if (l.source == app.moneypilot.domain.Echeancier.Source.COFFRE) {
                            LigneCoffre(l, today, vm, wallets.firstOrNull { it.id == l.walletId }?.name, manques.firstOrNull { it.ligne == l }?.manqueCents) {
                                exclus = vm.settings?.echeancierExclus.orEmpty()
                            }
                            return@forEach
                        }
                        val repere = l.source == app.moneypilot.domain.Echeancier.Source.REPEREE
                        val nom = if (repere) app.moneypilot.domain.Contrats.nom(l.label) else l.label
                        // Un même prélèvement revient parfois deux fois en 31 jours : ses actions sont sur la première ligne.
                        val premier = l == calendrier.first { it.key == l.key && it.walletId == l.walletId && it.amountCents == l.amountCents }
                        app.moneypilot.ui.components.LignePrevue(
                            nom, l.date.frShort() + (if (l.enRetard) " · en retard" else "") + " · ${wallets.firstOrNull { it.id == l.walletId }?.name.orEmpty()}" + if (repere) " · repéré" else "",
                            Money.format(-l.amountCents, signed = true), if (l.sortie) expenseColor() else incomeColor(),
                            manques.firstOrNull { it.ligne == l }?.let { "Il manquera ${Money.format(it.manqueCents)}" },
                            if (!repere || !premier) emptyList() else listOf(
                                "Ajouter aux échéances" to { vm.run("Échéance « $nom » ajoutée") { saveRule(app.moneypilot.domain.Echeancier.enEcheance(l, txs, today)) } },
                                "Ne plus compter" to {
                                    exclus = exclus + app.moneypilot.domain.Echeancier.exclusion(l.key, l.walletId)
                                    vm.settings?.echeancierExclus = exclus
                                    vm.reglagesModifies()
                                    vm.toast("« $nom » n'est plus compté comme prélèvement")
                                },
                            ),
                        )
                    }
                }
            }
            // Écartés à la main : montrés, avec de quoi revenir en arrière.
            if (ecartes.isNotEmpty()) item {
                app.moneypilot.ui.components.MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), padding = 4.dp) {
                    Text("Non comptés, à ta demande", Modifier.padding(start = 16.dp, top = 10.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ecartes.forEach { l ->
                        val nom = if (l.source == app.moneypilot.domain.Echeancier.Source.REPEREE) app.moneypilot.domain.Contrats.nom(l.label) else l.label
                        app.moneypilot.ui.components.LignePrevue(nom, l.date.frShort(), if (l.amountCents == 0L) "?" else Money.format(-l.amountCents, signed = true), MaterialTheme.colorScheme.onSurfaceVariant,
                            actions = listOf("Recompter" to {
                                exclus = exclus - app.moneypilot.domain.Echeancier.exclusionDe(l)
                                vm.settings?.echeancierExclus = exclus
                                vm.reglagesModifies()
                                vm.toast("« $nom » est de nouveau compté")
                            }))
                    }
                }
            }
            if (lecture) item {
                Text("Lecture de Coffre…", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (suspicious.isNotEmpty()) item {
                app.moneypilot.ui.components.MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    container = MaterialTheme.colorScheme.tertiaryContainer) {
                    Text("${suspicious.size} échéance${if (suspicious.size > 1) "s ressemblent" else " ressemble"} à des achats en magasin",
                        style = MaterialTheme.typography.titleSmall)
                    Text("Une échéance sert aux prélèvements à date fixe (loyer, abonnement, assurance). Un magasin fréquenté chaque mois fausse le « reste à vivre ».",
                        style = MaterialTheme.typography.bodySmall)
                    suspicious.forEach { (r, why) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                Text("${Money.format(r.amountCents)} · $why", style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = { vm.run("Échéance « ${r.label} » supprimée") { deleteRule(r.id) } }) { Text("Supprimer") }
                        }
                    }
                }
            }
            item { SectionTitle("Saisies à la main, ce mois-ci") }
            if (occ.isEmpty()) item {
                Text("Aucune échéance saisie pour ce mois-ci. Le bouton + en ajoute une : loyer, abonnement, crédit, salaire.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(occ, key = { "o${it.rule.id}-${it.date}" }) { o ->
                ListItem(
                    headlineContent = { Text(o.rule.label) },
                    supportingContent = { Text(o.date.frShort() + if (o.paid) " · réglée" else " · à venir") },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(Money.format(o.signedAmountCents, signed = true),
                                color = if (o.rule.kind == TxKind.INCOME) incomeColor() else expenseColor())
                            if (!o.paid) {
                                Spacer(Modifier.padding(4.dp))
                                FilledTonalButton(onClick = { paying = o }) { Text(if (o.rule.kind == TxKind.INCOME) "Reçu" else "Payé") }
                            }
                        }
                    },
                )
            }
            item { SectionTitle("Toutes les échéances") }
            items(rules, key = { "r${it.id}" }) { r ->
                ListItem(
                    headlineContent = { Text(r.label + if (!r.active) " (inactive)" else "") },
                    supportingContent = {
                        val end = r.endEpochDay?.let { " · jusqu'au ${LocalDate.ofEpochDay(it).frShort()} ${LocalDate.ofEpochDay(it).year}" } ?: ""
                        Text("Le ${r.dayOfMonth} de chaque mois$end")
                    },
                    trailingContent = { Text(Money.format(if (r.kind == TxKind.INCOME) r.amountCents else -r.amountCents, signed = true)) },
                    modifier = Modifier.clickable { vm.push(Route.RuleEditor(r.id)) },
                )
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }

    paying?.let { o ->
        var amount by remember(o.rule.id) { mutableStateOf(Money.toInput(o.rule.amountCents)) }
        var date by remember(o.rule.id) { mutableStateOf(o.date) }
        var walletId by remember(o.rule.id) { mutableStateOf(o.rule.walletId) }
        val active = wallets.filter { !it.archived || it.id == walletId }
        AlertDialog(
            onDismissRequest = { paying = null },
            title = { Text("Confirmer : ${o.rule.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Une opération réelle va être créée. Ajustez le montant si besoin.", style = MaterialTheme.typography.bodySmall)
                    AmountField(amount, { amount = it })
                    DateField(date, { date = it })
                    Dropdown("Portefeuille", active, active.firstOrNull { it.id == walletId }, { it.name }, { walletId = it.id })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cents = Money.parseEurosToCents(amount)
                    if (cents == null || cents <= 0) { vm.toast("Montant invalide"); return@TextButton }
                    vm.run("Échéance enregistrée") { markRulePaid(o.rule, cents, date, walletId) }
                    paying = null
                }) { Text("Créer l'opération") }
            },
            dismissButton = { TextButton(onClick = { paying = null }) { Text("Annuler") } },
        )
    }
}

@Composable
fun RuleEditorScreen(vm: MainViewModel, route: Route.RuleEditor) {
    val rules by vm.rules.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val existing = rules.firstOrNull { it.id == route.ruleId }

    var initialized by rememberSaveable { mutableStateOf(false) }
    var expense by rememberSaveable { mutableStateOf(true) }
    var label by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var categoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var walletId by rememberSaveable { mutableStateOf<Long?>(null) }
    var day by rememberSaveable { mutableStateOf(LocalDate.now().dayOfMonth.toString()) }
    var startDay by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).toEpochDay()) }
    var hasEnd by rememberSaveable { mutableStateOf(false) }
    var endDay by rememberSaveable { mutableStateOf(LocalDate.now().plusYears(1).toEpochDay()) }
    var active by rememberSaveable { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(existing, wallets) {
        if (initialized) return@LaunchedEffect
        if (route.ruleId != null && existing == null) return@LaunchedEffect
        existing?.let { r ->
            expense = r.kind == TxKind.EXPENSE; label = r.label; amount = Money.toInput(r.amountCents)
            categoryId = r.categoryId; walletId = r.walletId; day = r.dayOfMonth.toString()
            startDay = r.startEpochDay; hasEnd = r.endEpochDay != null; r.endEpochDay?.let { endDay = it }; active = r.active
        }
        if (walletId == null) walletId = wallets.firstOrNull { !it.archived }?.id
        if (walletId != null) initialized = true
    }

    val kindCats = cats.filter { it.kind == (if (expense) CategoryKind.EXPENSE else CategoryKind.INCOME) && (!it.archived || it.id == categoryId) }
    val activeWallets = wallets.filter { !it.archived || it.id == walletId }
    val cents = Money.parseEurosToCents(amount)
    val dayInt = day.toIntOrNull()
    val endBeforeStart = hasEnd && endDay < startDay
    val canSave = initialized && label.isNotBlank() && cents != null && cents > 0 && walletId != null &&
        dayInt != null && dayInt in 1..31 && !endBeforeStart

    Scaffold(topBar = {
        BackTopBar(if (route.ruleId == null) "Nouvelle échéance" else "Modifier l'échéance", vm::pop) {
            if (existing != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Supprimer") }
        }
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(selected = expense, onClick = { if (!expense) { expense = true; categoryId = null } },
                    shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Charge") }
                SegmentedButton(selected = !expense, onClick = { if (expense) { expense = false; categoryId = null } },
                    shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Revenu") }
            }
            OutlinedTextField(label, { label = it }, label = { Text("Libellé (ex. Loyer, Netflix, Crédit auto)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            AmountField(amount, { amount = it }, label = "Montant mensuel (€)")
            OutlinedTextField(
                day, { s -> day = s.filter { it.isDigit() }.take(2) },
                label = { Text("Jour du mois (1 à 31)") }, singleLine = true,
                isError = day.isNotBlank() && (dayInt == null || dayInt !in 1..31),
                supportingText = { Text("Un 31 tombe le dernier jour des mois plus courts.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Dropdown("Catégorie", kindCats, kindCats.firstOrNull { it.id == categoryId }, { it.name }, { categoryId = it.id }, Modifier.fillMaxWidth())
            Dropdown("Portefeuille", activeWallets, activeWallets.firstOrNull { it.id == walletId }, { it.name }, { walletId = it.id }, Modifier.fillMaxWidth())
            DateField(LocalDate.ofEpochDay(startDay), { startDay = it.toEpochDay() }, label = "À partir du")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(hasEnd, { hasEnd = it })
                Text("Date de fin (crédit, engagement)")
            }
            if (hasEnd) {
                DateField(LocalDate.ofEpochDay(endDay), { endDay = it.toEpochDay() }, label = "Jusqu'au")
                if (endBeforeStart) Text("La date de fin précède la date de début.", color = MaterialTheme.colorScheme.error)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(active, { active = it })
                Spacer(Modifier.padding(6.dp))
                Text("Échéance active")
            }
            Button(
                enabled = canSave,
                onClick = {
                    val r = RecurringRuleEntity(
                        id = existing?.id ?: 0, label = label.trim(), kind = if (expense) TxKind.EXPENSE else TxKind.INCOME,
                        amountCents = cents!!, categoryId = categoryId, walletId = walletId!!, dayOfMonth = dayInt!!,
                        startEpochDay = startDay, endEpochDay = if (hasEnd) endDay else null, active = active,
                    )
                    vm.run("Échéance enregistrée", then = vm::pop) { saveRule(r) }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Enregistrer") }
        }
    }
    if (confirmDelete && existing != null) {
        ConfirmDialog(
            title = "Supprimer « ${existing.label} » ?",
            text = "Les opérations déjà créées à partir de cette échéance sont conservées. Pour arrêter temporairement, désactivez-la plutôt.",
            confirmLabel = "Supprimer",
            onConfirm = { vm.run("Échéance supprimée", then = vm::pop) { deleteRule(existing.id) } },
            onDismiss = { confirmDelete = false },
        )
    }
}
