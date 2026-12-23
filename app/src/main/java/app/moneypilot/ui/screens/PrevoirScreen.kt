package app.moneypilot.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.AppSettings
import app.moneypilot.data.db.PlannedExpenseEntity
import app.moneypilot.domain.APrevoir
import app.moneypilot.domain.Foyer
import app.moneypilot.domain.Insights
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.Rythme
import app.moneypilot.domain.WalletType
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.components.AmountField
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.ConfirmDialog
import app.moneypilot.ui.components.DateField
import app.moneypilot.ui.components.IconBadge
import app.moneypilot.ui.components.LignePrevue
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.components.MpLazyColumn
import app.moneypilot.ui.components.SectionTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

private class Autour(val habitudes: Foyer.Habitudes?, val propositions: List<APrevoir.Proposition>)

/**
 * À prévoir : ce qui tombe à une date connue sans revenir tous les mois, combien mettre de côté à chaque paie, et ce que ce
 * foyer n'a pas encore noté.
 */
@Composable
fun PrevoirScreen(vm: MainViewModel, settings: AppSettings) {
    val tableau by vm.tableau.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val cycle by vm.cycle.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val today = remember { LocalDate.now() }
    var ignorees by remember { mutableStateOf(settings.prevoirIgnorees) }
    var payee by remember { mutableStateOf<PlannedExpenseEntity?>(null) }
    var aSupprimer by remember { mutableStateOf<PlannedExpenseEntity?>(null) }
    val autour by produceState<Autour?>(null, tableau, wallets, txs, cats, cycle, ignorees) {
        val t = tableau ?: return@produceState
        value = withContext(Dispatchers.Default) {
            Autour(Foyer.Analyse.habitudes(wallets, txs, t.vie, cycle.paydays, today),
                APrevoir.propositions(settings.foyer, t.prevoir.depenses, wallets, txs, cats, today, ignorees))
        }
    }

    Scaffold(
        topBar = { BackTopBar("À prévoir", vm::pop) },
        floatingActionButton = { FloatingActionButton(onClick = { vm.push(Route.PrevoirEditor()) }) { Icon(Icons.Filled.Add, "Ajouter une dépense à prévoir") } },
    ) { pad ->
        MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            val t = tableau ?: return@MpLazyColumn
            val b = t.prevoir
            item {
                EffortCard(b, t.situation.besoin, autour?.habitudes, today,
                    epargne = wallets.any { it.type == WalletType.EPARGNE && !it.archived }, enReserve = settings.prevoirEpargne) { settings.prevoirEpargne = it; vm.reglagesModifies() }
            }
            if (!b.vide) {
                item { SectionTitle("Mois par mois") }
                item { AnneeCard(b) }
            }
            if (!b.vide) {
                item { SectionTitle("Par date") }
                item {
                    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = 4.dp) {
                        val coffre = b.sommes.filter { it.coffre != null }.map { it.date to it }
                        (b.depenses.map { APrevoir.date(it) to it } + coffre).sortedBy { it.first }.forEach { (d, x) ->
                            val quand = "${APrevoir.jour(d, today)}, ${APrevoir.quand(d, today)}"
                            if (x is PlannedExpenseEntity) LignePrevue(x.name,
                                quand + (if (d.isBefore(today)) " · à confirmer" else "") + (if (x.yearly) " · chaque année" else "") + (if (x.paidCents > 0) " · ${Money.formatWhole(x.paidCents)} déjà payés" else "") +
                                    (x.lastCents?.let { " · ${Money.formatWhole(it)} la dernière fois" } ?: ""),
                                Money.formatWhole(APrevoir.reste(x)), MaterialTheme.colorScheme.onSurface,
                                actions = listOf("Modifier" to { vm.push(Route.PrevoirEditor(x.id)) }, "C'est payé" to { payee = x }, "Supprimer" to { aSupprimer = x }))
                            else if (x is APrevoir.Somme) LignePrevue(x.nom, "$quand · Coffre", Money.formatWhole(x.cents), MaterialTheme.colorScheme.onSurface,
                                actions = listOf("Ouvrir Coffre" to { ouvrirCoffre(ctx) }))
                        }
                    }
                }
            }
            val propositions = autour?.propositions.orEmpty()
            fun ignorer(p: APrevoir.Proposition) { ignorees = ignorees + p.cle; settings.prevoirIgnorees = ignorees }
            val foyer = propositions.filter { it.genre != APrevoir.Genre.FACTURE }
            if (foyer.isNotEmpty()) {
                item { SectionTitle("À noter ?") }
                item { PropositionsCard(foyer, true, { vm.push(Route.PrevoirEditor(modele = it)) }, ::ignorer) }
            }
            val factures = propositions.filter { it.genre == APrevoir.Genre.FACTURE }
            if (factures.isNotEmpty()) {
                item { SectionTitle("Passées une seule fois en un an") }
                item {
                    Column {
                        PropositionsCard(factures, foyer.isEmpty(), { vm.push(Route.PrevoirEditor(modele = it)) }, ::ignorer)
                        Text("Un relevé, pas une prévision : note seulement ce qui reviendra.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }

    payee?.let { e ->
        var montant by remember(e.id) { mutableStateOf(Money.toInput(e.amountCents)) }
        val suivante = APrevoir.suivante(e)
        AlertDialog(
            onDismissRequest = { payee = null },
            title = { Text("${e.name} : payé") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (suivante != null) AmountField(montant, { montant = it }, label = "Payé en tout (€)")
                    Text(if (suivante == null) "Dépense unique : elle quitte la liste." else "Prochaine fois le ${APrevoir.jour(APrevoir.date(suivante), today)}, avec le même budget. Ce montant sera rappelé.")
                }
            },
            confirmButton = {
                TextButton(enabled = suivante == null || (Money.parseEurosToCents(montant) ?: 0) > 0, onClick = {
                    val paye = Money.parseEurosToCents(montant)
                    vm.run("« ${e.name} » : payé") { if (suivante == null) deletePlanned(e.id) else savePlanned(suivante.copy(lastCents = paye)) }
                    payee = null
                }) { Text("Valider") }
            },
            dismissButton = { TextButton(onClick = { payee = null }) { Text("Annuler") } },
        )
    }
    aSupprimer?.let { e ->
        ConfirmDialog("Supprimer « ${e.name} » ?", "Elle ne sera plus comptée. Aucune opération n'est touchée.", "Supprimer",
            onConfirm = { vm.run("« ${e.name} » supprimée") { deletePlanned(e.id) } }, onDismiss = { aSupprimer = null })
    }
}

@Composable
private fun EffortCard(b: APrevoir.Bilan, besoin: Rythme.Besoin?, h: Foyer.Habitudes?, today: LocalDate, epargne: Boolean, enReserve: Boolean, onReserve: (Boolean) -> Unit) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (b.vide) {
            Text("Rien de noté pour l'instant", style = MaterialTheme.typography.titleMedium)
            Text("Note ce qui revient une fois par an ou tombe à une date connue. MoneyPilot calcule ce qu'il faut mettre de côté à chaque paie, et retire la dépense " +
                "de ce qu'il reste quand elle approche.", style = MaterialTheme.typography.bodyMedium)
            return@MpCard
        }
        val e = b.effort
        Text("À mettre de côté à chaque paie", style = MaterialTheme.typography.titleSmall, color = soft)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(Money.formatWhole(e.parPaieCents), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            b.paie?.takeIf { e.parPaieCents > 0 }?.let {
                Text("à partir du ${PayCycle.short(it)}", style = MaterialTheme.typography.bodyMedium, color = soft, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp))
            }
        }
        Text(APrevoir.explication(b, today), style = MaterialTheme.typography.bodyMedium)
        APrevoir.realite(b, besoin, h)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (b.avant.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Text("D'ici la paie : ${b.avant.joinToString(", ") { "${it.name} (${Money.formatWhole(APrevoir.reste(it))})" }}. " +
                (if (b.avantCents == 0L) "Ton épargne le couvre." else "${Money.formatWhole(b.avantCents)} déjà retirés de ce qu'il te reste" +
                    if (b.couvertCents > 0) ", ${Money.formatWhole(b.couvertCents)} pris sur ton épargne." else "."), style = MaterialTheme.typography.bodyMedium)
        }
        if (epargne) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Mon épargne sert de réserve", style = MaterialTheme.typography.bodyLarge)
                    Text(if (enReserve) "${Money.formatWhole(b.reserveCents)} comptés comme déjà de côté" else "Elle est gardée pour autre chose", style = MaterialTheme.typography.bodySmall, color = soft)
                }
                Switch(enReserve, onReserve)
            }
        }
    }
}

