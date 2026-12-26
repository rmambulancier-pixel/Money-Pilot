package app.moneypilot.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.FamilyRestroom
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.R
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.DateRange
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.SafeToSpend
import app.moneypilot.domain.StatsEngine
import app.moneypilot.domain.TxKind
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.Tab
import app.moneypilot.ui.components.CategoryBadge
import app.moneypilot.ui.components.CategoryStyle
import app.moneypilot.ui.components.Donut
import app.moneypilot.ui.components.IconBadge
import app.moneypilot.ui.components.Illustration
import app.moneypilot.ui.components.MerchantAvatar
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.components.MpIcons
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.Sparkline
import app.moneypilot.ui.components.fr
import app.moneypilot.ui.components.frShort
import app.moneypilot.ui.components.walletColor
import app.moneypilot.ui.components.walletIcon
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import app.moneypilot.ui.theme.isDarkUi
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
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
        placeholder = { Text("Dépense ou question…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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

/**
 * Accueil : deux questions seulement. Combien je peux dépenser (carte principale), est-ce que tout va bien
 * (tuiles « À voir » et liste « À faire »). Le détail vit dans les écrans dédiés.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: MainViewModel, lastBackupAt: Long, bankConfigured: Boolean, settings: app.moneypilot.AppSettings, onSyncNow: () -> Unit) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val goals by vm.goals.collectAsStateWithLifecycle()
    val chat by vm.chat.collectAsStateWithLifecycle()
    val links by vm.bankLinks.collectAsStateWithLifecycle()
    val reviews by vm.pendingReviews.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val pendingOps by vm.pendingOps.collectAsStateWithLifecycle()
    val liveOps by vm.liveOps.collectAsStateWithLifecycle()
    val cycleCfg by vm.cycle.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val ctx = LocalContext.current

    // L'accueil montre toujours la période en cours (les autres périodes : Opérations, Budgets, Stats).
    val period = remember(cycleCfg, today) { PayCycle.range(PayCycle.monthOf(today, cycleCfg), cycleCfg, today) }
    val liveUncovered = remember(liveOps, txs, pendingOps) { app.moneypilot.domain.LiveOps.uncovered(liveOps, txs, pendingOps.values.flatten(), today) }
    val waiting = pendingOps.values.flatten()
    val forecasts = rememberForecasts(vm)
    val household = forecasts.householdOrSingle()
    val pilot = remember(wallets, txs, forecasts) { app.moneypilot.domain.SavingsPilot.suggest(wallets, txs, household, today) }
    val balances = remember(wallets, txs) { FinanceEngine.balances(wallets, txs) }
    val total = remember(wallets, txs) { FinanceEngine.totalBalance(wallets, txs) }
    val forecast = remember(txs, rules, period) { FinanceEngine.forecast(txs, rules, period, today) }
    val upcoming = remember(rules, txs) { FinanceEngine.upcoming(rules, txs, today, hideMissed = true) }
    val missed = remember(rules, txs) { FinanceEngine.missed(rules, txs, today) }
    val activeGoals = remember(goals, wallets, txs) { goals.filter { !it.archived }.map { StatsEngine.goalProgress(it, wallets, txs, today) } }
    val daysSinceBackup = if (lastBackupAt == 0L) null else TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - lastBackupAt)
    val hasData = txs.isNotEmpty()
    val alerts = rememberAlerts(vm)
    val budgets by vm.budgets.collectAsStateWithLifecycle()
    val coach = remember(wallets, cats, txs, budgets) { app.moneypilot.domain.Insights.report(wallets, cats, txs, budgets, today) }
    val merges = remember(wallets, txs, links) { app.moneypilot.domain.WalletMerge.suggestions(wallets, txs, links) }
    val plan = rememberSavingsPlan(vm)
    var refundDismissed by remember { mutableStateOf(settings.refundDismissed) }
    val etalHere = remember { app.moneypilot.exchange.EtalClient.genuine(ctx) }
    val etalData by vm.etal.collectAsStateWithLifecycle()
    val boutique = remember(etalData, txs, cats) { etalData?.let { app.moneypilot.domain.Boutique.build(it, txs, cats, today, vm.settings?.marginParams ?: app.moneypilot.domain.NetMargin.Params()) } }
    var etalOn by remember { mutableStateOf(settings.echangeEtal) }
    val refunds = remember(txs, cats, refundDismissed) { app.moneypilot.domain.BudgetInsights.refunds(txs, cats, today, refundDismissed) }
    var crashed by remember { mutableStateOf(app.moneypilot.diag.Diagnostics.lastCrash(ctx) != null) }

    var sheet by remember { mutableStateOf<String?>(null) }
    var mergeAsk by remember { mutableStateOf<app.moneypilot.domain.WalletMerge.Suggestion?>(null) }
    var setupSavings by remember { mutableStateOf(false) }

    // Parcours de toutes les opérations : refait seulement quand elles changent, pas à chaque rafraîchissement de l'écran.
    val uncategorized = remember(txs) { txs.count { it.deletedAt == null && it.categoryId == null && it.kind != TxKind.TRANSFER } }
    val savingsCandidates = remember(txs) { app.moneypilot.domain.SavingsMoves.candidates(txs) }
    val used = remember(txs, links) { txs.map { it.walletId }.toSet() + links.map { it.walletId } }

    // Les paiements pas encore comptabilisés sont déjà dépensés : le tableau les retire du montant sûr.
    val notYet = waiting.sumOf { it.amountCents } + liveUncovered.sumOf { it.amountCents }
    val tableau by vm.tableau.collectAsStateWithLifecycle()

    app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            val last = links.mapNotNull { it.lastSyncMillis }.maxOrNull()
            HomeHeader(today, syncing, if (bankConfigured && links.isNotEmpty()) last else null, bankConfigured && links.isNotEmpty(), onSyncNow) {
                vm.push(Route.TxEditor(expense = true))
            }
        }
        item { QuickInputBar(vm) }
        if (chat.isNotEmpty()) items(chat) { c ->
            MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.question, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    IconButton(onClick = vm::clearChat, modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.Close, "Effacer", Modifier.size(16.dp)) }
                }
                Text(c.answer, style = MaterialTheme.typography.bodyMedium)
                if (c.byAi) Text("Réponse de l'IA du téléphone, à partir des totaux de l'app : peut se tromper.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (crashed) item {
            MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), container = MaterialTheme.colorScheme.errorContainer) {
                Text("MoneyPilot s'est arrêtée la dernière fois.", style = MaterialTheme.typography.titleSmall)
                Text("Le rapport (sans montant) permet de corriger la cause.", style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { vm.push(Route.Report) }) { Text("Envoyer le rapport") }
                    TextButton(onClick = { app.moneypilot.diag.Diagnostics.clearCrash(ctx); crashed = false }) { Text("Ignorer") }
                }
            }
        }
        if (!hasData) item { EmptyHome(bankConfigured, onBank = { vm.push(Route.Bank) }, onImport = { vm.push(Route.Import) }) }

        tableau?.takeIf { hasData }?.let { t ->
            item { HeroCard(t, today, notYet != 0L) { vm.push(Route.Foyer) } }
            item { SemaineCard(t.situation, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), t.possibles) { vm.push(Route.Foyer) } }
        }

        // ---- À voir : une tuile par sujet, un chiffre et deux lignes au plus ----
        val tiles = buildList {
            val now = System.currentTimeMillis()
            links.filter { it.validUntilMillis - now < 14L * 86_400_000 }.minByOrNull { it.validUntilMillis }?.let { l ->
                val days = TimeUnit.MILLISECONDS.toDays(l.validUntilMillis - now)
                add(TileData(Icons.Rounded.Key, Color(0xFFEF5350), if (days < 0) "Expiré" else "J−$days", "Accès ${l.bankName} à renouveler") { vm.push(Route.Bank) })
            }
            if (alerts.isNotEmpty()) {
                val worst = alerts.minOf { it.level.ordinal }
                val c = when (Alerts.Level.entries[worst]) { Alerts.Level.URGENT -> Color(0xFFEF5350); Alerts.Level.WATCH -> Color(0xFFF59E0B); else -> Color(0xFF4F8DFF) }
                add(TileData(Icons.Rounded.NotificationsActive, c, "${alerts.size} alerte${if (alerts.size > 1) "s" else ""}",
                    if (alerts.size > 1) "points à surveiller" else "point à surveiller", Alerts.summary(alerts)) { vm.push(Route.Alerts) })
            }
            if (notYet != 0L) add(TileData(Icons.Rounded.HourglassTop, Color(0xFF8E7CFF), Money.format(notYet, signed = true),
                "${waiting.size + liveUncovered.size} paiement${if (waiting.size + liveUncovered.size > 1) "s" else ""} pas encore passé${if (waiting.size + liveUncovered.size > 1) "s" else ""}") { sheet = "notyet" })
            // Plan du mois : invitation le jour de la paie, puis suivi de la vie courante jusqu'à la prochaine paie.
            val planValide = app.moneypilot.domain.PlanDuMois.decode(settings.planDuMois)
            val s = tableau?.situation
            if (s != null && app.moneypilot.domain.PlanDuMois.actif(planValide, today)) {
                add(TileData(Icons.Rounded.Savings, if (s.verdict == app.moneypilot.domain.Rythme.Verdict.NE_TIENT_PAS) Color(0xFFEF5350) else Color(0xFF26A69A),
                    app.moneypilot.domain.Resume.euros(s.resteCents), "du plan pour vivre, ${app.moneypilot.domain.Resume.euros(s.parJourCents)} par jour") { vm.push(Route.Plan) })
            } else if (pilot != null && planValide?.paie != pilot.paydayDate.toString())
                add(TileData(Icons.Rounded.Savings, Color(0xFF26A69A), Money.formatWhole(pilot.paydayCents), "paie reçue : pose ton plan du mois") { vm.push(Route.Plan) })
            else add(TileData(Icons.Rounded.Savings, Color(0xFF26A69A), "Plan", "du mois : vie courante, salaire attendu") { vm.push(Route.Plan) })
            // Dépenses à prévoir : la plus proche si elle arrive, sinon ce qu'il faut mettre de côté à chaque paie.
            tableau?.prevoir?.takeIf { !it.vide }?.let { b ->
                val proche = app.moneypilot.domain.APrevoir.proches(b, today).firstOrNull { !app.moneypilot.domain.APrevoir.date(it).isBefore(today) }
                val couleur = Color(0xFFEC6FA9)
                if (proche != null) add(TileData(Icons.Rounded.CardGiftcard, couleur, Money.formatWhole(app.moneypilot.domain.APrevoir.reste(proche)),
                    "${proche.name}, ${app.moneypilot.domain.APrevoir.quand(app.moneypilot.domain.APrevoir.date(proche), today)}") { vm.push(Route.Prevoir) })
                else if (b.effort.parPaieCents > 0) add(TileData(Icons.Rounded.CardGiftcard, couleur, Money.formatWhole(b.effort.parPaieCents), "à mettre de côté à chaque paie") { vm.push(Route.Prevoir) })
            }
            if (today.dayOfMonth <= 7) {
                val prev = YearMonth.from(today).minusMonths(1)
                add(TileData(Icons.Rounded.CalendarMonth, Color(0xFF4F8DFF), prev.fr().substringBefore(' '), "ton bilan du mois") { vm.push(Route.Recap(prev)) })
            }
            boutique?.let { b ->
                val m = b.months.lastOrNull()
                add(TileData(Icons.Rounded.Storefront, Color(0xFF00A88E), Money.formatWhole(if (b.fromEtal) m?.marge ?: 0 else m?.encaisse ?: 0, signed = true),
                    if (b.fromEtal) "marge de la boutique ce mois-ci" else "virements de la boutique ce mois-ci",
                    spark = b.months.takeLast(6).map { if (b.fromEtal) it.marge else it.encaisse }) { vm.push(Route.Boutique) })
            }
            if (plan.spendLessCents > 0) add(TileData(Icons.Rounded.TrendingDown, Color(0xFF2EB872), Money.formatWhole(plan.spendLessCents), "d'économies possibles par mois") { vm.push(Route.Savings) })
            household?.let { h ->
                val risk = h.firstRisk
                add(TileData(Icons.AutoMirrored.Rounded.ShowChart, if (risk != null) Color(0xFFEF5350) else Color(0xFF26A9E0),
                    Money.formatWhole(h.min.balanceCents), "point bas prévu le ${h.min.date.dayOfMonth}/${h.min.date.monthValue}",
                    spark = h.points.map { it.balanceCents }) { vm.push(Route.Forecast) })
            }
            add(TileData(Icons.Rounded.Explore, Color(0xFFFF8A3D), "${coach.health.score}/100", "santé financière, avis du coach") { vm.push(Route.Coach) })
            activeGoals.firstOrNull()?.let { g ->
                add(TileData(Icons.Rounded.EmojiEvents, Color(0xFFF2B51F), "${(g.ratio * 100).toInt()} %", g.goal.name) { vm.push(Route.Goals) })
            }
        }
        if (hasData && tiles.isNotEmpty()) {
            item { SectionTitle("À voir") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(tiles) { t -> Tile(t) }
                }
            }
        }

        // ---- À faire : décisions en attente, une ligne chacune ----
        val todo = buildList {
            if (refunds.isNotEmpty()) {
                val r = refunds.first()
                add(TodoData(Icons.Rounded.CurrencyExchange, Color(0xFF2EB872),
                    if (refunds.size == 1) "Remboursement à rattacher" else "${refunds.size} remboursements à rattacher",
                    "${Money.format(r.income.amountCents)} reçus pour ${app.moneypilot.domain.Text.prettyLabel(r.expense.label)}") { sheet = "refunds" })
            }
            merges.forEach { m -> add(TodoData(Icons.Rounded.ContentCopy, Color(0xFFEF5350), "Comptes en double : ${m.remove.name}", "${m.overlap} opérations déjà présentes dans ${m.keep.name}") { mergeAsk = m }) }
            reviews.forEach { r -> add(TodoData(Icons.Rounded.ContentCopy, Color(0xFF8E7CFF), "${r.plan.size} opération(s) à vérifier", r.title.removePrefix("À vérifier : ")) { vm.openReview(r) }) }
            if (missed.isNotEmpty()) add(TodoData(Icons.Rounded.EventBusy, Color(0xFFF59E0B), "${missed.size} échéance${if (missed.size > 1) "s" else ""} non retrouvée${if (missed.size > 1) "s" else ""}",
                missed.joinToString(", ") { it.rule.label.take(18) }) { vm.push(Route.Schedule) })
            if (uncategorized >= 5) add(TodoData(Icons.Rounded.Sell, Color(0xFF4F8DFF), "$uncategorized opérations sans catégorie", "À classer par marchand, en quelques gestes") { vm.push(Route.Categorize) })
            val savingsConfigured = settings.savingsWalletId > 0 && wallets.any { it.id == settings.savingsWalletId }
            if (savingsCandidates.isNotEmpty() && !savingsConfigured) add(TodoData(Icons.Rounded.Savings, Color(0xFF26A69A), "Suivre ton compte d'épargne",
                "${savingsCandidates.size} mouvements à transformer en virements") { setupSavings = true })
            if (daysSinceBackup == null || daysSinceBackup > 14) add(TodoData(Icons.Rounded.Backup, Color(0xFFEF5350), "Sauvegarder tes données",
                if (daysSinceBackup == null) "Aucune sauvegarde pour l'instant" else "Dernière sauvegarde il y a $daysSinceBackup jours") { vm.push(Route.Backup) })
            if (bankConfigured && links.isNotEmpty() && !app.moneypilot.widget.LiveNotificationService.isEnabled(ctx) && liveOps.isEmpty())
                add(TodoData(Icons.Rounded.NotificationsActive, Color(0xFF8E7CFF), "Activer les paiements en direct", "Solde à la seconde, grâce aux notifications Revolut") { vm.push(Route.LiveOps) })
            if (!bankConfigured && hasData) add(TodoData(MpIcons.Bank, Color(0xFF4F8DFF), "Relier mes comptes bancaires", "Synchronisation automatique, accès en lecture seule") { vm.push(Route.Bank) })
            if (!settings.foyer.renseigne) add(TodoData(Icons.Rounded.FamilyRestroom, Color(0xFF4F8DFF), "Décrire ton foyer",
                "Adultes, enfants, animaux") { vm.push(Route.Foyer) })
            if (etalHere && !etalOn) add(TodoData(Icons.Rounded.Storefront, Color(0xFF00897B), "Relier Étal",
                "Ventes, marge et achats de stock, sans rien saisir") { sheet = "etal" })
        }
        if (todo.isNotEmpty()) {
            item { SectionTitle("À faire") }
            item {
                MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = 4.dp) {
                    todo.forEachIndexed { i, t ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 68.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        TodoRow(t)
                    }
                }
            }
        }

        if (hasData) {
            item { SectionTitle(if (PayCycle.isCalendar(period)) "Dépenses du mois" else "Dépenses depuis la paie", "Stats") { vm.selectTab(Tab.STATS) } }
            item { SpendingCard(txs, cats, period, forecast.summary.incomeCents, forecast.summary.expenseCents) { vm.selectTab(Tab.STATS) } }
        }

        val shownWallets = wallets.filter { !it.archived && (it.id in used || (balances[it.id] ?: 0L) != 0L || wallets.size <= 2) }
        if (shownWallets.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                    Text("Mes comptes", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text("Total ${Money.format(total)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(shownWallets, key = { it.id }) { w -> WalletCard(w, balances[w.id] ?: 0L) { vm.push(Route.Wallets) } }
                }
            }
        }

        if (upcoming.isNotEmpty()) {
            item { SectionTitle("À venir", "Tout voir") { vm.push(Route.Schedule) } }
            item {
                MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = 4.dp, onClick = { vm.push(Route.Schedule) }) {
                    upcoming.take(3).forEachIndexed { i, o ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 68.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            MerchantAvatar(o.rule.label, 40.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(app.moneypilot.domain.Text.prettyLabel(o.rule.label), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(whenLabel(o.date, today), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(Money.format(o.signedAmountCents, signed = true), style = MaterialTheme.typography.titleSmall,
                                color = if (o.rule.kind == TxKind.INCOME) incomeColor() else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }

    // ---- Feuilles et dialogues ----
    if (sheet == "notyet") ModalBottomSheet(onDismissRequest = { sheet = null }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Pas encore passé", style = MaterialTheme.typography.titleLarge)
            Text("Ces paiements sont faits mais pas encore dans la liste des opérations. Ils sont déjà retirés du montant sûr à dépenser.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (liveUncovered.isNotEmpty()) {
                Text("Lus dans les notifications Revolut", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                Text("Un appui sur × retire une ligne qui n'est pas un vrai paiement.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                liveUncovered.forEach { op ->
                    val (account, merchant) = app.moneypilot.domain.LiveOps.splitAccount(op.label)
                    SheetOpRow(merchant, java.time.Instant.ofEpochMilli(op.postedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate(), op.amountCents,
                        account?.replaceFirstChar { it.uppercase() }) { vm.run("Paiement retiré") { deleteLiveOp(op.id) } }
                }
            }
            if (waiting.isNotEmpty()) {
                Text("En attente chez la banque", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                waiting.sortedByDescending { it.date }.forEach { op -> SheetOpRow(op.label, op.date, op.amountCents) }
            }
        }
    }
    if (sheet == "refunds") ModalBottomSheet(onDismissRequest = { sheet = null }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Remboursements", style = MaterialTheme.typography.titleLarge)
            Text("Ces rentrées remboursent une dépense. Rattachées, elles viennent en déduction de la dépense : le budget de la catégorie " +
                "redevient juste, et elles ne gonflent plus tes revenus.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (refunds.isEmpty()) Text("Plus rien à rattacher.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            refunds.forEach { m -> RefundCard(m, cats,
                onLink = { vm.run("Remboursement rattaché") { markAsRefund(m.income.id, m.expenses.map { it.id }) } },
                onRefuse = { refundDismissed = refundDismissed + m.key; settings.refundDismissed = refundDismissed }) }
        }
    }
    if (sheet == "etal") ModalBottomSheet(onDismissRequest = { sheet = null }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Relier Étal", style = MaterialTheme.typography.titleLarge)
            Text("Les deux applications échangent sur ce téléphone, sans internet :", style = MaterialTheme.typography.bodyMedium)
            Text("• MoneyPilot lit tes ventes et tes commandes fournisseurs. Les paiements de ton stock passent en « Achats pour la revente » " +
                "et sortent des budgets du foyer ; « Gagner plus » montre ta vraie marge.", style = MaterialTheme.typography.bodyMedium)
            Text("• Étal lit les virements de Vinted, eBay et Leboncoin arrivés sur tes comptes, et tes achats pour la revente. " +
                "Aucune autre opération, aucun solde.", style = MaterialTheme.typography.bodyMedium)
            Text("• Étal affiche ton montant sûr par jour et ton disponible jusqu'à la paie, arrondis à l'euro. " +
                "Rien d'autre de tes comptes.", style = MaterialTheme.typography.bodyMedium)
            Text("Seule l'application Étal signée par sa clé y a accès. Tu peux couper l'échange dans Plus, Sécurité.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { sheet = null }) { Text("Plus tard") }
                androidx.compose.material3.Button(onClick = {
                    settings.echangeEtal = true; etalOn = true; sheet = null; vm.refreshEtal()
                }) { Text("Relier") }
            }
        }
    }
    mergeAsk?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { mergeAsk = null },
            title = { Text("Fusionner les comptes en double ?") },
            text = { Text("« ${m.remove.name} » (${Money.format(balances[m.remove.id] ?: 0)}) contient ${m.overlap} opérations déjà présentes dans « ${m.keep.name} » " +
                "(${Money.format(balances[m.keep.id] ?: 0)}) : le même compte a été importé deux fois.") },
            confirmButton = { TextButton(onClick = { vm.merge(m.keep, m.remove); mergeAsk = null }) { Text("Fusionner") } },
            dismissButton = { TextButton(onClick = { mergeAsk = null }) { Text("Annuler") } },
        )
    }
    if (setupSavings) SavingsSetupDialog(vm, settings, app.moneypilot.domain.SavingsMoves.candidates(txs).size) { setupSavings = false }
}

private fun whenLabel(d: LocalDate, today: LocalDate): String = when {
    d == today -> "aujourd'hui"
    d == today.plusDays(1) -> "demain"
    // Échéance passée mais pas encore prélevée : on le dit, au lieu d'afficher une date passée dans « À venir ».
    d == today.minusDays(1) -> "prévu hier, pas encore passé"
    d.isBefore(today) -> "prévu le ${d.frShort()}, pas encore passé"
    else -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.FRENCH) + " " + d.frShort()
}

@Composable
private fun HomeHeader(today: LocalDate, syncing: Boolean, lastSync: Long?, bank: Boolean, onSync: () -> Unit, onAdd: () -> Unit) {
    val hello = if (LocalTime.now().hour >= 18) "Bonsoir" else "Bonjour"
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(hello, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            val date = today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.FRENCH) + " " + today.frShort()
            val sync = when {
                !bank -> null
                syncing -> "synchronisation…"
                lastSync == null -> "jamais synchronisé"
                else -> "synchronisé il y a " + ago(System.currentTimeMillis() - lastSync)
            }
            Text(listOfNotNull(date, sync).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (bank) {
            if (syncing) CircularProgressIndicator(Modifier.size(22.dp).padding(2.dp), strokeWidth = 2.dp)
            else IconButton(onClick = onSync) { Icon(Icons.Rounded.Sync, "Actualiser") }
        }
        IconButton(onClick = onAdd) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Add, "Nouvelle opération", tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

@Composable
private fun EmptyHome(bank: Boolean, onBank: () -> Unit, onImport: () -> Unit) {
    MpCard(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Illustration(R.drawable.ill_wallet, 120.dp)
            Text("Bienvenue dans MoneyPilot", style = MaterialTheme.typography.titleLarge)
            Text("Relie ta banque ou importe un relevé : l'app calcule tout de suite ce que tu peux dépenser sans risque.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!bank) androidx.compose.material3.Button(onClick = onBank) { Text("Relier ma banque") }
                androidx.compose.material3.OutlinedButton(onClick = onImport) { Text("Importer un relevé") }
            }
        }
    }
}

/**
 * Carte principale : le montant sûr (voir SafeToSpend). Par jour s'il reste plusieurs jours ; à moins de 4 jours de la paie
 * ou quand elle est en retard, le total à tenir jusqu'à son arrivée (et pas 1 250 € « par jour »).
 */
@Composable
private fun HeroCard(t: app.moneypilot.domain.Tableau.Resultat, today: LocalDate, withPending: Boolean, onClick: () -> Unit) {
    val safe = t.safe
    val period = t.period
    val dark = isDarkUi()
    val brush = Brush.linearGradient(
        if (dark) listOf(app.moneypilot.ui.theme.HeroStartDark, app.moneypilot.ui.theme.HeroEndDark)
        else listOf(app.moneypilot.ui.theme.HeroStart, app.moneypilot.ui.theme.HeroEnd))
    val white = Color.White
    val soft = white.copy(alpha = 0.8f)
    val next = safe.next
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(26.dp)).background(brush).clickable(onClick = onClick)) {
        Illustration(R.drawable.ill_wallet, 104.dp, Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp), alpha = 0.95f)
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(when (safe.mode) {
                SafeToSpend.Mode.PER_DAY -> "Sûr à dépenser par jour"
                SafeToSpend.Mode.UNTIL_PAY -> "À tenir jusqu'à la paie"
                SafeToSpend.Mode.RESERVE -> "Tu vis sur ta réserve"
                SafeToSpend.Mode.NOTHING -> "Plus rien de sûr à dépenser"
            }, style = MaterialTheme.typography.titleSmall, color = soft, modifier = Modifier.padding(end = 96.dp))
            Text(Money.format(safe.shownCents), style = MaterialTheme.typography.displaySmall, color = white, fontWeight = FontWeight.Bold)
            Text(when (safe.mode) {
                SafeToSpend.Mode.PER_DAY -> "pendant ${safe.daysLeft} jours, jusqu'au ${PayCycle.short(period.end)}"
                SafeToSpend.Mode.UNTIL_PAY -> if (next?.late == true) "Paie attendue ${PayCycle.payWindow(next)}, pas encore arrivée"
                    else if (next != null) "Paie attendue ${PayCycle.payWindow(next)}" else "Jusqu'au ${PayCycle.short(period.end)}"
                SafeToSpend.Mode.RESERVE -> "Les revenus de la période sont dépensés : ce qui reste vient des mois d'avant, échéances déduites."
                SafeToSpend.Mode.NOTHING -> "Les échéances à venir dépassent l'argent des comptes."
            }, style = MaterialTheme.typography.bodyMedium, color = soft, modifier = Modifier.padding(end = if (safe.mode == SafeToSpend.Mode.PER_DAY) 0.dp else 92.dp))
            Spacer(Modifier.height(14.dp))
            val totalDays = period.days.toFloat()
            val done = (java.time.temporal.ChronoUnit.DAYS.between(period.start, today) + 1).toFloat()
            LinearProgressIndicator(progress = { (done / totalDays).coerceIn(0f, 1f) }, color = white, trackColor = white.copy(alpha = 0.25f),
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), drawStopIndicator = {})
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text("Paie du ${PayCycle.short(period.start)}", style = MaterialTheme.typography.labelSmall, color = soft, modifier = Modifier.weight(1f))
                Text("jour ${done.toInt().coerceAtMost(totalDays.toInt())} sur ${totalDays.toInt()}", style = MaterialTheme.typography.labelSmall, color = soft)
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(white.copy(alpha = 0.14f)).padding(horizontal = 14.dp, vertical = 10.dp)) {
                // Quand le grand chiffre est déjà ce qu'il reste pour vivre, on ne le répète pas.
                val autre = t.situation.resteCents != safe.shownCents
                if (autre) {
                    Column(Modifier.weight(1f)) {
                        Text("Reste pour vivre", style = MaterialTheme.typography.labelMedium, color = soft)
                        Text(Money.format(t.situation.resteCents), style = MaterialTheme.typography.titleMedium, color = white, fontWeight = FontWeight.SemiBold)
                    }
                    Box(Modifier.width(1.dp).height(34.dp).background(white.copy(alpha = 0.3f)).align(Alignment.CenterVertically))
                }
                Column(Modifier.weight(1f).padding(start = if (autre) 14.dp else 0.dp)) {
                    Text("Sur les comptes", style = MaterialTheme.typography.labelMedium, color = soft)
                    Text(Money.format(t.disponibleCents), style = MaterialTheme.typography.titleMedium, color = white, fontWeight = FontWeight.SemiBold)
                }
            }
            val notes = listOfNotNull(
                if (safe.mode != SafeToSpend.Mode.RESERVE && safe.budgetCents <= 0 && t.situation.resteCents > 0) "Revenus de la période dépensés : ce qui reste vient d'avant la paie" else null,
                safe.expected?.let { (d, c) -> "Avance de ${Money.formatWhole(c)} attendue vers le ${PayCycle.short(d)} comptée" },
                (t.dejaRetire() + listOfNotNull(if (withPending) "paiements pas encore passés" else null)).takeIf { it.isNotEmpty() }?.joinToString(", ")?.let { "${it.replaceFirstChar { c -> c.uppercase() }} : déjà déduits" },
            )
            notes.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = soft, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

