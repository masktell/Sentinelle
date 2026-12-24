package fr.sentinelle.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.sentinelle.donnees.Fiche
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Rubrique
import fr.sentinelle.donnees.dateCourte
import fr.sentinelle.donnees.volume
import java.util.Locale

private val FORME = RoundedCornerShape(8.dp)

@Composable
fun Application(modele: JournalViewModel) {
    val etat by modele.etat.collectAsStateWithLifecycle()
    var rubrique by rememberSaveable { mutableStateOf(Rubrique.FRANCE) }
    var jour by rememberSaveable { mutableStateOf<String?>(null) }
    var rang by rememberSaveable { mutableIntStateOf(-1) }
    var reglages by rememberSaveable { mutableStateOf(false) }
    val place = etat.journaux.indexOfFirst { it.jour == jour }.coerceAtLeast(0)
    val journal = etat.journaux.getOrNull(place)
    val fiche = journal?.liste(rubrique)?.getOrNull(rang)

    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            when {
                reglages -> {
                    BackHandler { reglages = false }
                    EcranReglages(modele::changerLien) { reglages = false }
                }
                fiche != null -> {
                    BackHandler { rang = -1 }
                    EcranFiche(fiche, rang + 1, rubrique) { rang = -1 }
                }
                else -> EcranListe(
                    etat, journal, rubrique,
                    onRubrique = { rubrique = it },
                    onAvant = etat.journaux.getOrNull(place + 1)?.let { { jour = it.jour } },
                    onApres = etat.journaux.getOrNull(place - 1)?.let { { jour = it.jour } },
                    onFiche = { rang = it }, onActualiser = modele::actualiser, onReglages = { reglages = true },
                )
            }
        }
    }
}

// --- Liste du jour ----------------------------------------------------------

@Composable
fun EcranListe(
    etat: Etat, journal: Journal?, rubrique: Rubrique, onRubrique: (Rubrique) -> Unit,
    onAvant: (() -> Unit)?, onApres: (() -> Unit)?, onFiche: (Int) -> Unit, onActualiser: () -> Unit, onReglages: () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Sentinelle", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (etat.chargement) CircularProgressIndicator(Modifier.padding(12.dp).heightIn(max = 24.dp).widthIn(max = 24.dp), strokeWidth = 2.dp)
        else if (!etat.exemple) BoutonSigne("↻", "Actualiser", onActualiser)
        BoutonSigne("⚙", "Réglages", onReglages)
    }
    if (journal != null) Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        BoutonSigne("‹", "Jour précédent", onAvant)
        Text(dateCourte(journal.jour), Modifier.padding(horizontal = 8.dp), fontFamily = CHIFFRES, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        BoutonSigne("›", "Jour suivant", onApres)
    }
    val message = etat.message ?: if (etat.exemple) "Journal d’exemple. Ajoutez le lien de votre dossier pCloud dans les réglages." else null
    if (message != null) Text(
        message, Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().panneau(AMBRE).padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        style = MaterialTheme.typography.bodyMedium,
    )
    Box(Modifier.weight(1f)) {
        val fiches = journal?.liste(rubrique).orEmpty()
        if (journal == null && !etat.chargement) Text(
            "Aucun journal pour l’instant.", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Une position par jour et par rubrique : on retrouve sa place en revenant d'une fiche.
        val position = rememberSaveable(journal?.jour, rubrique, saver = androidx.compose.foundation.lazy.LazyListState.Saver) {
            androidx.compose.foundation.lazy.LazyListState()
        }
        LazyColumn(Modifier.fillMaxSize(), position, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(fiches) { i, fiche -> CarteFiche(i + 1, fiche, rubrique) { onFiche(i) } }
            if (journal != null && journal.ecartes.isNotEmpty()) item { Ecartes(journal) }
        }
    }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (r in Rubrique.entries) Onglet(r.nom, r == rubrique, Modifier.weight(1f)) { onRubrique(r) }
    }
}

