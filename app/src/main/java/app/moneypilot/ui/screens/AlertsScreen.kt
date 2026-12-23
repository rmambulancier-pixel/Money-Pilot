package app.moneypilot.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.domain.Alerts
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.Tab
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.components.MpIcons
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.theme.isDarkUi
import java.time.LocalDate

/** Alertes calculées hors du fil d'affichage (la prévision du foyer y est rejouée). */
@Composable
fun rememberAlerts(vm: MainViewModel): List<Alerts.Alert> {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val budgets by vm.budgets.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val links by vm.bankLinks.collectAsStateWithLifecycle()
    val cycle by vm.cycle.collectAsStateWithLifecycle()
    val paie by vm.mesHeures.collectAsStateWithLifecycle()
    val tableau by vm.tableau.collectAsStateWithLifecycle()
    val coffre by vm.coffrePayments.collectAsStateWithLifecycle()
    return androidx.compose.runtime.produceState(emptyList<Alerts.Alert>(), wallets, cats, txs, budgets, rules, links, cycle, paie, tableau, coffre) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            Alerts.list(wallets, cats, txs, budgets, rules, links, LocalDate.now(), System.currentTimeMillis(), cycle, paie,
                vm.settings?.echeancierExclus.orEmpty(), tableau?.situation, tableau?.possibles.orEmpty(), tableau?.prevoir, coffre)
        }
    }.value
}

@Composable
fun levelColor(l: Alerts.Level): Color = when (l) {
    Alerts.Level.URGENT -> if (isDarkUi()) Color(0xFFFF6B6B) else Color(0xFFD93A3A)
    Alerts.Level.WATCH -> if (isDarkUi()) Color(0xFFFFB547) else Color(0xFFD9822B)
    Alerts.Level.INFO -> MaterialTheme.colorScheme.primary
}

private fun icon(k: Alerts.Kind): ImageVector = when (k) {
    Alerts.Kind.RHYTHM, Alerts.Kind.FORECAST, Alerts.Kind.FUNDS -> Icons.Filled.Warning
    Alerts.Kind.BILL, Alerts.Kind.PAY, Alerts.Kind.RETURNED, Alerts.Kind.PLANNED -> MpIcons.Calendar
    Alerts.Kind.BUDGET -> MpIcons.BarChart
    Alerts.Kind.PRICE, Alerts.Kind.DUPLICATE -> MpIcons.Sparkle
    Alerts.Kind.SAVINGS -> MpIcons.Flag
    Alerts.Kind.BANK -> MpIcons.Bank
}

fun alertsSummary(list: List<Alerts.Alert>): String = Alerts.summary(list)

/** Carte compacte de l'accueil : un compteur, une ligne de résumé, un accès à la page. */
@Composable
fun AlertsSummaryCard(list: List<Alerts.Alert>, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    if (list.isEmpty()) return
    val worst = list.minOf { it.level.ordinal }.let { Alerts.Level.entries[it] }
    val color = levelColor(worst)
    MpCard(modifier, onClick = onOpen, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Text("${list.size}", style = MaterialTheme.typography.titleMedium, color = color)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (worst == Alerts.Level.URGENT) list.first().title else "${list.size} point${if (list.size > 1) "s" else ""} à surveiller",
                    style = MaterialTheme.typography.titleSmall, color = if (worst == Alerts.Level.URGENT) color else MaterialTheme.colorScheme.onSurface)
                Text(alertsSummary(list), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun AlertsScreen(vm: MainViewModel) {
    val list = rememberAlerts(vm)
    fun open(a: Alerts.Alert) = when (a.kind) {
        Alerts.Kind.RHYTHM, Alerts.Kind.RETURNED -> vm.push(Route.Foyer)
        Alerts.Kind.PLANNED -> vm.push(Route.Prevoir)
        Alerts.Kind.BUDGET -> vm.selectTab(Tab.BUDGETS)
        Alerts.Kind.PRICE, Alerts.Kind.DUPLICATE -> vm.push(Route.Subscriptions)
        Alerts.Kind.FORECAST, Alerts.Kind.FUNDS -> vm.push(Route.Forecast)
        Alerts.Kind.BILL -> vm.push(Route.Schedule)
        Alerts.Kind.SAVINGS -> vm.push(Route.Wallets)
        Alerts.Kind.BANK -> vm.push(Route.Bank)
        Alerts.Kind.PAY -> vm.push(Route.Plan)
    }
    fun action(k: Alerts.Kind) = when (k) {
        Alerts.Kind.RHYTHM, Alerts.Kind.RETURNED -> "Voir le budget du foyer"
        Alerts.Kind.PLANNED -> "Voir les dépenses à prévoir"
        Alerts.Kind.BUDGET -> "Voir les budgets"
        Alerts.Kind.PRICE, Alerts.Kind.DUPLICATE -> "Voir les abonnements"
        Alerts.Kind.FORECAST, Alerts.Kind.FUNDS -> "Voir le solde prévu"
        Alerts.Kind.BILL -> "Voir les échéances"
        Alerts.Kind.PAY -> "Voir le salaire attendu"
        Alerts.Kind.SAVINGS -> "Voir les comptes"
        Alerts.Kind.BANK -> "Renouveler l'accès"
    }
    Scaffold(topBar = { BackTopBar("Alertes", vm::pop) }) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (list.isEmpty()) item {
                MpCard(Modifier.fillMaxWidth().padding(16.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        app.moneypilot.ui.components.Illustration(app.moneypilot.R.drawable.ill_shield, 120.dp)
                        Text("Rien à signaler", style = MaterialTheme.typography.titleMedium)
                        Text("Budgets tenus, aucun risque de découvert, aucun prélèvement suspect.", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Alerts.Level.entries.forEach { l ->
                        val c = list.count { it.level == l }
                        MpCard(Modifier.weight(1f), padding = 12.dp) {
                            Text("$c", style = MaterialTheme.typography.headlineSmall, color = if (c > 0) levelColor(l) else MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(l.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Alerts.Level.entries.forEach { level ->
                val group = list.filter { it.level == level }
                if (group.isEmpty()) return@forEach
                item { SectionTitle(level.label) }
                items(group, key = { it.key }) { a ->
                    val color = levelColor(a.level)
                    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
                        Row(verticalAlignment = Alignment.Top) {
                            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                Icon(icon(a.kind), null, tint = color, modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(a.title, style = MaterialTheme.typography.titleSmall)
                                Text(a.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                a.ratio?.let { r ->
                                    LinearProgressIndicator(progress = { (1f / r).coerceIn(0f, 1f) }, color = MaterialTheme.colorScheme.primary,
                                        trackColor = color.copy(alpha = 0.5f), drawStopIndicator = {},
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(6.dp).clip(RoundedCornerShape(3.dp)))
                                }
                                TextButton(onClick = { open(a) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(action(a.kind)) }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
