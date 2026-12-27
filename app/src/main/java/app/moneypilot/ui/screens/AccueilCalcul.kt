package app.moneypilot.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.moneypilot.domain.CalculReste
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.domain.SafeToSpend
import app.moneypilot.domain.Tableau
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.components.frShort
import app.moneypilot.ui.theme.EnTeteSombre
import app.moneypilot.ui.theme.EnTeteClair
import app.moneypilot.ui.theme.incomeColor
import app.moneypilot.ui.theme.isDarkUi
import java.time.LocalDate

/** Chiffres à chasse fixe : les montants s'alignent d'une ligne à l'autre. */
private const val CHIFFRES = "tnum"

/** Bloc de tête : combien il reste, jusqu'à quand, et par jour. */
@Composable
fun EnTeteAccueil(t: Tableau.Resultat?, today: LocalDate, sync: String?, onSync: () -> Unit) {
    val blanc = Color.White
    val doux = Color(0xFFC5E4E6)
    Column(Modifier.fillMaxWidth().background(if (isDarkUi()) EnTeteSombre else EnTeteClair).padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 18.dp)) {
        if (t == null) Text("MoneyPilot", style = MaterialTheme.typography.headlineSmall, color = blanc, fontWeight = FontWeight.Bold)
        else {
            val s = t.situation
            val next = t.safe.next
            val jusqua = when {
                next == null -> "jusqu'au ${PayCycle.short(t.period.end)}"
                next.late -> "en attendant la paie"
                else -> "avant la paie du ${PayCycle.short(next.date)}"
            }
            val titre = when (t.safe.mode) {
                SafeToSpend.Mode.PER_DAY, SafeToSpend.Mode.UNTIL_PAY -> "Reste à dépenser $jusqua"
                SafeToSpend.Mode.RESERVE -> "Sur ta réserve, $jusqua"
                SafeToSpend.Mode.NOTHING -> "Plus rien de sûr à dépenser"
            }
            Text(titre, style = MaterialTheme.typography.titleSmall, color = doux)
            Text(Money.format(s.resteCents), style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = CHIFFRES), color = blanc, fontWeight = FontWeight.Bold)
            val sousTitre = when {
                next?.late == true -> "Paie attendue ${PayCycle.payWindow(next)}, pas encore arrivée"
                s.resteCents <= 0 -> "Les prélèvements à venir dépassent l'argent des comptes"
                s.jours <= 1 -> "à tenir aujourd'hui"
                else -> "${Money.format(s.parJourCents)} par jour pendant ${s.jours} jours"
            }
            Text(sousTitre, style = MaterialTheme.typography.bodyLarge, color = blanc)
        }
        if (sync != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sync, style = MaterialTheme.typography.labelMedium, color = doux, modifier = Modifier.weight(1f))
            TextButton(onClick = onSync) { Text("Actualiser", color = blanc) }
        }
    }
}

/** « D'où vient ce chiffre » : les lignes s'additionnent exactement. */
@Composable
fun CarteCalcul(t: Tableau.Resultat) {
    val c = CalculReste.de(t.safe, t.situation.resteCents, t.epargnePrevueCents, t.prevoir.avantCents)
    val depuis = if (PayCycle.isCalendar(t.period)) "du mois" else "depuis le ${PayCycle.short(t.period.start)}"
    fun nom(p: CalculReste.Poste) = when (p) {
        CalculReste.Poste.REVENUS -> "Revenus $depuis"
        CalculReste.Poste.DEPENSES -> "Déjà dépensé"
        CalculReste.Poste.COMPTES -> "Sur les comptes courants"
        CalculReste.Poste.PAS_PASSES -> "Paiements pas encore passés"
        CalculReste.Poste.RENTREES -> "Rentrées prévues"
        CalculReste.Poste.AVANCE -> "Avance attendue"
        CalculReste.Poste.A_PAYER -> "Encore à payer"
        CalculReste.Poste.EPARGNE -> "Épargne du plan"
        CalculReste.Poste.PREVU -> "Dépenses prévues"
        CalculReste.Poste.LAISSE -> "Laissé sur les comptes"
    }
    val note = when (c.base) {
        CalculReste.Base.BUDGET -> if (t.safe.cashCents > c.totalCents)
            "Les comptes courants affichent ${Money.format(t.disponibleCents)}. Ce qui était là avant la paie n'est pas compté." else null
        CalculReste.Base.COMPTES_LIMITE -> "Les revenus permettraient plus, mais les comptes n'ont que cela."
        CalculReste.Base.RELIQUAT -> "Ce qui restait avant la paie est compté avec."
        CalculReste.Base.RESERVE -> "Les revenus de la période sont dépensés ou ne suffisent pas : ceci vient d'avant la paie."
    }
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("D'où vient ce chiffre", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        c.lignes.forEachIndexed { i, l ->
            LigneMontant(nom(l.poste), if (i == 0) Money.format(l.cents) else signe(l.cents))
            if (i < c.lignes.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.onSurface)
        LigneMontant(if (c.totalCents < 0) "Il manque" else "Reste", Money.format(kotlin.math.abs(c.totalCents)), gras = true)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun signe(cents: Long) = (if (cents > 0) "+ " else "− ") + Money.format(kotlin.math.abs(cents))

@Composable
private fun LigneMontant(nom: String, montant: String, gras: Boolean = false, couleur: Color = MaterialTheme.colorScheme.onSurface) {
    val poids = if (gras) FontWeight.Bold else FontWeight.Normal
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(nom, style = MaterialTheme.typography.bodyLarge, fontWeight = poids, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(montant, style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = CHIFFRES), fontWeight = if (gras) FontWeight.Bold else FontWeight.SemiBold, color = couleur)
    }
}

/** Les deux prochains mouvements datés (signés). */
@Composable
fun CarteEnsuite(mouvements: List<Triple<LocalDate, String, Long>>, onTout: () -> Unit) {
    MpCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), onClick = onTout) {
        Text("Ensuite", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        mouvements.forEach { (date, nom, cents) ->
            LigneMontant("${date.frShort()} · $nom", signe(cents), couleur = if (cents > 0) incomeColor() else MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** « N choses à vérifier » : un appui déplie la liste sur place. */
@Composable
fun LigneAVerifier(nombre: Int, ouvert: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (ouvert) "Replier" else "Déplier", onClick = onClick).heightIn(min = 52.dp)
        .padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$nombre chose${if (nombre > 1) "s" else ""} à vérifier", style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        Text(if (ouvert) "Replier" else "Voir", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}
