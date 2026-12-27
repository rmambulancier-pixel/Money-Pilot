package app.moneypilot.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.data.ai.LocalAi
import app.moneypilot.domain.Cancellation
import app.moneypilot.domain.Insights
import app.moneypilot.domain.LiveOps
import app.moneypilot.domain.Money
import app.moneypilot.domain.Projection
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.widget.LiveNotificationService
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val FR = Locale.FRENCH
private fun LocalDate.fr(): String = format(DateTimeFormatter.ofPattern("EEEE d MMMM", FR))
private fun LocalDate.short(): String = "$dayOfMonth/$monthValue"

/** Prévision du foyer (comptes courants réunis) puis de chaque compte courant. Calcul partagé par l'accueil et l'écran de prévision. */
@Composable
fun rememberForecasts(vm: MainViewModel): List<Projection.WalletForecast> = vm.forecasts.collectAsStateWithLifecycle().value

/** Calcul lourd (rejoue la prévision sur les mois passés pour mesurer sa précision) : appelé hors du fil d'affichage. */
fun computeForecasts(
    wallets: List<app.moneypilot.data.db.WalletEntity>, txs: List<app.moneypilot.data.db.TransactionEntity>,
    rules: List<app.moneypilot.data.db.RecurringRuleEntity>, pending: Map<Long, List<app.moneypilot.domain.importing.ImportedLine>>,
    live: List<app.moneypilot.data.db.LiveOpEntity>,
    links: List<app.moneypilot.data.db.BankLinkEntity> = emptyList(),
): List<Projection.WalletForecast> = app.moneypilot.diag.Diagnostics.time("prévision du solde (60 jours, en arrière-plan)") {
        val today = LocalDate.now()
        val byWallet = pending.mapValues { (_, l) -> l.sumOf { it.amountCents } }.toMutableMap()
        // Les paiements en direct ne disent pas de quel compte ils sortent : on les impute au compte qui porte le plus de dépenses carte.
        // Les soldes de départ viennent de la banque : ne retirer que ce qu'ils ne contiennent pas encore.
        val uncovered = LiveOps.horsSolde(LiveOps.uncovered(live, txs, pending.values.flatten(), today), links)
        if (uncovered.isNotEmpty()) {
            val main = txs.filter { it.deletedAt == null && it.amountCents < 0 && it.dateEpochDay >= today.minusDays(90).toEpochDay() }
                .groupingBy { it.walletId }.eachCount().filterKeys { id -> wallets.any { it.id == id && it.type == app.moneypilot.domain.WalletType.COURANT } }
                .maxByOrNull { it.value }?.key
            val joint = app.moneypilot.domain.JointShare.jointWallet(wallets)?.id
            // La notification dit parfois de quel compte sort le paiement (« Compte joint · … »).
            uncovered.forEach { op ->
                val w = if (LiveOps.isJointHint(LiveOps.splitAccount(op.label).first) && joint != null) joint else main
                if (w != null) byWallet[w] = (byWallet[w] ?: 0L) + op.amountCents
            }
        }
        val perWallet = Projection.forecast(wallets, txs, rules, today, 60, byWallet)
        val household = if (perWallet.size >= 2) Projection.household(wallets, txs, rules, today, 60, byWallet.values.sum()) else null
        listOfNotNull(household) + perWallet
    }

/** Le premier élément est le foyer s'il y a plusieurs comptes courants. */
fun List<Projection.WalletForecast>.householdOrSingle(): Projection.WalletForecast? = firstOrNull()

private val LINE_COLORS = listOf(Color(0xFF4F7BFF), Color(0xFFFF7A3D), Color(0xFF2BB673), Color(0xFFB45CFF))

