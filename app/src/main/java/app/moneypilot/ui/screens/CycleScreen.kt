package app.moneypilot.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.moneypilot.AppSettings
import app.moneypilot.domain.PayCycle
import app.moneypilot.ui.MainViewModel
import app.moneypilot.ui.components.BackTopBar
import app.moneypilot.ui.components.MpCard
import java.time.LocalDate

@Composable
fun PayCycleScreen(vm: MainViewModel, settings: AppSettings) {
    val mode by vm.cycleMode.collectAsStateWithLifecycle()
    val day by vm.cycleDay.collectAsStateWithLifecycle()
    val cfg by vm.cycle.collectAsStateWithLifecycle()
    var slider by remember { mutableFloatStateOf(day.toFloat()) }
    val today = LocalDate.now()
    val current = PayCycle.range(PayCycle.monthOf(today, cfg), cfg, today)

    fun set(m: PayCycle.Mode) { settings.payCycleMode = m.name; vm.cycleMode.value = m; vm.setMonth(PayCycle.monthOf(today, vm.cycle.value)) }

    Scaffold(topBar = { BackTopBar("Mois et paie", vm::pop) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Ton argent se compte d'une paie à l'autre. MoneyPilot peut caler ses mois sur ton salaire : " +
                "le « sûr à dépenser », les budgets, les opérations et les stats suivent alors ce découpage.",
                style = MaterialTheme.typography.bodyMedium)
            MpCard {
                PayCycle.Mode.entries.forEach { m ->
                    Row(Modifier.fillMaxWidth().clickable { set(m) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(mode == m, { set(m) })
                        Text(m.label)
                    }
                }
                if (mode == PayCycle.Mode.FIXED) {
                    Text("Le mois commence le ${slider.toInt()} de chaque mois", style = MaterialTheme.typography.bodyMedium)
                    Slider(slider, { slider = it }, valueRange = 1f..28f, steps = 26, onValueChangeFinished = {
                        settings.payCycleDay = slider.toInt(); vm.cycleDay.value = slider.toInt(); vm.setMonth(PayCycle.monthOf(today, vm.cycle.value))
                    })
                }
            }
            MpCard {
                Text("Cycle en cours", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("du ${PayCycle.short(current.start)} au ${PayCycle.short(current.end)}", style = MaterialTheme.typography.titleMedium)
                if (mode == PayCycle.Mode.AUTO) {
                    val last = cfg.paydays.filter { !it.isAfter(today) }.takeLast(4)
                    Text(
                        if (last.isEmpty()) "Aucune paie trouvée : classe ton salaire dans la catégorie « Salaire ». En attendant, le mois civil s'applique."
                        else "Paies repérées : " + last.joinToString(", ") { PayCycle.short(it) } +
                            " ; si le salaire est en retard, le cycle s'allonge jusqu'à son arrivée.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text("Le coach et le bilan mensuel restent en mois civils, pour comparer les mois entre eux.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
