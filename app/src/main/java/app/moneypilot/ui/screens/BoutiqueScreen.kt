package app.moneypilot.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.domain.Boutique
import app.moneypilot.domain.NetMargin
import app.moneypilot.domain.Echange
import app.moneypilot.domain.Insights
import app.moneypilot.domain.Money
import app.moneypilot.domain.Text as TextNorm
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.Route
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.Donut
import app.moneypilot.ui.components.IconBadge
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.components.MpLazyColumn
import app.moneypilot.ui.components.SectionTitle
import app.moneypilot.ui.components.StatCard
import app.moneypilot.ui.components.frShort
import app.moneypilot.ui.theme.expenseColor
import app.moneypilot.ui.theme.incomeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

private val SALES = Color(0xFF00A88E)
private val BUYS = Color(0xFFFF8A3D)
private val MARGIN = Color(0xFF6C63FF)
private val PLATFORM_COLORS = mapOf("Vinted" to Color(0xFF09B1BA), "eBay" to Color(0xFFE53238), "Leboncoin" to Color(0xFFFF6E14),
    "Vente directe" to Color(0xFF8E7CFF), "Etsy" to Color(0xFFF1641E))

private fun initial(m: YearMonth) = Insights.monthName(m).take(1).uppercase()

/** La boutique (Étal) comme une petite entreprise : résultat, trésorerie, projections, conseils, statut. */
@Composable
fun BoutiqueScreen(vm: MainViewModel) {
    val txs by vm.transactions.collectAsStateWithLifecycle()
    val cats by vm.categories.collectAsStateWithLifecycle()
    val etal by vm.etal.collectAsStateWithLifecycle()
    val today = remember { LocalDate.now() }
    LaunchedEffect(Unit) { if (etal == null) vm.refreshEtal() }
    var params by remember { mutableStateOf(vm.settings?.marginParams ?: NetMargin.Params()) }
    val report = remember(etal, txs, cats, params) { Boutique.build(etal, txs, cats, today, params) }
    val linked = vm.settings?.echangeEtal == true

    Scaffold(topBar = { BackTopBar("Boutique", onBack = vm::pop) }) { pad ->
        if (report == null) {
            Column(Modifier.fillMaxSize().padding(pad).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(Icons.Rounded.Storefront, SALES, 56.dp)
                Text("Pas encore de ventes à suivre", style = MaterialTheme.typography.titleLarge)
                Text(if (linked) "Étal est relié mais n'a encore rien transmis : ouvre Étal une fois, puis reviens ici."
                    else "Relie Étal (accueil, « À faire ») : ventes, marge, stock et achats de la boutique arrivent ici, sans rien saisir.",
                    style = MaterialTheme.typography.bodyMedium)
            }
            return@Scaffold
        }
        MpLazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
            item { Hero(report, today) }
            item { Kpis(report) }
            item { SectionTitle("Ventes et achats, 12 mois") }
            item { MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) { MonthBars(report); Legend(listOf("Ventes" to SALES, "Achats" to BUYS, "Marge" to MARGIN)) } }
            item { SectionTitle("Projection sur 6 mois") }
            item { ForecastCard(report) }
            report.netYear?.let { item { SectionTitle("Bénéfice net, toutes charges comprises") }; item { NetMarginCard(report) { acre -> params = params.copy(acre = acre); vm.settings?.marginParams = params } } }
            item { SectionTitle("Trésorerie de la boutique") }
            item { CashCard(report) }
            report.stock?.takeIf { report.fromEtal }?.let { st -> item { SectionTitle("Stock") }; item { StockCard(report, st) } }
            item { SectionTitle("Plateformes et seuil de déclaration") }; item { PlatformsCard(report) }
            if (report.advice.isNotEmpty()) {
                item { SectionTitle("Conseils") }
                report.advice.forEach { a -> item { AdviceCard(a) } }
            }
            item { SectionTitle("Analyse de l'IA du téléphone") }
            item { AiCard(vm, report) }
            item { SectionTitle("Si tu déclares l'activité") }
            item { StatutCard(report) }
            item { SectionTitle("Opérations de la boutique") }
            item { BankLines(vm, txs, cats) }
        }
    }
}

