package fr.sentinelle.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

/** Noir et gris neutres : la couleur vient des photos. Toujours sombre. */
private val COULEURS = darkColorScheme(
    primary = Color(0xFFF2F2F4), onPrimary = Color(0xFF0E0E10),
    background = Color(0xFF0E0E10), onBackground = Color(0xFFE4E4E8),
    surface = Color(0xFF0E0E10), onSurface = Color(0xFFE4E4E8),
    surfaceContainer = Color(0xFF1B1B1F), surfaceContainerHigh = Color(0xFF26262B), surfaceContainerHighest = Color(0xFF303036),
    surfaceVariant = Color(0xFF26262B), onSurfaceVariant = Color(0xFFA2A2AB),
    outline = Color(0xFF6B6B75), outlineVariant = Color(0xFF2A2A30),
)

val AMBRE = Color(0xFFFFC46B)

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
fun ThemeSentinelle(contenu: @Composable () -> Unit) = MaterialTheme(colorScheme = COULEURS) {
    Surface(Modifier.fillMaxSize(), color = COULEURS.background, contentColor = COULEURS.onBackground) {
        CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(letterSpacing = 0.sp), content = contenu)
    }
}
