@file:OptIn(ExperimentalMaterial3Api::class)

package app.moneypilot.ui.components

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.composed
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.moneypilot.domain.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

val FR: Locale = Locale.FRANCE
private val DAY_FMT = DateTimeFormatter.ofPattern("EEE d MMM yyyy", FR)
private val SHORT_FMT = DateTimeFormatter.ofPattern("d MMM", FR)

fun LocalDate.fr(): String = format(DAY_FMT)
fun LocalDate.frShort(): String = format(SHORT_FMT)
fun YearMonth.fr(): String =
    month.getDisplayName(TextStyle.FULL_STANDALONE, FR).replaceFirstChar { it.titlecase(FR) } + " " + year

@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") }
        },
        actions = { actions() },
    )
}

@Composable
fun MonthSelector(
    month: YearMonth,
    range: app.moneypilot.domain.DateRange? = null,
    current: YearMonth = YearMonth.now(),
    onChange: (YearMonth) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(onClick = { onChange(month.minusMonths(1)) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Mois précédent")
        }
        TextButton(onClick = { onChange(current) }) {
            androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(month.fr(), style = MaterialTheme.typography.titleMedium)
                val sub = range?.let { app.moneypilot.domain.PayCycle.label(it) }.orEmpty()
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = { onChange(month.plusMonths(1)) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Mois suivant")
        }
    }
}

/** Champ montant : n'accepte que chiffres, virgule ou point. Validation par Money.parseEurosToCents. */
@Composable
fun AmountField(value: String, onChange: (String) -> Unit, label: String = "Montant (€)", modifier: Modifier = Modifier) {
    val parsed = Money.parseEurosToCents(value)
    val error = value.isNotBlank() && parsed == null
    OutlinedTextField(
        value = value,
        onValueChange = { s -> onChange(s.filter { it.isDigit() || it == ',' || it == '.' || it == ' ' }) },
        label = { Text(label) },
        singleLine = true,
        isError = error,
        supportingText = { if (error) Text("Montant invalide (ex. 12,50)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun DateField(date: LocalDate?, onChange: (LocalDate) -> Unit, label: String = "Date") {
    var open by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = date?.fr().orEmpty(),
        onValueChange = {},
        readOnly = true,
        label = { Text(label) },
        trailingIcon = {
            IconButton(onClick = { open = true }) { Icon(Icons.Filled.DateRange, contentDescription = "Choisir la date") }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    if (open) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = (date ?: LocalDate.now()).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    open = false
                }) { Text("Valider") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Annuler") } },
        ) { DatePicker(state = state) }
    }
}

@Composable
fun <T> Dropdown(
    label: String,
    options: List<T>,
    selected: T?,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = selected?.let(optionLabel) ?: "",
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(optionLabel(o)) }, onClick = { onSelect(o); expanded = false })
            }
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String = "Confirmer",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Carte de base : coins de 20 dp, fond de surface, sans ombre. */
@Composable
fun MpCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    padding: androidx.compose.ui.unit.Dp = 16.dp,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = container)
    val inner: @Composable () -> Unit = { Column(Modifier.fillMaxWidth().padding(padding), verticalArrangement = Arrangement.spacedBy(6.dp), content = content) }
    if (onClick != null) Card(onClick = onClick, modifier = modifier, colors = colors) { inner() }
    else Card(modifier = modifier, colors = colors) { inner() }
}

@Composable
fun StatCard(title: String, value: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, subtitle: String? = null) {
    MpCard(modifier, padding = 14.dp) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun SectionTitle(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 18.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) TextButton(onClick = onAction) { Text(action) }
    }
}

/** Période affichée pour ce mois : mois civil ou cycle de paie, selon le réglage. */
@Composable
fun rememberPeriod(vm: app.moneypilot.ui.MainViewModel, month: YearMonth): app.moneypilot.domain.DateRange {
    val cfg by vm.cycle.collectAsStateWithLifecycle()
    return remember(cfg, month) { app.moneypilot.domain.PayCycle.range(month, cfg, java.time.LocalDate.now()) }
}

/**
 * Fond explicite des listes défilantes : la capture d'écran longue d'Android ne dessine que le contenu
 * de la liste, sans le fond de la fenêtre (texte clair sur fond blanc sinon).
 */
fun Modifier.screenBg(): Modifier = composed { background(MaterialTheme.colorScheme.background) }

/**
 * Liste d'écran : chaque élément porte le fond de l'écran. La capture d'écran longue d'Android assemble les éléments
 * de la liste sans le fond de la liste elle-même ; sans cela, en thème sombre, le texte clair sortait sur du blanc.
 */
@Composable
fun MpLazyColumn(
    modifier: Modifier = Modifier,
    state: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    contentPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(0.dp),
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val bg = MaterialTheme.colorScheme.background
    androidx.compose.foundation.lazy.LazyColumn(modifier.background(bg), state = state, contentPadding = contentPadding) { BgScope(this, bg).content() }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private class BgScope(private val inner: androidx.compose.foundation.lazy.LazyListScope, private val bg: Color) :
    androidx.compose.foundation.lazy.LazyListScope by inner {
    override fun item(key: Any?, contentType: Any?, content: @Composable androidx.compose.foundation.lazy.LazyItemScope.() -> Unit) =
        bg.let { c -> inner.item(key, contentType) { val scope = this; androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().background(c)) { scope.content() } } }

    override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?,
                       itemContent: @Composable androidx.compose.foundation.lazy.LazyItemScope.(index: Int) -> Unit) =
        bg.let { c -> inner.items(count, key, contentType) { i -> val scope = this; androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().background(c)) { scope.itemContent(i) } } }

    override fun stickyHeader(key: Any?, contentType: Any?, content: @Composable androidx.compose.foundation.lazy.LazyItemScope.() -> Unit) =
        bg.let { c -> inner.stickyHeader(key, contentType) { val scope = this; androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().background(c)) { scope.content() } } }
}

/** Un prélèvement ou un virement attendu : nom court, date et compte, montant ; ses actions sont dans un menu. */
@Composable
fun LignePrevue(nom: String, detail: String, montant: String, couleur: Color, manque: String? = null, actions: List<Pair<String, () -> Unit>> = emptyList()) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(nom, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            manque?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
        Text(montant, style = MaterialTheme.typography.titleSmall, color = couleur)
        // Place réservée même sans action : les montants restent alignés.
        Box(Modifier.size(48.dp)) {
            if (actions.isNotEmpty()) {
                var ouvert by remember { mutableStateOf(false) }
                IconButton(onClick = { ouvert = true }) { Icon(Icons.Filled.MoreVert, "Actions pour $nom", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                DropdownMenu(ouvert, { ouvert = false }) {
                    actions.forEach { (titre, action) -> DropdownMenuItem({ Text(titre) }, onClick = { ouvert = false; action() }) }
                }
            }
        }
    }
}

/** Action principale de l'accueil, en bas d'écran, à portée de pouce. */
@androidx.compose.runtime.Composable
fun BoutonDepense(onClick: () -> Unit) {
    androidx.compose.material3.Button(onClick = onClick, shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 56.dp)) {
        androidx.compose.material3.Text("Ajouter une dépense", style = MaterialTheme.typography.titleMedium)
    }
}