/** Douze mois à venir, plus ce qui tombe avant la paie : une seule série, une seule teinte ; le mois touché est détaillé au-dessus. */
@Composable
private fun AnneeCard(b: APrevoir.Bilan) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val teinte = MaterialTheme.colorScheme.primary
    val axe = MaterialTheme.colorScheme.outlineVariant
    val mois = remember(b) { b.parMois() }
    if (mois.isEmpty()) return
    val totaux = mois.map { (_, l) -> l.sumOf { it.cents } }
    var choisi by remember(b) { mutableIntStateOf(totaux.indexOf(totaux.max())) }
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val (m, l) = mois[choisi]
        Text("${Insights.monthName(m).replaceFirstChar { it.titlecase() }} ${m.year} : ${if (l.isEmpty()) "rien de noté" else Money.formatWhole(totaux[choisi])}", style = MaterialTheme.typography.titleSmall)
        Text(l.joinToString(", ") { it.nom }.ifEmpty { "Touche un mois pour le détail." }, style = MaterialTheme.typography.bodySmall, color = soft, maxLines = 2)
        val max = totaux.max().coerceAtLeast(1)
        Canvas(Modifier.fillMaxWidth().height(112.dp)
            .semantics { contentDescription = "Dépenses à prévoir, mois par mois. " + mois.zip(totaux) { (x, _), c -> "${Insights.monthName(x)}, ${Money.formatWhole(c)}" }.joinToString(". ") }
            .pointerInput(b) { detectTapGestures { o -> choisi = (o.x / (size.width / mois.size.toFloat())).toInt().coerceIn(0, mois.lastIndex) } }) {
            val pas = size.width / mois.size
            val large = minOf(24.dp.toPx(), pas - 2.dp.toPx())
            val bas = size.height - 1.dp.toPx()
            val haut = bas - 4.dp.toPx()
            totaux.forEachIndexed { i, c ->
                if (c <= 0) return@forEachIndexed
                val h = (c.toFloat() / max * haut).coerceAtLeast(2.dp.toPx())
                val r = CornerRadius(minOf(4.dp.toPx(), h))
                val barre = Path().apply { addRoundRect(RoundRect(Rect(Offset(pas * i + (pas - large) / 2, bas - h), Size(large, h)), topLeft = r, topRight = r)) }
                drawPath(barre, if (i == choisi) teinte else teinte.copy(alpha = 0.45f))
            }
            drawLine(axe, Offset(0f, bas), Offset(size.width, bas), 1.dp.toPx())
        }
        Row(Modifier.fillMaxWidth()) {
            mois.forEachIndexed { i, (x, _) ->
                Text(Insights.monthName(x).take(1).uppercase(), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                    color = if (i == choisi) MaterialTheme.colorScheme.onSurface else soft, fontWeight = if (i == choisi) FontWeight.Bold else null)
            }
        }
        Text("${Money.formatWhole(totaux.sum())} de ${Insights.monthName(mois.first().first)} ${mois.first().first.year} à ${Insights.monthName(mois.last().first)} ${mois.last().first.year}.", style = MaterialTheme.typography.bodySmall, color = soft)
    }
}

