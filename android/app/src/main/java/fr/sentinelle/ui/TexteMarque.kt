package fr.sentinelle.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

private val TEXTE = TextStyle(fontSize = 18.sp, lineHeight = 29.sp)

/** Texte d'une fiche : « **…** » devient du gras. */
fun lireMarques(texte: String, couleur: Color = Color.Unspecified): AnnotatedString = buildAnnotatedString {
    texte.split("**").forEachIndexed { i, morceau ->
        if (i % 2 == 0) append(morceau) else withStyle(SpanStyle(color = couleur, fontWeight = FontWeight.Bold)) { append(morceau) }
    }
}

@Composable
fun TexteFiche(texte: String, modifier: Modifier = Modifier) = MaterialTheme.colorScheme.primary.let { vif ->
    Text(remember(texte, vif) { lireMarques(texte, vif) }, modifier, style = TEXTE)
}
