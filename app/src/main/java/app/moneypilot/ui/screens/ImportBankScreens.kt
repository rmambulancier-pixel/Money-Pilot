package app.moneypilot.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.data.bank.BankService
import app.moneypilot.data.bank.EnableBankingClient
import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.Money
import app.moneypilot.domain.WalletType
import app.moneypilot.domain.importing.CsvParser
import app.moneypilot.domain.importing.ImportPlanner
import app.moneypilot.domain.importing.OfxParser
import app.moneypilot.domain.importing.TextDecoding
import app.moneypilot.ui.ImportSession
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.Dropdown
import app.moneypilot.ui.components.Pill
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.fr
import app.moneypilot.ui.components.frShort
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// ======================= IMPORT DE FICHIER =======================

@Composable
fun ImportScreen(vm: MainViewModel) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var walletId by rememberSaveable { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sections by remember { mutableStateOf<List<app.moneypilot.domain.importing.RevolutStatementParser.Section>?>(null) }
    var pdfSource by remember { mutableStateOf(false) }
    /** Empreinte du relevé de Coffre en cours de lecture. */
    var coffreSha by remember { mutableStateOf<String?>(null) }
    val links by vm.bankLinks.collectAsStateWithLifecycle()
    val active = wallets.filter { !it.archived }
    androidx.compose.runtime.LaunchedEffect(active) { if (walletId == null) walletId = active.firstOrNull()?.id }

    /** Lit un relevé et ouvre l'aperçu. [sha] : relevé venu de Coffre. */
    fun lire(sha: String?, contenu: suspend () -> ByteArray) {
        val wid = walletId ?: return
        busy = true
        coffreSha = sha
        scope.launch {
            try {
                val bytes = contenu()
                if (app.moneypilot.export.PdfText.isPdf(bytes)) {
                    val text = withContext(Dispatchers.Default) { app.moneypilot.export.PdfText.extract(context, bytes) }
                    if (!app.moneypilot.domain.importing.RevolutPdfParser.looksLikeIt(text))
                        throw app.moneypilot.domain.importing.ImportException("Ce PDF n'est pas un relevé Revolut. Pour une autre banque, exporte les opérations en CSV ou OFX.")
                    val r = withContext(Dispatchers.Default) { app.moneypilot.domain.importing.RevolutPdfParser.parseText(text) }
                    pdfSource = true
                    sections = r.sections
                    if (r.skipped.isNotEmpty()) vm.toast("Ignoré : " + r.skipped.joinToString(", "))
                    return@launch
                }
                pdfSource = false
                val headText = TextDecoding.decode(bytes)
                if (app.moneypilot.domain.importing.RevolutStatementParser.looksLikeIt(headText)) {
                    sections = withContext(Dispatchers.Default) { app.moneypilot.domain.importing.RevolutStatementParser.parse(bytes) }
                    return@launch
                }
                val lines = withContext(Dispatchers.Default) {
                    val head = TextDecoding.decode(bytes.copyOfRange(0, minOf(bytes.size, 2000)))
                    if (OfxParser.looksLikeOfx(head)) OfxParser.parse(bytes) else CsvParser.parse(bytes)
                }
                val source = if (lines.firstOrNull()?.externalId?.startsWith("ofx") == true) "OFX" else "CSV"
                val plan = vm.repo.planImport(wid, lines, source)
                vm.ouvrirApercus(listOf(ImportSession("Import ${source}", wid, source, plan, coffreSha = sha)), sha)
            } catch (e: Exception) {
                vm.toast(e.message ?: "Fichier illisible")
            } finally { busy = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lire(null) { withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes() } } }
    }

    sections?.let { secs -> SectionMappingDialog(secs, wallets, links, vm, if (pdfSource) "PDF" else "CSV", coffreSha) { sections = null } }
    Scaffold(topBar = { BackTopBar("Importer un relevé", vm::pop) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Depuis l'espace client de votre banque (site ou application), exportez vos opérations au format OFX ou CSV, puis choisissez le fichier ici. " +
                "Les relevés Revolut sont reconnus, en CSV consolidé comme en PDF (compte courant, compte joint, compte d'épargne avec ses intérêts) : chaque compte est associé à son portefeuille.")
            Text("Tout se passe sur le téléphone : aucune connexion n'est utilisée pour l'import de fichier.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Dropdown("Portefeuille de destination", active, active.firstOrNull { it.id == walletId }, { it.name }, { walletId = it.id }, Modifier.fillMaxWidth())
            Button(enabled = !busy && walletId != null, onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                Text("Choisir le fichier")
            }
            if (busy) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(end = 12.dp)); Text("Lecture…") }
            vm.settings?.let { s ->
                RelevesCoffre(vm, s, busy || walletId == null) { r ->
                    lire(r.sha256) {
                        val doc = withContext(Dispatchers.IO) { app.moneypilot.exchange.CoffreClient.document(context, r) }
                        doc.valeur ?: throw app.moneypilot.domain.importing.ImportException(
                            if (doc.etat == app.moneypilot.exchange.CoffreClient.Etat.ILLISIBLE) "Ce relevé n'a pas pu être lu dans Coffre." else doc.etat.phrase)
                    }
                }
            }
            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Ce qui se passe ensuite", style = MaterialTheme.typography.titleSmall)
                    Text("• Les lignes déjà importées sont ignorées automatiquement.")
                    Text("• Une ligne qui ressemble à une saisie manuelle (même montant à 3 jours près) est décochée : laissez-la décochée pour rapprocher les deux.")
                    Text("• Les catégories sont devinées, puis apprises à chaque correction.")
                }
            }
        }
    }
}