private fun icone(g: APrevoir.Genre): Pair<ImageVector, Color> = when (g) {
    APrevoir.Genre.NOEL -> Icons.Rounded.CardGiftcard to Color(0xFFEF5350)
    APrevoir.Genre.ANNIVERSAIRE -> Icons.Rounded.Cake to Color(0xFF8E7CFF)
    APrevoir.Genre.RENTREE -> Icons.Rounded.School to Color(0xFF4F8DFF)
    APrevoir.Genre.ACTIVITES -> Icons.Rounded.SportsSoccer to Color(0xFF26A69A)
    APrevoir.Genre.ANIMAUX -> Icons.Rounded.Pets to Color(0xFFFF8A3D)
    APrevoir.Genre.FACTURE -> Icons.Rounded.ReceiptLong to Color(0xFF2EB872)
}

@Composable
private fun PropositionsCard(l: List<APrevoir.Proposition>, aide: Boolean, onAjouter: (APrevoir.Proposition) -> Unit, onIgnorer: (APrevoir.Proposition) -> Unit) {
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = 4.dp) {
        if (aide) Text("Touche une ligne pour l'ajouter.", Modifier.padding(start = 12.dp, top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        l.forEachIndexed { i, p ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 64.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Ajouter ${p.nom}") { onAjouter(p) }.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val (image, teinte) = icone(p.genre)
                IconBadge(image, teinte, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.nom, style = MaterialTheme.typography.titleSmall)
                    Text(p.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                p.cents?.let { Text(Money.formatWhole(it), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleSmall) }
                IconButton(onClick = { onIgnorer(p) }) { Icon(Icons.Filled.Close, "Ignorer ${p.nom}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

/** Ajouter ou modifier une dépense à prévoir, avec son effet calculé pendant la saisie. */
@Composable
fun PrevoirEditorScreen(vm: MainViewModel, route: Route.PrevoirEditor) {
    val tableau by vm.tableau.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val today = remember { LocalDate.now() }
    val b = tableau?.prevoir
    val existante = b?.depenses?.firstOrNull { it.id == route.id }
    val modele = route.modele
    var pret by rememberSaveable { mutableStateOf(route.id == null) }
    var nom by rememberSaveable { mutableStateOf(modele?.nom.orEmpty()) }
    var montant by rememberSaveable { mutableStateOf(modele?.cents?.let(Money::toInput).orEmpty()) }
    var jour by rememberSaveable { mutableStateOf(modele?.jour?.toEpochDay()) }
    var annuelle by rememberSaveable { mutableStateOf(true) }
    var deja by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(existante) {
        if (pret || existante == null) return@LaunchedEffect
        nom = existante.name; montant = Money.toInput(existante.amountCents); jour = existante.dateEpochDay; annuelle = existante.yearly
        deja = if (existante.paidCents > 0) Money.toInput(existante.paidCents) else ""
        pret = true
    }
    val cents = Money.parseEurosToCents(montant) ?: 0
    val dejaCents = if (deja.isBlank()) 0L else Money.parseEurosToCents(deja)
    val saisie = jour?.takeIf { nom.isNotBlank() && cents > 0 && dejaCents != null }?.let {
        (existante ?: PlannedExpenseEntity(name = "", amountCents = 0, dateEpochDay = 0, merchant = modele?.marchand))
            .copy(name = nom.trim(), amountCents = cents, dateEpochDay = it, yearly = annuelle, paidCents = dejaCents!!)
    }

    Scaffold(topBar = { BackTopBar(if (route.id == null) "Nouvelle dépense à prévoir" else "Modifier", vm::pop) {
        if (existante != null) IconButton(onClick = { vm.run("« ${existante.name} » supprimée", then = vm::pop) { deletePlanned(existante.id) } }) { Icon(Icons.Filled.Delete, "Supprimer") }
    } }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(nom, { nom = it.take(60) }, label = { Text("Nom (ex. Noël, Anniversaire de Sacha)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            AmountField(montant, { montant = it }, label = "Budget (€)")
            DateField(jour?.let(LocalDate::ofEpochDay), { jour = it.toEpochDay() }, label = "L'argent doit être là le")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Chaque année", style = MaterialTheme.typography.bodyLarge)
                    Text(if (annuelle) "Reportée à l'année suivante une fois passée" else "Une seule fois, puis elle quitte la liste",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(annuelle, { annuelle = it })
            }
            AmountField(deja, { deja = it }, label = "Déjà payé cette fois-ci (€), facultatif")
            if (b != null && saisie != null) MpCard(Modifier.fillMaxWidth()) {
                val avec = remember(b, saisie) { APrevoir.avec(b, saisie, txs, today) }
                val sans = remember(b, route.id) { APrevoir.sans(b, route.id ?: 0, txs, today) }
                val d = LocalDate.ofEpochDay(saisie.dateEpochDay)
                Text(when {
                    APrevoir.reste(saisie) == 0L -> "Déjà payée : rien à préparer."
                    d.isBefore(today) -> "Cette date est passée" + if (annuelle) " : la prochaine sera le ${APrevoir.jour(APrevoir.date(avec.depenses.first { it.id == saisie.id }), today)}." else "."
                    avec.avant.any { it.id == saisie.id } -> "Avant la paie : ${Money.formatWhole((avec.avantCents - sans.avantCents).coerceAtLeast(0))} de plus à retirer de ce qu'il te reste."
                    else -> "En tout, ${Money.formatWhole(avec.effort.parPaieCents)} à mettre de côté à chaque paie" +
                        if (sans.effort.parPaieCents != avec.effort.parPaieCents) ", contre ${Money.formatWhole(sans.effort.parPaieCents)} sans elle." else ", comme sans elle."
                }, style = MaterialTheme.typography.bodyMedium)
            }
            Button(enabled = pret && saisie != null, onClick = { saisie?.let { e -> vm.run("« ${e.name} » enregistrée", then = vm::pop) { savePlanned(e) } } }, modifier = Modifier.fillMaxWidth()) { Text("Enregistrer") }
        }
    }
}
