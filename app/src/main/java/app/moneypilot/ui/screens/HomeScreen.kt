package app.moneypilot.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.Money
import app.moneypilot.domain.TxKind
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.Tab
import app.moneypilot.ui.components.MonthSelector
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.StatCard
import app.moneypilot.ui.components.frShort
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@Composable
fun HomeScreen(vm: MainViewModel, lastBackupAt: Long) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val budgets by vm.budgets.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val month by vm.month.collectAsStateWithLifecycle()

    val balances = remember(wallets, txs) { FinanceEngine.balances(wallets, txs) }
    val available = remember(wallets, txs) { FinanceEngine.availableBalance(wallets, txs) }
    val total = remember(wallets, txs) { FinanceEngine.totalBalance(wallets, txs) }
    val forecast = remember(txs, rules, month) { FinanceEngine.forecast(txs, rules, month) }
    val upcoming = remember(rules, txs) { FinanceEngine.upcoming(rules, txs, LocalDate.now()) }
    val budgetAlerts = remember(budgets, txs, month) {
        FinanceEngine.budgetStatuses(budgets, txs, month).filter { it.ratio >= 0.8f }.sortedByDescending { it.ratio }
    }
    val topExpenses = remember(txs, month) {
        FinanceEngine.expensesByCategory(txs, month).entries.sortedByDescending { it.value }.take(5)
    }
    val catName = remember(cats) { cats.associate { it.id to it.name } }
    val daysSinceBackup = if (lastBackupAt == 0L) null else TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - lastBackupAt)

    LazyColumn(Modifier.fillMaxSize()) {
        item { MonthSelector(month) { vm.month.value = it } }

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

        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { vm.push(Route.TxEditor(expense = true)) }, Modifier.weight(1f)) { Text("Dépense") }
                FilledTonalButton(onClick = { vm.push(Route.TxEditor(expense = false)) }, Modifier.weight(1f)) { Text("Revenu") }
                FilledTonalButton(onClick = { vm.push(Route.TransferEditor()) }, Modifier.weight(1f)) { Text("Virement") }
            }
        }

        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("Disponible", Money.format(available), Modifier.weight(1f), subtitle = "hors épargne")
                StatCard("Total", Money.format(total), Modifier.weight(1f), subtitle = "tous comptes")
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("Revenus du mois", Money.format(forecast.summary.incomeCents), Modifier.weight(1f), color = incomeColor())
                StatCard("Dépenses du mois", Money.format(forecast.summary.expenseCents), Modifier.weight(1f), color = expenseColor())
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard(
                    "Reste à vivre constaté", Money.format(forecast.realCents), Modifier.weight(1f),
                    color = if (forecast.realCents < 0) expenseColor() else incomeColor(),
                    subtitle = "revenus − dépenses passés",
                )
                StatCard(
                    "Reste à vivre prévu", Money.format(forecast.projectedCents), Modifier.weight(1f),
                    color = if (forecast.projectedCents < 0) expenseColor() else incomeColor(),
                    subtitle = "avec échéances restantes",
                )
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

        if (upcoming.isNotEmpty()) {
            item { SectionTitle("Prochaines échéances") }
            items(upcoming, key = { "u${it.rule.id}-${it.date}" }) { o ->
                ListItem(
                    headlineContent = { Text(o.rule.label) },
                    supportingContent = { Text(o.date.frShort()) },
                    trailingContent = {
                        Text(
                            Money.format(o.signedAmountCents, signed = true),
                            color = if (o.rule.kind == TxKind.INCOME) incomeColor() else expenseColor(),
                        )
                    },
                    modifier = Modifier.clickable { vm.selectTab(Tab.SCHEDULE) },
                )
            }
        }

        if (budgetAlerts.isNotEmpty()) {
            item { SectionTitle("Budgets à surveiller") }
            items(budgetAlerts, key = { "b${it.categoryId}" }) { b ->
                Column(Modifier.fillMaxWidth().clickable { vm.selectTab(Tab.BUDGETS) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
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

        if (topExpenses.isNotEmpty()) {
            item { SectionTitle("Principales dépenses du mois") }
            items(topExpenses, key = { "t${it.key}" }) { (catId, cents) ->
                ListItem(
                    headlineContent = { Text(catId?.let { catName[it] } ?: "Sans catégorie") },
                    trailingContent = { Text(Money.format(cents)) },
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