/** Relevé multi-comptes : chaque compte du fichier est associé à un portefeuille (ou ignoré). */
@Composable
private fun SectionMappingDialog(
    sections: List<app.moneypilot.domain.importing.RevolutStatementParser.Section>,
    wallets: List<WalletEntity>,
    links: List<BankLinkEntity>,
    vm: MainViewModel,
    source: String,
    coffreSha: String?,
    onDone: () -> Unit,
) {
    data class Choice(val id: Long?, val label: String)
    val choices = listOf(Choice(-1, "Ignorer ce compte"), Choice(null, "Créer un nouveau portefeuille")) +
        wallets.filter { !it.archived }.map { Choice(it.id, it.name) }
    fun guess(sec: app.moneypilot.domain.importing.RevolutStatementParser.Section): Long? = when {
        sec.name.startsWith("Compte d'épargne") -> vm.savingsWalletId().takeIf { id -> id > 0 && wallets.any { it.id == id } }
            ?: wallets.firstOrNull { it.type == WalletType.EPARGNE && !it.archived }?.id
        sec.name.startsWith("Compte de ") -> -1L // compte d'un enfant : ignoré sauf choix contraire
        else -> sec.iban?.let { iban -> links.firstOrNull { it.ibanMasked == EnableBankingClient.maskIban(iban) }?.walletId } ?: -1L
    }
    var mapping by remember { mutableStateOf(sections.associate { it.name to guess(it) }) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Relevé Revolut : ${sections.size} compte(s)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                sections.forEach { sec ->
                    val first = sec.lines.minOf { it.date }; val last = sec.lines.maxOf { it.date }
                    Text("${sec.name} · ${EnableBankingClient.maskIban(sec.iban)}", style = MaterialTheme.typography.titleSmall)
                    Text("${sec.lines.size} opérations du ${first.frShort()} ${first.year} au ${last.frShort()} ${last.year}", style = MaterialTheme.typography.bodySmall)
                    when (sec.verified) {
                        true -> Text("Soldes vérifiés : ouverture + opérations = clôture", style = MaterialTheme.typography.bodySmall, color = incomeColor())
                        false -> Text("Attention : les opérations lues ne retombent pas sur le solde de clôture du relevé", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        null -> Unit
                    }
                    Dropdown("Portefeuille", choices, choices.firstOrNull { it.id == mapping[sec.name] }, { it.label },
                        { c -> mapping = mapping + (sec.name to c.id) }, Modifier.fillMaxWidth())
                }
                Text("Les opérations déjà reçues par la synchronisation bancaire sont reconnues (même montant à 2 jours près) et ne seront pas dupliquées.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    try {
                        val sessions = mutableListOf<ImportSession>()
                        for (sec in sections) {
                            val choice = mapping[sec.name]
                            if (choice == -1L) continue
                            val wid = choice ?: vm.repo.saveWallet(WalletEntity(
                                name = app.moneypilot.domain.WalletMerge.friendlyName("Revolut", if (sec.name.contains("joint", true)) "joint" else null),
                                type = if (sec.name.startsWith("Compte d'épargne")) WalletType.EPARGNE else WalletType.COURANT, initialBalanceCents = 0))
                            sessions += ImportSession("Revolut : ${sec.name}", wid, source, vm.repo.planImport(wid, sec.lines, source), coffreSha = coffreSha)
                        }
                        onDone()
                        vm.ouvrirApercus(sessions, coffreSha)
                    } catch (e: Exception) { vm.toast(e.message ?: "Erreur") }
                }
            }) { Text("Continuer") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Annuler") } },
    )
}

