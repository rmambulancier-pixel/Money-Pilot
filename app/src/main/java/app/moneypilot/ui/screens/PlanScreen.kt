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
import app.moneypilot.domain.SalaireAttendu
import app.moneypilot.domain.SavingsPilot
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.components.MpLazyColumn
import app.moneypilot.ui.components.SectionTitle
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
    val rules by vm.rules.collectAsStateWithLifecycle()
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
    var exclus by remember { mutableStateOf(vm.settings?.echeancierExclus.orEmpty()) }
    val base = remember(wallets, txs, rules, cats, prochaine, exclus, paieCents) {
        if (paieDate == null || prochaine == null) null
        else PlanDuMois.proposer(wallets, txs, rules, today, paieDate, paieCents, prochaine, 0, cats, exclus)
    }
    var epargne by remember(base, pilote) { mutableStateOf(base?.let { PlanDuMois.epargneProposee(pilote, it) } ?: 0L) }
    val p = base?.copy(epargneCents = epargne)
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
                        Text(if (suivi.depasse) "Vie courante dépassée de ${Money.format(-suivi.resteCents)}"
                            else "Il reste ${Money.format(suivi.resteCents)} pour la vie courante",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            color = if (suivi.depasse) expenseColor() else MaterialTheme.colorScheme.onSurface)
                        LinearProgressIndicator(progress = { ratio }, Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            color = if (suivi.depasse) expenseColor() else incomeColor())
                        Text("${Money.format(suivi.depenseCents)} dépensés sur ${Money.format(enCours.vieCouranteCents)} prévus, " +
                            "soit ${Money.format(suivi.parJourCents)} par jour sur ${suivi.jours} jour${if (suivi.jours > 1) "s" else ""}.",
                            style = MaterialTheme.typography.bodyMedium)
                        Text("Épargne : ${Money.format(suivi.epargneFaiteCents)} versés sur ${Money.format(enCours.epargneCents)} prévus.",
                            style = MaterialTheme.typography.bodyMedium)
                        Text("Prélèvements du plan et virements ne comptent pas dans la vie courante.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { vm.settings?.planDuMois = ""; valide = null }) { Text("Refaire le plan") }
                    }
                }
            } else if (p == null) {
                item {
                    Text("Aucun salaire reçu ces 35 derniers jours : le plan se pose dès que la paie arrive sur un compte courant.",
                        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                item {
                    val debut = versements.firstOrNull()?.let { LocalDate.ofEpochDay(it.dateEpochDay) }
                    SectionTitle(if (debut != null && versements.size > 1)
                        "Paie du ${debut.dayOfMonth}/${debut.monthValue} au ${p.paieDate.dayOfMonth}/${p.paieDate.monthValue} : ${Money.format(p.paieCents)} (${versements.size} versements)"
                        else "Paie du ${p.paieDate.dayOfMonth}/${p.paieDate.monthValue} : ${Money.format(p.paieCents)}")
                }
                item {
                    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                        Ligne("Sur tes comptes courants", p.disponibleCents)
                        if (p.rentreesCents > 0) Ligne("Rentrées attendues d'ici la prochaine paie", p.rentreesCents)
                        Ligne("Prélèvements d'ici le ${p.prochainePaie.dayOfMonth}/${p.prochainePaie.monthValue}", -p.chargesCents)
                        Ligne("Épargne", -p.epargneCents)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { epargne = (epargne - PlanDuMois.PAS_CENTS).coerceAtLeast(0) }) { Text("− 10 €") }
                            OutlinedButton(enabled = epargne + PlanDuMois.PAS_CENTS <= p.epargneMaxCents,
                                onClick = { epargne += PlanDuMois.PAS_CENTS }) { Text("+ 10 €") }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(if (p.deficit) "Il manque ${Money.format(-p.vieCouranteCents)} pour tenir jusqu'à la paie"
                            else "Vie courante : ${Money.format(p.vieCouranteCents)}, soit ${Money.format(p.parJourCents(today))} par jour",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            color = if (p.deficit) expenseColor() else incomeColor())
                        pilote?.let {
                            Text("Épargne proposée : celle qui garde tes comptes au-dessus de ${Money.format(SavingsPilot.BUFFER_CENTS)} au point bas prévu.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val v = PlanDuMois.valider(p, today)
                                vm.settings?.planDuMois = PlanDuMois.encode(v)
                                vm.settings?.savingsPilotDone = java.time.YearMonth.from(today).toString()
                                valide = v
                                vm.toast("Plan du mois enregistré")
                            }) { Text("Valider le plan") }
                            if (p.epargneCents > 0) OutlinedButton(onClick = {
                                val i = ctx.packageManager.getLaunchIntentForPackage(app.moneypilot.domain.LiveOps.REVOLUT_PACKAGE)
                                if (i != null) ctx.startActivity(i) else vm.toast("Application Revolut introuvable")
                            }) { Text("Ouvrir Revolut") }
                        }
                    }
                }
                if (p.charges.isNotEmpty()) {
                    item { SectionTitle("Prélèvements comptés") }
                    p.charges.forEach { c ->
                        item {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                                Text("${c.date.dayOfMonth}/${c.date.monthValue}  ${c.label}", Modifier.weight(1f), maxLines = 1,
                                    style = MaterialTheme.typography.bodyMedium)
                                Text(Money.format(-c.amountCents, signed = true), color = expenseColor())
                                if (c.source == app.moneypilot.domain.Echeancier.Source.REPEREE) TextButton(onClick = {
                                    exclus = exclus + app.moneypilot.domain.Echeancier.exclusion(c.key, c.walletId)
                                    vm.settings?.echeancierExclus = exclus
                                }) { Text("Ignorer") }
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
private fun Ligne(label: String, cents: Long) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(Money.format(cents, signed = cents < 0), color = if (cents < 0) expenseColor() else MaterialTheme.colorScheme.onSurface)
    }
}
