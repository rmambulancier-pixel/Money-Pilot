package app.moneypilot.ui.screens

import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.FamilyRestroom
import androidx.compose.material.icons.filled.ShoppingCart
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.AppSettings
import app.moneypilot.BuildConfig
import app.moneypilot.data.backup.BackupContent
import app.moneypilot.data.backup.BackupCrypto
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.CategoryKind
import app.moneypilot.domain.FinanceEngine
import app.moneypilot.domain.Money
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.WalletType
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.components.AmountField
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.ConfirmDialog
import app.moneypilot.ui.components.Dropdown
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.fr
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun MoreScreen(vm: MainViewModel) {
    app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
        item { MoreGroup("Comprendre", listOf(
            MoreEntry("Alertes", "Budgets, découvert, prélèvements, hausses de prix", Icons.Filled.Warning) { vm.push(Route.Alerts) },
            MoreEntry("Économies", "Dépenser moins, mettre de côté, gagner plus", app.moneypilot.ui.components.MpIcons.Flag) { vm.push(Route.Savings) },
            MoreEntry("Boutique", "Étal : ventes, marge, stock, trésorerie, projections", Icons.Filled.ShoppingCart) { vm.push(Route.Boutique) },
            MoreEntry("Coach", "Score, priorités, simulateur", app.moneypilot.ui.components.MpIcons.Sparkle) { vm.push(Route.Coach) },
            MoreEntry("Solde prévu", "Chaque compte jour par jour sur 60 jours", app.moneypilot.ui.components.MpIcons.BarChart) { vm.push(Route.Forecast) },
            MoreEntry("Abonnements", "Total mensuel, doublons, résiliation", app.moneypilot.ui.components.MpIcons.Calendar) { vm.push(Route.Subscriptions) },
            MoreEntry("Proches", "Versé et reçu avec chacun", Icons.Filled.AccountBox) { vm.push(Route.People) },
            MoreEntry("IA du téléphone", "Gemini Nano, sur l'appareil", app.moneypilot.ui.components.MpIcons.Sparkle) { vm.push(Route.LocalAi) },
        )) }
        item { MoreGroup("Planifier", listOf(
            MoreEntry("Budget du foyer", "La semaine, jusqu'à la paie, les habitudes", Icons.Rounded.FamilyRestroom) { vm.push(Route.Foyer) },
            MoreEntry("À prévoir", "Noël, anniversaires, rentrée : combien mettre de côté", Icons.Rounded.CardGiftcard) { vm.push(Route.Prevoir) },
            MoreEntry("Plan du mois", "Vie courante jusqu'à la paie, salaire attendu (MesHeures)", app.moneypilot.ui.components.MpIcons.Flag) { vm.push(Route.Plan) },
            MoreEntry("Mois et paie", "Caler les mois sur ton salaire", app.moneypilot.ui.components.MpIcons.Calendar) { vm.push(Route.Cycle) },
            MoreEntry("Échéances", "Loyer, abonnements, crédits, salaire", app.moneypilot.ui.components.MpIcons.Calendar) { vm.push(Route.Schedule) },
            MoreEntry("Objectifs d'épargne", "Voyage, fonds d'urgence…", app.moneypilot.ui.components.MpIcons.Flag) { vm.push(Route.Goals) },
        )) }
        item { MoreGroup("Comptes et données", listOf(
            MoreEntry("Connexion bancaire", "Synchroniser via Enable Banking (DSP2)", app.moneypilot.ui.components.MpIcons.Bank) { vm.push(Route.Bank) },
            MoreEntry("Paiements en direct", "Notifications Revolut, solde à la seconde", app.moneypilot.ui.components.MpIcons.Bank) { vm.push(Route.LiveOps) },
            MoreEntry("Placements", "Courtage, robo-advisor, cryptos", app.moneypilot.ui.components.MpIcons.BarChart) { vm.push(Route.Investments) },
            MoreEntry("Portefeuilles", "Comptes, espèces, épargne", Icons.Filled.AccountBox) { vm.push(Route.Wallets) },
            MoreEntry("Catégories", "Besoins ou envies, règles apprises", Icons.AutoMirrored.Filled.List) { vm.push(Route.Categories) },
            MoreEntry("À catégoriser", "Classer les opérations par marchand", Icons.AutoMirrored.Filled.List) { vm.push(Route.Categorize) },
            MoreEntry("Importer un relevé", "Fichier OFX ou CSV, sans connexion", app.moneypilot.ui.components.MpIcons.Upload) { vm.push(Route.Import) },
            MoreEntry("Corbeille", "Restaurer une opération supprimée", Icons.Filled.Delete) { vm.push(Route.Trash) },
        )) }
        item { MoreGroup("Protection", listOf(
            MoreEntry("Sauvegarde et exports", "Fichier chiffré, Excel, rapport PDF", Icons.Filled.Refresh) { vm.push(Route.Backup) },
            MoreEntry("Sécurité", "Verrouillage, captures d'écran", Icons.Filled.Lock) { vm.push(Route.Security) },
            MoreEntry("Signaler un problème", "Diagnostic à envoyer, sans montant", Icons.Filled.Info) { vm.push(Route.Report) },
            MoreEntry("À propos", "Version ${BuildConfig.VERSION_NAME}", Icons.Filled.Info) { vm.push(Route.About) },
        )) }
    }
}

