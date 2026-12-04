package app.moneypilot.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.AppSettings
import app.moneypilot.diag.Diagnostics
import app.moneypilot.diag.Report
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.InvestMoves
import app.moneypilot.domain.Money
import app.moneypilot.domain.WalletType
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.components.AmountField
import app.moneypilot.ui.components.BackTopBar
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

// ======================= RAPPORT D'INCIDENT =======================

@Composable
fun ReportScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var withNotifs by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(withNotifs) { text = Report.build(ctx, withNotifs, "") }

    fun share() = scope.launch {
        val content = Report.build(ctx, withNotifs, note)
        val dir = File(ctx.cacheDir, "rapports").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val f = File(dir, "moneypilot-rapport-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))}.txt").apply { writeText(content) }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.rapports", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, f.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Envoyer le rapport"))
        Diagnostics.clearCrash(ctx)
    }

    Scaffold(topBar = { BackTopBar("Signaler un problème", vm::pop) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Crée un fichier à joindre dans la conversation avec l'assistant qui développe l'app : version, téléphone, réglages, " +
                "nombre d'opérations, durées des traitements, erreurs et dernier plantage.", style = MaterialTheme.typography.bodyMedium)
            Text("Il ne contient aucun montant, aucun libellé d'opération, aucun nom de compte. Rien n'est envoyé tout seul : " +
                "c'est toi qui choisis où le partager. Le contenu complet est affiché plus bas.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(note, { note = it.take(1000) }, label = { Text("Ce qui se passe (facultatif)") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(withNotifs, { withNotifs = it })
                Text("Joindre le texte des notifications Revolut des 15 derniers jours, pour corriger leur lecture (commerçants et montants inclus)",
                    style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { share() }, modifier = Modifier.fillMaxWidth()) { Text("Créer et partager le fichier") }
            Text("Contenu", style = MaterialTheme.typography.titleSmall)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(text ?: "Préparation…", Modifier.padding(10.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}

// ======================= PLACEMENTS =======================

@Composable
fun InvestmentsScreen(vm: MainViewModel, settings: AppSettings) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    var walletId by remember { mutableStateOf(settings.investWalletId) }
    val wallet = wallets.firstOrNull { it.id == walletId && it.type == WalletType.PLACEMENT }
    var value by remember { mutableStateOf("") }
    val today = LocalDate.now()

    Scaffold(topBar = { BackTopBar("Placements", vm::pop) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (wallet == null) {
                Text("La connexion bancaire ne voit que les comptes de paiement : c'est la règle de la directive européenne (DSP2) qu'utilise Enable Banking. " +
                    "Compte de courtage, robo-advisor, cryptos et or n'y figurent pas, chez Revolut comme ailleurs.", style = MaterialTheme.typography.bodyMedium)
                Text("MoneyPilot peut quand même les suivre : un portefeuille « Placements » reçoit automatiquement tes versements et retraits " +
                    "(« To Robo portfolio », « To investment account », « Exchanged to XAU »…), qui cessent d'être comptés comme des dépenses. " +
                    "Tu reportes la valeur affichée par Revolut quand tu veux, et l'app calcule ton gain ou ta perte.", style = MaterialTheme.typography.bodyMedium)
                Text("Valeur actuelle : dans Revolut, onglet Investir, additionne le compte de courtage, le robo-advisor et les cryptos ou métaux.",
                    style = MaterialTheme.typography.bodySmall)
                AmountField(value, { value = it }, label = "Valeur totale aujourd'hui (€)")
                Button(enabled = Money.parseEurosToCents(value) != null, onClick = {
                    val cents = Money.parseEurosToCents(value) ?: return@Button
                    vm.run {
                        val (id, n) = setupInvestWallet("Placements Revolut", cents)
                        settings.investWalletId = id; settings.investValueDay = today.toEpochDay(); settings.anchorWallet(id); walletId = id
                        vm.toast("Placements suivis : $n mouvement(s) rangé(s)")
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Suivre mes placements") }
            } else {
                val bal = FinanceEngine.balances(wallets, txs)[wallet.id] ?: 0L
                val sum = InvestMoves.summary(wallet.id, bal, txs)
                val age = if (settings.investValueDay > 0) today.toEpochDay() - settings.investValueDay else null
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(wallet.name, style = MaterialTheme.typography.labelLarge)
                        Text(Money.format(sum.valueCents), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(age?.let { if (it == 0L) "valeur mise à jour aujourd'hui" else "valeur mise à jour il y a $it jour(s)" } ?: "valeur jamais mise à jour",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("Versé ${Money.format(sum.depositedCents)} · retiré ${Money.format(sum.withdrawnCents)} · net ${Money.format(sum.netInCents)}")
                Text("Gain ou perte depuis le début du suivi : ${Money.format(sum.gainCents, signed = true)}",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (sum.gainCents < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                Text("Calculé avec les mouvements que la banque transmet. Ceux d'avant ta première synchro ne sont pas connus : le gain affiché est alors approximatif.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (age != null && age > 30) Text("Pense à mettre à jour la valeur : la dernière date de plus d'un mois.", color = MaterialTheme.colorScheme.error)
                AmountField(value, { value = it }, label = "Nouvelle valeur affichée par Revolut (€)")
                OutlinedButton(enabled = Money.parseEurosToCents(value) != null, onClick = {
                    val cents = Money.parseEurosToCents(value) ?: return@OutlinedButton
                    vm.run("Valeur mise à jour") { setWalletValue(wallet.id, cents); settings.investValueDay = today.toEpochDay(); settings.anchorWallet(wallet.id); value = "" }
                }, modifier = Modifier.fillMaxWidth()) { Text("Mettre à jour la valeur") }
                Text("Les placements comptent dans le total « tous comptes », pas dans le disponible ni dans le matelas de sécurité : " +
                    "leur valeur varie et les revendre prend quelques jours.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
