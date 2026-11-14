package app.moneypilot.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.Money
import app.moneypilot.domain.PeriodType
import app.moneypilot.domain.StatsEngine
import app.moneypilot.domain.TxKind
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.components.MonthSelector
import app.moneypilot.ui.components.MpIcons
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.SplitBar
import app.moneypilot.ui.components.StatCard
import app.moneypilot.ui.components.fr
import app.moneypilot.ui.components.frShort
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.TimeUnit

/** Barre « Saisir ou demander » : texte, voix (reconnaissance du téléphone, hors ligne de préférence). */
@Composable
fun QuickInputBar(vm: MainViewModel) {
    var text by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { spoken ->
                vm.submitQuickInput(spoken)
            }
        }
    }
    val speechIntent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Ex. « 12,50 courses Carrefour » ou « combien ce mois ? »")
        }
    }
    val canSpeak = remember { speechIntent.resolveActivity(context.packageManager) != null }
    val send = { vm.submitQuickInput(text); text = "" }

    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text("Saisir une dépense ou poser une question…") },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
        trailingIcon = {
            Row {
                if (canSpeak) IconButton(onClick = { speech.launch(speechIntent) }) { Icon(MpIcons.Mic, "Dicter") }
                if (text.isNotBlank()) IconButton(onClick = send) { Icon(Icons.AutoMirrored.Filled.Send, "Envoyer") }
            }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
fun HomeScreen(vm: MainViewModel, lastBackupAt: Long) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val budgets by vm.budgets.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val goals by vm.goals.collectAsStateWithLifecycle()
    val chat by vm.chat.collectAsStateWithLifecycle()
    val month by vm.month.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val isCurrentMonth = month == YearMonth.from(today)

    val balances = remember(wallets, txs) { FinanceEngine.balances(wallets, txs) }
    val available = remember(wallets, txs) { FinanceEngine.availableBalance(wallets, txs) }
    val total = remember(wallets, txs) { FinanceEngine.totalBalance(wallets, txs) }
    val forecast = remember(txs, rules, month) { FinanceEngine.forecast(txs, rules, month) }
    val upcoming = remember(rules, txs) { FinanceEngine.upcoming(rules, txs, today) }
    val budgetAlerts = remember(budgets, txs, month) {
        FinanceEngine.budgetStatuses(budgets, txs, month).filter { it.ratio >= 0.8f }.sortedByDescending { it.ratio }
    }
    val needsWants = remember(txs, cats, month) {
        StatsEngine.needsWants(txs, cats, StatsEngine.range(PeriodType.MONTH, month.atDay(1)))
    }
    val activeGoals = remember(goals, wallets, txs) {
        goals.filter { !it.archived }.map { StatsEngine.goalProgress(it, wallets, txs, today) }
    }
    val catName = remember(cats) { cats.associate { it.id to it.name } }
    val daysSinceBackup = if (lastBackupAt == 0L) null else TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - lastBackupAt)
    val hasData = txs.isNotEmpty()

    LazyColumn(Modifier.fillMaxSize()) {
        item { QuickInputBar(vm) }

        if (chat.isNotEmpty()) {
            items(chat) { c ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.question, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                            IconButton(onClick = vm::clearChat, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.Close, "Effacer", Modifier.size(16.dp)) }
                        }
                        Text(c.answer, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } else if (!hasData) {
            item {
                Text("Exemples : « 12,50 courses Carrefour hier », « essence 60 », « combien j'ai dépensé ce mois ? »",
                    Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (chat.isEmpty() && hasData) {
            item {
                LazyRow(Modifier.padding(vertical = 2.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Combien ce mois ?", "Par jour ?", "Reste à vivre ?", "Comparé au mois dernier ?", "Où part mon argent ?")) { q ->
                        AssistChip(onClick = { vm.submitQuickInput(q) }, label = { Text(q) })
                    }
                }
            }
        }

        if (daysSinceBackup == null || daysSinceBackup > 14) {
            item {
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { vm.push(Route.Backup) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text(
                            if (daysSinceBackup == null) "Aucune sauvegarde. Une désinstallation effacerait tout. Appuyez pour sauvegarder."
                            else "Dernière sauvegarde il y a $daysSinceBackup jours. Appuyez pour sauvegarder.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }

        // Bilan du mois précédent, mis en avant pendant la première semaine du mois.
        if (today.dayOfMonth <= 7 && hasData) {
            item {
                val prev = YearMonth.from(today).minusMonths(1)
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { vm.push(Route.Recap(prev)) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(MpIcons.Sparkle, null)
                        Spacer(Modifier.padding(4.dp))
                        Text("Voir le bilan de ${prev.fr().lowercase()}", style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }

        item { MonthSelector(month) { vm.month.value = it } }

        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isCurrentMonth) {
                    val perDay = StatsEngine.safePerDay(forecast.projectedCents, today)
                    val daysLeft = month.lengthOfMonth() - today.dayOfMonth + 1
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("Sûr à dépenser par jour", style = MaterialTheme.typography.labelLarge)
                            Text(Money.format(perDay), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                            Text("pendant $daysLeft jour${if (daysLeft > 1) "s" else ""}, échéances à venir déduites",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCard("Disponible", Money.format(available), Modifier.weight(1f), subtitle = "hors épargne")
                    StatCard("Total", Money.format(total), Modifier.weight(1f), subtitle = "tous comptes")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCard("Revenus", Money.format(forecast.summary.incomeCents), Modifier.weight(1f), color = incomeColor())
                    StatCard("Dépenses", Money.format(forecast.summary.expenseCents), Modifier.weight(1f), color = expenseColor())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCard("Reste à vivre constaté", Money.format(forecast.realCents), Modifier.weight(1f),
                        color = if (forecast.realCents < 0) expenseColor() else incomeColor())
                    StatCard("Reste à vivre prévu", Money.format(forecast.projectedCents), Modifier.weight(1f),
                        color = if (forecast.projectedCents < 0) expenseColor() else incomeColor(), subtitle = "avec échéances")
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { vm.push(Route.TxEditor(expense = true)) }, Modifier.weight(1f)) { Text("Dépense") }
                FilledTonalButton(onClick = { vm.push(Route.TxEditor(expense = false)) }, Modifier.weight(1f)) { Text("Revenu") }
                FilledTonalButton(onClick = { vm.push(Route.TransferEditor()) }, Modifier.weight(1f)) { Text("Virement") }
            }
        }

        if (needsWants.total > 0) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Besoins ${Money.format(needsWants.needsCents)}", style = MaterialTheme.typography.bodySmall)
                        Text("Envies ${Money.format(needsWants.wantsCents)} (${needsWants.wantsPct} %)", style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(4.dp))
                    SplitBar(listOf(
                        needsWants.needsCents to MaterialTheme.colorScheme.primary,
                        needsWants.wantsCents to MaterialTheme.colorScheme.tertiary,
                        needsWants.uncategorizedCents to MaterialTheme.colorScheme.outline,
                    ))
                }
            }
        }

        item { SectionTitle("Portefeuilles") }
        items(wallets.filter { !it.archived }, key = { "w${it.id}" }) { w ->
            ListItem(
                headlineContent = { Text(w.name) },
                supportingContent = { Text(w.type.label) },
                trailingContent = { Text(Money.format(balances[w.id] ?: 0L), style = MaterialTheme.typography.titleMedium) },
                modifier = Modifier.clickable { vm.push(Route.Wallets) },
            )
        }

        if (activeGoals.isNotEmpty()) {
            item { SectionTitle("Objectifs") }
            items(activeGoals, key = { "g${it.goal.id}" }) { g ->
                Column(Modifier.fillMaxWidth().clickable { vm.push(Route.Goals) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(g.goal.name)
                        Text("${Money.format(g.savedCents)} / ${Money.format(g.goal.targetCents)}")
                    }
                    LinearProgressIndicator(progress = { g.ratio }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                }
            }
        }

        if (upcoming.isNotEmpty()) {
            item { SectionTitle("Prochaines échéances") }
            items(upcoming, key = { "u${it.rule.id}-${it.date}" }) { o ->
                ListItem(
                    headlineContent = { Text(o.rule.label) },
                    supportingContent = { Text(o.date.frShort()) },
                    trailingContent = {
                        Text(Money.format(o.signedAmountCents, signed = true),
                            color = if (o.rule.kind == TxKind.INCOME) incomeColor() else expenseColor())
                    },
                    modifier = Modifier.clickable { vm.push(Route.Schedule) },
                )
            }
        }

        if (budgetAlerts.isNotEmpty()) {
            item { SectionTitle("Budgets à surveiller") }
            items(budgetAlerts, key = { "b${it.categoryId}" }) { b ->
                Column(Modifier.fillMaxWidth().clickable { vm.selectTab(app.moneypilot.ui.Tab.BUDGETS) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(catName[b.categoryId] ?: "?")
                        Text("${Money.format(b.spentCents)} / ${Money.format(b.limitCents)}",
                            color = if (b.exceeded) expenseColor() else MaterialTheme.colorScheme.onSurface)
                    }
                    LinearProgressIndicator(
                        progress = { b.ratio.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        color = if (b.exceeded) expenseColor() else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
