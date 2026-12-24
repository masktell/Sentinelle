package fr.actualites.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** Salle de supervision : nuit bleutée, traits fins, un seul accent cyan. Toujours sombre. */
private val COULEURS = darkColorScheme(
    primary = Color(0xFF43D9E8), onPrimary = Color(0xFF00242B),
    primaryContainer = Color(0xFF0E3A46), onPrimaryContainer = Color(0xFFB8F3FA),
    secondaryContainer = Color(0xFF16263F), onSecondaryContainer = Color(0xFFDCE8F7),
    background = Color(0xFF070C16), onBackground = Color(0xFFDCE8F7),
    surface = Color(0xFF070C16), onSurface = Color(0xFFDCE8F7),
    surfaceContainer = Color(0xFF0E1728), surfaceContainerHigh = Color(0xFF14203A), surfaceContainerHighest = Color(0xFF1A2945),
    surfaceVariant = Color(0xFF1A2945), onSurfaceVariant = Color(0xFF93A7C2),
    outline = Color(0xFF50678A), outlineVariant = Color(0xFF20314F),
)

val AMBRE = Color(0xFFFFC46B)
/** Fond des passages importants d'une fiche, sous un texte blanc. */
val SURLIGNEUR = Color(0xFF34508A)
/** Chiffres de tableau de bord. */
val CHIFFRES = FontFamily.Monospace

data class Genre(val nom: String, val couleur: Color)

fun genre(categorie: String): Genre = when (categorie) {
    "politique" -> Genre("Politique", Color(0xFF9887EF))
    "international" -> Genre("International", Color(0xFF5B9DF5))
    "economie" -> Genre("Économie", Color(0xFFE7A124))
    "societe" -> Genre("Société", Color(0xFFE57FB0))
    "faits_divers" -> Genre("Faits divers", Color(0xFFEB6263))
    "sport" -> Genre("Sport", Color(0xFF3FC463))
    "culture" -> Genre("Culture", Color(0xFFD67BE8))
    "sciences" -> Genre("Sciences", Color(0xFF33C2B0))
    "sante" -> Genre("Santé", Color(0xFFFF8F6B))
    "tech" -> Genre("Tech", Color(0xFF43D9E8))
    "meteo" -> Genre("Météo", Color(0xFFA9C7E8))
    else -> Genre("Actualité", Color(0xFF93A7C2))
}

@Composable
fun ThemeActualites(contenu: @Composable () -> Unit) = MaterialTheme(colorScheme = COULEURS) {
    Surface(Modifier.fillMaxSize().drawBehind {
        drawRect(COULEURS.background)
        val pas = 28.dp.toPx()
        val trait = COULEURS.primary.copy(alpha = 0.035f)
        for (i in 0..(size.width / pas).toInt()) drawLine(trait, Offset(i * pas, 0f), Offset(i * pas, size.height))
        for (i in 0..(size.height / pas).toInt()) drawLine(trait, Offset(0f, i * pas), Offset(size.width, i * pas))
    }, color = Color.Transparent, contentColor = COULEURS.onBackground, content = contenu)
}