private class TileData(val icon: ImageVector, val color: Color, val value: String, val label: String, val detail: String? = null,
    val spark: List<Long>? = null, val onClick: () -> Unit)

@Composable
private fun Tile(t: TileData) {
    // Hauteur donnée par le contenu (3 lignes de texte réservées) : rien n'est coupé quand la police du téléphone est grande.
    MpCard(Modifier.width(158.dp), onClick = t.onClick, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(t.icon, t.color, 36.dp, round = true)
            if (t.spark != null) Sparkline(t.spark, t.color, Modifier.weight(1f).height(30.dp).padding(start = 10.dp),
                zeroLine = MaterialTheme.colorScheme.outline)
        }
        Spacer(Modifier.height(4.dp))
        Text(t.value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (t.color == Color(0xFFEF5350)) t.color else MaterialTheme.colorScheme.onSurface)
        Text(t.detail ?: t.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            minLines = 3, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

private class TodoData(val icon: ImageVector, val color: Color, val title: String, val subtitle: String, val onClick: () -> Unit)

@Composable
private fun TodoRow(t: TodoData) {
    Row(Modifier.fillMaxWidth().clickable(onClick = t.onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(t.icon, t.color, 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Anneau des dépenses de la période : 4 catégories principales et « autres », total au centre. */
@Composable
private fun SpendingCard(txs: List<app.moneypilot.data.db.TransactionEntity>, cats: List<app.moneypilot.data.db.CategoryEntity>, period: DateRange,
    income: Long, expense: Long, onClick: () -> Unit) {
    val name = remember(cats) { cats.associate { it.id to it.name } }
    val byCat = remember(txs, period) { FinanceEngine.expensesByCategory(txs, period).filter { it.value > 0 }.entries.sortedByDescending { it.value } }
    val top = byCat.take(4)
    val others = byCat.drop(4).sumOf { it.value }
    val totalSpent = byCat.sumOf { it.value }
    val grey = MaterialTheme.colorScheme.outline
    val parts = top.map { it.value to CategoryStyle.color(it.key?.let { id -> name[id] }) } + listOf(others to grey)
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(128.dp), contentAlignment = Alignment.Center) {
                Donut(parts, Modifier.fillMaxSize(), thickness = 14.dp)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(Money.formatWhole(totalSpent), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("dépensés", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (top.isEmpty()) Text("Aucune dépense pour l'instant.", style = MaterialTheme.typography.bodySmall)
                top.forEach { (id, v) ->
                    val n = id?.let { name[it] } ?: "Sans catégorie"
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CategoryBadge(n, 28.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(n, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(Money.formatWhole(v), style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (others > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(grey)) }
                    Spacer(Modifier.width(8.dp))
                    Text("Autres (${byCat.size - top.size})", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text(Money.formatWhole(others), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InOutChip("Entrées", income, incomeColor(), Modifier.weight(1f))
            InOutChip("Sorties", expense, expenseColor(), Modifier.weight(1f))
        }
    }
}

@Composable
private fun InOutChip(label: String, cents: Long, color: Color, modifier: Modifier) {
    Row(modifier.clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.10f)).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(Money.format(cents), style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun WalletCard(w: WalletEntity, balance: Long, onClick: () -> Unit) {
    MpCard(Modifier.width(156.dp).height(132.dp), onClick = onClick, padding = 14.dp) {
        IconBadge(walletIcon(w), walletColor(w), 36.dp)
        Spacer(Modifier.height(4.dp))
        Text(w.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(Money.format(balance), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            color = if (balance < 0) expenseColor() else MaterialTheme.colorScheme.onSurface)
        if (!w.name.equals(w.type.label, ignoreCase = true)) Text(w.type.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RefundCard(m: app.moneypilot.domain.BudgetInsights.RefundMatch, cats: List<app.moneypilot.data.db.CategoryEntity>, onLink: () -> Unit, onRefuse: () -> Unit) {
    val pretty = app.moneypilot.domain.Text::prettyLabel
    val inDay = LocalDate.ofEpochDay(m.income.dateEpochDay)
    val exDay = LocalDate.ofEpochDay(m.expense.dateEpochDay)
    val cat = cats.firstOrNull { it.id == m.expense.categoryId }?.name ?: "Sans catégorie"
    MpCard(Modifier.fillMaxWidth().padding(top = 8.dp), container = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MerchantAvatar(m.income.label, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(pretty(m.income.label), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("reçu le ${inDay.frShort()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(Money.format(m.income.amountCents, signed = true), style = MaterialTheme.typography.titleSmall, color = incomeColor())
        }
        Text(buildString {
            append("rembourse ")
            append(m.expenses.joinToString(" et ") { pretty(it.label) })
            append(" (${Money.format(-m.expenses.sumOf { it.amountCents })}, le ${exDay.frShort()}, $cat)")
            append(when (m.reason) {
                app.moneypilot.domain.BudgetInsights.Reason.DATED -> " : la date est citée dans le libellé."
                app.moneypilot.domain.BudgetInsights.Reason.MERCHANT -> " : même marchand, même montant."
                app.moneypilot.domain.BudgetInsights.Reason.WORD -> " : même montant, libellé « remboursement »."
                app.moneypilot.domain.BudgetInsights.Reason.EXACT -> " : même montant au centime près."
            })
        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onRefuse) { Text("Ce n'en est pas un") }
            androidx.compose.material3.FilledTonalButton(onClick = onLink) { Text("Rattacher") }
        }
    }
}

@Composable
private fun SheetOpRow(label: String, date: LocalDate, cents: Long, account: String? = null, onRemove: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        MerchantAvatar(label, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(app.moneypilot.domain.Text.prettyLabel(app.moneypilot.domain.LiveOps.trimTail(label)), style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(date.frShort(), account).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(Money.format(cents, signed = true), style = MaterialTheme.typography.titleSmall)
        if (onRemove != null) IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.Close, "Ce n'est pas un paiement", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
private fun SavingsSetupDialog(vm: MainViewModel, settings: app.moneypilot.AppSettings, count: Int, onClose: () -> Unit) {
    var open by remember { mutableStateOf(true) }
    androidx.compose.runtime.LaunchedEffect(open) { if (!open) onClose() }
    var name by remember { mutableStateOf("Compte d'épargne") }
    var balance by remember { mutableStateOf("") }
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


