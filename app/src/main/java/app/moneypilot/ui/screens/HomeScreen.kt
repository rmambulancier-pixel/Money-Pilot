package app.moneypilot.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShoppingCart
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
fun HomeScreen(vm: MainViewModel, lastBackupAt: Long, bankConfigured: Boolean, settings: app.moneypilot.AppSettings, onSyncNow: () -> Unit) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val budgets by vm.budgets.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val goals by vm.goals.collectAsStateWithLifecycle()
    val chat by vm.chat.collectAsStateWithLifecycle()
    val links by vm.bankLinks.collectAsStateWithLifecycle()
    val reviews by vm.pendingReviews.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val pendingOps by vm.pendingOps.collectAsStateWithLifecycle()
    val liveOps by vm.liveOps.collectAsStateWithLifecycle()
    val month by vm.month.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val liveUncovered = remember(liveOps, txs, pendingOps) { app.moneypilot.domain.LiveOps.uncovered(liveOps, txs, pendingOps.values.flatten(), today) }
    val forecasts = rememberForecasts(vm)
    val pilot = remember(wallets, txs, forecasts) { app.moneypilot.domain.SavingsPilot.suggest(wallets, txs, forecasts.householdOrSingle(), today) }
    var pilotDone by remember { mutableStateOf(settings.savingsPilotDone) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val period = app.moneypilot.ui.components.rememberPeriod(vm, month)
    val isCurrentMonth = today in period

    val balances = remember(wallets, txs) { FinanceEngine.balances(wallets, txs) }
    val available = remember(wallets, txs) { FinanceEngine.availableBalance(wallets, txs) }
    val total = remember(wallets, txs) { FinanceEngine.totalBalance(wallets, txs) }
    val forecast = remember(txs, rules, period) { FinanceEngine.forecast(txs, rules, period, today) }
    val upcoming = remember(rules, txs) { FinanceEngine.upcoming(rules, txs, today, hideMissed = true) }
    val missed = remember(rules, txs) { FinanceEngine.missed(rules, txs, today) }
    val budgetAlerts = remember(budgets, txs, period) {
        FinanceEngine.budgetStatuses(budgets, txs, period).filter { it.ratio >= 0.8f }.sortedByDescending { it.ratio }
    }
    val needsWants = remember(txs, cats, period) {
        StatsEngine.needsWants(txs, cats, period)
    }
    val activeGoals = remember(goals, wallets, txs) {
        goals.filter { !it.archived }.map { StatsEngine.goalProgress(it, wallets, txs, today) }
    }
    val catName = remember(cats) { cats.associate { it.id to it.name } }
    val daysSinceBackup = if (lastBackupAt == 0L) null else TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - lastBackupAt)
    val hasData = txs.isNotEmpty()
    val cycleCfg by vm.cycle.collectAsStateWithLifecycle()
    val alerts = remember(wallets, cats, txs, budgets, rules, links, cycleCfg) {
        app.moneypilot.domain.Alerts.compute(wallets, cats, txs, budgets, rules, links, today, System.currentTimeMillis(), cycleCfg)
    }
    val coach = remember(wallets, cats, txs, budgets) { app.moneypilot.domain.Insights.report(wallets, cats, txs, budgets, today) }
    val merges = remember(wallets, txs, links) { app.moneypilot.domain.WalletMerge.suggestions(wallets, txs, links) }

    var crashed by remember { mutableStateOf(app.moneypilot.diag.Diagnostics.lastCrash(ctx) != null) }
    LazyColumn(Modifier.fillMaxSize()) {
        item { QuickInputBar(vm) }
        if (crashed) item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(12.dp)) {
                    Text("MoneyPilot s'est arrêtée la dernière fois.", style = MaterialTheme.typography.titleSmall)
                    Text("Le rapport (sans montant) permet de corriger la cause.", style = MaterialTheme.typography.bodySmall)
                    Row {
                        androidx.compose.material3.TextButton(onClick = { vm.push(Route.Report) }) { Text("Envoyer le rapport") }
                        androidx.compose.material3.TextButton(onClick = { app.moneypilot.diag.Diagnostics.clearCrash(ctx); crashed = false }) { Text("Ignorer") }
                    }
                }
            }
        }

        if (chat.isNotEmpty()) {
            items(chat) { c ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.question, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                            IconButton(onClick = vm::clearChat, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.Close, "Effacer", Modifier.size(16.dp)) }
                        }
                        Text(c.answer, style = MaterialTheme.typography.bodyMedium)
                        if (c.byAi) Text("Réponse de l'IA du téléphone, à partir des totaux de l'app : peut se tromper.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

        // ---- Banque : synchro, vérifications en attente, consentements à renouveler ----
        if (bankConfigured && links.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val last = links.mapNotNull { it.lastSyncMillis }.maxOrNull()
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MpIcons.Bank, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.padding(4.dp))
                    Text(
                        when {
                            syncing -> "Synchronisation des comptes…"
                            last == null -> "Comptes bancaires jamais synchronisés"
                            else -> "Comptes synchronisés il y a " + ago(now - last)
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                    )
                    androidx.compose.material3.TextButton(enabled = !syncing, onClick = onSyncNow) { Text("Actualiser") }
                }
            }
            if (liveUncovered.isNotEmpty()) item {
                var open by remember { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { open = !open }) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Paiements en direct : ${liveUncovered.size}, ${Money.format(liveUncovered.sumOf { it.amountCents }, signed = true)}",
                            style = MaterialTheme.typography.titleSmall)
                        Text("Lus dans les notifications Revolut, pas encore transmis par la banque. Déjà retirés du « sûr à dépenser ».",
                            style = MaterialTheme.typography.bodySmall)
                        if (open) liveUncovered.forEach {
                            Text("• ${it.label.take(32)} ${Money.format(it.amountCents, signed = true)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (!app.moneypilot.widget.LiveNotificationService.isEnabled(ctx) && liveOps.isEmpty()) item {
                androidx.compose.material3.TextButton(onClick = { vm.push(Route.LiveOps) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Activer les paiements en direct (solde à la seconde)")
                }
            }
            val waiting = pendingOps.values.flatten()
            if (waiting.isNotEmpty()) item {
                var open by remember { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { open = !open }) {
                    Column(Modifier.padding(12.dp)) {
                        Text("En attente chez la banque : ${waiting.size} opération(s), ${Money.format(waiting.sumOf { it.amountCents }, signed = true)}",
                            style = MaterialTheme.typography.titleSmall)
                        Text("Le solde affiché suit celui de ta banque, qui les a déjà déduites. Elles ne figurent pas encore dans la liste des opérations ni dans les dépenses du mois : " +
                            "elles y entreront une fois comptabilisées. Le « sûr à dépenser par jour » en tient déjà compte.",
                            style = MaterialTheme.typography.bodySmall)
                        if (open) waiting.sortedByDescending { it.date }.forEach {
                            Text("• ${it.date.frShort()} ${it.label.take(32)} ${Money.format(it.amountCents, signed = true)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            items(reviews) { r ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { vm.openReview(r) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Text("${r.plan.size} opération(s) de ${r.title.removePrefix("À vérifier : ")} ressemblent à des saisies existantes. Appuyez pour vérifier.",
                        Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            val soon = links.filter { it.validUntilMillis - now < 14L * 86_400_000 }
            if (soon.isNotEmpty()) item {
                val expired = soon.any { it.validUntilMillis < now }
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { vm.push(Route.Bank) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(if (expired) "Accès bancaire expiré (${soon.first().bankName}). Appuyez pour le renouveler en 1 minute."
                        else "L'accès à ${soon.first().bankName} expire bientôt. Appuyez pour le renouveler.",
                        Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else if (!bankConfigured && hasData) {
            item {
                androidx.compose.material3.TextButton(onClick = { vm.push(Route.Bank) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Icon(MpIcons.Bank, null, Modifier.size(18.dp)); Spacer(Modifier.padding(4.dp)); Text("Relier mes comptes bancaires")
                }
            }
        }

        items(merges, key = { "m${it.remove.id}" }) { m ->
            val bal = FinanceEngine.balances(wallets, txs)
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Portefeuilles en double", style = MaterialTheme.typography.titleSmall)
                    Text("« ${m.remove.name} » (${Money.format(bal[m.remove.id] ?: 0)}) contient ${m.overlap} opérations déjà présentes dans « ${m.keep.name} » (${Money.format(bal[m.keep.id] ?: 0)}) : le même compte a été importé deux fois.",
                        style = MaterialTheme.typography.bodySmall)
                    androidx.compose.material3.Button(onClick = { vm.merge(m.keep, m.remove) }, modifier = Modifier.padding(top = 6.dp)) {
                        Text("Fusionner")
                    }
                }
            }
        }
        val uncategorized = txs.count { it.deletedAt == null && it.categoryId == null && it.kind != TxKind.TRANSFER }
        if (uncategorized >= 10 && merges.isEmpty()) item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { vm.push(Route.Categorize) }) {
                Text("$uncategorized opérations sans catégorie. Appuie pour les classer par marchand, en quelques gestes.",
                    Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        val savingsCandidates = app.moneypilot.domain.SavingsMoves.candidates(txs)
        val savingsConfigured = settings.savingsWalletId > 0 && wallets.any { it.id == settings.savingsWalletId }
        if (savingsCandidates.isNotEmpty() && !savingsConfigured && merges.isEmpty()) {
            item { SavingsSetupCard(vm, settings, savingsCandidates.size) }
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

        if (alerts.isNotEmpty()) item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(12.dp)) {
                    Text("À surveiller", style = MaterialTheme.typography.titleSmall)
                    alerts.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
        if (hasData) item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { vm.push(Route.Coach) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MpIcons.Sparkle, null)
                    Spacer(Modifier.padding(4.dp))
                    Column {
                        Text("Coach : santé financière ${coach.health.score} / 100", style = MaterialTheme.typography.titleSmall)
                        if (coach.health.months > 0) Text("Sur ${coach.health.period}, hors mois en cours", style = MaterialTheme.typography.bodySmall)
                        coach.advice.firstOrNull()?.let { Text("Priorité : ${it.title}", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
        if (hasData) item {
            val plan = rememberSavingsPlan(vm)
            if (plan.spendLessCents > 0) app.moneypilot.ui.components.MpCard(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), onClick = { vm.push(Route.Savings) },
                container = MaterialTheme.colorScheme.tertiaryContainer, padding = 12.dp,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(MpIcons.Flag, null)
                    Spacer(Modifier.padding(4.dp))
                    Column {
                        Text("Jusqu'à ${Money.format(plan.spendLessCents)} d'économies par mois", style = MaterialTheme.typography.titleSmall)
                        Text("${plan.of(app.moneypilot.domain.SavingsPlan.Section.SPEND_LESS).size} pistes tirées de tes dépenses, plus de quoi épargner et gagner plus",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item { MonthSelector(month, period, vm.currentMonth()) { vm.setMonth(it) } }

        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val pendingLive = pendingOps.values.flatten().sumOf { it.amountCents } + liveUncovered.sumOf { it.amountCents }
                // Les paiements en attente sont déjà dépensés : on les retire du montant sûr.
                val perDay = StatsEngine.safePerDay(forecast.projectedCents + pendingLive, today, period.end)
                val daysLeft = (java.time.temporal.ChronoUnit.DAYS.between(today, period.end) + 1).toInt()
                HeroCard(
                    isCurrent = isCurrentMonth,
                    perDay = perDay,
                    daysLeft = daysLeft,
                    period = period,
                    today = today,
                    net = forecast.realCents,
                    live = liveUncovered.isNotEmpty(),
                    last7 = remember(txs) { lastDays(txs, today, 7) },
                    onCycle = { vm.push(Route.Cycle) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("Disponible", Money.format(available), Modifier.weight(1f), subtitle = "comptes courants")
                    StatCard("Patrimoine", Money.format(total), Modifier.weight(1f), subtitle = "épargne comprise")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard("Entrées", Money.format(forecast.summary.incomeCents), Modifier.weight(1f), color = incomeColor())
                    StatCard("Sorties", Money.format(forecast.summary.expenseCents), Modifier.weight(1f), color = expenseColor())
                }
                app.moneypilot.ui.components.MpCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (isCurrentMonth) "Reste à vivre prévu" else "Solde du mois", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val v = if (isCurrentMonth) forecast.projectedCents else forecast.realCents
                            Text(Money.format(v), style = MaterialTheme.typography.titleLarge, color = if (v < 0) expenseColor() else incomeColor())
                        }
                        if (isCurrentMonth) Column(horizontalAlignment = Alignment.End) {
                            Text("constaté ${Money.format(forecast.realCents)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("échéances à venir ${Money.format(forecast.pendingIncomeCents - forecast.pendingExpenseCents, signed = true)}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (isCurrentMonth) {
                    // Prévision : le compte le plus menacé d'abord.
                    val worst = forecasts.householdOrSingle()
                    if (worst != null) {
                        val risk = worst.firstRisk
                        val neg = worst.firstNegative
                        val margin = worst.marginCents?.let { " (précision constatée ± ${Money.format(it)})" } ?: ""
                        Card(Modifier.fillMaxWidth().clickable { vm.push(Route.Forecast) },
                            colors = CardDefaults.cardColors(containerColor = if (risk != null && risk.date.isBefore(today.plusDays(31))) MaterialTheme.colorScheme.errorContainer
                                else MaterialTheme.colorScheme.surfaceContainer)) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Solde prévu", style = MaterialTheme.typography.labelLarge)
                                Text(when {
                                    risk != null -> "${worst.wallet.name} : passerait sous zéro vers le ${risk.date.dayOfMonth}/${risk.date.monthValue} (${Money.format(risk.balanceCents)})$margin"
                                    neg != null -> "${worst.wallet.name} : pourrait frôler zéro vers le ${neg.date.dayOfMonth}/${neg.date.monthValue}$margin"
                                    else -> "${worst.wallet.name} : au-dessus de zéro sur 60 jours. Point bas ${Money.format(worst.min.balanceCents)} le ${worst.min.date.dayOfMonth}/${worst.min.date.monthValue}$margin"
                                }, style = MaterialTheme.typography.bodyMedium)
                                ForecastChart(forecasts, Modifier.padding(top = 6.dp).height(70.dp))
                            }
                        }
                    }
                    // Pilote d'épargne : le jour de la paie.
                    if (pilot != null && pilotDone != YearMonth.from(today).toString()) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Pilote d'épargne", style = MaterialTheme.typography.labelLarge)
                                if (pilot.amountCents > 0) {
                                    Text("Paie reçue (${Money.format(pilot.paydayCents)}). Mets ${Money.format(pilot.amountCents)} de côté maintenant.",
                                        style = MaterialTheme.typography.titleSmall)
                                    Text("Même après ce virement, tes comptes courants ne descendraient pas sous ${Money.format(pilot.lowestCents - pilot.amountCents)} " +
                                        "(point bas prévu le ${pilot.lowestDate.dayOfMonth}/${pilot.lowestDate.monthValue}). Repère : 10 % des revenus, ${Money.format(pilot.targetCents)}." +
                                        if (pilot.alreadySavedCents > 0) " Déjà versé : ${Money.format(pilot.alreadySavedCents)}." else "",
                                        style = MaterialTheme.typography.bodySmall)
                                } else {
                                    Text(if (pilot.alreadySavedCents > 0) "Épargne du mois faite : ${Money.format(pilot.alreadySavedCents)}. Bravo."
                                        else "Paie reçue, mais pas d'épargne possible sans risque ce mois-ci : la prévision descend à ${Money.format(pilot.lowestCents)} le ${pilot.lowestDate.dayOfMonth}/${pilot.lowestDate.monthValue}.",
                                        style = MaterialTheme.typography.bodyMedium)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (pilot.amountCents > 0) androidx.compose.material3.Button(onClick = {
                                        val i = ctx.packageManager.getLaunchIntentForPackage(app.moneypilot.domain.LiveOps.REVOLUT_PACKAGE)
                                        if (i != null) ctx.startActivity(i) else vm.toast("Application Revolut introuvable")
                                    }) { Text("Ouvrir Revolut") }
                                    androidx.compose.material3.TextButton(onClick = {
                                        settings.savingsPilotDone = YearMonth.from(today).toString(); pilotDone = settings.savingsPilotDone
                                    }) { Text(if (pilot.amountCents > 0) "C'est fait" else "Compris") }
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickAction("Dépense", Icons.Filled.ShoppingCart, Modifier.weight(1f)) { vm.push(Route.TxEditor(expense = true)) }
                    QuickAction("Revenu", Icons.Filled.Add, Modifier.weight(1f)) { vm.push(Route.TxEditor(expense = false)) }
                    QuickAction("Virement", Icons.Filled.Refresh, Modifier.weight(1f)) { vm.push(Route.TransferEditor()) }
                }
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

        item { SectionTitle("Portefeuilles", "Tout voir") { vm.push(Route.Wallets) } }
        // Un portefeuille vide, jamais utilisé et non relié à la banque n'encombre pas l'accueil (il reste dans Plus → Portefeuilles).
        val used = txs.map { it.walletId }.toSet() + links.map { it.walletId }
        val shownWallets = wallets.filter { !it.archived && (it.id in used || (balances[it.id] ?: 0L) != 0L || wallets.size <= 2) }
        item {
            app.moneypilot.ui.components.MpCard(Modifier.padding(horizontal = 16.dp), padding = 4.dp) {
                shownWallets.forEachIndexed { i, w ->
                    if (i > 0) androidx.compose.material3.HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    ListItem(
                        headlineContent = { Text(w.name) },
                        supportingContent = { Text(w.type.label) },
                        trailingContent = { Text(Money.format(balances[w.id] ?: 0L), style = MaterialTheme.typography.titleMedium) },
                        colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                        modifier = Modifier.clickable { vm.push(Route.Wallets) },
                    )
                }
            }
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

        if (missed.isNotEmpty()) item {
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { vm.push(Route.Schedule) }) {
                Column(Modifier.padding(12.dp)) {
                    Text("Échéance(s) non retrouvée(s) ce mois-ci", style = MaterialTheme.typography.titleSmall)
                    missed.forEach { Text("• ${it.rule.label.take(34)} : ${Money.format(it.rule.amountCents)}, prévue le ${it.date.frShort()}", style = MaterialTheme.typography.bodySmall) }
                    Text("Elles ne sont plus déduites du reste à vivre. Libellé ou montant changé, prélèvement déplacé ou contrat résilié : " +
                        "appuie pour la marquer payée, la modifier ou la supprimer.", style = MaterialTheme.typography.bodySmall)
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

private fun ago(ms: Long): String {
    val min = ms / 60_000
    return when {
        min < 1 -> "moins d'une minute"
        min < 60 -> "$min min"
        min < 60 * 24 -> "${min / 60} h"
        else -> "${min / (60 * 24)} j"
    }
}

/**
 * La banque ne transmet pas le compte d'épargne : on crée un portefeuille « Épargne » dans MoneyPilot,
 * on y convertit les mouvements « To/From Compte d'épargne » en virements, et on aligne son solde.
 */
@Composable
private fun SavingsSetupCard(vm: MainViewModel, settings: app.moneypilot.AppSettings, count: Int) {
    var open by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("Compte d'épargne") }
    var balance by remember { mutableStateOf("") }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { open = true },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(12.dp)) {
            Text("$count mouvement(s) vers ou depuis ton compte d'épargne", style = MaterialTheme.typography.titleSmall)
            Text("Ta banque ne transmet pas ce compte : ils comptent à tort comme dépenses et revenus. Appuie pour les transformer en virements.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (open) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Suivre ton compte d'épargne") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Un portefeuille d'épargne est créé dans MoneyPilot. Les $count mouvements deviennent des virements, ainsi que les prochains, automatiquement.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(name, { name = it }, label = { Text("Nom") }, singleLine = true)
                    app.moneypilot.ui.components.AmountField(balance, { balance = it }, label = "Solde actuel de ce compte (€)")
                    Text("Le solde actuel (visible dans l'appli de ta banque) permet d'afficher le bon montant.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(enabled = name.isNotBlank() && Money.parseEurosToCents(balance.ifBlank { "0" }) != null, onClick = {
                    val cents = Money.parseEurosToCents(balance.ifBlank { "0" }) ?: 0L
                    open = false
                    vm.run {
                        val (id, n) = setupSavingsWallet(name.trim(), cents)
                        settings.savingsWalletId = id
                        vm.toast("$n mouvement(s) convertis en virements vers « ${name.trim()} »")
                    }
                }) { Text("Créer et convertir") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { open = false }) { Text("Plus tard") } },
        )
    }
}


/** Dépenses (montants positifs) des n derniers jours, du plus ancien à aujourd'hui. */
private fun lastDays(txs: List<app.moneypilot.data.db.TransactionEntity>, today: LocalDate, n: Int): List<Pair<LocalDate, Long>> {
    val from = today.minusDays(n - 1L).toEpochDay()
    val byDay = txs.asSequence().filter { it.deletedAt == null && it.kind == TxKind.EXPENSE && it.dateEpochDay in from..today.toEpochDay() }
        .groupBy { it.dateEpochDay }.mapValues { (_, l) -> -l.sumOf { it.amountCents } }
    return (0 until n).map { i -> today.minusDays(n - 1L - i).let { it to (byDay[it.toEpochDay()] ?: 0L) } }
}

private val DAY_INITIAL = arrayOf("L", "M", "M", "J", "V", "S", "D")

@Composable
private fun HeroCard(
    isCurrent: Boolean, perDay: Long, daysLeft: Int, period: app.moneypilot.domain.DateRange, today: LocalDate,
    net: Long, live: Boolean, last7: List<Pair<LocalDate, Long>>, onCycle: () -> Unit,
) {
    val dark = app.moneypilot.ui.theme.isDarkUi()
    val brush = androidx.compose.ui.graphics.Brush.linearGradient(
        if (dark) listOf(app.moneypilot.ui.theme.HeroStartDark, app.moneypilot.ui.theme.HeroEndDark)
        else listOf(app.moneypilot.ui.theme.HeroStart, app.moneypilot.ui.theme.HeroEnd))
    val white = androidx.compose.ui.graphics.Color.White
    val soft = white.copy(alpha = 0.78f)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(brush).clickable(onClick = onCycle).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (isCurrent) {
            Text("Sûr à dépenser par jour", style = MaterialTheme.typography.labelLarge, color = soft)
            Text(Money.format(perDay), style = MaterialTheme.typography.displaySmall, color = white)
            Text("jusqu'au ${app.moneypilot.domain.PayCycle.short(period.end)} · $daysLeft jour${if (daysLeft > 1) "s" else ""}, échéances déduites" +
                if (live) ", paiements en direct compris" else "", style = MaterialTheme.typography.bodySmall, color = soft)
            val total = period.days.toFloat()
            val done = (java.time.temporal.ChronoUnit.DAYS.between(period.start, today) + 1).toFloat()
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(progress = { (done / total).coerceIn(0f, 1f) }, color = white, trackColor = white.copy(alpha = 0.25f),
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), drawStopIndicator = {})
            Row(Modifier.fillMaxWidth()) {
                Text("Paie du ${app.moneypilot.domain.PayCycle.short(period.start)}", style = MaterialTheme.typography.labelSmall, color = soft, modifier = Modifier.weight(1f))
                Text("jour ${done.toInt()} sur ${total.toInt()}", style = MaterialTheme.typography.labelSmall, color = soft)
            }
            Spacer(Modifier.height(10.dp))
            val max = (last7.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
            Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                last7.forEach { (d, v) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        val over = perDay > 0 && v > perDay
                        Spacer(Modifier.fillMaxWidth().height((44f * v / max).coerceAtLeast(3f).dp).clip(RoundedCornerShape(4.dp))
                            .background(if (over) androidx.compose.ui.graphics.Color(0xFFFFC2C2) else white.copy(alpha = if (d == today) 1f else 0.55f)))
                        Text(DAY_INITIAL[d.dayOfWeek.value - 1], style = MaterialTheme.typography.labelSmall, color = soft)
                    }
                }
            }
            Text("Dépenses des 7 derniers jours : ${Money.format(last7.sumOf { it.second })}", style = MaterialTheme.typography.labelSmall, color = soft)
        } else {
            Text(if (period.end.isBefore(today)) "Bilan de la période" else "Période à venir", style = MaterialTheme.typography.labelLarge, color = soft)
            Text(Money.format(net, signed = true), style = MaterialTheme.typography.displaySmall, color = white)
            Text(app.moneypilot.domain.PayCycle.label(period).ifEmpty { "mois civil" } + " · entrées − sorties", style = MaterialTheme.typography.bodySmall, color = soft)
        }
    }
}

@Composable
private fun QuickAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) {
    app.moneypilot.ui.components.MpCard(modifier, onClick = onClick, padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.padding(3.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}
