package app.moneypilot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.PlanDuMois
import app.moneypilot.domain.Rythme
import app.moneypilot.domain.SalaireAttendu
import app.moneypilot.domain.SavingsPilot
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.components.MpLazyColumn
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.frShort
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import java.time.LocalDate

/**
 * Plan du mois : posé le jour de la paie (charges jusqu'à la prochaine paie, épargne, vie courante par jour), puis suivi.
 * Salaire attendu lu dans MesHeures, comparé aux versements reçus.
 */
@Composable
fun PlanScreen(vm: MainViewModel) {
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val cycle by vm.cycle.collectAsStateWithLifecycle()
    val paie by vm.mesHeures.collectAsStateWithLifecycle()
    val forecasts = rememberForecasts(vm)
    val household = forecasts.householdOrSingle()
    val ctx = LocalContext.current
    val today = remember { LocalDate.now() }
    LaunchedEffect(Unit) { vm.refreshMesHeures() }

    var valide by remember { mutableStateOf(PlanDuMois.decode(vm.settings?.planDuMois.orEmpty())) }
    val pilote = remember(wallets, txs, household) { SavingsPilot.suggest(wallets, txs, household, today) }
    // Paie de référence : celle des 3 derniers jours (pilote), sinon celle du plan en cours, sinon le dernier salaire
    // reçu depuis moins de 35 jours (le plan peut être posé ou refait à tout moment de la période).
    val dernier = remember(txs, cats) { PlanDuMois.dernierSalaire(txs, cats, today) }
    val paieDate = pilote?.paydayDate ?: valide?.takeIf { PlanDuMois.actif(it, today) }?.let { LocalDate.parse(it.paie) }
        ?: dernier?.let { LocalDate.ofEpochDay(it.dateEpochDay) }
    // Une paie peut arriver en plusieurs versements (solde puis complément) : on les additionne.
    val versements = remember(txs, cats, paieDate) { paieDate?.let { PlanDuMois.versementsPaie(txs, cats, it) }.orEmpty() }
    val paieCents = versements.sumOf { it.amountCents }.takeIf { it > 0 } ?: pilote?.paydayCents ?: dernier?.amountCents ?: 0L
    val prochaine = remember(cycle, paieDate) { paieDate?.let { PlanDuMois.prochainePaie(PayCycle.nextPay(cycle, today), it, today) } }
    // Les chiffres viennent du tableau commun à l'accueil. D'abord sans épargne : ce qu'il resterait en vivant au rythme
    // habituel borne l'épargne proposée. Puis avec l'épargne choisie.
    val sansEpargne by remember { vm.tableauAvec(0) }.collectAsStateWithLifecycle(null)
    // Ce que demandent les dépenses à prévoir si on commence dès cette paie.
    val aPrevoir = sansEpargne?.prevoir?.cettePaie?.parPaieCents ?: 0L
    var choisie by remember { mutableStateOf<Long?>(null) }
    val base = sansEpargne?.let { t -> if (paieDate == null || prochaine == null) null else PlanDuMois.proposer(t, paieDate, paieCents, prochaine) }
    val epargne = choisie ?: base?.let { PlanDuMois.epargneProposee(pilote, it, sansEpargne?.situation, aPrevoir) } ?: 0L
    val avecEpargne by remember(epargne) { vm.tableauAvec(epargne) }.collectAsStateWithLifecycle(null)
    val p = avecEpargne?.let { t -> if (paieDate == null || prochaine == null) null else PlanDuMois.proposer(t, paieDate, paieCents, prochaine) }
    val tableau by vm.tableau.collectAsStateWithLifecycle()
    val enCours = valide?.takeIf { PlanDuMois.actif(it, today) && it.paie == paieDate?.toString() }
    val suivi = remember(enCours, wallets, txs) { enCours?.let { PlanDuMois.suivre(it, wallets, txs, today) } }
    val comparaisons = remember(paie, txs, cats) { paie?.let { SalaireAttendu.comparer(it, txs, cats, today) }.orEmpty() }

    Scaffold(topBar = { BackTopBar("Plan du mois", vm::pop) }) { pad ->
        MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (enCours != null && suivi != null) {
                item { SectionTitle("Ton plan jusqu'au ${LocalDate.parse(enCours.prochainePaie).let { "${it.dayOfMonth}/${it.monthValue}" }}") }
                item {
                    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                        val ratio = if (enCours.vieCouranteCents > 0) (suivi.depenseCents.toFloat() / enCours.vieCouranteCents).coerceIn(0f, 1f) else 1f
                        tableau?.situation?.let { r ->
                            Text("Il reste ${Money.format(r.resteCents)} pour vivre, soit ${Money.format(r.parJourCents)} par jour",
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = verdictColor(r.verdict))
                        }
                        LinearProgressIndicator(progress = { ratio }, Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            color = if (suivi.depasse) expenseColor() else incomeColor())
                        Text("Vie courante depuis le plan : ${Money.format(suivi.depenseCents)} dépensés sur ${Money.format(enCours.vieCouranteCents)} prévus" +
                            (if (suivi.depasse) ", dépassée de ${Money.format(-suivi.resteCents)}." else "."), style = MaterialTheme.typography.bodyMedium)
                        tableau?.situation?.let { r -> Rythme.phrase(r)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) } }
                        Text("Épargne : ${Money.format(suivi.epargneFaiteCents)} versés sur ${Money.format(enCours.epargneCents)} prévus.",
                            style = MaterialTheme.typography.bodyMedium)
                        Text("Prélèvements du plan et virements ne comptent pas dans la vie courante.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { vm.settings?.planDuMois = ""; valide = null; choisie = null; vm.reglagesModifies() }) { Text("Refaire le plan") }
                    }
                }
            } else if (paieDate == null) {
                item {
                    Text("Aucun salaire reçu ces 35 derniers jours : le plan se pose dès que la paie arrive sur un compte courant.",
                        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (p != null) {
                item {
                    val debut = versements.firstOrNull()?.let { LocalDate.ofEpochDay(it.dateEpochDay) }
                    SectionTitle(if (debut != null && versements.size > 1)
                        "Paie du ${debut.dayOfMonth}/${debut.monthValue} au ${p.paieDate.dayOfMonth}/${p.paieDate.monthValue} : ${Money.format(p.paieCents)} (${versements.size} versements)"
                        else "Paie du ${p.paieDate.dayOfMonth}/${p.paieDate.monthValue} : ${Money.format(p.paieCents)}")
                }
                item {
                    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                        LignesDuReste(p)
                        if (p.epargneCents == 0L) Ligne("Épargne", 0)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(enabled = epargne > 0, onClick = { choisie = (epargne - PlanDuMois.PAS_CENTS).coerceAtLeast(0) }) { Text("− 10 €") }
                            OutlinedButton(enabled = epargne + PlanDuMois.PAS_CENTS <= p.epargneMaxCents,
                                onClick = { choisie = epargne + PlanDuMois.PAS_CENTS }) { Text("+ 10 €") }
                        }
                        Spacer(Modifier.height(4.dp))
                        // La couleur vient du verdict : un montant positif mais intenable n'est pas une bonne nouvelle.
                        Text(if (p.deficit) "Il manque ${Money.format(-p.vieCouranteCents)} pour tout payer"
                            else "Vie courante : ${Money.format(p.vieCouranteCents)}, soit ${Money.format(p.parJourCents(today))} par jour",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            color = if (p.deficit) expenseColor() else verdictColor(avecEpargne?.situation?.verdict))
                        avecEpargne?.situation?.let { r -> Rythme.phrase(r)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) } }
                        if (aPrevoir > 0) Text("Tes dépenses à prévoir demandent ${Money.formatWhole(aPrevoir)} dès cette paie" +
                            if (epargne < aPrevoir) " : ce plan met ${Money.formatWhole(epargne)} de côté." else ".", style = MaterialTheme.typography.bodyMedium)
                        if (choisie == null && epargne > 0) Text((if (epargne > (pilote?.amountCents ?: 0L)) "Épargne proposée : de quoi payer ces dépenses à leur date, "
                            else "Épargne proposée : celle qui garde tes comptes au-dessus de ${Money.format(SavingsPilot.BUFFER_CENTS)} au point bas prévu, ") +
                            "sans toucher à ce qu'il faut pour vivre au rythme habituel.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val repere = avecEpargne?.nonComptees.orEmpty()
                        if (repere.isNotEmpty()) Text("Pas compté, faute de date sûre : " + repere.take(3).joinToString(", ") {
                            "${app.moneypilot.domain.Text.prettyLabel(it.label).take(24)} ${Money.formatWhole(-it.amountCents)}" } + ".",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val v = PlanDuMois.valider(p, today)
                                vm.settings?.planDuMois = PlanDuMois.encode(v)
                                vm.settings?.savingsPilotDone = java.time.YearMonth.from(today).toString()
                                valide = v
                                vm.reglagesModifies()
                                vm.toast("Plan du mois enregistré")
                            }) { Text("Valider le plan") }
                            if (p.epargneCents > 0) OutlinedButton(onClick = {
                                val i = ctx.packageManager.getLaunchIntentForPackage(app.moneypilot.domain.LiveOps.REVOLUT_PACKAGE)
                                if (i != null) ctx.startActivity(i) else vm.toast("Application Revolut introuvable")
                            }) { Text("Ouvrir Revolut") }
                        }
                    }
                }
                if (p.charges.isNotEmpty() || p.prevues.isNotEmpty()) {
                    item { SectionTitle("Compté d'ici la paie") }
                    item {
                        MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = 4.dp) {
                            p.prevues.forEach { e ->
                                app.moneypilot.ui.components.LignePrevue(e.name, "${app.moneypilot.domain.APrevoir.date(e).frShort()} · à prévoir",
                                    Money.format(-app.moneypilot.domain.APrevoir.reste(e), signed = true), expenseColor(), actions = listOf("Modifier" to { vm.push(app.moneypilot.ui.Route.PrevoirEditor(e.id)) }))
                            }
                            p.charges.forEach { c ->
                                if (c.source == app.moneypilot.domain.Echeancier.Source.COFFRE) { LigneCoffre(c, today, vm); return@forEach }
                                val repere = c.source == app.moneypilot.domain.Echeancier.Source.REPEREE
                                app.moneypilot.ui.components.LignePrevue(
                                    if (repere) app.moneypilot.domain.Contrats.nom(c.label) else c.label, c.date.frShort() + if (c.enRetard) " · en retard" else "",
                                    Money.format(-c.amountCents, signed = true), expenseColor(), actions = if (!repere) emptyList() else listOf("Ne plus compter" to {
                                        vm.settings?.let { it.echeancierExclus = it.echeancierExclus + app.moneypilot.domain.Echeancier.exclusion(c.key, c.walletId) }
                                        vm.reglagesModifies()
                                    }))
                            }
                        }
                    }
                }
            }

            item { SectionTitle("Salaire attendu (MesHeures)") }
            if (comparaisons.isEmpty()) item {
                Text(if (vm.settings?.lienMesHeures == false) "Lien avec MesHeures coupé (Plus, Sécurité)."
                    else "Rien à comparer pour l'instant : MesHeures 40.2 ou plus publie le net attendu de ses relevés terminés.",
                    Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            comparaisons.forEach { c ->
                item {
                    MpCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
                        val d = LocalDate.parse(c.releve.debut)
                        val etat = if (c.etat == SalaireAttendu.Etat.CONFORME && !c.releve.bulletin) "versé conforme à l'estimation" else c.etat.label
                        Text("Relevé du ${d.dayOfMonth}/${d.monthValue} au ${c.fin.dayOfMonth}/${c.fin.monthValue} · $etat",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (c.etat == SalaireAttendu.Etat.ECART) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        Text(SalaireAttendu.phrase(c), style = MaterialTheme.typography.bodyMedium)
                        if (c.versements.isNotEmpty()) Text(c.versements.joinToString(" · ") {
                            val v = LocalDate.ofEpochDay(it.dateEpochDay); "${v.dayOfMonth}/${v.monthValue} ${Money.format(it.amountCents)}"
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { Spacer(Modifier.height(48.dp)) }
        }
    }
}

@Composable
internal fun Ligne(label: String, cents: Long) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(Money.format(cents, signed = cents < 0), color = if (cents < 0) expenseColor() else MaterialTheme.colorScheme.onSurface)
    }
}
