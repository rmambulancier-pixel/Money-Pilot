package app.moneypilot.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FamilyRestroom
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalAtm
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.Text as TextNorm
import app.moneypilot.domain.WalletType

/** Icône et couleur de chaque catégorie, trouvées d'après son nom (les catégories créées à la main en profitent aussi). */
object CategoryStyle {
    private class Style(val keys: List<String>, val icon: ImageVector, val color: Color)

    private val STYLES = listOf(
        Style(listOf("ALIMENTATION", "COURSES", "SUPERMARCHE"), Icons.Rounded.ShoppingCart, Color(0xFF2EB872)),
        Style(listOf("RESTAURANT", "SORTIES", "BAR", "CAFE"), Icons.Rounded.Restaurant, Color(0xFFFF8A3D)),
        Style(listOf("LOGEMENT", "LOYER", "HABITATION"), Icons.Rounded.Home, Color(0xFF4F8DFF)),
        Style(listOf("ENERGIE", "ELECTRICITE", "GAZ", "EAU"), Icons.Rounded.Bolt, Color(0xFFF2B51F)),
        Style(listOf("TRANSPORT", "CARBURANT", "VOITURE", "AUTO", "PEAGE"), Icons.Rounded.DirectionsCar, Color(0xFF26A9E0)),
        Style(listOf("TELECOM", "INTERNET", "TELEPHONE"), Icons.Rounded.Wifi, Color(0xFF8E7CFF)),
        Style(listOf("ABONNEMENT"), Icons.Rounded.Subscriptions, Color(0xFF8E7CFF)),
        Style(listOf("ASSURANCE", "MUTUELLE"), Icons.Rounded.Shield, Color(0xFF5C6BC0)),
        Style(listOf("SANTE", "PHARMACIE", "MEDECIN"), Icons.Rounded.LocalHospital, Color(0xFFEF5350)),
        Style(listOf("LOISIR", "JEUX", "SPORT", "CULTURE"), Icons.Rounded.SportsEsports, Color(0xFFEC407A)),
        Style(listOf("HABILLEMENT", "VETEMENT", "MODE"), Icons.Rounded.Checkroom, Color(0xFFAB47BC)),
        Style(listOf("CADEAU"), Icons.Rounded.CardGiftcard, Color(0xFFF06292)),
        Style(listOf("FRAIS BANCAIRES", "BANQUE"), Icons.Rounded.AccountBalance, Color(0xFF8D6E63)),
        Style(listOf("IMPOT", "TAXE"), Icons.AutoMirrored.Rounded.ReceiptLong, Color(0xFF78909C)),
        Style(listOf("CREDIT", "EMPRUNT", "PRET"), Icons.Rounded.CreditCard, Color(0xFFFF7043)),
        Style(listOf("EPARGNE", "INVESTISSEMENT", "PLACEMENT"), Icons.Rounded.Savings, Color(0xFF26A69A)),
        Style(listOf("SALAIRE", "PAIE", "REVENU"), Icons.Rounded.Work, Color(0xFF2EB872)),
        Style(listOf("REMBOURSEMENT"), Icons.Rounded.CurrencyExchange, Color(0xFF26A69A)),
        Style(listOf("VENTE"), Icons.Rounded.Storefront, Color(0xFF00897B)),
        Style(listOf("ACHATS POUR LA REVENTE", "REVENTE"), Icons.Rounded.Inventory2, Color(0xFF00897B)),
        Style(listOf("VIREMENTS ENVOYES", "VIREMENT ENVOYE"), Icons.AutoMirrored.Rounded.Send, Color(0xFF7E8CA0)),
        Style(listOf("VIREMENTS RECUS", "VIREMENT RECU"), Icons.AutoMirrored.Rounded.CallReceived, Color(0xFF7E8CA0)),
        Style(listOf("ENFANT", "FAMILLE", "CRECHE"), Icons.Rounded.FamilyRestroom, Color(0xFFFFA726)),
        Style(listOf("ANIMAU", "VETERINAIRE"), Icons.Rounded.Pets, Color(0xFFA1887F)),
        Style(listOf("DON", "ASSOCIATION"), Icons.Rounded.VolunteerActivism, Color(0xFFE57373)),
        Style(listOf("MAISON", "BRICOLAGE", "JARDIN", "AMEUBLEMENT"), Icons.Rounded.Handyman, Color(0xFF7CB342)),
        Style(listOf("VOYAGE", "VACANCES", "HOTEL"), Icons.Rounded.Flight, Color(0xFF00ACC1)),
        Style(listOf("EDUCATION", "FORMATION", "ECOLE"), Icons.Rounded.School, Color(0xFF7986CB)),
        Style(listOf("BEAUTE", "BIEN ETRE", "COIFFEUR"), Icons.Rounded.Spa, Color(0xFFF48FB1)),
        Style(listOf("RETRAIT", "ESPECES"), Icons.Rounded.LocalAtm, Color(0xFF90A4AE)),
        Style(listOf("DIVERS", "AUTRE"), Icons.Rounded.Category, Color(0xFF90A4AE)),
    )

    private val PALETTE = listOf(
        Color(0xFF4F8DFF), Color(0xFF2EB872), Color(0xFFFF8A3D), Color(0xFF8E7CFF), Color(0xFFEC407A),
        Color(0xFF26A9E0), Color(0xFFF2B51F), Color(0xFF26A69A), Color(0xFFAB47BC), Color(0xFFEF5350),
    )

