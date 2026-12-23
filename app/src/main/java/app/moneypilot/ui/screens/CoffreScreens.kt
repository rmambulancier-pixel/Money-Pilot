package app.moneypilot.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.AppSettings
import app.moneypilot.domain.Coffre
import app.moneypilot.domain.Echeancier
import app.moneypilot.domain.Money
import app.moneypilot.domain.PayCycle
import app.moneypilot.exchange.CoffreClient
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.components.LignePrevue
import app.moneypilot.ui.components.MpCard
import app.moneypilot.ui.theme.expenseColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Ouvre l'application Coffre, où se cochent ses paiements. */
internal fun ouvrirCoffre(ctx: android.content.Context) {
    ctx.packageManager.getLaunchIntentForPackage(Coffre.PACKAGE)?.let { runCatching { ctx.startActivity(it) } }
}

/**
 * Paiement à faire lu dans Coffre, dans le calendrier et le plan du mois. Rien à cocher ici : c'est dans Coffre qu'il se règle.
 * [compte] : connu seulement quand il prend la place d'un prélèvement habituel.
 */
@Composable
internal fun LigneCoffre(l: Echeancier.Ligne, today: LocalDate, vm: MainViewModel, compte: String? = null, manqueCents: Long? = null, apres: () -> Unit = {}) {
    val ctx = LocalContext.current
    val jour = PayCycle.short(l.repere ?: l.date)
    val detail = when (l.ecart) {
        Echeancier.Ecart.DEJA_PASSE -> "Coffre · passé en banque le $jour : à cocher dans Coffre"
        Echeancier.Ecart.MONTANT_INCONNU -> "$jour · Coffre · sans montant, non compté"
        Echeancier.Ecart.TROP_ANCIEN -> "$jour · Coffre · plus d'un mois de retard, non compté"
        null -> listOfNotNull(jour, compte, "Coffre", if (l.enRetard) "en retard" else null).joinToString(" · ")
    }
    LignePrevue(l.label, detail, if (l.amountCents > 0) Money.format(-l.amountCents, signed = true) else "?",
        if (l.ecart == null) expenseColor() else MaterialTheme.colorScheme.onSurfaceVariant, manqueCents?.let { "Il manquera ${Money.format(it)}" },
        listOf("Ouvrir Coffre" to { ouvrirCoffre(ctx) }) + if (l.ecart != null) emptyList() else listOf("Ne plus compter" to {
            vm.settings?.let { it.echeancierExclus = it.echeancierExclus + Echeancier.exclusion(l.key, 0) }
            vm.reglagesModifies()
            apres()
            vm.toast("« ${l.label} » n'est plus compté")
        }))
}

/** Sécurité : le lien avec Coffre, son état et son interrupteur. Rien si Coffre n'est pas installé. */
@Composable
internal fun LienCoffre(vm: MainViewModel, settings: AppSettings) {
    val ctx = LocalContext.current
    val installe = remember { CoffreClient.installe(ctx) }
    var actif by remember { mutableStateOf(settings.lienCoffre) }
    val etat by vm.coffre.collectAsStateWithLifecycle()
    val lecture by vm.coffreLecture.collectAsStateWithLifecycle()
    val paiements by vm.coffrePayments.collectAsStateWithLifecycle()
    if (!installe && actif) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Lien avec Coffre")
            Text("MoneyPilot lit tes paiements à faire (date, nom, montant) et les relevés de compte rangés dans Coffre. Il n'y écrit rien. " +
                "Le lien s'active aussi dans Coffre. Sur le téléphone seulement.", style = MaterialTheme.typography.bodySmall)
            val phrase = when {
                !actif -> null
                lecture -> "Lecture de Coffre…"
                etat == CoffreClient.Etat.OK -> "Lien actif : " + when (paiements.size) { 0 -> "aucun paiement à faire."; 1 -> "1 paiement à faire."; else -> "${paiements.size} paiements à faire." }
                else -> etat?.phrase
            }
            phrase?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = if (!lecture && (etat == CoffreClient.Etat.INCONNU || etat == CoffreClient.Etat.ILLISIBLE)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (actif && !lecture && etat != null && etat != CoffreClient.Etat.OK) Row {
                TextButton(onClick = { ouvrirCoffre(ctx) }) { Text("Ouvrir Coffre") }
                TextButton(onClick = { vm.refreshCoffre() }) { Text("Réessayer") }
            }
        }
        Switch(actif, { actif = it; settings.lienCoffre = it; vm.refreshCoffre() })
    }
}

/**
 * Import : relevés de compte déjà rangés dans Coffre. Ceux déjà repris ou écartés ne sont plus proposés, sauf demande ; l'aperçu
 * reconnaît de toute façon les opérations déjà présentes.
 */
@Composable
internal fun RelevesCoffre(vm: MainViewModel, settings: AppSettings, occupe: Boolean, onReprendre: (Coffre.Releve) -> Unit) {
    val ctx = LocalContext.current
    if (!settings.lienCoffre || !remember { CoffreClient.installe(ctx) }) return
    var essai by remember { mutableStateOf(0) }
    val reponse by produceState<CoffreClient.Reponse<List<Coffre.Releve>>?>(null, essai) {
        value = null
        value = withContext(Dispatchers.IO) { CoffreClient.releves(ctx) }
    }
    ListeReleves(vm, settings, occupe, reponse, { essai++ }, onReprendre)
}

@Composable
internal fun ListeReleves(vm: MainViewModel, settings: AppSettings, occupe: Boolean, reponse: CoffreClient.Reponse<List<Coffre.Releve>>?, onReessayer: () -> Unit, onReprendre: (Coffre.Releve) -> Unit) {
    val ctx = LocalContext.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    var traites by remember { mutableStateOf(settings.coffreReleves) }
    var tous by remember { mutableStateOf(false) }
    Column {
        Text("Rangés dans Coffre", Modifier.padding(top = 8.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
        MpCard(Modifier.fillMaxWidth()) {
            val liste = reponse?.valeur
            if (reponse == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(end = 12.dp))
                    Text("Lecture de Coffre…", style = MaterialTheme.typography.bodyMedium)
                }
                return@MpCard
            }
            if (liste == null) {
                Text(reponse.etat.phrase, style = MaterialTheme.typography.bodyMedium)
                Row {
                    TextButton(onClick = { ouvrirCoffre(ctx) }) { Text("Ouvrir Coffre") }
                    TextButton(onClick = onReessayer) { Text("Réessayer") }
                }
                return@MpCard
            }
            val nouveaux = liste.filter { it.sha256 !in traites }
            val montres = if (tous) liste else nouveaux
            if (montres.isEmpty()) Text(if (liste.isEmpty()) "Aucun relevé de compte dans Coffre pour l'instant." else "Aucun nouveau relevé.", style = MaterialTheme.typography.bodyMedium)
            montres.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(Coffre.titre(r), style = MaterialTheme.typography.titleSmall)
                if (r.sha256 in traites) Text("Déjà repris ou écarté", style = MaterialTheme.typography.bodySmall, color = soft)
                Row {
                    TextButton(enabled = !occupe, onClick = { onReprendre(r) }) { Text("Voir les opérations") }
                    if (r.sha256 !in traites) TextButton(onClick = { vm.releveTraite(r.sha256); traites = traites + r.sha256 }) { Text("Écarter") }
                }
            }
            if (!tous && liste.size > nouveaux.size) TextButton(onClick = { tous = true }) {
                val n = liste.size - nouveaux.size
                Text("Montrer aussi ${if (n > 1) "les $n relevés déjà traités" else "le relevé déjà traité"}")
            }
        }
    }
}
