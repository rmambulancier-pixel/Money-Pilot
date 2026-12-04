package app.moneypilot.ui.screens

import app.moneypilot.ui.components.screenBg
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.domain.Insights
import app.moneypilot.domain.Money
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.components.AmountField
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.SplitBar
import java.time.LocalDate

@Composable
fun CoachScreen(vm: MainViewModel) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val budgets by vm.budgets.collectAsStateWithLifecycle()
    val rep = remember(wallets, cats, txs, budgets) { Insights.report(wallets, cats, txs, budgets, LocalDate.now()) }
    val h = rep.health
    val borrower = remember(wallets, cats, txs) { app.moneypilot.domain.BorrowerProfile.compute(wallets, cats, txs, LocalDate.now()) }
    val catName = remember(cats) { cats.associate { it.id to it.name } }
    val rules by vm.rules.collectAsStateWithLifecycle()
    val ruleKeys = remember(rules) { rules.map { app.moneypilot.domain.Text.merchantKey(it.label) }.toSet() }
    fun toRule(r: Insights.Recurring) = app.moneypilot.data.db.RecurringRuleEntity(
        label = r.label.take(60), kind = app.moneypilot.domain.TxKind.EXPENSE, amountCents = r.monthlyCents, categoryId = r.categoryId,
        walletId = r.walletId, dayOfMonth = r.dayOfMonth, startEpochDay = LocalDate.now().withDayOfMonth(1).toEpochDay())
    var cancel by remember { mutableStateOf<Triple<String, Long?, Insights.PriceChange?>?>(null) }
    var monthly by rememberSaveable { mutableStateOf("") }
    var years by rememberSaveable { mutableStateOf(10) }
    var rate by rememberSaveable { mutableStateOf("3") }

    Scaffold(topBar = { BackTopBar("Coach", vm::pop) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().screenBg().padding(pad).imePadding()) {
            item {
                Card(Modifier.fillMaxWidth().padding(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Santé financière", style = MaterialTheme.typography.labelLarge)
                        Text("${h.score} / 100", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                        LinearProgressIndicator(progress = { h.score / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
                        Text(if (h.months == 0) "Pas encore de mois complet à analyser."
                            else "Calculé sur ${h.period}, les derniers mois complets : le mois en cours n'est pas compté. " +
                                "Barème : taux d'épargne (40 pts), matelas de sécurité (30), poids des charges essentielles (15), budgets tenus (15).",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (h.months > 0) item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Par mois en moyenne : ${Money.format(h.avgIncomeCents)} de revenus, ${Money.format(h.avgExpenseCents)} de dépenses, " +
                        "${Money.format(h.avgSavedCents, signed = true)} de côté" + (h.savingsRatePct?.let { " ($it %)" } ?: "") +
                        if (h.avgInvestedCents > 0) ", dont ${Money.format(h.avgInvestedCents)} investis." else ".")
                    Text("Mois par mois", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                    h.monthly.forEach { f ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(Insights.monthName(f.month).replaceFirstChar { it.uppercase() } + " ${f.month.year}", style = MaterialTheme.typography.bodyMedium)
                                Text("Entrées ${Money.format(f.incomeCents)} · sorties ${Money.format(f.expenseCents)}" +
                                    if (f.investedCents > 0) " · épargné ${Money.format(f.investedCents)}" else "",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(Money.format(f.netCents, signed = true), fontWeight = FontWeight.SemiBold,
                                color = if (f.netCents < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        }
                    }
                    Text("Les virements entre tes comptes ne sont comptés ni en entrée ni en sortie. Les versements reçus d'autres personnes (conjoint, remboursements) sont des entrées. " +
                        "Si un mois paraît faux, cherche une grosse opération mal classée dans Opérations.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Matelas de sécurité : ${Money.format(h.savingsBalanceCents)}" +
                        (h.emergencyMonths?.let { ", soit ${"%.1f".format(it).replace('.', ',')} mois de dépenses essentielles." } ?: "."))
                    if (h.needsPct != null) {
                        Text("Règle 50/30/20 : besoins ${h.needsPct} %, envies ${h.wantsPct} %, épargne ${h.savingsRatePct} % (repère : 50 / 30 / 20).",
                            style = MaterialTheme.typography.bodyMedium)
                        SplitBar(listOf(
                            h.avgNeedsCents to MaterialTheme.colorScheme.primary,
                            h.avgWantsCents to MaterialTheme.colorScheme.tertiary,
                            h.avgSavedCents.coerceAtLeast(0) to MaterialTheme.colorScheme.secondary,
                        ))
                    }
                }
            }
            val flows = Insights.savingsFlows(wallets, txs, LocalDate.now())
            if (flows.isNotEmpty()) {
                item { SectionTitle("Ton épargne : ce qui reste vraiment") }
                item {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        flows.forEach { f ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(Insights.monthName(f.month).replaceFirstChar { it.uppercase() } + " ${f.month.year}", style = MaterialTheme.typography.bodyMedium)
                                    Text("Mis de côté ${Money.format(f.inCents)} · repris ${Money.format(f.outCents)} (${f.withdrawals} fois)",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(Money.format(f.keptCents, signed = true), fontWeight = FontWeight.SemiBold,
                                    color = if (f.keptCents <= 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            }
                        }
                        val kept = flows.sumOf { it.keptCents }; val put = flows.sumOf { it.inCents }
                        Text(if (put > 0 && kept * 10 < put) "Sur ${flows.size} mois, ${Money.format(put)} mis de côté mais seulement ${Money.format(kept)} gardés. " +
                            "Les arrondis ne servent que si l'argent y reste : fixe-toi une règle (pas de retrait avant le 25, par exemple) ou bloque un montant dans un coffre séparé."
                            else "Sur ${flows.size} mois : ${Money.format(kept, signed = true)} gardés sur ${Money.format(put)} mis de côté.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item { SectionTitle("Priorités, dans l'ordre") }
            items(rep.advice) { a ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(a.title, style = MaterialTheme.typography.titleSmall)
                        Text(a.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (rep.budgetSuggestions.isNotEmpty()) item {
                Button(onClick = { vm.run { val n = applyBudgetSuggestions(rep.budgetSuggestions); vm.toast("$n budget(s) créé(s) : ajuste-les dans l'onglet Budgets") } },
                    modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("Créer ${rep.budgetSuggestions.size} budgets à partir de ma moyenne") }
            }
            if (borrower.months > 0) {
                item { SectionTitle("Profil emprunteur") }
                item {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${borrower.verdict} : ${borrower.good} critère(s) au vert sur ${borrower.rated}", style = MaterialTheme.typography.titleMedium)
                        Text("Ce qu'un prêteur regarde sur tes relevés, calculé sur ce téléphone à partir de ${borrower.months} mois complet(s). " +
                            "Ce n'est pas une note officielle : il n'en existe pas en France, chaque banque a sa propre grille.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(borrower.criteria, key = { "b-" + it.title }) { c ->
                    val (word, color) = when (c.level) {
                        app.moneypilot.domain.BorrowerProfile.Level.GOOD -> "Bon" to MaterialTheme.colorScheme.primary
                        app.moneypilot.domain.BorrowerProfile.Level.WATCH -> "À surveiller" to MaterialTheme.colorScheme.tertiary
                        app.moneypilot.domain.BorrowerProfile.Level.BAD -> "Point faible" to MaterialTheme.colorScheme.error
                        app.moneypilot.domain.BorrowerProfile.Level.UNKNOWN -> "Inconnu" to MaterialTheme.colorScheme.outline
                    }
                    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(c.title, style = MaterialTheme.typography.titleSmall)
                                app.moneypilot.ui.components.Pill(word, color)
                            }
                            Text(c.value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(c.advice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (rep.priceIncreases.isNotEmpty()) {
                item { SectionTitle("Hausses de prix") }
                items(rep.priceIncreases, key = { "p-" + it.key }) { p ->
                    ListItem(
                        headlineContent = { Text(p.label) },
                        supportingContent = {
                            Column {
                                Text(if (p.duplicate) "${Money.format(p.beforeCents)} et ${Money.format(p.afterCents)} prélevés à moins de 3 semaines d'écart : sans doute deux abonnements actifs. Garde le bon, résilie l'autre."
                                    else "${Money.format(p.beforeCents)} → ${Money.format(p.afterCents)} depuis le " +
                                    LocalDate.ofEpochDay(p.dateEpochDay).let { "${it.dayOfMonth}/${it.monthValue}" } +
                                    ". Vérifie le contrat, fais jouer la concurrence ou résilie s'il ne sert plus.")
                                androidx.compose.material3.TextButton(onClick = { cancel = Triple(p.label, p.categoryId, p) }) { Text("Résilier") }
                            }
                        },
                        trailingContent = {
                            Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                                Text("+${p.pct} %", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                                Text("${Money.format(p.yearlyExtraCents)} / an", style = MaterialTheme.typography.bodySmall)
                            }
                        },
                    )
                }
            }
            if (rep.recurring.isNotEmpty()) {
                item { SectionTitle("Dépenses récurrentes détectées") }
                val missing = rep.recurring.filter { it.key !in ruleKeys && it.walletId > 0 }
                if (missing.isNotEmpty()) item {
                    Button(onClick = { vm.run("${missing.size} échéance(s) créée(s)") { missing.forEach { saveRule(toRule(it)) }; linkRulesToTransactions() } },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text("Créer les ${missing.size} échéances (prévisionnel et alertes)") }
                }
                items(rep.recurring, key = { it.key }) { r ->
                    ListItem(
                        headlineContent = { Text(r.label) },
                        supportingContent = {
                            Column {
                                Text((r.categoryId?.let { catName[it] } ?: "Sans catégorie") + " · ${Money.format(r.yearlyCents)} par an")
                                Row {
                                    if (r.key in ruleKeys) Text("Échéance suivie", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(top = 12.dp, end = 8.dp))
                                    else if (r.walletId > 0) androidx.compose.material3.TextButton(onClick = {
                                        vm.run("Échéance créée") { saveRule(toRule(r)); linkRulesToTransactions() }
                                    }) { Text("Créer l'échéance") }
                                    androidx.compose.material3.TextButton(onClick = { cancel = Triple(r.label, r.categoryId, null) }) { Text("Résilier") }
                                }
                            }
                        },
                        trailingContent = { Text("${Money.format(r.monthlyCents)} / mois") },
                    )
                }
            }
            item { SectionTitle("Simulateur : ce que rapporte la régularité") }
            item {
                val suggested = (h.avgIncomeCents / 10).coerceAtLeast(5000)
                val m = Money.parseEurosToCents(monthly) ?: suggested
                val r = rate.replace(',', '.').toDoubleOrNull()?.coerceIn(0.0, 15.0) ?: 3.0
                val fv = Insights.futureValue(m, r, years)
                val paid = m * 12 * years
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AmountField(monthly, { monthly = it }, label = "Versement mensuel (€), par défaut ${Money.toInput(suggested)}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(rate, { v -> rate = v.filter { it.isDigit() || it == ',' || it == '.' }.take(5) },
                            label = { Text("Rendement annuel %") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    val choices = listOf(5, 10, 20, 30)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        choices.forEachIndexed { i, y ->
                            SegmentedButton(years == y, { years = y }, SegmentedButtonDefaults.itemShape(i, choices.size)) { Text("$y ans") }
                        }
                    }
                    Text("${Money.format(m)} par mois pendant $years ans à ${r.toString().replace('.', ',')} % : ${Money.format(fv)}",
                        style = MaterialTheme.typography.titleMedium)
                    Text("dont ${Money.format(paid)} versés et ${Money.format(fv - paid)} d'intérêts. Simulation à rendement constant, sans impôts ni inflation : " +
                        "un livret réglementé est sans risque, les placements en actions rapportent plus en moyenne sur 10 ans et plus, avec un risque de perte.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
    cancel?.let { (label, catId, change) -> CancellationDialog(label, catId?.let { catName[it] }, change) { cancel = null } }
}
