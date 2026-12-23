package app.moneypilot.ui.screens

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.ShoppingBasket
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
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
import app.moneypilot.domain.APrevoir
import app.moneypilot.domain.Alerts
import app.moneypilot.domain.Boutique
import app.moneypilot.domain.Echeancier
import app.moneypilot.domain.Foyer
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.PlanDuMois
import app.moneypilot.domain.Possibles
import app.moneypilot.domain.Resume
import app.moneypilot.domain.Rythme
import app.moneypilot.domain.Tableau
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.IconBadge
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.components.MpIcons
import app.moneypilot.ui.components.MpLazyColumn
import app.moneypilot.ui.components.Pill
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
internal fun verdictColor(v: Rythme.Verdict?): Color = when (v) {
    Rythme.Verdict.TIENT -> incomeColor()
    Rythme.Verdict.SERRE -> levelColor(Alerts.Level.WATCH)
    Rythme.Verdict.NE_TIENT_PAS -> expenseColor()
    null -> MaterialTheme.colorScheme.onSurface
}

/** La semaine en cours : ce qu'il reste de l'enveloppe, et si l'argent tient jusqu'à la paie. Accueil et budget du foyer. */
@Composable
internal fun SemaineCard(s: Rythme.Situation, modifier: Modifier = Modifier, possibles: List<Possibles.Possible> = emptyList(), onClick: (() -> Unit)? = null) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val depasse = s.resteSemaineCents < 0
    MpCard(modifier, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cette semaine", style = MaterialTheme.typography.titleSmall, color = soft, modifier = Modifier.weight(1f))
            s.verdict?.let { Pill(it.label, verdictColor(it)) }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(Resume.euros(s.dIciFinSemaineCents), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("jusqu'à ${Rythme.finSemaine(s)}", style = MaterialTheme.typography.bodyMedium, color = soft,
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp))
        }
        val part = if (s.semaine.cents > 0) (s.depenseSemaineCents.toFloat() / s.semaine.cents).coerceIn(0f, 1f) else if (s.depenseSemaineCents > 0) 1f else 0f
        val barre = if (depasse) levelColor(Alerts.Level.WATCH) else MaterialTheme.colorScheme.primary
        LinearProgressIndicator(progress = { part }, color = barre, trackColor = barre.copy(alpha = 0.18f), drawStopIndicator = {},
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
        Text("${Money.formatWhole(s.depenseSemaineCents)} dépensés sur ${Money.formatWhole(s.semaine.cents)}" +
            if (depasse) ", soit ${Money.formatWhole(-s.resteSemaineCents)} au-dessus de l'enveloppe"
            else if (s.joursSemaine > 1) ", soit ${Resume.euros(s.dIciFinSemaineCents / s.joursSemaine)} par jour" else "",
            style = MaterialTheme.typography.bodySmall, color = soft)
        val phrases = listOfNotNull(Rythme.phrase(s), Possibles.phrase(s, possibles))
        if (phrases.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        phrases.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** Des comptes à ce qu'il reste pour vivre : les mêmes lignes dans le plan du mois et le budget du foyer. */
@Composable
internal fun LignesDuReste(p: PlanDuMois.Proposition) {
    Ligne("Sur tes comptes", p.disponibleCents)
    if (p.enDirectCents != 0L) Ligne("Paiements pas encore passés", p.enDirectCents)
    if (p.rentreesCents > 0) Ligne("Rentrées sûres d'ici la paie", p.rentreesCents)
    val (coffre, prelevements) = p.charges.partition { it.source == Echeancier.Source.COFFRE }
    Ligne("${prelevements.size} prélèvement${if (prelevements.size > 1) "s" else ""} d'ici le ${p.prochainePaie.dayOfMonth}/${p.prochainePaie.monthValue}", -prelevements.sumOf { it.amountCents })
    if (coffre.isNotEmpty()) Ligne("${coffre.size} paiement${if (coffre.size > 1) "s" else ""} noté${if (coffre.size > 1) "s" else ""} dans Coffre", -coffre.sumOf { it.amountCents })
    if (p.prevuesCents > 0) Ligne((p.prevues.singleOrNull()?.name ?: "${p.prevues.size} dépenses prévues") +
        if (p.prevuesCents < p.prevues.sumOf(APrevoir::reste)) ", épargne déduite" else "", -p.prevuesCents)
    if (p.reserveCents > 0) Ligne("Réserve d'avant la paie, gardée", -p.reserveCents)
    if (p.epargneCents > 0) Ligne("Épargne", -p.epargneCents)
}

private class Analyse(val habitudes: Foyer.Habitudes?, val leviers: List<Foyer.Levier>, val angles: List<Foyer.AngleMort>)

/**
 * Budget du foyer : la semaine en cours, ce qu'il reste jusqu'à la paie, ce qui peut aider à tenir, les habitudes mesurées,
 * et ce que les comptes reliés ne montrent pas.
 */
@Composable
fun FoyerScreen(vm: MainViewModel, settings: AppSettings) {
    val tableau by vm.tableau.collectAsStateWithLifecycle()
    val wallets by vm.wallets.collectAsStateWithLifecycle()
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val cycle by vm.cycle.collectAsStateWithLifecycle()
    val links by vm.bankLinks.collectAsStateWithLifecycle()
    val etal by vm.etal.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val today = remember { LocalDate.now() }
    var foyer by remember { mutableStateOf(settings.foyer) }
    val saisiAuDepart = remember { foyer.renseigne }
    fun enregistrer(f: Foyer) { foyer = f; settings.foyer = f }
    val analyse by produceState<Analyse?>(null, tableau, wallets, txs, cats, cycle, foyer, links, etal) {
        val t = tableau ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val h = Foyer.Analyse.habitudes(wallets, txs, t.vie, cycle.paydays, today)
            val aVirer = etal?.let { Boutique.build(it, txs, cats, today, settings.marginParams)?.enAttente } ?: 0L
            Analyse(h, Foyer.Analyse.leviers(t.situation, h, wallets, txs, cats, today, aVirer, cycle.paydays.isNotEmpty(), t.prevoir.couvertCents),
                Foyer.Analyse.anglesMorts(foyer, wallets, txs, cats, today, links))
        }
    }
    fun partager(texte: String, titre: String) =
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texte), titre))
    fun ouvrir(c: Foyer.Cible) = when (c) {
        Foyer.Cible.ABONNEMENTS -> vm.push(Route.Subscriptions)
        Foyer.Cible.EPARGNE -> vm.push(Route.Wallets)
        Foyer.Cible.PETITS_ACHATS -> vm.selectTab(app.moneypilot.ui.Tab.OPERATIONS)
        Foyer.Cible.BOUTIQUE -> vm.push(Route.Boutique)
        Foyer.Cible.SALAIRE -> partager(Foyer.Analyse.demandeAcompte(today), "Demander un acompte")
        Foyer.Cible.CLASSER -> vm.push(Route.Categorize)
        Foyer.Cible.BANQUE -> vm.push(Route.Bank)
    }

    Scaffold(topBar = {
        BackTopBar("Budget du foyer", vm::pop) {
            tableau?.let { t ->
                IconButton(onClick = { partager(Rythme.partage(t.situation), "Partager le budget de la semaine") }) {
                    Icon(Icons.Filled.Share, "Partager le budget de la semaine")
                }
            }
        }
    }) { pad ->
        MpLazyColumn(Modifier.fillMaxSize().padding(pad)) {
            val t = tableau
            if (!saisiAuDepart) item { FoyerCard(foyer, "Qui vit avec ce budget ?", ::enregistrer) }
            if (t == null) return@MpLazyColumn
            val s = t.situation
            item { SemaineCard(s, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), t.possibles) }
            if (s.besoin == null) item {
                Text("Il faut ${Rythme.SEMAINES_MIN} semaines complètes de dépenses pour connaître le rythme du foyer (${s.semaines.size} pour l'instant).",
                    Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            item { SectionTitle("Jusqu'au ${PayCycle.short(s.fin)}", "Plan du mois") { vm.push(Route.Plan) } }
            item { ResteCard(t, today) { x -> settings.echeancierExclus = settings.echeancierExclus + Possibles.exclusion(x); vm.reglagesModifies() } }

            item { SectionTitle("À prévoir", "Tout voir") { vm.push(Route.Prevoir) } }
            item { PrevoirResume(t.prevoir, today) { vm.push(Route.Prevoir) } }

            val leviers = analyse?.leviers.orEmpty()
            if (leviers.isNotEmpty() && s.verdict != null && s.verdict != Rythme.Verdict.TIENT) {
                item { SectionTitle("Pour tenir") }
                item {
                    Lignes(leviers.map { l -> LigneAction(icone(l.cible), teinte(l.cible), l.titre, l.detail, l.cents?.let(Money::formatWhole)) { ouvrir(l.cible) } })
                }
            }

            s.besoin?.let { b ->
                item { SectionTitle("Vie courante, semaine par semaine") }
                item { SemainesCard(s, b, foyer) }
            }
            analyse?.habitudes?.let { h ->
                item { SectionTitle("Habitudes") }
                item { HabitudesCard(h) }
            }

            val angles = analyse?.angles.orEmpty()
            if (angles.isNotEmpty()) {
                item { SectionTitle("Ce que MoneyPilot ne voit pas") }
                item { Lignes(angles.map { a -> LigneAction(icone(a.cible, a.titre), teinte(a.cible), a.titre, a.detail, null) { ouvrir(a.cible) } }) }
            }

            if (saisiAuDepart) item { FoyerCard(foyer, "Le foyer", ::enregistrer) }
            item {
                var actif by remember { mutableStateOf(settings.pointSemaine) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Point de la semaine, le lundi", style = MaterialTheme.typography.bodyLarge)
                        Text("Une notification avec l'enveloppe. Rien d'autre que « Budget du foyer » sur l'écran verrouillé.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(actif, { actif = it; settings.pointSemaine = it })
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

@Composable
private fun ResteCard(t: Tableau.Resultat, today: LocalDate, onIgnorer: (Possibles.Possible) -> Unit) {
    val s = t.situation
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val p = remember(t) { PlanDuMois.proposer(t, s.debut, 0, s.fin.plusDays(1)) }
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        LignesDuReste(p)
        HorizontalDivider(Modifier.padding(vertical = 2.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (p.deficit) "Il manque pour tout payer" else "Reste pour vivre", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(Money.format(if (p.deficit) -p.vieCouranteCents else p.vieCouranteCents), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                color = verdictColor(s.verdict))
        }
        if (!p.deficit) Text("Soit ${Resume.euros(s.parJourCents)} par jour pendant ${s.jours} jour${if (s.jours > 1) "s" else ""}" +
            (s.besoin?.let { ". D'habitude, le foyer en dépense ${Money.formatWhole(it.jourCents)}." } ?: "."), style = MaterialTheme.typography.bodySmall, color = soft)
        if (t.possibles.isNotEmpty()) {
            Text("Possible en plus", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
            t.possibles.forEach { x ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(Possibles.nom(x), style = MaterialTheme.typography.bodyMedium)
                        Text(Possibles.raison(x, today), style = MaterialTheme.typography.bodySmall, color = soft)
                    }
                    Text(Money.format(-x.cents), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { onIgnorer(x) }) { Text("Ignorer") }
                }
            }
            val apres = p.vieCouranteCents - t.possibles.sumOf { it.cents }
            Text(if (apres >= 0) "Si tout tombe, il reste ${Resume.euros(apres)}." else "Si tout tombe, il manque ${Money.formatWhole(-apres)}.",
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        val inconnus = t.coffreNonComptes.filter { it.ecart == Echeancier.Ecart.MONTANT_INCONNU }
        if (inconnus.isNotEmpty()) Text("À payer aussi, sans montant dans Coffre : ${inconnus.joinToString(", ") { it.label }}.",
            style = MaterialTheme.typography.bodySmall, color = soft, modifier = Modifier.padding(top = 4.dp))
        if (s.suivantes.isNotEmpty() && s.resteCents > 0) {
            Text("Semaines suivantes", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
            s.suivantes.forEach { e ->
                Row(Modifier.fillMaxWidth()) {
                    Text(if (e.debut == e.fin) PayCycle.short(e.debut) else "${PayCycle.short(e.debut)} au ${PayCycle.short(e.fin)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(Resume.euros(e.cents), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val libres = s.rentreesLibresCents
        if (libres >= 10_00 || t.nonComptees.isNotEmpty()) Text(
            (if (libres >= 10_00) "Virements reçus et ventes : environ ${Money.formatWhole(libres)} par semaine d'habitude" else "Un virement habituel est repéré d'ici là") +
                ". Sans date sûre, ils ne sont pas comptés : ils s'ajouteront à leur arrivée.",
            style = MaterialTheme.typography.bodySmall, color = soft, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Dépenses à prévoir, en deux lignes : le montant par paie et la prochaine date. */
@Composable
private fun PrevoirResume(b: APrevoir.Bilan, today: LocalDate, onClick: () -> Unit) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), onClick = onClick) {
        if (b.vide) {
            Text("Noël, anniversaires, rentrée, vétérinaire", style = MaterialTheme.typography.titleSmall)
            Text("Note-les une fois : MoneyPilot calcule ce qu'il faut mettre de côté à chaque paie.", style = MaterialTheme.typography.bodySmall, color = soft)
            return@MpCard
        }
        Text(if (b.effort.parPaieCents > 0) "${Money.formatWhole(b.effort.parPaieCents)} à mettre de côté à chaque paie" else "Rien à mettre de côté pour l'instant", style = MaterialTheme.typography.titleSmall)
        b.depenses.firstOrNull { APrevoir.reste(it) > 0 }?.let { e ->
            Text("Prochaine dépense : ${e.name}, ${Money.formatWhole(APrevoir.reste(e))}, ${APrevoir.quand(APrevoir.date(e), today)}.", style = MaterialTheme.typography.bodySmall, color = soft)
        }
    }
}

/**
 * Barres des 12 dernières semaines : une seule série, une seule teinte. Repère pointillé à la semaine habituelle, point sous
 * les semaines de paie, détail d'une semaine au toucher.
 */
@Composable
private fun SemainesCard(s: Rythme.Situation, b: Rythme.Besoin, foyer: Foyer) {
    val semaines = s.semaines
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val teinte = MaterialTheme.colorScheme.primary
    val axe = MaterialTheme.colorScheme.outlineVariant
    var choisie by remember(semaines) { mutableIntStateOf(semaines.lastIndex) }
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        semaines.getOrNull(choisie)?.let { w ->
            Text("Semaine du ${PayCycle.short(w.debut)} : ${Money.formatWhole(w.depenseCents)}" + if (w.avecPaie) ", semaine de paie" else "", style = MaterialTheme.typography.titleSmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.width(22.dp).height(2.dp)) {
                drawLine(soft, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
            }
            Text("semaine habituelle ${Money.formatWhole(b.semaineCents)}", Modifier.padding(start = 6.dp, end = 14.dp), style = MaterialTheme.typography.labelMedium, color = soft)
            Box(Modifier.size(6.dp).clip(CircleShape).background(soft))
            Text("paie", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, color = soft)
        }
        val max = maxOf(semaines.maxOf { it.depenseCents }, b.semaineCents).coerceAtLeast(1)
        Canvas(Modifier.fillMaxWidth().height(132.dp)
            .semantics { contentDescription = "Vie courante des ${semaines.size} dernières semaines. " + semaines.joinToString(". ") { "Semaine du ${PayCycle.short(it.debut)}, ${Money.formatWhole(it.depenseCents)}" } }
            .pointerInput(semaines) { detectTapGestures { o -> choisie = (o.x / (size.width / semaines.size.toFloat())).toInt().coerceIn(0, semaines.lastIndex) } }) {
            val pas = size.width / semaines.size
            val large = minOf(24.dp.toPx(), pas - 2.dp.toPx())
            val bas = size.height - 1.dp.toPx()
            val haut = bas - 4.dp.toPx()
            semaines.forEachIndexed { i, w ->
                val h = (w.depenseCents.toFloat() / max * haut).coerceAtLeast(if (w.depenseCents > 0) 2.dp.toPx() else 0f)
                if (h <= 0f) return@forEachIndexed
                val x = pas * i + (pas - large) / 2
                val r = CornerRadius(minOf(4.dp.toPx(), h))
                val barre = Path().apply { addRoundRect(RoundRect(Rect(Offset(x, bas - h), Size(large, h)), topLeft = r, topRight = r)) }
                drawPath(barre, if (i == choisie) teinte else teinte.copy(alpha = 0.45f))
            }
            drawLine(axe, Offset(0f, bas), Offset(size.width, bas), 1.dp.toPx())
            val y = bas - b.semaineCents.toFloat() / max * haut
            drawLine(soft, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        }
        Row(Modifier.fillMaxWidth()) {
            semaines.forEachIndexed { i, w ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (w.avecPaie) soft else Color.Transparent))
                    // Le mois, sous sa première semaine seulement.
                    val nouveau = i == 0 || semaines[i - 1].debut.month != w.debut.month
                    Text(if (nouveau) PayCycle.short(w.debut).substringAfter(' ') else "", style = MaterialTheme.typography.labelSmall, color = soft,
                        maxLines = 1, softWrap = false, textAlign = TextAlign.Center)
                }
            }
        }
        Text("Courses, transport, loisirs, santé, virements envoyés : tout sauf les prélèvements, l'épargne, les voyages et la boutique. " +
            (if (foyer.renseigne) "Une semaine habituelle, c'est ${Money.formatWhole(b.semaineCents / foyer.personnes)} par personne. " else "") +
            "Les semaines économes tournent autour de ${Money.formatWhole(b.economeCents)}.", style = MaterialTheme.typography.bodySmall, color = soft)
    }
}

@Composable
private fun HabitudesCard(h: Foyer.Habitudes) {
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Fait("${h.aSec} sur ${h.periodes}", "dernières périodes de paie tombées à ${Money.formatWhole(Foyer.Analyse.A_SEC_CENTS)} ou moins" +
            if (h.aSec > 0) ", en général ${h.joursAvantPaie} jour${if (h.joursAvantPaie > 1) "s" else ""} avant la suivante" else "")
        Fait("${h.debutPct} %", "de la vie courante part dans les 10 premiers jours, ${h.finPct} % dans les 10 derniers")
        if (h.petitsParSemaine > 0) Fait(Money.formatWhole(h.petitsCentsParSemaine), "par semaine en achats de moins de ${Money.formatWhole(Foyer.Analyse.PETIT_ACHAT_CENTS)} (${h.petitsParSemaine} environ)")
    }
}

@Composable
private fun Fait(valeur: String, texte: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(valeur, Modifier.width(84.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(texte, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

private class LigneAction(val icone: ImageVector, val teinte: Color, val titre: String, val detail: String, val montant: String?, val action: () -> Unit)

@Composable
private fun Lignes(l: List<LigneAction>) {
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = 4.dp) {
        l.forEachIndexed { i, a ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 64.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable(onClick = a.action).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(a.icone, a.teinte, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.titre, style = MaterialTheme.typography.titleSmall)
                    Text(a.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (a.montant != null) Text(a.montant, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun icone(c: Foyer.Cible, titre: String = ""): ImageVector = when (c) {
    Foyer.Cible.ABONNEMENTS -> Icons.Rounded.Subscriptions
    Foyer.Cible.EPARGNE -> Icons.Rounded.Savings
    Foyer.Cible.PETITS_ACHATS -> Icons.Rounded.ShoppingBasket
    Foyer.Cible.BOUTIQUE -> Icons.Rounded.Storefront
    Foyer.Cible.SALAIRE -> Icons.Rounded.Payments
    Foyer.Cible.CLASSER -> if (titre.contains("anima")) Icons.Rounded.Pets else Icons.Rounded.Sell
    Foyer.Cible.BANQUE -> MpIcons.Bank
}

private fun teinte(c: Foyer.Cible): Color = when (c) {
    Foyer.Cible.ABONNEMENTS -> Color(0xFF8E7CFF)
    Foyer.Cible.EPARGNE -> Color(0xFF26A69A)
    Foyer.Cible.PETITS_ACHATS -> Color(0xFFFF8A3D)
    Foyer.Cible.BOUTIQUE -> Color(0xFF00A88E)
    Foyer.Cible.SALAIRE -> Color(0xFF2EB872)
    Foyer.Cible.CLASSER -> Color(0xFF4F8DFF)
    Foyer.Cible.BANQUE -> Color(0xFF4F8DFF)
}

/** Composition du foyer, saisie à la main. Aucun prénom, aucune date de naissance. */
@Composable
private fun FoyerCard(f: Foyer, titre: String, onChange: (Foyer) -> Unit) {
    // Une seule colonne : chaque élément de la liste superpose sinon ses contenus (voir MpLazyColumn).
    Column {
        SectionTitle(titre)
        MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Compteur("Adultes", f.adultes) { onChange(f.copy(adultes = it)) }
            Compteur("Enfants", f.enfants) { onChange(f.copy(enfants = it)) }
            Compteur("Animaux", f.animaux) { onChange(f.copy(animaux = it)) }
            Text("Sert aux repères par personne et à signaler les dépenses que MoneyPilot ne voit pas. Reste sur ce téléphone et dans ta sauvegarde chiffrée.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Compteur(label: String, n: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(onClick = { onChange(n - 1) }, enabled = n > 0, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
            modifier = Modifier.size(48.dp, 40.dp).semantics { contentDescription = "$label : un de moins" }) { Text("−") }
        Text("$n", Modifier.width(48.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        OutlinedButton(onClick = { onChange(n + 1) }, enabled = n < Foyer.MAX, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
            modifier = Modifier.size(48.dp, 40.dp).semantics { contentDescription = "$label : un de plus" }) { Text("+") }
    }
}
