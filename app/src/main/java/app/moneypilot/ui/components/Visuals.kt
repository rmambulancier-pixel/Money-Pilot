package app.moneypilot.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.moneypilot.domain.StatsEngine

/** Icônes Material absentes du jeu « core », redessinées à partir de leurs tracés SVG. */
object MpIcons {
    private fun icon(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach { addPath(PathParser().parsePathString(it).toNodes(), fill = SolidColor(Color.Black)) }
        }.build()

    val Mic = icon("Mic",
        "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3z",
        "M17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z")
    val BarChart = icon("BarChart", "M5,9.2h3L8,19L5,19zM10.6,5h2.8v14h-2.8zM16.2,13L19,13v6h-2.8z")
    val Flag = icon("Flag", "M14.4,6L14,4H5v17h2v-7h5.6l0.4,2h7V6z")
    val Upload = icon("Upload", "M9,16h6v-6h4l-7,-7 -7,7h4zM5,18h14v2L5,20z")
    val Bank = icon("Bank", "M4,10h3v7H4zM10.5,10h3v7h-3zM2,19h20v3H2zM17,10h3v7h-3zM12,1L2,6v2h20V6z")
    val Calendar = icon("Event", "M17,12h-5v5h5v-5zM16,1v2L8,3L8,1L6,1v2L5,3c-1.11,0 -1.99,0.9 -1.99,2L3,19c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2L21,5c0,-1.1 -0.9,-2 -2,-2h-1L18,1h-2zM19,19L5,19L5,8h14v11z")
    val Sparkle = icon("Sparkle", "M12,2l2.4,7.2L22,12l-7.6,2.8L12,22l-2.4,-7.2L2,12l7.6,-2.8z")
}

/** Histogramme simple : barre courante mise en évidence, montant max en légende. */
@Composable
fun SpendingBarChart(bars: List<StatsEngine.Bar>, modifier: Modifier = Modifier) {
    val max = (bars.maxOfOrNull { it.cents } ?: 0L).coerceAtLeast(1L)
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier) {
        // Montant de chaque barre, en euros arrondis (masqué sur 12 mois : trop serré).
        if (bars.size <= 7) Row(Modifier.fillMaxWidth()) {
            bars.forEach { b ->
                Text(if (b.cents > 0) "${(b.cents + 50) / 100} €" else "", Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val n = bars.size.coerceAtLeast(1)
            val slot = size.width / n
            val w = slot * 0.62f
            bars.forEachIndexed { i, b ->
                val h = (b.cents.toFloat() / max) * (size.height - 4f)
                val x = i * slot + (slot - w) / 2
                drawRoundRect(
                    color = if (b.current) primary else if (b.cents > 0) primary.copy(alpha = 0.35f) else muted,
                    topLeft = Offset(x, size.height - h.coerceAtLeast(3f)),
                    size = Size(w, h.coerceAtLeast(3f)),
                    cornerRadius = CornerRadius(6f, 6f),
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            bars.forEach { b ->
                Text(
                    b.label, Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (b.current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Barre de répartition horizontale (catégories, besoins/envies). */
@Composable
fun SplitBar(parts: List<Pair<Long, Color>>, modifier: Modifier = Modifier) {
    val total = parts.sumOf { it.first }
    Row(modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (total <= 0) {
            Box(Modifier.weight(1f).height(10.dp).background(MaterialTheme.colorScheme.surfaceVariant))
        } else parts.filter { it.first > 0 }.forEach { (v, c) ->
            Box(Modifier.weight(v.toFloat()).height(10.dp).background(c))
        }
    }
}

/** Palette pour les catégories : teintes distinctes, lisibles en clair et sombre. */
val CategoryPalette = listOf(
    Color(0xFF1E88E5), Color(0xFFF4511E), Color(0xFF8E24AA), Color(0xFF43A047),
    Color(0xFFE53935), Color(0xFF00897B), Color(0xFFFDD835), Color(0xFF6D4C41),
)

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = color, style = MaterialTheme.typography.labelSmall) }
}
