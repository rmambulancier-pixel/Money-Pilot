package app.moneypilot.ui.screens

import app.moneypilot.ui.components.screenBg
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.Money
import app.moneypilot.domain.SavingsPlan
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.Tab
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.theme.HeroEnd
import app.moneypilot.ui.theme.HeroEndDark
import app.moneypilot.ui.theme.IncomeGreen
import app.moneypilot.ui.theme.isDarkUi
import java.time.LocalDate

@Composable
fun rememberSavingsPlan(vm: MainViewModel): SavingsPlan.Plan {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cycle by vm.cycle.collectAsStateWithLifecycle()
    val forecasts = rememberForecasts(vm)
    val lowest = forecasts.householdOrSingle()?.min?.balanceCents
    val state = androidx.compose.runtime.produceState(SavingsPlan.Plan(emptyList()), wallets, cats, txs, lowest, cycle) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            SavingsPlan.build(wallets, cats, txs, LocalDate.now(), lowest, cycle.paydays)
        }
    }
    return state.value
}

@Composable
fun SavingsPlanScreen(vm: MainViewModel) {
    val plan = rememberSavingsPlan(vm)
    val ctx = LocalContext.current
    fun act(i: SavingsPlan.Idea) {
        when (i.action) {
            SavingsPlan.Action.SUBSCRIPTIONS -> vm.push(Route.Subscriptions)
            SavingsPlan.Action.STATS -> vm.selectTab(Tab.STATS)
            SavingsPlan.Action.GOALS -> vm.push(Route.Goals)
            SavingsPlan.Action.FORECAST -> vm.push(Route.Forecast)
            SavingsPlan.Action.REVOLUT -> ctx.packageManager.getLaunchIntentForPackage(LiveOps.REVOLUT_PACKAGE)
                ?.let { ctx.startActivity(it) } ?: vm.toast("Application Revolut introuvable")
            SavingsPlan.Action.LINK -> i.link?.let { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it))) } }
            SavingsPlan.Action.NONE -> Unit
        }
    }
    Scaffold(topBar = { BackTopBar("Économies", vm::pop) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().screenBg().padding(pad)) {
            item {
                val dark = isDarkUi()
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(24.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF16975A), if (dark) HeroEndDark else HeroEnd)))) {
                app.moneypilot.ui.components.Illustration(app.moneypilot.R.drawable.ill_piggy, 92.dp,
                    Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(10.dp))
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val w = Color.White
                    if (plan.spendLessCents > 0) {
                        Text("Économies possibles", style = MaterialTheme.typography.labelLarge, color = w.copy(alpha = 0.8f), modifier = Modifier.padding(end = 90.dp))
                        Text("${Money.format(plan.spendLessCents)} par mois", style = MaterialTheme.typography.headlineMedium, color = w)
                        Text("soit ${Money.format(plan.spendLessCents * 12)} par an" + if (plan.certainCents > 0)
                            ", dont ${Money.format(plan.certainCents)} par mois sans rien changer à ton quotidien (doublons, frais)." else ".",
                            style = MaterialTheme.typography.bodySmall, color = w.copy(alpha = 0.85f))
                    } else {
                        Text("Dépenses maîtrisées", style = MaterialTheme.typography.headlineSmall, color = w)
                        Text("Aucune dépense ne dérive par rapport à tes meilleurs mois. Les pistes ci-dessous aident à épargner et à gagner plus.",
                            style = MaterialTheme.typography.bodySmall, color = w.copy(alpha = 0.85f))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("Calculé sur tes opérations, dans le téléphone. Ce sont des repères, pas des conseils financiers.",
                        style = MaterialTheme.typography.labelSmall, color = w.copy(alpha = 0.7f))
                }
                }
            }
            SavingsPlan.Section.entries.forEach { section ->
                val ideas = plan.of(section)
                if (ideas.isEmpty()) return@forEach
                item { SectionTitle(section.title) }
                items(ideas, key = { section.name + it.title }) { i -> IdeaCard(i) { act(i) } }
            }
            if (plan.ideas.isEmpty()) item {
                Text("Pas encore assez d'historique : il faut au moins trois mois d'opérations.", Modifier.padding(16.dp))
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun IdeaCard(i: SavingsPlan.Idea, onAction: () -> Unit) {
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(i.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (i.monthlyCents > 0) Column(horizontalAlignment = Alignment.End) {
                Text("${Money.format(i.monthlyCents)}/mois", style = MaterialTheme.typography.titleSmall,
                    color = if (isDarkUi()) app.moneypilot.ui.theme.IncomeGreenDark else IncomeGreen)
                Text("${Money.format(i.yearlyCents)}/an", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (i.certain) Text("Gain sûr", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        Text(i.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val label = when (i.action) {
            SavingsPlan.Action.SUBSCRIPTIONS -> "Voir les abonnements"
            SavingsPlan.Action.STATS -> "Voir dans les stats"
            SavingsPlan.Action.REVOLUT -> "Ouvrir Revolut"
            SavingsPlan.Action.GOALS -> "Créer un objectif"
            SavingsPlan.Action.FORECAST -> "Voir le solde prévu"
            SavingsPlan.Action.LINK -> "Ouvrir le site"
            SavingsPlan.Action.NONE -> null
        }
        if (label != null) TextButton(onClick = onAction, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(label) }
    }
}