@Composable
fun ForecastChart(forecasts: List<Projection.WalletForecast>, modifier: Modifier = Modifier) {
    val zeroColor = MaterialTheme.colorScheme.error
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(180.dp)) {
        val all = forecasts.flatMap { it.points.map { p -> p.balanceCents } } + 0L
        val max = all.max().toFloat(); val min = all.min().toFloat()
        val span = (max - min).coerceAtLeast(1f)
        fun y(v: Long) = size.height - (v - min) / span * size.height
        val zero = y(0)
        drawLine(grid, Offset(0f, y(max.toLong())), Offset(size.width, y(max.toLong())), 1f)
        drawLine(zeroColor, Offset(0f, zero), Offset(size.width, zero), 2f)
        forecasts.forEachIndexed { i, f ->
            val n = f.points.size
            val path = Path()
            f.points.forEachIndexed { j, p ->
                val x = j * size.width / (n - 1).coerceAtLeast(1)
                if (j == 0) path.moveTo(x, y(p.balanceCents)) else path.lineTo(x, y(p.balanceCents))
            }
            drawPath(path, LINE_COLORS[i % LINE_COLORS.size], style = Stroke(width = 5f))
        }
    }
}

@Composable
fun ForecastScreen(vm: MainViewModel) {
    val forecasts = rememberForecasts(vm)
    Scaffold(topBar = { BackTopBar("Solde prévu à 60 jours", vm::pop) }) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (forecasts.isEmpty()) {
                item { Text("Il faut au moins un compte courant avec des opérations.", Modifier.padding(16.dp)) }
                return@MpLazyColumn
            }
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (forecasts.size > 1) Text("Comptes courants réunis d'abord : les virements entre tes comptes s'y annulent, c'est la prévision la plus fiable. " +
                        "Compte par compte, elle l'est moins quand l'argent passe de l'un à l'autre.", style = MaterialTheme.typography.bodySmall)
                    ForecastChart(forecasts)
                    forecasts.forEachIndexed { i, f ->
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Canvas(Modifier.size(10.dp)) { drawCircle(LINE_COLORS[i % LINE_COLORS.size]) }
                            Spacer(Modifier.size(6.dp))
                            Text(f.wallet.name, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("Aujourd'hui à gauche, dans 60 jours à droite. La ligne rouge est le zéro.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            forecasts.forEach { f ->
                item { SectionTitle(f.wallet.name) }
                item {
                    val neg = f.firstNegative
                    val risk = f.firstRisk
                    val isHousehold = f.wallet.id == Projection.HOUSEHOLD_ID || forecasts.size == 1
                    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        colors = CardDefaults.cardColors(containerColor = if (risk != null && isHousehold) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(when {
                                risk != null -> "Passerait sous zéro vers le ${risk.date.fr()} (${Money.format(risk.balanceCents)})"
                                neg != null -> "Pourrait frôler zéro vers le ${neg.date.fr()}, dans la marge d'erreur"
                                else -> "Reste au-dessus de zéro sur 60 jours"
                            }, style = MaterialTheme.typography.titleSmall)
                            Text(f.marginCents?.let { "Précision constatée : ± ${Money.format(it)}. Rejouée sur les mois passés, la prévision s'est écartée du solde réel de moins de ${Money.format(it)} trois fois sur quatre." }
                                ?: "Précision pas encore mesurable : il faut au moins 4 mois d'historique sur ce compte.",
                                style = MaterialTheme.typography.bodySmall)
                            Text("Point le plus bas : ${Money.format(f.min.balanceCents)} le ${f.min.date.fr()}. Dans 60 jours : ${Money.format(f.end.balanceCents)}.")
                            Text("Le reste (courses, virements irréguliers, petites rentrées) : ${Money.format(f.dailyVariableCents, signed = true)} par jour en moyenne sur 6 mois, " +
                                "réparti selon ton rythme habituel du mois.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (f.flows.isNotEmpty()) item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("Mouvements mensuels prévus", style = MaterialTheme.typography.labelLarge)
                        f.flows.forEach { fl ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text("le ${fl.dayOfMonth} · ${fl.label.take(34)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Text(Money.format(fl.amountCents, signed = true), style = MaterialTheme.typography.bodySmall,
                                    color = if (fl.amountCents < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
            item {
                Text("Estimation construite à partir de ce qui revient chaque mois depuis 6 mois (même libellé, montant proche) et de tes échéances. " +
                    "Une dépense exceptionnelle ou un salaire qui change de date la font varier : regarde la tendance plus que le centime.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ======================= PAIEMENTS EN DIRECT =======================

private fun openNotificationAccess(ctx: Context) {
    val detail = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, LiveNotificationService.component(ctx).flattenToString())
    runCatching { ctx.startActivity(detail) }.onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
}

private fun openAppInfo(ctx: Context) {
    runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
}

@Composable
fun LiveOpsScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val ops by vm.liveOps.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    val enabled = remember(tick) { LiveNotificationService.isEnabled(ctx) }
    // Revenir des réglages Android met l'écran à jour.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(lifecycle) { lifecycle.lifecycle.currentStateFlow.collect { if (it == androidx.lifecycle.Lifecycle.State.RESUMED) tick++ } }

    Scaffold(topBar = { BackTopBar("Paiements en direct", vm::pop) }) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (enabled) "Activé : chaque paiement notifié par Revolut est pris en compte tout de suite."
                        else "Quand tu paies, Revolut affiche une notification. MoneyPilot peut la lire pour mettre à jour le « sûr à dépenser » à la seconde, sans attendre la banque.",
                        style = MaterialTheme.typography.bodyLarge, fontWeight = if (enabled) FontWeight.SemiBold else null)
                    Text("Seules les notifications de l'application Revolut sont lues ; toutes les autres (messages, mails…) sont ignorées sans être ouvertes. " +
                        "Rien ne quitte le téléphone. Ces paiements ne deviennent pas des opérations : la synchro bancaire reste la référence et les remplace dès qu'elle les voit.",
                        style = MaterialTheme.typography.bodySmall)
                    if (!enabled) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Activation en deux étapes", style = MaterialTheme.typography.titleSmall)
                                Text("1. Android bloque cet accès pour les apps installées hors Play Store. Ouvre les infos de l'app, menu ⋮ en haut à droite, " +
                                    "puis « Autoriser les paramètres restreints » (étape inutile si l'option n'apparaît pas).", style = MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick = { openAppInfo(ctx) }) { Text("Ouvrir les infos de l'app") }
                                Text("2. Active « MoneyPilot : paiements en direct » dans l'accès aux notifications.", style = MaterialTheme.typography.bodySmall)
                                Button(onClick = { openNotificationAccess(ctx) }) { Text("Ouvrir l'accès aux notifications") }
                            }
                        }
                    } else {
                        OutlinedButton(onClick = { openNotificationAccess(ctx) }) { Text("Désactiver dans les réglages Android") }
                    }
                }
            }
            item { SectionTitle("Dernières notifications Revolut lues") }
            if (ops.isEmpty()) item {
                Text(if (enabled) "Aucune pour l'instant. Fais un paiement : il apparaîtra ici." else "Rien tant que l'accès n'est pas activé.",
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
            }
            items(ops, key = { it.id }) { op ->
                val time = java.time.Instant.ofEpochMilli(op.postedAt).atZone(java.time.ZoneId.systemDefault())
                ListItem(
                    headlineContent = { Text(if (op.parsed) op.label else "Non compris") },
                    supportingContent = {
                        Column {
                            Text("${time.toLocalDate().short()} à ${"%02dh%02d".format(time.hour, time.minute)}", style = MaterialTheme.typography.bodySmall)
                            if (!op.parsed) Text(op.raw, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    trailingContent = {
                        Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                            if (op.parsed) Text(Money.format(op.amountCents, signed = true))
                            TextButton(onClick = { vm.run { deleteLiveOp(op.id) } }) { Text("Retirer") }
                        }
                    },
                )
            }
            if (ops.any { !it.parsed }) item {
                Text("« Non compris » : la notification a été lue mais son format n'est pas reconnu (ou ce n'était pas un paiement). " +
                    "Si c'était un paiement, envoie-moi son texte pour que l'analyse l'apprenne.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (ops.isNotEmpty()) item {
                TextButton(onClick = { vm.run("Historique effacé") { clearLiveOps() } }, modifier = Modifier.padding(8.dp)) { Text("Effacer l'historique") }
            }
        }
    }
}

// ======================= IA DU TÉLÉPHONE =======================

@Composable
fun LocalAiScreen(vm: MainViewModel) {
    val ai = vm.ai
    val state by (ai?.state ?: kotlinx.coroutines.flow.MutableStateFlow(LocalAi.State.UNAVAILABLE)).collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(ai) { ai?.refresh() }
    Scaffold(topBar = { BackTopBar("IA du téléphone", vm::pop) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(when (state) {
                LocalAi.State.AVAILABLE -> "Prête. Elle fonctionne sur le téléphone, même en mode avion."
                LocalAi.State.DOWNLOADABLE -> "Disponible sur ce téléphone, à télécharger une fois (géré par Android, partagé avec d'autres apps)."
                LocalAi.State.DOWNLOADING -> "Téléchargement en cours… Ça peut prendre quelques minutes, en Wi-Fi de préférence."
                LocalAi.State.UNAVAILABLE -> "Pas disponible sur ce téléphone pour l'instant. Le service système AICore doit être à jour (Play Store) ; certains téléphones ne l'ont pas."
                LocalAi.State.ERROR -> LocalAi.phraseErreur(ai?.lastError, ai?.erreurInterne == true)
                LocalAi.State.UNKNOWN -> "Vérification…"
            }, style = MaterialTheme.typography.bodyLarge)
            if (state == LocalAi.State.DOWNLOADABLE || (state == LocalAi.State.ERROR && ai?.erreurInterne != true)) {
                Button(onClick = { scope.launch { ai?.download() } }) { Text("Télécharger le modèle") }
            }
            OutlinedButton(onClick = { scope.launch { ai?.refresh() } }) { Text("Vérifier à nouveau") }
            Text("Ce qu'elle fait dans MoneyPilot", style = MaterialTheme.typography.titleSmall)
            Text("• Répond aux questions que l'assistant de l'accueil ne comprend pas (« combien en courses depuis la rentrée ? »).\n" +
                "• Propose une catégorie pour les marchands inconnus (À catégoriser).\n" +
                "• Rédige le bilan du mois (écran Bilan).", style = MaterialTheme.typography.bodyMedium)
            Text("Ce qu'elle reçoit", style = MaterialTheme.typography.titleSmall)
            Text("Des totaux calculés par l'app (soldes, dépenses par catégorie sur 4 mois, principaux commerces du mois, échéances), jamais ton historique complet. " +
                "C'est le modèle Gemini Nano de Google, exécuté par Android sur le téléphone : le texte ne part pas sur Internet.",
                style = MaterialTheme.typography.bodyMedium)
            Text("Limites : c'est un petit modèle. Il peut mal formuler ou se tromper ; les chiffres de l'app restent la référence. " +
                "Le français n'est pas encore une langue officiellement validée par Google pour ce modèle.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ======================= RÉSILIATION =======================

@Composable
fun CancellationDialog(label: String, categoryName: String?, change: Insights.PriceChange?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val kind = if (Cancellation.isTelecom(label)) Cancellation.Kind.TELECOM else Cancellation.kindOf(categoryName)
    val letter = remember(label, kind, change) { Cancellation.letter(label, kind, change, LocalDate.now()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Résilier « ${label.take(30)} »") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Cancellation.tips(kind), style = MaterialTheme.typography.bodyMedium)
                Text("Lettre à compléter (les crochets) si la résiliation en ligne n'existe pas :", style = MaterialTheme.typography.labelLarge)
                Box(Modifier.fillMaxWidth()) { Text(letter, style = MaterialTheme.typography.bodySmall) }
                Text("Références légales données à titre indicatif : vérifie ton contrat (engagement, préavis).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Résiliation $label").putExtra(Intent.EXTRA_TEXT, letter), "Envoyer la lettre"))
            }) { Text("Partager la lettre") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}