@Composable
private fun Hero(r: Boutique.Report, today: LocalDate) {
    val m = r.months.lastOrNull { it.ym == YearMonth.from(today) }
    val cash = r.cashCumul.lastOrNull()?.second ?: 0
    Box(Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF00A88E), Color(0xFF2F6FDE))))) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (r.fromEtal) "Marge de ${Insights.monthName(YearMonth.from(today))}" else "Virements de ${Insights.monthName(YearMonth.from(today))}",
                color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.titleSmall)
            Text(Money.format(if (r.fromEtal) m?.marge ?: 0 else m?.encaisse ?: 0), color = Color.White,
                style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            if (r.fromEtal) Text("${m?.ventes ?: 0} vente${if ((m?.ventes ?: 0) > 1) "s" else ""} pour ${Money.format(m?.ca ?: 0)}, au ${today.frShort()}",
                color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.16f)).padding(14.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Trésorerie boutique", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
                    Text(Money.formatWhole(cash, signed = true), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                Column(Modifier.weight(1f)) {
                    Text("Pas encore viré", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium)
                    Text(Money.formatWhole(r.enAttente), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun Kpis(r: Boutique.Report) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("Ventes ${r.year}", if (r.fromEtal) "${r.ventesYear}" else Money.formatWhole(r.caYear), Modifier.weight(1f),
                subtitle = if (r.fromEtal) Money.formatWhole(r.caYear) + " de chiffre" else "virements reçus")
            StatCard("Marge ${r.year}", Money.formatWhole(r.margeYear), Modifier.weight(1f), color = incomeColor(),
                subtitle = "après pièces, frais, emballages")
        }
        if (r.fromEtal) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("Panier moyen", Money.format(r.panierMoyen), Modifier.weight(1f), subtitle = "3 derniers mois")
            StatCard("Marge par pièce", Money.format(r.margeParPiece), Modifier.weight(1f), subtitle = "%.1f ventes par mois".format(java.util.Locale.FRANCE, r.ventesParMois))
        }
    }
}

