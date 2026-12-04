package app.moneypilot.ui.screens

import app.moneypilot.ui.components.screenBg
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
fun CategorizeScreen(vm: MainViewModel, bank: app.moneypilot.data.bank.BankService, settings: app.moneypilot.AppSettings) {
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val groups = remember(txs) { Uncategorized.groups(txs) }
    var picking by remember { mutableStateOf<Uncategorized.Group?>(null) }
    var recat by remember { mutableStateOf<List<app.moneypilot.data.Repository.Recat>?>(null) }
    val results by vm.lookupResults.collectAsStateWithLifecycle()
    val running by vm.lookupRunning.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    var city by remember { mutableStateOf(settings.lookupCity) }
    val eligible = remember(groups) { groups.filter { it.expense && app.moneypilot.data.bank.MerchantLookup.eligible(it.label, it.key) } }
    val catId = remember(cats) { cats.filter { !it.archived }.associate { it.name to it.id } }
    val aiSug by vm.aiSuggestions.collectAsStateWithLifecycle()
    val aiRunning by vm.aiRunning.collectAsStateWithLifecycle()
    val expenseNames = remember(cats) { cats.filter { !it.archived && it.kind == CategoryKind.EXPENSE }.map { it.name } }

    Scaffold(topBar = { BackTopBar("À catégoriser", vm::pop) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().screenBg().padding(pad)) {
            item {
                Text(
                    if (groups.isEmpty()) "Tout est catégorisé."
                    else "${groups.sumOf { it.count }} opérations, ${groups.size} marchands. Un choix s'applique à toutes les opérations du marchand et à celles qui arriveront.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (groups.isNotEmpty()) item {
                androidx.compose.material3.Card(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                        Text("Aide automatique", style = MaterialTheme.typography.titleSmall)
                        Text("Recherche Internet (OpenStreetMap) : seuls le nom du commerce et la ville ci-dessous sont envoyés, de façon anonyme. " +
                            "Jamais de montant, de date, de compte ni de nom de personne. Chaque résultat est une proposition à accepter.",
                            style = MaterialTheme.typography.bodySmall)
                        androidx.compose.material3.OutlinedTextField(city, { city = it; settings.lookupCity = it }, label = { Text("Ville habituelle (facultatif)") }, singleLine = true)
                        androidx.compose.material3.Button(enabled = !running && eligible.isNotEmpty(), onClick = { vm.lookupMerchants(eligible.map { it.key }, city) }) {
                            Text(if (running) "Recherche en cours… ${results.size} / ${eligible.size}" else "Chercher ${eligible.size} commerces sur Internet")
                        }
                        androidx.compose.material3.Button(enabled = !aiRunning, onClick = {
                            vm.aiCategorize(groups.filter { it.expense }.take(40).map { it.key to it.label }, expenseNames)
                        }) {
                            Text(if (aiRunning) "L'IA du téléphone classe… ${aiSug.size}" else "Proposer avec l'IA du téléphone (rien n'est envoyé)")
                        }
                        androidx.compose.material3.OutlinedButton(onClick = { vm.run { val p = previewRecategorize(); if (p.isEmpty()) vm.toast("Rien à changer : tout l'historique suit déjà le classement actuel") else recat = p } }) {
                            Text("Revoir le classement de tout l'historique")
                        }
                        androidx.compose.material3.OutlinedButton(enabled = !syncing, onClick = { vm.rereadMerchantCodes(bank) }) {
                            Text(if (syncing) "Lecture en cours…" else "Relire les codes d'activité depuis la banque")
                        }
                    }
                }
            }
            items(groups, key = { "${it.key}|${it.expense}" }) { g ->
                val sug = if (g.expense) results[g.key] else null
                val sugId = sug?.let { catId[it.category] ?: if (it.category == "Restaurants et sorties") catId["Loisirs"] else null }
                ListItem(
                    headlineContent = { Text(g.label) },
                    supportingContent = {
                        Column {
                            Text("${g.count} opération${if (g.count > 1) "s" else ""} · ${if (g.expense) "dépense" else "revenu"}")
                            if (sug != null && sugId != null) {
                                Text("Proposition : ${sug.category} (${sug.detail})", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { vm.run { val n = categorizeGroup(g.ids, g.key, sugId); vm.toast("$n opération(s) classée(s) en ${sug.category}") } }) { Text("Accepter") }
                            } else if (g.expense && results.containsKey(g.key)) {
                                Text("Introuvable sur Internet", style = MaterialTheme.typography.bodySmall)
                            }
                            val ai = if (g.expense) aiSug[g.key] else null
                            val aiId = ai?.let { catId[it] }
                            if (ai != null && aiId != null && (sug == null || sugId != aiId)) {
                                Text("IA du téléphone : $ai", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { vm.run { val n = categorizeGroup(g.ids, g.key, aiId); vm.toast("$n opération(s) classée(s) en $ai") } }) { Text("Accepter") }
                            } else if (g.expense && aiSug.containsKey(g.key) && ai == null) {
                                Text("IA : pas sûre", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    trailingContent = { Text(Money.format(g.totalCents)) },
                    modifier = Modifier.clickable { picking = g },
                )
            }
        }
    }
    recat?.let { list ->
        val names = cats.associate { it.id to it.name }
        val total = list.sumOf { it.ids.size }
        AlertDialog(
            onDismissRequest = { recat = null },
            title = { Text("$total opération(s) changeraient de catégorie") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Les choix que tu as faits à la main restent tels quels (ils sont prioritaires). Voici ce qui bougerait :",
                        style = MaterialTheme.typography.bodySmall)
                    list.take(25).forEach { c ->
                        Text("• ${c.ids.size} × ${c.example.take(28)} : ${c.fromId?.let { names[it] } ?: "sans catégorie"} → ${names[c.toId]}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (list.size > 25) Text("… et ${list.size - 25} autre(s) groupe(s).", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { val l = list; recat = null; vm.run { val n = applyRecategorize(l); vm.toast("$n opération(s) reclassée(s)") } }) { Text("Appliquer") } },
            dismissButton = { TextButton(onClick = { recat = null }) { Text("Annuler") } },
        )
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
                            vm.run { val n = categorizeGroup(g.ids, g.key, c.id); vm.toast("$n opération(s) classée(s) en ${c.name}") }
                        }) { Text(c.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Annuler") } },
        )
    }
}
