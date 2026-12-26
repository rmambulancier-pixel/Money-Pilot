package app.moneypilot.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.domain.Insights
import app.moneypilot.domain.Money
import app.moneypilot.domain.People
import app.moneypilot.domain.Subscriptions
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.SectionTitle
import java.time.LocalDate

private fun LocalDate.dm() = "$dayOfMonth/$monthValue"

@Composable
fun SubscriptionsScreen(vm: MainViewModel) {
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val rep = remember(txs, cats) { Subscriptions.detect(txs, cats, today) }
    val names = remember(cats) { cats.associate { it.id to it.name } }
    var cancel by remember { mutableStateOf<Subscriptions.Sub?>(null) }

    Scaffold(topBar = { BackTopBar("Abonnements", vm::pop) }) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Card(Modifier.fillMaxWidth().padding(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("${rep.subs.size} abonnement(s) actif(s)", style = MaterialTheme.typography.labelLarge)
                        Text("${Money.format(rep.monthlyCents)} par mois", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("soit ${Money.format(rep.yearlyCents)} par an. Repérés d'après les prélèvements qui reviennent chaque mois " +
                            "(abonnements, assurances, énergie, frais bancaires).", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (rep.newCharges.isNotEmpty()) {
                item { SectionTitle("À vérifier") }
                items(rep.newCharges, key = { "n${it.label}${it.date}" }) { n ->
                    ListItem(
                        headlineContent = { Text(n.label) },
                        supportingContent = {
                            Text(n.sameServiceAs?.let { "Le ${n.date.dm()}, en plus de « ${it.label.take(30)} » à ${Money.format(it.amountCents)} : deux abonnements actifs chez le même service ?" }
                                ?: "Nouveau prélèvement le ${n.date.dm()} : nouvel abonnement, ou achat ponctuel ?",
                                color = if (n.sameServiceAs != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        trailingContent = { Text(Money.format(n.amountCents)) },
                    )
                }
            }
            val byCat = rep.subs.groupBy { it.categoryId?.let { id -> names[id] } ?: "Autres" }
            byCat.forEach { (cat, l) ->
                item { SectionTitle("$cat · ${Money.format(l.sumOf { it.amountCents })} / mois") }
                items(l, key = { "s${it.key}${it.amountCents}" }) { s ->
                    ListItem(
                        headlineContent = { Text(app.moneypilot.domain.Text.prettyLabel(s.label), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                        supportingContent = {
                            Column {
                                Text("Depuis ${s.firstDate.dm()} · dernier le ${s.lastDate.dm()} · prochain vers le ${s.nextDate.dm()}", style = MaterialTheme.typography.bodySmall)
                                Text("${Money.format(s.yearlyCents)} par an", style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { cancel = s }) { Text("Résilier") }
                            }
                        },
                        trailingContent = { Text(Money.format(s.amountCents), style = MaterialTheme.typography.titleSmall) },
                    )
                }
            }
            if (rep.subs.isEmpty()) item {
                Text("Aucun abonnement repéré : il faut au moins deux prélèvements mensuels identiques, classés en abonnements, assurances, énergie ou frais bancaires.",
                    Modifier.padding(16.dp))
            }
        }
    }
    cancel?.let { s -> CancellationDialog(s.label, s.categoryId?.let { names[it] }, null) { cancel = null } }
}

@Composable
fun PeopleScreen(vm: MainViewModel) {
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val people = remember(txs, wallets, cats) { People.compute(wallets, txs, today, cats = cats) }
    var open by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = { BackTopBar("Proches", vm::pop) }) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Text("Ce que tu as versé à chacun et reçu de lui sur 12 mois, d'après les virements de tes comptes. " +
                    "Le compte joint n'est pas compté : ce qui y entre est dans « Qui alimente » (Stats).",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (people.isEmpty()) item { Text("Aucun virement entre particuliers trouvé.", Modifier.padding(16.dp)) }
            items(people, key = { it.key }) { p ->
                Column(Modifier.fillMaxWidth().clickable { open = if (open == p.key) null else p.key }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text(when {
                            p.balanceCents == 0L -> "à égalité"
                            p.balanceCents > 0 -> "versé ${Money.format(p.balanceCents)} de plus"
                            else -> "reçu ${Money.format(-p.balanceCents)} de plus"
                        }, style = MaterialTheme.typography.bodySmall, color = if (p.balanceCents == 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    Text("Versé ${Money.format(p.sentCents)} · reçu ${Money.format(p.receivedCents)} · ${p.count} virement(s), dernier le ${p.lastDate.dm()}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (open == p.key) {
                        (p.sentByMonth.keys + p.receivedByMonth.keys).distinct().sortedDescending().forEach { m ->
                            Text("  ${Insights.monthName(m)} ${m.year} : versé ${Money.format(p.sentByMonth[m] ?: 0)}, reçu ${Money.format(p.receivedByMonth[m] ?: 0)}",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