@Composable
private fun CarteFiche(rang: Int, fiche: Fiche, rubrique: Rubrique, onClic: () -> Unit) {
    val genre = genre(fiche.categorie)
    Row(
        Modifier.fillMaxWidth().panneau(genre.couleur).clickable(onClick = onClic).semantics(mergeDescendants = true) {}
            .padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("$rang", Modifier.widthIn(min = 26.dp), fontFamily = CHIFFRES, fontWeight = FontWeight.Black, fontSize = 22.sp, color = genre.couleur)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(fiche.titre, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(fiche.enBref, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Repere(fiche, rubrique)
        }
    }
}

/** Genre et ampleur : nombre de recherches en France, nombre de pays pour le monde. */
@Composable
private fun Repere(fiche: Fiche, rubrique: Rubrique) {
    val genre = genre(fiche.categorie)
    val ampleur = if (rubrique == Rubrique.FRANCE) "${volume(fiche.volumeFrance)} recherches" else "${fiche.pays.size} pays"
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(genre.nom, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = genre.couleur)
        Text(ampleur, style = MaterialTheme.typography.labelMedium, fontFamily = CHIFFRES, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Ecartes(journal: Journal) = Volet("Sujets écartés", journal.ecartes.size) {
    Column(Modifier.fillMaxWidth().panneau().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (e in journal.ecartes) Column {
            Text(e.nom, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Text(e.raison, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// --- Fiche ------------------------------------------------------------------

@Composable
fun EcranFiche(fiche: Fiche, rang: Int, rubrique: Rubrique, onRetour: () -> Unit) = Column(Modifier.fillMaxSize()) {
    val genre = genre(fiche.categorie)
    Row(verticalAlignment = Alignment.CenterVertically) {
        BoutonSigne("←", "Retour", onRetour)
        Text("n° $rang · ${rubrique.nom}", fontFamily = CHIFFRES, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Repere(fiche, rubrique)
        Text(fiche.titre, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Encadre("En bref", fiche.enBref, genre.couleur)
        Encadre("Pourquoi on en parle", fiche.pourquoi, MaterialTheme.colorScheme.primary)
        for (paragraphe in fiche.article) TexteFiche(paragraphe)
        Sources(fiche)
        Volet("Recherches et pays", null) {
            Column(Modifier.fillMaxWidth().panneau().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(fiche.recherches.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                Text(
                    fiche.pays.joinToString(", ") { Locale.Builder().setRegion(it).build().getDisplayCountry(Locale.FRENCH) },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("${volume(fiche.volumeMonde)} recherches au total", style = MaterialTheme.typography.bodySmall, fontFamily = CHIFFRES)
            }
        }
        Text(
            "Texte écrit par une intelligence artificielle à partir des articles cités. Une erreur reste possible.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Encadre(titre: String, texte: String, couleur: Color) = Column(
    Modifier.fillMaxWidth().panneau(couleur).padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 14.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Text(titre, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = couleur)
    Text(texte, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Sources(fiche: Fiche) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val liens = LocalUriHandler.current
    Text(
        if (fiche.sources.size == 1) "Une seule source" else "Sources", style = MaterialTheme.typography.titleSmall,
        color = if (fiche.sources.size == 1) AMBRE else MaterialTheme.colorScheme.primary,
    )
    for (source in fiche.sources) Column(
        Modifier.fillMaxWidth().panneau().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Ouvrir l’article") {
            if (source.url.startsWith("https://") || source.url.startsWith("http://")) runCatching { liens.openUri(source.url) }
        }.padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(source.site, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(source.titre, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

// --- Réglages ---------------------------------------------------------------

@Composable
fun EcranReglages(onLien: (String) -> String?, onRetour: () -> Unit) {
    var texte by rememberSaveable { mutableStateOf("") }
    var erreur by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BoutonSigne("←", "Retour", onRetour)
            Text("Réglages", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Collez le lien de lecture du dossier pCloud où le robot dépose les journaux. Il reste sur ce téléphone.")
            OutlinedTextField(
                texte, { texte = it; erreur = null }, Modifier.fillMaxWidth(), label = { Text("Lien de lecture pCloud") }, singleLine = true,
                isError = erreur != null, supportingText = erreur?.let { { Text(it) } },
            )
            Button({ erreur = onLien(texte); if (erreur == null) onRetour() }, enabled = texte.isNotBlank()) { Text("Enregistrer") }
        }
    }
}

// --- Éléments communs -------------------------------------------------------

/** Panneau à trait fin. Une teinte le colore légèrement et marque son bord gauche. */
@Composable
private fun Modifier.panneau(teinte: Color? = null): Modifier {
    val fond = MaterialTheme.colorScheme.surfaceContainer
    val trait = MaterialTheme.colorScheme.outlineVariant
    return clip(FORME)
        .background(teinte?.copy(alpha = 0.10f)?.compositeOver(fond) ?: fond)
        .border(1.dp, teinte?.copy(alpha = 0.35f) ?: trait, FORME)
        .drawBehind { if (teinte != null) drawRect(teinte, size = Size(4.dp.toPx(), size.height)) }
}

@Composable
private fun BoutonSigne(signe: String, description: String, onClic: (() -> Unit)?) = TextButton(
    { onClic?.invoke() }, Modifier.semantics { contentDescription = description }, enabled = onClic != null,
) { Text(signe, Modifier.clearAndSetSemantics {}, fontSize = 22.sp) }

@Composable
private fun Onglet(nom: String, choisi: Boolean, modifier: Modifier, onClic: () -> Unit) = Box(
    modifier.heightIn(min = 48.dp).clip(CircleShape)
        .background(if (choisi) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
        .border(1.dp, if (choisi) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape)
        .selectable(choisi, role = Role.Tab, onClick = onClic),
    contentAlignment = Alignment.Center,
) { Text(nom, style = MaterialTheme.typography.labelLarge, color = if (choisi) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant) }

/** Menu déroulant, fermé au départ. */
@Composable
private fun Volet(titre: String, nombre: Int?, contenu: @Composable () -> Unit) {
    var ouvert by rememberSaveable(titre) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().panneau().heightIn(min = 48.dp).clickable(role = Role.Button) { ouvert = !ouvert }
                .semantics(mergeDescendants = true) { stateDescription = if (ouvert) "Ouvert" else "Fermé" }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(titre, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (nombre != null) Text("$nombre", fontFamily = CHIFFRES, style = MaterialTheme.typography.titleSmall)
            Text(if (ouvert) "  ⌃" else "  ⌄", Modifier.clearAndSetSemantics {}, color = MaterialTheme.colorScheme.primary)
        }
        if (ouvert) contenu()
    }
}
