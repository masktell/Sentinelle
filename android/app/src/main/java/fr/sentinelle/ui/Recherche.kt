package fr.sentinelle.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.sentinelle.donnees.Article

/** Cherche dans tous les journaux du téléphone, à mesure que l'on écrit. */
@Composable
fun EcranRecherche(
    texte: String, resultats: List<Article>?, listes: SaveableStateHolder,
    onTexte: (String) -> Unit, onChercher: (String) -> Unit, onArticle: (Article) -> Unit, onRetour: () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    val saisie = remember { FocusRequester() }
    val clavier = LocalFocusManager.current
    LaunchedEffect(Unit) { if (texte.isEmpty()) saisie.requestFocus() } // au retour d'un article, le clavier reste fermé
    LaunchedEffect(texte) { onChercher(texte) }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BoutonSigne("←", "Retour", onRetour)
        OutlinedTextField(
            texte, onTexte, Modifier.weight(1f).focusRequester(saisie), placeholder = { Text("Rechercher un article") }, singleLine = true, shape = CircleShape,
            trailingIcon = if (texte.isEmpty()) null else ({ BoutonSigne("×", "Effacer") { onTexte("") } }),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { clavier.clearFocus() }),
        )
    }
    val message = when {
        texte.isBlank() -> "Tous les journaux reçus : titres, textes, mots tapés et pays."
        resultats == null -> "Recherche…"
        resultats.isEmpty() -> "Aucun article trouvé."
        resultats.size == 1 -> "1 article"
        else -> "${resultats.size} articles"
    }
    Text(message, Modifier.padding(horizontal = 20.dp, vertical = 10.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (texte.isNotBlank() && !resultats.isNullOrEmpty()) listes.SaveableStateProvider("recherche") {
        key(texte) { ListeArticles(resultats, onArticle) }
    }
}

/** Des articles de plusieurs jours, chacun avec sa date. */
@Composable
internal fun ListeArticles(articles: List<Article>, onArticle: (Article) -> Unit) =
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), contentPadding = PaddingValues(bottom = 32.dp)) {
        itemsIndexed(articles) { i, article ->
            LigneDatee(article) { onArticle(article) }
            if (i < articles.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 20.dp))
        }
    }

@Composable
internal fun BoutonLoupe(onClic: () -> Unit) = IconButton(onClic, Modifier.semantics { contentDescription = "Rechercher" }) {
    val couleur = LocalContentColor.current
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(19.dp)) {
            val trait = 2.dp.toPx()
            val rayon = size.width * 0.36f
            val centre = Offset(rayon + trait / 2, rayon + trait / 2)
            drawCircle(couleur, rayon, centre, style = Stroke(trait))
            val bord = centre.x + rayon * 0.72f
            drawLine(couleur, Offset(bord, bord), Offset(size.width - trait / 2, size.height - trait / 2), trait, StrokeCap.Round)
        }
    }
}