private class MoreEntry(val title: String, val subtitle: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val onClick: () -> Unit)

@Composable
private fun MoreGroup(title: String, entries: List<MoreEntry>) {
    SectionTitle(title)
    app.moneypilot.ui.components.MpCard(Modifier.padding(horizontal = 16.dp), padding = 4.dp) {
        entries.forEachIndexed { i, e ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 72.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            ListItem(
                headlineContent = { Text(e.title) },
                supportingContent = { Text(e.subtitle) },
                leadingContent = {
                    androidx.compose.foundation.layout.Box(
                        Modifier.size(40.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) { Icon(e.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp)) }
                },
                colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                modifier = Modifier.clickable(onClick = e.onClick),
            )
        }
    }
}

// ======================= PORTEFEUILLES =======================

@Composable
fun WalletsScreen(vm: MainViewModel) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val balances = remember(wallets, txs) { FinanceEngine.balances(wallets, txs) }
    Scaffold(
        topBar = { BackTopBar("Portefeuilles", vm::pop) },
        floatingActionButton = { FloatingActionButton(onClick = { vm.push(Route.WalletEditor()) }) { Icon(Icons.Filled.Add, "Nouveau portefeuille") } },
    ) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                FilledTonalButton(onClick = { vm.push(Route.TransferEditor()) }, Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("Faire un virement entre portefeuilles")
                }
            }
            items(wallets, key = { it.id }) { w ->
                ListItem(
                    headlineContent = { Text(w.name + if (w.archived) " (archivé)" else "") },
                    supportingContent = { Text(w.type.label) },
                    trailingContent = { Text(Money.format(balances[w.id] ?: 0L), style = MaterialTheme.typography.titleMedium) },
                    modifier = Modifier.clickable { vm.push(Route.WalletEditor(w.id)) },
                )
            }
        }
    }
}

