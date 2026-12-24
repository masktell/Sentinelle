package fr.sentinelle.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withAnnotation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val MARQUE = Regex("""\*\*|==""")
private const val CHIFFRE = "chiffre"
private const val GRAS = "gras"
/** Espace fine insécable : l'air de chaque côté d'un chiffre, dans sa pastille. */
private const val AIR = "\u202F"

/** Texte d'une fiche : « **…** » en gras surligné, « ==…== » en chiffre mis en avant et jamais coupé de son unité. */
fun lireMarques(texte: String, chiffre: Color): AnnotatedString = buildAnnotatedString {
    var gras = false
    var enChiffre = false
    var debut = 0
    fun ecrire(fin: Int) {
        val morceau = texte.substring(debut, fin)
        when {
            morceau.isEmpty() -> Unit
            enChiffre -> withAnnotation(CHIFFRE, "") {
                withStyle(SpanStyle(color = chiffre, fontWeight = FontWeight.Black)) { append("$AIR${morceau.replace(' ', '\u00A0')}$AIR") }
            }
            gras -> withAnnotation(GRAS, "") {
                withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append(morceau) }
            }
            else -> append(morceau)
        }
    }
    for (marque in MARQUE.findAll(texte)) {
        ecrire(marque.range.first)
        if (marque.value == "==") enChiffre = !enChiffre else gras = !gras
        debut = marque.range.last + 1
    }
    ecrire(texte.length)
}

/** Texte d'une fiche : passages importants surlignés en bleu, chiffres en cyan. */
@Composable
fun TexteFiche(texte: String, modifier: Modifier = Modifier) {
    val fond = MaterialTheme.colorScheme.primaryContainer
    var rendu by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        lireMarques(texte, MaterialTheme.colorScheme.primary),
        modifier.drawBehind {
            rendu?.let {
                surligner(it, GRAS, SURLIGNEUR)
                surligner(it, CHIFFRE, fond)
            }
        },
        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 27.sp),
        onTextLayout = { rendu = it },
    )
}

/** Une pastille arrondie derrière chaque passage marqué, ligne par ligne. */
private fun DrawScope.surligner(rendu: TextLayoutResult, marque: String, couleur: Color) {
    val texte = rendu.layoutInput.text
    val air = 2.dp.toPx()
    val hauteur = 23.sp.toPx()
    for (passage in texte.getStringAnnotations(marque, 0, texte.length)) {
        for (ligne in rendu.getLineForOffset(passage.start)..rendu.getLineForOffset(passage.end - 1)) {
            val debut = maxOf(passage.start, rendu.getLineStart(ligne))
            val fin = minOf(passage.end, rendu.getLineEnd(ligne, visibleEnd = true))
            if (fin <= debut) continue
            val gauche = rendu.getBoundingBox(debut).left - air
            val droite = rendu.getBoundingBox(fin - 1).right + air
            val milieu = (rendu.getLineTop(ligne) + rendu.getLineBottom(ligne)) / 2
            drawRoundRect(couleur, Offset(gauche, milieu - hauteur / 2), Size(droite - gauche, hauteur), CornerRadius(6.dp.toPx()))
        }
    }
}