    private fun style(name: String?): Style? {
        if (name.isNullOrBlank()) return null
        // Début de mot seulement : « EAU » ne doit pas attraper « Cadeaux » ni « Beauté ».
        val f = " " + TextNorm.fold(name)
        return STYLES.firstOrNull { s -> s.keys.any { f.contains(" $it") } }
    }

    fun icon(name: String?): ImageVector = style(name)?.icon ?: Icons.AutoMirrored.Rounded.Label
    fun color(name: String?): Color = style(name)?.color ?: if (name.isNullOrBlank()) Color(0xFF9AA3B5) else hashColor(name)
    fun hashColor(key: String): Color = PALETTE[Math.floorMod(TextNorm.fold(key).hashCode(), PALETTE.size)]
}

/** Pastille de catégorie : icône colorée sur fond teinté. */
@Composable
fun CategoryBadge(name: String?, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val c = CategoryStyle.color(name)
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(c.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Icon(CategoryStyle.icon(name), contentDescription = name, tint = c, modifier = Modifier.size(size * 0.55f))
    }
}

/** Avatar d'un marchand : initiales sur une couleur stable tirée de son nom. */
@Composable
fun MerchantAvatar(label: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val pretty = TextNorm.prettyLabel(label)
    val words = pretty.split(' ').filter { w -> w.firstOrNull()?.isLetterOrDigit() == true }
    val initials = (if (words.size >= 2) "${words[0].first()}${words[1].first()}" else words.firstOrNull()?.take(2) ?: "?").uppercase()
    val c = CategoryStyle.hashColor(TextNorm.merchantKey(label).ifBlank { pretty })
    Box(modifier.size(size).clip(CircleShape).background(c.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Text(initials, color = c, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.36f).sp)
    }
}

fun walletIcon(w: WalletEntity): ImageVector = when {
    w.type == WalletType.EPARGNE -> Icons.Rounded.Savings
    w.type == WalletType.PLACEMENT -> Icons.AutoMirrored.Rounded.ShowChart
    w.type == WalletType.ESPECES -> Icons.Rounded.Payments
    TextNorm.fold(w.name).let { it.contains("JOINT") || it.contains(" ET ") } -> Icons.Rounded.Group
    w.type == WalletType.COURANT -> Icons.Rounded.AccountBalance
    else -> Icons.Rounded.AccountBalanceWallet
}

fun walletColor(w: WalletEntity): Color = when (w.type) {
    WalletType.EPARGNE -> Color(0xFF26A69A)
    WalletType.PLACEMENT -> Color(0xFF8E7CFF)
    WalletType.ESPECES -> Color(0xFF2EB872)
    else -> if (walletIcon(w) == Icons.Rounded.Group) Color(0xFFFF8A3D) else Color(0xFF4F8DFF)
}

@Composable
fun IconBadge(icon: ImageVector, color: Color, size: Dp = 40.dp, modifier: Modifier = Modifier, round: Boolean = false) {
    Box(modifier.size(size).clip(if (round) CircleShape else RoundedCornerShape(size * 0.3f)).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(size * 0.55f))
    }
}

/** Illustration dessinée pour l'app (res/drawable/ill_*). */
@Composable
fun Illustration(res: Int, size: Dp, modifier: Modifier = Modifier, alpha: Float = 1f) {
    Image(painterResource(res), contentDescription = null, modifier = modifier.size(size), alpha = alpha)
}

/** Anneau de répartition : chaque part avec sa couleur, petits espaces entre les parts. */
@Composable
fun Donut(parts: List<Pair<Long, Color>>, modifier: Modifier = Modifier, thickness: Dp = 14.dp, track: Color = MaterialTheme.colorScheme.surfaceVariant) {
    Canvas(modifier) {
        val stroke = thickness.toPx()
        val d = size.minDimension - stroke
        val topLeft = Offset((size.width - d) / 2, (size.height - d) / 2)
        val arc = Size(d, d)
        drawArc(track, 0f, 360f, false, topLeft, arc, style = Stroke(stroke))
        val total = parts.sumOf { it.first }.toFloat()
        if (total <= 0f) return@Canvas
        val gap = if (parts.count { it.first > 0 } > 1) 3f else 0f
        var start = -90f
        parts.filter { it.first > 0 }.forEach { (v, c) ->
            val sweep = 360f * v / total
            if (sweep - gap > 0.5f) drawArc(c, start + gap / 2, sweep - gap, false, topLeft, arc, style = Stroke(stroke, cap = StrokeCap.Butt))
            start += sweep
        }
    }
}

/** Petite courbe (tendance), sans axes. */
@Composable
fun Sparkline(values: List<Long>, color: Color, modifier: Modifier = Modifier, zeroLine: Color? = null) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val min = minOf(values.min(), if (zeroLine != null) 0L else values.min()).toFloat()
        val max = maxOf(values.max(), if (zeroLine != null) 0L else values.max()).toFloat()
        val span = (max - min).takeIf { it > 0f } ?: 1f
        fun y(v: Float) = size.height - (v - min) / span * size.height
        if (zeroLine != null && min < 0f) drawLine(zeroLine, Offset(0f, y(0f)), Offset(size.width, y(0f)), strokeWidth = 1.5f)
        val p = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            if (i == 0) p.moveTo(x, y(v.toFloat())) else p.lineTo(x, y(v.toFloat()))
        }
        drawPath(p, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
    }
}