@Composable
fun ImportPreviewScreen(vm: MainViewModel) {
    val session by vm.importSession.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val s = session ?: run {
        androidx.compose.runtime.LaunchedEffect(Unit) { vm.pop() }
        return
    }
    var selected by remember(s) { mutableStateOf(s.plan.filter { it.selectedByDefault }.map { it.line.externalId }.toSet()) }
    val wallet = wallets.firstOrNull { it.id == s.walletId }
    val newCount = s.plan.count { it.status == ImportPlanner.Status.NEW }
    val dupCount = s.plan.count { it.status == ImportPlanner.Status.POSSIBLE_DUPLICATE }
    val doneCount = s.plan.count { it.status == ImportPlanner.Status.ALREADY_IMPORTED }
    val selectedSum = s.plan.filter { it.line.externalId in selected }.sumOf { it.line.amountCents }
    val appBalance = wallet?.let { FinanceEngine.walletBalance(it, txs) }

    Scaffold(topBar = { BackTopBar(s.title, { vm.importSession.value = null; vm.pop() }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Vers « ${wallet?.name ?: "?"} » : $newCount nouvelle(s), $dupCount doublon(s) probable(s), $doneCount déjà présente(s).",
                    style = MaterialTheme.typography.bodyMedium)
                Text("Sélection : ${selected.size} ligne(s), total ${Money.format(selectedSum, signed = true)}", style = MaterialTheme.typography.titleSmall)
                if (s.bankBalanceCents != null && appBalance != null) {
                    val after = appBalance + selectedSum
                    val gap = s.bankBalanceCents - after
                    Text("Solde banque ${Money.format(s.bankBalanceCents)} · solde MoneyPilot après import ${Money.format(after)}" +
                        if (gap != 0L) " · écart ${Money.format(gap, signed = true)}" else " · identique",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (gap == 0L) incomeColor() else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider()
            LazyColumn(Modifier.weight(1f)) {
                items(s.plan, key = { it.line.externalId }) { p ->
                    val checked = p.line.externalId in selected
                    val enabled = p.status != ImportPlanner.Status.ALREADY_IMPORTED
                    ListItem(
                        leadingContent = {
                            Checkbox(checked = checked, enabled = enabled, onCheckedChange = { c ->
                                selected = if (c) selected + p.line.externalId else selected - p.line.externalId
                            })
                        },
                        headlineContent = { Text(p.line.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(p.line.date.frShort())
                                when (p.status) {
                                    ImportPlanner.Status.ALREADY_IMPORTED -> Pill("déjà importée", MaterialTheme.colorScheme.outline)
                                    ImportPlanner.Status.POSSIBLE_DUPLICATE -> Pill(if (checked) "doublon probable" else "sera rapprochée", MaterialTheme.colorScheme.tertiary)
                                    ImportPlanner.Status.NEW -> Unit
                                }
                            }
                        },
                        trailingContent = {
                            Text(Money.format(p.line.amountCents, signed = true), color = if (p.line.amountCents >= 0) incomeColor() else expenseColor())
                        },
                        modifier = Modifier.clickable(enabled = enabled) {
                            selected = if (checked) selected - p.line.externalId else selected + p.line.externalId
                        },
                    )
                }
            }
            Button(
                enabled = selected.isNotEmpty() || dupCount > 0,
                onClick = {
                    vm.run(then = { vm.nextReviewOrPop() }) {
                        val res = applyImport(s.walletId, s.plan, selected, s.source)
                        s.bankLinkId?.let { lid ->
                            bankLinksNow().firstOrNull { it.id == lid }?.let { l ->
                                saveBankLink(l.copy(lastSyncMillis = System.currentTimeMillis(), lastBankBalanceCents = s.bankBalanceCents ?: l.lastBankBalanceCents))
                            }
                        }
                        vm.toast("${res.inserted} opération(s) ajoutée(s)" + if (res.reconciled > 0) ", ${res.reconciled} rapprochée(s)" else "")
                        // Relevé de Coffre : traité une fois son dernier compte validé.
                        s.coffreSha?.let { sha -> if (vm.pendingReviews.value.none { it.coffreSha == sha }) vm.releveTraite(sha) }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) { Text("Importer ${selected.size} opération(s)") }
        }
    }
}

// ======================= BANQUE (ENABLE BANKING) =======================

@Composable
fun BankScreen(vm: MainViewModel, bank: BankService, settings: app.moneypilot.AppSettings) {
    val links by vm.bankLinks.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var configured by remember { mutableStateOf(bank.isConfigured) }
    var appId by rememberSaveable { mutableStateOf(bank.applicationId ?: "") }
    var redirect by rememberSaveable { mutableStateOf(bank.redirectUrl) }
    var pem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var banks by remember { mutableStateOf<List<EnableBankingClient.Aspsp>?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var pendingSession by remember { mutableStateOf<Pair<BankService.PendingAuth, EnableBankingClient.Session>?>(null) }
    var pasteUrl by rememberSaveable { mutableStateOf("") }
    var confirmForget by remember { mutableStateOf(false) }
    var autoSync by remember { mutableStateOf(settings.autoBankSync) }

    val keyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            pem = runCatching { withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) } } }.getOrNull()
            if (pem == null) vm.toast("Fichier illisible")
        }
    }

    fun launch(label: String, block: suspend () -> Unit) {
        busy = label
        scope.launch {
            try { block() } catch (e: EnableBankingClient.ApiException) {
                vm.toast(if (e.code == "EXPIRED_SESSION" || e.status == 401) "Accès expiré : reconnectez la banque." else "Banque : ${e.message}")
            } catch (e: Exception) {
                vm.toast(e.message ?: e.javaClass.simpleName)
            } finally { busy = null }
        }
    }

    // Retour de la page bancaire (WebView) : l'URL de retour est déposée ici par BankWebScreen.
    val callback by BankCallback.url.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(callback) {
        val url = callback ?: return@LaunchedEffect
        BankCallback.url.value = null
        launch("Finalisation…") { pendingSession = bank.completeAuth(url) }
    }

    Scaffold(topBar = { BackTopBar("Connexion bancaire", vm::pop) }) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad).imePadding()) {
            item {
                Card(Modifier.fillMaxWidth().padding(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Comment ça marche", style = MaterialTheme.typography.titleSmall)
                        Text("La lecture de vos comptes passe par Enable Banking, agrégateur agréé (DSP2), avec votre propre application en mode « comptes personnels ». " +
                            "Vous vous identifiez sur le site de votre banque : MoneyPilot ne voit jamais vos identifiants bancaires.", style = MaterialTheme.typography.bodySmall)
                        Text("Accès en lecture seule, valable jusqu'à 180 jours selon la banque. Chaque synchronisation passe par un aperçu avant enregistrement. Aucune donnée n'est envoyée à une IA.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            if (!configured) {
                item { SectionTitle("Mise en place (une seule fois, environ 10 minutes)") }
                item {
                    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("1. Créez un compte gratuit sur Enable Banking.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://enablebanking.com/sign-in/"))) }
                        }) { Text("Ouvrir enablebanking.com") }
                        Text("2. Dans « API applications », ajoutez une application : environnement Production, nom « MoneyPilot », " +
                            "et collez cette adresse de retour :", style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(redirect, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(redirect)); vm.toast("Adresse copiée")
                            }) { Text("Copier") }
                        }
                        Text("3. Laissez le site générer la clé : le fichier .pem est téléchargé sur le téléphone. Notez l'« Application ID » affiché.",
                            style = MaterialTheme.typography.bodyMedium)
                        Text("4. Sur la page de l'application, « Activate by linking accounts » : choisissez votre banque et autorisez vos comptes. " +
                            "C'est ce qui rend l'accès gratuit (mode comptes personnels).", style = MaterialTheme.typography.bodyMedium)
                        Text("5. Revenez ici, remplissez les deux champs ci-dessous.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(appId, { appId = it }, label = { Text("Application ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(redirect, { redirect = it }, label = { Text("Adresse de retour déclarée") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { keyPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (pem == null) "Choisir la clé privée (.pem)" else "Clé chargée ✓")
                        }
                        Button(enabled = appId.isNotBlank() && pem != null, onClick = {
                            try {
                                bank.saveConfig(appId, pem!!, redirect)
                                pem = null
                                configured = true
                                vm.toast("Identifiants enregistrés (chiffrés sur le téléphone)")
                            } catch (e: Exception) { vm.toast(e.message ?: "Clé invalide") }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer") }
                        Text("Après enregistrement, le fichier .pem peut être supprimé du téléphone : la clé est conservée chiffrée par la puce de sécurité.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Synchronisation automatique")
                            Text("À l'ouverture de l'app (au plus toutes les 2 h) et en arrière-plan (toutes les 6 à 8 h). Les doublons probables restent à vérifier.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        androidx.compose.material3.Switch(autoSync, { autoSync = it; settings.autoBankSync = it })
                    }
                }
                if (links.isNotEmpty()) {
                    item { SectionTitle("Comptes reliés") }
                    items(links, key = { it.id }) { l -> LinkCard(l, wallets, txs, busy == null, vm, bank, ::launch) }
                }
                item { SectionTitle("Ajouter une banque") }
                item {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (banks == null) {
                            Button(enabled = busy == null, onClick = { launch("Chargement des banques…") { banks = bank.listBanks() } },
                                modifier = Modifier.fillMaxWidth()) { Text("Choisir ma banque") }
                        } else {
                            OutlinedTextField(search, { search = it }, label = { Text("Rechercher une banque") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                banks?.let { list ->
                    val filtered = list.distinctBy { it.name }.filter { search.isBlank() || it.name.contains(search.trim(), ignoreCase = true) }.take(40)
                    items(filtered, key = { "b${it.name}" }) { b ->
                        ListItem(
                            headlineContent = { Text(b.name) },
                            supportingContent = { Text("Accès jusqu'à ${b.maxConsentSeconds / 86_400} jours" + if (b.beta) " · bêta" else "") },
                            modifier = Modifier.clickable(enabled = busy == null) {
                                launch("Ouverture de ${b.name}…") {
                                    val url = bank.startAuth(b)
                                    vm.push(Route.BankWeb(url))
                                }
                            },
                        )
                    }
                }
                item {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Si la page de la banque s'est ouverte ailleurs, collez ici l'adresse affichée à la fin (elle commence par votre adresse de retour) :",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(pasteUrl, { pasteUrl = it }, label = { Text("Adresse de retour") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        FilledTonalButton(enabled = pasteUrl.isNotBlank() && busy == null, onClick = {
                            val u = pasteUrl; pasteUrl = ""
                            launch("Finalisation…") { pendingSession = bank.completeAuth(u) }
                        }) { Text("Valider l'adresse") }
                        HorizontalDivider()
                        TextButton(onClick = { confirmForget = true }) { Text("Oublier les identifiants Enable Banking") }
                    }
                }
            }
            if (busy != null) item {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(end = 12.dp)); Text(busy!!) }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }

    pendingSession?.let { (auth, session) ->
        AccountMappingDialog(auth, session, wallets, links, vm) {
            pendingSession = null
            vm.autoSync(bank, force = true)   // premier import (90 jours) tout de suite
        }
    }
    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Oublier les identifiants ?") },
            text = { Text("Les comptes reliés seront déconnectés. Vos opérations déjà importées sont conservées.") },
            confirmButton = {
                TextButton(onClick = {
                    bank.clearConfig(); configured = false; confirmForget = false
                    vm.run("Connexion bancaire supprimée") { bankLinksNow().forEach { deleteBankLink(it.id) } }
                }) { Text("Oublier") }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Annuler") } },
        )
    }
}

