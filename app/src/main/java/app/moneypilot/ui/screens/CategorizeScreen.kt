package app.moneypilot.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.Money
import app.moneypilot.domain.Uncategorized
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.components.BackTopBar

/**
 * Catégorisation en masse : une ligne par marchand, un choix s'applique à toutes ses opérations
 * et devient une règle pour les suivantes.
 */
@Composable
fun CategorizeScreen(vm: MainViewModel) {
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val groups = remember(txs) { Uncategorized.groups(txs) }
    var picking by remember { mutableStateOf<Uncategorized.Group?>(null) }

    Scaffold(topBar = { BackTopBar("À catégoriser", vm::pop) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Text(
                    if (groups.isEmpty()) "Tout est catégorisé."
                    else "${groups.sumOf { it.count }} opérations, ${groups.size} marchands. Un choix s'applique à toutes les opérations du marchand et à celles qui arriveront.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(groups, key = { "${it.key}|${it.expense}" }) { g ->
                ListItem(
                    headlineContent = { Text(g.label) },
                    supportingContent = { Text("${g.count} opération${if (g.count > 1) "s" else ""} · ${if (g.expense) "dépense" else "revenu"}") },
                    trailingContent = { Text(Money.format(g.totalCents)) },
                    modifier = Modifier.clickable { picking = g },
                )
            }
        }
    }
    picking?.let { g ->
        val options = cats.filter { !it.archived && it.kind == (if (g.expense) CategoryKind.EXPENSE else CategoryKind.INCOME) }
        AlertDialog(
            onDismissRequest = { picking = null },
            title = { Text(g.label) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    options.forEach { c ->
                        TextButton(onClick = {
                            picking = null
                            vm.run { val n = categorizeMerchant(g.key, c.id); vm.toast("$n opération(s) classée(s) en ${c.name}") }
                        }) { Text(c.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Annuler") } },
        )
    }
}