@Composable
private fun Legend(items: List<Pair<String, Color>>) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 4.dp)) {
        items.forEach { (l, c) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(6.dp))
                Text(l, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Barres : ventes au-dessus de l'axe, achats en dessous ; marge en courbe. */
@Composable
private fun MonthBars(r: Boutique.Report) {
    val months = r.months.takeLast(12)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val values = months.flatMap { listOf(it.ca, it.achats, kotlin.math.abs(it.marge)) }
    val max = (values.maxOrNull() ?: 1L).coerceAtLeast(1L).toFloat()
    Column {
        Canvas(Modifier.fillMaxWidth().height(190.dp)) {
            val half = size.height / 2
            val slot = size.width / months.size
            val bw = slot * 0.32f
            drawLine(grid, Offset(0f, half), Offset(size.width, half), 1.5f)
            val pts = ArrayList<Offset>()
            months.forEachIndexed { i, m ->
                val x = slot * i + slot / 2
                val up = (m.ca / max) * (half - 6f)
                val down = (m.achats / max) * (half - 6f)
                if (up > 0) drawRoundRect(SALES, Offset(x - bw - 1f, half - up), Size(bw, up), androidx.compose.ui.geometry.CornerRadius(6f))
                if (down > 0) drawRoundRect(BUYS, Offset(x + 1f, half), Size(bw, down), androidx.compose.ui.geometry.CornerRadius(6f))
                pts += Offset(x, half - (m.marge / max) * (half - 6f))
            }
            if (r.fromEtal && pts.size > 1) {
                val p = Path(); pts.forEachIndexed { i, o -> if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
                drawPath(p, MARGIN, style = Stroke(3.dp.toPx()))
                pts.forEach { drawCircle(MARGIN, 4.dp.toPx(), it) }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            months.forEach { m -> Text(initial(m.ym), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = label,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
    }
}

@Composable
private fun ForecastCard(r: Boutique.Report) {
    val hist = r.months.dropLast(1).takeLast(6)
    val unit = if (r.fromEtal) "ventes" else "€"
    val histVals = hist.map { if (r.fromEtal) it.ventes.toDouble() else it.encaisse / 100.0 }
    val f = r.forecast.map { if (r.fromEtal) Triple(it.ventes, it.low, it.high) else Triple(it.ventes / 100, it.low / 100, it.high / 100) }
    val grid = MaterialTheme.colorScheme.outlineVariant
    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        val next = r.forecast.firstOrNull()
        if (next != null) {
            Text(if (r.fromEtal) "≈ ${"%.0f".format(java.util.Locale.FRANCE, next.ventes)} ventes en ${Insights.monthName(next.ym)}, ${Money.formatWhole(next.ca)} de chiffre, ${Money.formatWhole(next.marge)} de marge"
                else "≈ ${Money.formatWhole(next.ca)} de virements en ${Insights.monthName(next.ym)}", style = MaterialTheme.typography.titleSmall)
            Text("Fourchette probable : ${"%.0f".format(java.util.Locale.FRANCE, next.low)} à ${"%.0f".format(java.util.Locale.FRANCE, next.high)} ${if (r.fromEtal) "ventes" else "€"}. " +
                "Six mois : ${Money.formatWhole(r.forecast.sumOf { it.ca })} de chiffre.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val all = histVals + f.map { it.third }
        val max = (all.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
        Canvas(Modifier.fillMaxWidth().height(170.dp).padding(top = 8.dp)) {
            val n = histVals.size + f.size
            if (n < 2) return@Canvas
            fun x(i: Int) = size.width * i / (n - 1)
            fun y(v: Double) = (size.height - (v / max * (size.height - 8f))).toFloat()
            drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), 1.5f)
            // Fourchette
            val band = Path()
            val start = histVals.size - 1
            band.moveTo(x(start), y(histVals.lastOrNull() ?: 0.0))
            f.forEachIndexed { i, t -> band.lineTo(x(start + 1 + i), y(t.third)) }
            f.indices.reversed().forEach { i -> band.lineTo(x(start + 1 + i), y(f[i].second)) }
            band.close()
            drawPath(band, SALES.copy(alpha = 0.18f))
            val h = Path(); histVals.forEachIndexed { i, v -> if (i == 0) h.moveTo(x(i), y(v)) else h.lineTo(x(i), y(v)) }
            drawPath(h, SALES, style = Stroke(3.dp.toPx()))
            histVals.forEachIndexed { i, v -> drawCircle(SALES, 3.5.dp.toPx(), Offset(x(i), y(v))) }
            val p = Path(); p.moveTo(x(start), y(histVals.lastOrNull() ?: 0.0))
            f.forEachIndexed { i, t -> p.lineTo(x(start + 1 + i), y(t.first)) }
            drawPath(p, SALES, style = Stroke(3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
        }
        Row(Modifier.fillMaxWidth()) {
            (hist.map { it.ym } + r.forecast.map { it.ym }).forEach { m ->
                Text(initial(m), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        Text("Trait plein : réel ($unit par mois). Pointillés : projection, zone claire : 8 chances sur 10. " +
            "Calculée sur le téléphone à partir de ton rythme ; avec peu de mois d'historique, la fourchette est large.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        r.rupture?.let { Text("Stock épuisé en ${Insights.monthName(it)} à ce rythme, sans réassort.", style = MaterialTheme.typography.bodyMedium, color = expenseColor()) }
    }
}

@Composable
private fun CashCard(r: Boutique.Report) {
    val cash = r.cashCumul.lastOrNull()?.second ?: 0
    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        Text(if (cash >= 0) "La boutique a rapporté ${Money.formatWhole(cash)} de plus qu'elle n'a coûté"
            else "La boutique a avancé ${Money.formatWhole(-cash)} au-delà de ce qu'elle a rapporté", style = MaterialTheme.typography.titleSmall)
        Text("Virements reçus moins achats payés, cumulés depuis le début. " +
            (r.pointMort?.let { "Retour à zéro prévu en ${Insights.monthName(it)}, sans nouvel achat." } ?: ""),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        app.moneypilot.ui.components.Sparkline(r.cashCumul.map { it.second }, if (cash >= 0) incomeColor() else expenseColor(),
            Modifier.fillMaxWidth().height(90.dp).padding(top = 6.dp), zeroLine = MaterialTheme.colorScheme.outlineVariant)
        val m = r.months.takeLast(3)
        m.forEach { mo ->
            Row(Modifier.fillMaxWidth()) {
                Text(Insights.monthName(mo.ym).replaceFirstChar { it.uppercase() }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(Money.formatWhole(mo.encaisse, signed = true), color = incomeColor(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(80.dp))
                Text(Money.formatWhole(-mo.achats, signed = true), color = expenseColor(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(80.dp))
            }
        }
    }
}

@Composable
private fun StockCard(r: Boutique.Report, st: Echange.Stock) {
    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.Inventory2, SALES, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("${st.pieces} pièces, ${Money.formatWhole(st.valeurCout)} au prix d'achat", style = MaterialTheme.typography.titleSmall)
                Text("${st.enLigne} en ligne" + (r.moisDeStock?.let { ", ${"%.1f".format(java.util.Locale.FRANCE, it)} mois de ventes" } ?: "") +
                    (if (st.enCommande > 0) ". ${st.enCommande} pièces en route (${Money.formatWhole(st.valeurEnCommande)})" else ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (st.pieces > 0) {
            Text("En ligne", style = MaterialTheme.typography.labelMedium)
            LinearProgressIndicator(progress = { st.enLigne.toFloat() / st.pieces }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = SALES)
            if (st.enLigne * 10 < st.pieces * 6) Text("${st.pieces - st.enLigne} pièces ne sont pas en ligne : ce stock ne se vend pas tant qu'il n'a pas de fiche.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun levelColor(l: NetMargin.Level) = when (l) {
    NetMargin.Level.GREEN -> Color(0xFF43A047)
    NetMargin.Level.ORANGE -> Color(0xFFFB8C00)
    NetMargin.Level.RED -> Color(0xFFE53935)
    NetMargin.Level.NONE -> Color(0xFF9E9E9E)
}

@Composable
private fun NetMarginCard(r: Boutique.Report, onAcre: (Boolean) -> Unit) {
    val year = r.netYear ?: return
    val p = r.statut.params
    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOfNotNull(r.netMonth?.let { "Ce mois" to it }, "Sur ${r.year}" to year).forEach { (label, b) ->
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(levelColor(b.level).copy(alpha = 0.15f)).padding(12.dp)) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(b.percentBp?.let(NetMargin::formatPercent) ?: "?", style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold, color = levelColor(b.level))
                    Text("${Money.format(b.netCents)} net, ${b.level.label}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text(year.lines().joinToString("\n"), style = MaterialTheme.typography.bodySmall)
        if (r.ventesSousCible.isNotEmpty()) {
            Text("Ventes des 30 derniers jours sous la cible", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            r.ventesSousCible.take(8).forEach { (v, b) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(levelColor(b.level)))
                    Spacer(Modifier.width(8.dp))
                    Text("${v.plateforme}${v.date?.let { " du ${it.takeLast(2)}/${it.substring(5, 7)}" } ?: ""}, ${Money.format(v.prix)}",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(b.percentBp?.let(NetMargin::formatPercent) ?: "?", color = levelColor(b.level), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ACRE, première année : cotisations à ${NetMargin.formatPercent(p.acreRateBp)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Switch(checked = p.acre, onCheckedChange = onAcre)
        }
        Text("Vert au-dessus de ${NetMargin.formatPercent(p.targetBp)}, orange de ${NetMargin.formatPercent(p.floorBp)} à ${NetMargin.formatPercent(p.targetBp)}, " +
            "rouge en dessous. Cotisations ${NetMargin.formatPercent(p.effectiveContributionBp)}" +
            (if (p.acre) " (ACRE)" else "") + ", impôt ${NetMargin.formatPercent(p.effectiveTaxBp)}. " +
            "Les ventes orange et rouge sont notifiées dès leur arrivée depuis Étal.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PlatformsCard(r: Boutique.Report) {
    val parts = r.parPlateforme.entries.filter { it.value > 0 }.sortedByDescending { it.value }
    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (parts.isNotEmpty()) {
                Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                    Donut(parts.map { it.value.toLong() to (PLATFORM_COLORS[it.key] ?: MARGIN) }, Modifier.fillMaxSize())
                    Text("${parts.sumOf { it.value }}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(16.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                r.dac7.forEach { d ->
                    Column {
                        Text("${d.platform} : ${d.sales} vente${if (d.sales > 1) "s" else ""} sur 30, ${Money.formatWhole(d.revenueCents)} sur 2 000 €" +
                            if (d.reached) ", seuil atteint" else "", style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { d.progress }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                            color = if (d.reached) expenseColor() else PLATFORM_COLORS[d.platform] ?: MARGIN)
                    }
                }
            }
        }
        Text("Seuil par plateforme et par année : 30 ventes ou 2 000 € de ventes. Au-delà, la plateforme transmet tes ventes au fisc. Ce n'est pas un impôt en soi.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AdviceCard(a: Boutique.Advice) {
    MpCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            IconBadge(if (a.urgent) Icons.Rounded.WarningAmber else Icons.Rounded.Lightbulb, if (a.urgent) Color(0xFFEF5350) else Color(0xFFF2B51F), 36.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(a.title, style = MaterialTheme.typography.titleSmall)
                Text(a.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AiCard(vm: MainViewModel, r: Boutique.Report) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.AutoAwesome, MARGIN, 36.dp)
            Spacer(Modifier.width(12.dp))
            Text("Gemini Nano lit ces chiffres sur le téléphone et propose une stratégie. Rien ne sort de l'appareil.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        text?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        Button(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                text = withContext(Dispatchers.IO) {
                    val ai = vm.ai ?: return@withContext "IA du téléphone indisponible."
                    runCatching {
                        if (ai.refresh() != app.moneypilot.data.ai.LocalAi.State.AVAILABLE) "IA du téléphone pas prête : Plus, IA du téléphone, pour la télécharger."
                        else ai.ask(Boutique.prompt(r), maxTokens = 256, temperature = 0.3f).replace(" — ", " : ").replace("—", ",")
                    }.getOrElse { "L'IA du téléphone n'a pas répondu (${it.message ?: "erreur"})." }
                }
                busy = false
            }
        }) { Text(if (busy) "Analyse en cours…" else if (text == null) "Analyser ma boutique" else "Relancer l'analyse") }
    }
}

@Composable
private fun StatutCard(r: Boutique.Report) {
    val s = r.statut
    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        Text("Acheter pour revendre, régulièrement, est une activité commerciale à déclarer. Le statut le plus simple : micro-entreprise, " +
            "vente de marchandises.", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatCard("Cotisations sur ${r.year}", Money.formatWhole(s.cotisationsYear), Modifier.weight(1f),
                subtitle = "${NetMargin.formatPercent(s.params.contributionRateBp)} de ${Money.formatWhole(s.caYear)}")
            StatCard("Sur 12 mois projetés", Money.formatWhole(s.cotisationsNext12), Modifier.weight(1f),
                subtitle = "${Money.formatWhole(s.acreNext12)} avec l'ACRE")
        }
        Text("• Cotisations : 12,3 % du chiffre encaissé, plus 0,1 % pour la formation, soit 12,4 % retenus par prudence ; payées chaque mois ou trimestre, rien si rien n'est vendu.\n" +
            "• Impôt : compté à zéro par défaut (au barème avec tes salaires). Avec le versement libératoire, 1 % du chiffre en plus, selon ton revenu fiscal" +
            (if (s.impotYear > 0) " (${Money.formatWhole(s.impotYear)} sur ${r.year})" else "") + ".\n" +
            "• ACRE : création après le 1er juillet 2026, cotisations à ${NetMargin.formatPercent(s.params.acreRateBp)} la première année.\n" +
            "• Pas de TVA tant que le chiffre reste sous 85 000 € par an.\n" +
            "• Inscription gratuite sur formalites.entreprises.gouv.fr. Avec un emploi salarié, vérifier ton contrat (clause d'exclusivité).\n" +
            "• Revendre tes propres affaires reste non imposable : seul le stock acheté pour être revendu est concerné.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BankLines(vm: MainViewModel, txs: List<app.moneypilot.data.db.TransactionEntity>, cats: List<app.moneypilot.data.db.CategoryEntity>) {
    val resale = cats.filter { TextNorm.fold(it.name) == TextNorm.fold(Echange.RESALE_CATEGORY) }.map { it.id }.toSet()
    val sales = cats.filter { TextNorm.fold(it.name) == "VENTES" }.map { it.id }.toSet()
    val lines = remember(txs, cats) {
        txs.filter { it.deletedAt == null && ((it.kind == app.moneypilot.domain.TxKind.EXPENSE && it.categoryId in resale) ||
            (it.kind == app.moneypilot.domain.TxKind.INCOME && (Echange.platformOf(it.label) != null || it.categoryId in sales))) }
            .sortedByDescending { it.dateEpochDay }.take(12)
    }
    MpCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        if (lines.isEmpty()) Text("Aucune opération de la boutique pour l'instant.", style = MaterialTheme.typography.bodyMedium)
        lines.forEach { t ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { vm.push(Route.TxEditor(txId = t.id)) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(TextNorm.prettyLabel(t.label), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    Text(LocalDate.ofEpochDay(t.dateEpochDay).frShort(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Money.format(t.amountCents, signed = true), color = if (t.amountCents > 0) incomeColor() else expenseColor(), style = MaterialTheme.typography.titleSmall)
                    if (t.amountCents < 0) Text("Pas pour la boutique", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { vm.leaveBoutique(t.id) }.padding(top = 2.dp))
                }
            }
        }
        Text("Un achat de stock classé ailleurs ? Ouvre l'opération et choisis « ${Echange.RESALE_CATEGORY} » : il sort des budgets du foyer.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