@Composable
private fun LinkCard(
    l: BankLinkEntity,
    wallets: List<WalletEntity>,
    txs: List<app.moneypilot.data.db.TransactionEntity>,
    enabled: Boolean,
    vm: MainViewModel,
    bank: BankService,
    launch: (String, suspend () -> Unit) -> Unit,
) {
    val wallet = wallets.firstOrNull { it.id == l.walletId }
    val expired = l.validUntilMillis < System.currentTimeMillis()
    val appBalance = wallet?.let { FinanceEngine.walletBalance(it, txs) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("${l.bankName} · ${l.accountLabel}", style = MaterialTheme.typography.titleSmall)
            Text("${l.ibanMasked} → « ${wallet?.name ?: "?"} »", style = MaterialTheme.typography.bodySmall)
            val until = Instant.ofEpochMilli(l.validUntilMillis).atZone(ZoneId.systemDefault()).toLocalDate()
            Text(if (expired) "Accès expiré : reconnectez cette banque." else "Accès valable jusqu'au ${until.fr()}",
                style = MaterialTheme.typography.bodySmall, color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            l.lastSyncMillis?.let {
                Text("Dernière synchro : " + Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().fr(), style = MaterialTheme.typography.bodySmall)
            }
            if (l.lastBankBalanceCents != null && appBalance != null) {
                val gap = l.lastBankBalanceCents - appBalance
                Text("Solde banque ${Money.format(l.lastBankBalanceCents)} · MoneyPilot ${Money.format(appBalance)}" +
                    if (gap != 0L) " · écart ${Money.format(gap, signed = true)}" else " ✓",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(enabled = enabled && !expired, onClick = {
                    launch("Synchronisation…") {
                        val f = bank.fetch(l)
                        val plan = vm.repo.planImport(l.walletId, f.lines, "BANK")
                        vm.importSession.value = ImportSession("Synchro ${l.bankName}", l.walletId, "BANK", plan, l.id, f.bankBalanceCents)
                        vm.push(Route.ImportPreview)
                    }
                }) { Text("Synchroniser") }
                if (expired || l.validUntilMillis - System.currentTimeMillis() < 14L * 86_400_000) {
                    TextButton(enabled = enabled, onClick = {
                        launch("Ouverture de ${l.bankName}…") {
                            val b = bank.listBanks().firstOrNull { it.name == l.bankName } ?: error("Banque introuvable : choisissez-la dans la liste.")
                            vm.push(Route.BankWeb(bank.startAuth(b)))
                        }
                    }) { Text("Renouveler") }
                }
                TextButton(onClick = { vm.run("Compte délié") { deleteBankLink(l.id) } }) { Text("Délier") }
            }
        }
    }
}

/** Associe chaque compte autorisé à un portefeuille existant, ou en crée un. */
@Composable
private fun AccountMappingDialog(
    auth: BankService.PendingAuth,
    session: EnableBankingClient.Session,
    wallets: List<WalletEntity>,
    existingLinks: List<BankLinkEntity>,
    vm: MainViewModel,
    onDone: () -> Unit,
) {
    data class Choice(val walletId: Long?, val label: String)
    val choices = listOf(Choice(null, "Créer un nouveau portefeuille"), Choice(-1, "Ne pas relier")) +
        wallets.filter { !it.archived }.map { Choice(it.id, it.name) }
    // Renouvellement : un compte déjà relié (même IBAN) retrouve automatiquement son portefeuille.
    fun previous(a: EnableBankingClient.Account) =
        existingLinks.firstOrNull { a.iban != null && it.ibanMasked == EnableBankingClient.maskIban(a.iban) }
            ?: existingLinks.firstOrNull { it.bankName == auth.bankName && a.name != null && it.accountLabel == a.name }
    var mapping by remember { mutableStateOf(session.accounts.associate { it.uid to previous(it)?.walletId }) }

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("${auth.bankName} : ${session.accounts.size} compte(s)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (session.accounts.isEmpty()) Text("Aucun compte reçu. Vérifiez que vos comptes sont bien liés dans le portail Enable Banking (mode comptes personnels).")
                session.accounts.forEach { a ->
                    Text("${a.name ?: "Compte"} · ${EnableBankingClient.maskIban(a.iban)}", style = MaterialTheme.typography.titleSmall)
                    Dropdown("Portefeuille", choices, choices.firstOrNull { it.walletId == mapping[a.uid] }, { it.label },
                        { c -> mapping = mapping + (a.uid to c.walletId) }, Modifier.fillMaxWidth())
                }
                Text("Conseil : pour un nouveau portefeuille, le solde de départ est fixé à 0. Le premier import sur 90 jours et le solde bancaire affiché vous permettront d'ajuster.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val validUntil = (session.validUntil ?: Instant.now().plusSeconds(90L * 86_400)).toEpochMilli()
                vm.run("Comptes reliés", then = onDone) {
                    session.accounts.forEach { a ->
                        val choice = mapping[a.uid]
                        if (choice == -1L) return@forEach
                        previous(a)?.let { old -> if (old.accountUid != a.uid) deleteBankLink(old.id) }
                        val walletId = choice
                            ?: saveWallet(WalletEntity(name = app.moneypilot.domain.WalletMerge.friendlyName(auth.bankName, a.name),
                                type = WalletType.COURANT, initialBalanceCents = 0))
                        saveBankLink(BankLinkEntity(
                            accountUid = a.uid, walletId = walletId, bankName = auth.bankName,
                            accountLabel = a.name ?: "Compte", ibanMasked = EnableBankingClient.maskIban(a.iban),
                            sessionId = session.sessionId, validUntilMillis = validUntil,
                        ))
                    }
                }
            }) { Text("Relier") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Annuler") } },
    )
}

/** Boîte aux lettres entre la page bancaire et l'écran Banque. */
object BankCallback {
    val url = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

/**
 * Page de la banque dans l'application. Quand la banque redirige vers l'adresse de retour,
 * la navigation est interceptée (la page n'est jamais chargée) et le code est récupéré.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BankWebScreen(vm: MainViewModel, route: Route.BankWeb, bank: BankService) {
    val context = LocalContext.current
    Scaffold(topBar = { BackTopBar("Authentification bancaire", vm::pop) }) { pad ->
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val url = request.url.toString()
                            return when {
                                bank.isCallback(url) -> {
                                    BankCallback.url.value = url
                                    vm.pop()
                                    true
                                }
                                // Validation dans l'application de la banque (ex. « ouvrir l'appli »).
                                url.startsWith("intent:") -> {
                                    // Lien venant du web : on le neutralise (pas de composant ciblé, catégorie BROWSABLE obligatoire).
                                    runCatching {
                                        val i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME).apply {
                                            addCategory(Intent.CATEGORY_BROWSABLE)
                                            component = null
                                            selector = null
                                        }
                                        context.startActivity(i)
                                    }
                                    true
                                }
                                !url.startsWith("https://") && !url.startsWith("http://") -> {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                    true
                                }
                                else -> false
                            }
                        }
                    }
                    loadUrl(route.url)
                }
            },
            modifier = Modifier.fillMaxSize().padding(pad),
        )
    }
}
