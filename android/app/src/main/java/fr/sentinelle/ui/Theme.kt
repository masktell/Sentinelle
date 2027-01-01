package fr.sentinelle.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp

/** Noir et gris neutres : la couleur vient des photos. */
internal val SOMBRE = darkColorScheme(
    primary = Color(0xFFF2F2F4), onPrimary = Color(0xFF0E0E10),
    secondary = Color(0xFFF2F2F4), onSecondary = Color(0xFF0E0E10), secondaryContainer = Color(0xFF303036), onSecondaryContainer = Color(0xFFF2F2F4),
    background = Color(0xFF0E0E10), onBackground = Color(0xFFE4E4E8),
    surface = Color(0xFF0E0E10), onSurface = Color(0xFFE4E4E8),
    surfaceContainer = Color(0xFF1B1B1F), surfaceContainerHigh = Color(0xFF26262B), surfaceContainerHighest = Color(0xFF303036),
    surfaceVariant = Color(0xFF26262B), onSurfaceVariant = Color(0xFFA2A2AB),
    outline = Color(0xFF6B6B75), outlineVariant = Color(0xFF2A2A30),
)

internal val CLAIR = lightColorScheme(
    primary = Color(0xFF0E0E10), onPrimary = Color(0xFFF7F7F9),
    secondary = Color(0xFF0E0E10), onSecondary = Color(0xFFF7F7F9), secondaryContainer = Color(0xFFDCDCE2), onSecondaryContainer = Color(0xFF0E0E10),
    background = Color(0xFFFAFAFB), onBackground = Color(0xFF222226),
    surface = Color(0xFFFAFAFB), onSurface = Color(0xFF222226),
    surfaceContainer = Color(0xFFEFEFF2), surfaceContainerHigh = Color(0xFFE6E6EA), surfaceContainerHighest = Color(0xFFDCDCE2),
    surfaceVariant = Color(0xFFE6E6EA), onSurfaceVariant = Color(0xFF5A5A64),
    outline = Color(0xFF7A7A85), outlineVariant = Color(0xFFDCDCE2),
)

enum class Apparence(val nom: String) { SOMBRE("Sombre"), CLAIR("Clair"), TELEPHONE("Téléphone") }

/** S'ajoute à la taille choisie dans les réglages d'Android. */
enum class TailleTexte(val nom: String, val echelle: Float) { NORMAL("Normal", 1f), GRAND("Grand", 1.15f), TRES_GRAND("Très grand", 1.3f) }

@Composable
fun Apparence.estSombre(): Boolean = when (this) {
    Apparence.SOMBRE -> true
    Apparence.CLAIR -> false
    Apparence.TELEPHONE -> isSystemInDarkTheme()
}

/**
 * Opacité de la pop-up posée sur le globe : la plus faible qui garde le texte à 4,5 pour 1 sur les images de la Terre.
 * La planète a toujours une face claire et une face sombre : en mode sombre, le pire est la neige au soleil ; en mode clair, l'océan la nuit.
 */
internal fun voile(sombre: Boolean) = if (sombre) 0.6f else 0.5f

internal val LocalSombre = staticCompositionLocalOf { true }

/** Avertissements et étoile des favoris. */
internal val AMBRE_SOMBRE = Color(0xFFFFC46B)
internal val AMBRE_CLAIR = Color(0xFF855000)

@Composable
@ReadOnlyComposable
internal fun ambre(): Color = if (LocalSombre.current) AMBRE_SOMBRE else AMBRE_CLAIR

/** Chaque genre a une couleur lisible sur fond noir et une autre sur fond blanc. */
enum class Genre(val cle: String, val nom: String, val surSombre: Color, val surClair: Color) {
    POLITIQUE("politique", "Politique", Color(0xFF9887EF), Color(0xFF5B45C9)),
    INTERNATIONAL("international", "International", Color(0xFF5B9DF5), Color(0xFF1F5FBF)),
    ECONOMIE("economie", "Économie", Color(0xFFE7A124), Color(0xFF835400)),
    SOCIETE("societe", "Société", Color(0xFFE57FB0), Color(0xFFA83272)),
    FAITS_DIVERS("faits_divers", "Faits divers", Color(0xFFEB6263), Color(0xFFB92F31)),
    SPORT("sport", "Sport", Color(0xFF3FC463), Color(0xFF1A7034)),
    CULTURE("culture", "Culture", Color(0xFFD67BE8), Color(0xFF9432A8)),
    SCIENCES("sciences", "Sciences", Color(0xFF33C2B0), Color(0xFF0C6F63)),
    SANTE("sante", "Santé", Color(0xFFFF8F6B), Color(0xFFA83F19)),
    TECH("tech", "Tech", Color(0xFF43D9E8), Color(0xFF0B6C7D)),
    METEO("meteo", "Météo", Color(0xFFA9C7E8), Color(0xFF3F6488)),
    ACTUALITE("", "Actualité", Color(0xFF93A7C2), Color(0xFF4E6079));

    val couleur: Color
        @Composable @ReadOnlyComposable get() = if (LocalSombre.current) surSombre else surClair
}

fun genre(categorie: String): Genre = Genre.entries.firstOrNull { it.cle == categorie } ?: Genre.ACTUALITE

@Composable
fun ThemeSentinelle(sombre: Boolean = true, taille: TailleTexte = TailleTexte.NORMAL, contenu: @Composable () -> Unit) {
    val couleurs = if (sombre) SOMBRE else CLAIR
    val ecran = LocalDensity.current
    MaterialTheme(colorScheme = couleurs) {
        CompositionLocalProvider(LocalSombre provides sombre, LocalDensity provides Density(ecran.density, ecran.fontScale * taille.echelle)) {
            Surface(Modifier.fillMaxSize(), color = couleurs.background, contentColor = couleurs.onBackground) {
                CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(letterSpacing = 0.sp), content = contenu)
            }
        }
    }
}