@Composable
fun WalletEditorScreen(vm: MainViewModel, route: Route.WalletEditor) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val links by vm.bankLinks.collectAsStateWithLifecycle()
    var real by rememberSaveable { mutableStateOf("") }
    val existing = wallets.firstOrNull { it.id == route.walletId }
    var init by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(WalletType.COURANT) }
    var initial by rememberSaveable { mutableStateOf("0") }
    var negative by rememberSaveable { mutableStateOf(false) }
    var archived by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(existing) {
        if (init) return@LaunchedEffect
        if (route.walletId != null && existing == null) return@LaunchedEffect
        existing?.let {
            name = it.name; type = it.type; initial = Money.toInput(it.initialBalanceCents)
            negative = it.initialBalanceCents < 0; archived = it.archived
        }
        init = true
    }
    val cents = if (initial.isBlank()) 0L else Money.parseEurosToCents(initial)
    val canSave = init && name.isNotBlank() && cents != null

    Scaffold(topBar = { BackTopBar(if (route.walletId == null) "Nouveau portefeuille" else "Modifier le portefeuille", vm::pop) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(name, { name = it }, label = { Text("Nom") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Dropdown("Type", WalletType.entries, type, { it.label }, { type = it }, Modifier.fillMaxWidth())
            AmountField(initial, { initial = it }, label = "Solde de départ (€)")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(negative, { negative = it }); Text("Solde de départ négatif (découvert)")
            }
            Text("Le solde de départ est le montant présent sur ce compte au moment où vous commencez à le suivre dans MoneyPilot.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (existing != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(archived, { archived = it }); Spacer(Modifier.padding(6.dp)); Text("Archivé (masqué, historique conservé)")
                }
            }
            if (existing != null && links.none { it.walletId == existing.id }) {
                androidx.compose.material3.HorizontalDivider()
                Text("Solde réel aujourd'hui", style = MaterialTheme.typography.titleSmall)
                Text("Ce compte n'est pas relié à la banque : MoneyPilot reconstitue son solde à partir des virements vus depuis tes " +
                    "autres comptes, sans les intérêts. Recopie le solde affiché par ta banque pour le recaler, sans créer d'opération.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AmountField(real, { real = it }, label = "Solde affiché par la banque (€)")
                androidx.compose.material3.OutlinedButton(enabled = Money.parseEurosToCents(real) != null, onClick = {
                    val c = Money.parseEurosToCents(real) ?: return@OutlinedButton
                    vm.run("Solde recalé", then = vm::pop) { setWalletValue(existing.id, c); vm.settings?.anchorWallet(existing.id) }
                }, modifier = Modifier.fillMaxWidth()) { Text("Recaler le solde") }
                androidx.compose.material3.HorizontalDivider()
            }
            Button(
                enabled = canSave,
                onClick = {
                    val signed = if (negative) -(cents ?: 0L) else (cents ?: 0L)
                    val w = (existing ?: WalletEntity(name = "", type = type, initialBalanceCents = 0))
                        .copy(name = name.trim(), type = type, initialBalanceCents = signed, archived = archived)
                    vm.run("Portefeuille enregistré", then = vm::pop) { saveWallet(w) }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Enregistrer") }
        }
    }
}

// ======================= CATÉGORIES =======================

@Composable
fun CategoriesScreen(vm: MainViewModel) {
    val cats by vm.categories.collectAsStateWithLifecycle()
    val learned by vm.categoryRules.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<CategoryEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    val catName = remember(cats) { cats.associate { it.id to it.name } }

    Scaffold(
        topBar = { BackTopBar("Catégories", vm::pop) },
        floatingActionButton = { FloatingActionButton(onClick = { creating = true }) { Icon(Icons.Filled.Add, "Nouvelle catégorie") } },
    ) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item { SectionTitle("Dépenses") }
            items(cats.filter { it.kind == CategoryKind.EXPENSE }, key = { it.id }) { c -> CatRow(c) { editing = c } }
            item { SectionTitle("Revenus") }
            items(cats.filter { it.kind == CategoryKind.INCOME }, key = { it.id }) { c -> CatRow(c) { editing = c } }
            if (learned.isNotEmpty()) {
                item { SectionTitle("Règles apprises") }
                item {
                    Text("Créées à chaque fois que vous choisissez une catégorie pour un marchand. Supprimez celles qui sont fausses.",
                        Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(learned.sortedBy { it.pattern }, key = { "r${it.id}" }) { r ->
                    ListItem(
                        headlineContent = { Text(r.pattern) },
                        supportingContent = { Text("→ ${catName[r.categoryId] ?: "?"}") },
                        trailingContent = {
                            androidx.compose.material3.IconButton(onClick = { vm.run("Règle supprimée") { deleteCategoryRule(r.id) } }) {
                                Icon(Icons.Filled.Delete, "Supprimer la règle")
                            }
                        },
                    )
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
    if (creating || editing != null) {
        val base = editing
        var name by remember(base) { mutableStateOf(base?.name ?: "") }
        var kind by remember(base) { mutableStateOf(base?.kind ?: CategoryKind.EXPENSE) }
        var archived by remember(base) { mutableStateOf(base?.archived ?: false) }
        var essential by remember(base) { mutableStateOf(base?.essential ?: false) }
        val close = { creating = false; editing = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(if (base == null) "Nouvelle catégorie" else "Modifier la catégorie") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Nom") }, singleLine = true)
                    if (base == null) {
                        SingleChoiceSegmentedButtonRow {
                            SegmentedButton(kind == CategoryKind.EXPENSE, { kind = CategoryKind.EXPENSE }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Dépense") }
                            SegmentedButton(kind == CategoryKind.INCOME, { kind = CategoryKind.INCOME }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Revenu") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(archived, { archived = it }); Spacer(Modifier.padding(6.dp)); Text("Archivée")
                        }
                    }
                    if (kind == CategoryKind.EXPENSE) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(essential, { essential = it }); Spacer(Modifier.padding(6.dp)); Text("Besoin (dépense essentielle)")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val c = (base ?: CategoryEntity(name = "", kind = kind)).copy(name = name.trim(), archived = archived,
                        essential = kind == CategoryKind.EXPENSE && essential)
                    vm.run("Catégorie enregistrée") { saveCategory(c) }
                    close()
                }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = close) { Text("Annuler") } },
        )
    }
}

@Composable
private fun CatRow(c: CategoryEntity, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(c.name) },
        supportingContent = {
            val tags = listOfNotNull(if (c.kind == CategoryKind.EXPENSE) (if (c.essential) "Besoin" else "Envie") else null, if (c.archived) "Archivée" else null)
            if (tags.isNotEmpty()) Text(tags.joinToString(" · "))
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

// ======================= CORBEILLE =======================

@Composable
fun TrashScreen(vm: MainViewModel) {
    val deleted by vm.deleted.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    var purge by remember { mutableStateOf<TransactionEntity?>(null) }
    var emptyAll by remember { mutableStateOf(false) }
    val walletName = remember(wallets) { wallets.associate { it.id to it.name } }
    // Un virement n'apparaît qu'une fois (jambe débit).
    val shown = deleted.filter { it.kind != TxKind.TRANSFER || it.amountCents < 0 }
    val fmt = DateTimeFormatter.ofPattern("d MMM yyyy à HH:mm", app.moneypilot.ui.components.FR)

    Scaffold(topBar = {
        BackTopBar("Corbeille", vm::pop) {
            TextButton(onClick = { vm.cleanup(showNothing = true) }) { Text("Doublons") }
            if (shown.isNotEmpty()) TextButton(onClick = { emptyAll = true }) { Text("Vider") }
        }
    }) { pad ->
        app.moneypilot.ui.components.MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (shown.isEmpty()) item { Text("La corbeille est vide.", Modifier.padding(16.dp)) }
            items(shown, key = { it.id }) { t ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(t.label.ifBlank { "(sans libellé)" }, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (t.kind == TxKind.TRANSFER) Money.format(-t.amountCents) else Money.format(t.amountCents, signed = true),
                            color = when { t.kind == TxKind.TRANSFER -> MaterialTheme.colorScheme.onSurface; t.amountCents >= 0 -> incomeColor(); else -> expenseColor() },
                        )
                    }
                    Text(
                        "${if (t.kind == TxKind.TRANSFER) "Virement" else walletName[t.walletId] ?: ""} · ${LocalDate.ofEpochDay(t.dateEpochDay).fr()}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    t.deletedAt?.let {
                        Text("Supprimée le " + Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(fmt), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { vm.run("Opération restaurée") { restoreFromTrash(t) } }) { Text("Restaurer") }
                        OutlinedButton(onClick = { purge = t }) { Text("Supprimer définitivement") }
                    }
                }
                HorizontalDivider()
            }
        }
    }
    purge?.let { t ->
        ConfirmDialog("Suppression définitive", "Cette opération sera effacée sans retour possible.", "Effacer",
            onConfirm = { vm.run("Opération effacée") { purgeFromTrash(t) } }, onDismiss = { purge = null })
    }
    if (emptyAll) {
        ConfirmDialog("Vider la corbeille ?", "Toutes les opérations de la corbeille seront effacées sans retour possible.", "Vider",
            onConfirm = { vm.run("Corbeille vidée") { emptyTrash() } }, onDismiss = { emptyAll = false })
    }
}

// ======================= SAUVEGARDE =======================

private const val MIN_PASSWORD = 10

@Composable
fun BackupScreen(vm: MainViewModel, settings: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var exportPwd by remember { mutableStateOf("") }
    var exportPwd2 by remember { mutableStateOf("") }
    var pendingExport by remember { mutableStateOf<ByteArray?>(null) }
    var importBytes by remember { mutableStateOf<ByteArray?>(null) }
    var importPwd by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<BackupContent?>(null) }
    var lastBackup by remember { mutableStateOf(settings.lastBackupAt) }

    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val data = pendingExport
        pendingExport = null
        if (uri == null || data == null) { busy = null; return@rememberLauncherForActivityResult }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) }
                    // Relecture : on vérifie que le fichier écrit est identique.
                    val back = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    check(back.contentEquals(data)) { "Le fichier écrit ne correspond pas." }
                }
                settings.lastBackupAt = System.currentTimeMillis()
                lastBackup = settings.lastBackupAt
                exportPwd = ""; exportPwd2 = ""
                vm.toast("Sauvegarde enregistrée et vérifiée")
            } catch (e: Exception) {
                vm.toast("Échec de l'écriture : ${e.message}")
            } finally { busy = null }
        }
    }
    var pendingCsv by remember { mutableStateOf<ByteArray?>(null) }
    val createCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val data = pendingCsv; pendingCsv = null
        if (uri != null && data != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) } }
                vm.toast("Export CSV enregistré")
            } catch (e: Exception) { vm.toast("Échec de l'export : ${e.message}") }
        }
    }
    var pendingFile by remember { mutableStateOf<ByteArray?>(null) }
    fun saveTo(uri: android.net.Uri?, what: String) {
        val data = pendingFile; pendingFile = null
        if (uri != null && data != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) } }
                vm.toast("$what enregistré")
            } catch (e: Exception) { vm.toast("Échec de l'export : ${e.message}") }
        }
    }
    val createXlsx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { saveTo(it, "Classeur Excel") }
    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { saveTo(it, "Rapport PDF") }
    fun pdf(previous: Boolean) = scope.launch {
        vm.toast("Préparation du rapport…")
        val bytes = withContext(Dispatchers.Default) {
            val s = vm.repo.snapshot()
            val today = LocalDate.now()
            val cfg = vm.cycle.value
            val cur = app.moneypilot.domain.PayCycle.monthOf(today, cfg).let { if (previous) it.minusMonths(1) else it }
            val period = app.moneypilot.domain.PayCycle.range(cur, cfg, today)
            val prev = app.moneypilot.domain.PayCycle.range(cur.minusMonths(1), cfg, today)
            val plan = app.moneypilot.domain.SavingsPlan.build(s.wallets, s.categories, s.transactions, today,
                vm.forecasts.value.firstOrNull()?.min?.balanceCents, cfg.paydays)
            app.moneypilot.export.PdfReport.build("Rapport de ${cur.fr().lowercase()}", period, prev, s.wallets, s.categories, s.transactions, plan) to cur
        }
        pendingFile = bytes.first
        createPdf.launch("moneypilot-rapport-${bytes.second}.pdf")
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                importBytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                }
            } catch (e: Exception) { vm.toast("Lecture impossible : ${e.message}") }
        }
    }

    Scaffold(topBar = { BackTopBar("Sauvegarde et restauration", vm::pop) }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card {
                Column(Modifier.padding(12.dp)) {
                    Text("Le fichier de sauvegarde est chiffré (AES-256-GCM) avec un mot de passe que vous choisissez. " +
                        "Il est indépendant du téléphone : vous pouvez le restaurer sur un autre appareil.",
                        style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("Sans ce mot de passe, personne (vous compris) ne peut relire la sauvegarde. Notez-le hors du téléphone.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
            Text(
                if (lastBackup == 0L) "Aucune sauvegarde effectuée."
                else "Dernière sauvegarde : " + Instant.ofEpochMilli(lastBackup).atZone(ZoneId.systemDefault()).toLocalDate().fr(),
                style = MaterialTheme.typography.titleSmall,
            )

            SectionTitle("Créer une sauvegarde")
            OutlinedTextField(exportPwd, { exportPwd = it }, label = { Text("Mot de passe (10 caractères min.)") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(exportPwd2, { exportPwd2 = it }, label = { Text("Confirmer le mot de passe") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                isError = exportPwd2.isNotEmpty() && exportPwd2 != exportPwd,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
            Button(
                enabled = busy == null && exportPwd.length >= MIN_PASSWORD && exportPwd == exportPwd2,
                onClick = {
                    busy = "Chiffrement en cours…"
                    scope.launch {
                        try {
                            pendingExport = vm.repo.exportBackup(exportPwd.toCharArray(), BuildConfig.VERSION_NAME, settings.exportable())
                            createDoc.launch("moneypilot-${LocalDate.now()}.mpbk")
                        } catch (e: Exception) {
                            busy = null
                            vm.toast("Échec : ${e.message}")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Chiffrer et enregistrer le fichier") }

            SectionTitle("Exporter")
            Text("Classeur Excel (opérations, totaux par mois et par catégorie), CSV, ou rapport PDF d'une période. " +
                "Attention : ces fichiers ne sont PAS chiffrés, ne les laisse pas traîner.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                scope.launch {
                    val s = vm.repo.snapshot()
                    pendingFile = withContext(Dispatchers.Default) { app.moneypilot.domain.XlsxExport.build(s.transactions, s.wallets, s.categories) }
                    createXlsx.launch("moneypilot-${LocalDate.now()}.xlsx")
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Classeur Excel (.xlsx)") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pdf(previous = true) }, modifier = Modifier.weight(1f)) { Text("PDF période passée") }
                OutlinedButton(onClick = { pdf(previous = false) }, modifier = Modifier.weight(1f)) { Text("PDF période en cours") }
            }
            OutlinedButton(onClick = {
                scope.launch {
                    val s = vm.repo.snapshot()
                    pendingCsv = app.moneypilot.domain.CsvExport.build(s.transactions, s.wallets, s.categories).toByteArray(Charsets.UTF_8)
                    createCsv.launch("moneypilot-operations-${LocalDate.now()}.csv")
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Exporter les opérations (CSV)") }

            SectionTitle("Restaurer une sauvegarde")
            Text("La restauration REMPLACE toutes les données actuelles. Un aperçu est affiché avant confirmation.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = busy == null, onClick = { openDoc.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                Text("Choisir un fichier .mpbk")
            }
            if (busy != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(end = 12.dp)); Text(busy!!)
                }
            }
        }
    }

    importBytes?.let { bytes ->
        AlertDialog(
            onDismissRequest = { importBytes = null; importPwd = "" },
            title = { Text("Mot de passe de la sauvegarde") },
            text = {
                OutlinedTextField(importPwd, { importPwd = it }, label = { Text("Mot de passe") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            },
            confirmButton = {
                TextButton(enabled = importPwd.isNotEmpty() && busy == null, onClick = {
                    busy = "Déchiffrement et vérification…"
                    scope.launch {
                        try {
                            preview = vm.repo.readBackup(bytes, importPwd.toCharArray())
                            importBytes = null
                        } catch (e: BackupCrypto.WrongPasswordException) {
                            vm.toast("Mot de passe incorrect ou fichier altéré")
                        } catch (e: Exception) {
                            vm.toast(e.message ?: "Fichier invalide")
                        } finally { busy = null; importPwd = "" }
                    }
                }) { Text("Déchiffrer") }
            },
            dismissButton = { TextButton(onClick = { importBytes = null; importPwd = "" }) { Text("Annuler") } },
        )
    }

    preview?.let { c ->
        val active = c.transactions.filter { it.deletedAt == null }
        val last = active.maxOfOrNull { it.dateEpochDay }?.let { LocalDate.ofEpochDay(it).fr() } ?: "aucune"
        val total = FinanceEngine.totalBalance(c.wallets, c.transactions)
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("Remplacer les données actuelles ?") },
            text = {
                Text(
                    "Contenu de la sauvegarde :\n" +
                        "• ${c.wallets.size} portefeuille(s), solde total ${Money.format(total)}\n" +
                        "• ${active.size} opération(s), la plus récente le $last\n" +
                        "• ${c.budgets.size} budget(s), ${c.rules.size} échéance(s)\n\n" +
                        "Toutes les données actuelles seront effacées et remplacées."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.run("Sauvegarde restaurée") { replaceAll(c); settings.importFrom(c.settings) }
                    preview = null
                }) { Text("Restaurer") }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Annuler") } },
        )
    }
}

// ======================= SÉCURITÉ =======================

@Composable
fun SecurityScreen(
    vm: MainViewModel,
    settings: AppSettings,
    deviceSecure: Boolean,
    onSecureScreenChanged: (Boolean) -> Unit,
    onWipe: () -> Unit,
) {
    var lock by remember { mutableStateOf(settings.lockEnabled) }
    var secure by remember { mutableStateOf(settings.secureScreen) }
    var widgetAmounts by remember { mutableStateOf(settings.widgetShowAmounts) }
    var etal by remember { mutableStateOf(settings.echangeEtal) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val etalHere = remember { app.moneypilot.exchange.EtalClient.genuine(ctx) }
    val centreHere = remember { app.moneypilot.exchange.Signatures.trusted(ctx, app.moneypilot.domain.Echange.CENTRE_PACKAGE, app.moneypilot.domain.Echange.CENTRE_CERT_SHA256) }
    var centre by remember { mutableStateOf(settings.lienCentre) }
    var mesheures by remember { mutableStateOf(settings.lienMesHeures) }
    var delay by remember { mutableStateOf(settings.relockDelaySeconds) }
    var wipeStep by remember { mutableStateOf(0) }
    var wipeText by remember { mutableStateOf("") }

    Scaffold(topBar = { BackTopBar("Sécurité", vm::pop) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!deviceSecure) {
                Card { Text("Aucun verrouillage d'écran n'est configuré sur ce téléphone : le verrouillage de MoneyPilot ne peut pas fonctionner. " +
                    "Configurez un code ou une empreinte dans les paramètres Android.", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Verrouillage à l'ouverture")
                    Text("Empreinte, visage ou code du téléphone", style = MaterialTheme.typography.bodySmall)
                }
                Switch(lock, { lock = it; settings.lockEnabled = it })
            }
            if (lock) {
                Text("Reverrouiller après mise en arrière-plan :")
                val choices = listOf(0 to "Immédiat", 30 to "30 s", 120 to "2 min", 600 to "10 min")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    choices.forEachIndexed { i, (sec, lbl) ->
                        SegmentedButton(delay == sec, { delay = sec; settings.relockDelaySeconds = sec },
                            SegmentedButtonDefaults.itemShape(i, choices.size)) { Text(lbl) }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Masquer l'écran")
                    Text("Bloque les captures d'écran et l'aperçu dans les applications récentes", style = MaterialTheme.typography.bodySmall)
                }
                Switch(secure, { secure = it; settings.secureScreen = it; onSecureScreenChanged(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Montants dans le widget")
                    Text("Les widgets, Centre et Étal ne sont pas protégés par le verrouillage : désactive pour masquer les montants",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(widgetAmounts, { widgetAmounts = it; settings.widgetShowAmounts = it; app.moneypilot.widget.BalanceWidget.refresh(ctx) })
            }
            if (etalHere || etal) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Échange avec Étal")
                    Text("Étal lit les virements de Vinted, eBay et Leboncoin, tes achats pour la revente et " +
                        "ton montant sûr par jour avec ton disponible, rien d'autre ; " +
                        "MoneyPilot lit tes ventes et tes commandes fournisseurs. Sur le téléphone seulement.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(etal, { etal = it; settings.echangeEtal = it; vm.refreshEtal() })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Lien avec MesHeures")
                    Text("MoneyPilot lit le net attendu des derniers relevés de MesHeures pour le comparer aux virements reçus. Rien d'autre, sur le téléphone seulement.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(mesheures, { mesheures = it; settings.lienMesHeures = it; vm.refreshMesHeures() })
            }
            LienCoffre(vm, settings)
            if (centreHere || !centre) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Lien avec Centre")
                    Text("Centre lit ton montant sûr par jour, ton disponible et leur échéance, la date des données et quelques repères : total des prélèvements " +
                        "déduits, prochaine paie, synchro des comptes. Aucun nom, aucun solde. Sur le téléphone seulement.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(centre, { centre = it; settings.lienCentre = it; app.moneypilot.widget.BalanceWidget.refresh(ctx) })
            }
            HorizontalDivider()
            Text("Zone de danger", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = { wipeStep = 1 }, modifier = Modifier.fillMaxWidth()) { Text("Effacer toutes les données") }
        }
    }
    if (wipeStep == 1) {
        AlertDialog(
            onDismissRequest = { wipeStep = 0; wipeText = "" },
            title = { Text("Effacer toutes les données ?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("La base et sa clé seront détruites. Sans sauvegarde, rien ne pourra être récupéré. Tapez EFFACER pour confirmer.")
                    OutlinedTextField(wipeText, { wipeText = it }, singleLine = true)
                }
            },
            confirmButton = { TextButton(enabled = wipeText.trim() == "EFFACER", onClick = { wipeStep = 0; onWipe() }) { Text("Effacer") } },
            dismissButton = { TextButton(onClick = { wipeStep = 0; wipeText = "" }) { Text("Annuler") } },
        )
    }
}

// ======================= À PROPOS =======================

@Composable
fun AboutScreen(vm: MainViewModel) {
    Scaffold(topBar = { BackTopBar("À propos", vm::pop) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("MoneyPilot ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge)
            Text("Vos données restent sur ce téléphone.", style = MaterialTheme.typography.titleSmall)
            Text("• Le réseau sert à deux choses, à votre demande seulement : la connexion bancaire (lecture seule via Enable Banking, agréé DSP2, en HTTPS) et la recherche de commerces ci-dessous. Sans elles, rien ne sort du téléphone.")
            Text("• Recherche de commerces sur Internet (facultative, lancée à la main) : seuls le nom du commerce et la ville saisie partent vers OpenStreetMap, sans montant, date ni compte.")
            Text("• Aucune donnée financière n'est envoyée à un service d'intelligence artificielle. L'assistant calcule sur le téléphone ; l'IA du téléphone (Gemini Nano) tourne sur l'appareil, et son envoi de statistiques à Google est retiré.")
            Text("• Paiements en direct (facultatif) : seules les notifications de l'app Revolut sont lues, et rien n'en sort.")
            Text("• Le rapport « Signaler un problème » ne contient ni montant ni libellé, et n'est envoyé que si tu le partages toi-même.")
            Text("• La dictée utilise la reconnaissance vocale du téléphone, en mode hors ligne de préférence (téléchargez le français dans les réglages Google pour être sûr qu'aucun son ne sorte).")
            Text("• La base est chiffrée en AES-256 (SQLCipher). Sa clé est protégée par la puce de sécurité du téléphone et n'en sort jamais.")
            Text("• La sauvegarde automatique Google est désactivée : seule votre sauvegarde chiffrée par mot de passe permet de récupérer vos données.")
            Text("• Les montants sont calculés en centimes entiers, sans arrondi flottant.")
            Text("• Une suppression passe d'abord par la corbeille.")
        }
    }
}
