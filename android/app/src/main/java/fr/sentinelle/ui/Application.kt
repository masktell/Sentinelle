package fr.sentinelle.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import fr.sentinelle.donnees.Article
import fr.sentinelle.donnees.Fiche
import fr.sentinelle.donnees.Journal
import fr.sentinelle.donnees.Rubrique
import fr.sentinelle.donnees.Video
import fr.sentinelle.donnees.dateAnnee
import fr.sentinelle.donnees.dateLongue
import fr.sentinelle.donnees.nomPays
import java.time.LocalDate
import kotlin.math.abs

private val FORME = RoundedCornerShape(16.dp)
private val FORME_VIGNETTE = RoundedCornerShape(12.dp)
private val MARGE = 20.dp
/** Une grande photo ouvre la liste, puis revient tous les quatre sujets. */
private const val RYTHME = 4
private val HAUSSE = Color(0xFF1B8743)
private val BAISSE = Color(0xFFC93434)
private val STABLE = Color(0xFF55555E)
private val NOUVEAU = Color(0xFF2563EB)
/** Les visages sont plutôt en haut d'une photo : on coupe surtout le bas. */
private val CADRAGE = BiasAlignment(0f, -0.4f)

@Composable
fun Application(modele: JournalViewModel, nouvelleVersion: String? = null) {
    val etat by modele.etat.collectAsStateWithLifecycle()
    var rubrique by rememberSaveable { mutableStateOf(Rubrique.FRANCE) }
    var rang by rememberSaveable { mutableIntStateOf(-1) }
    var reglages by rememberSaveable { mutableStateOf(false) }
    var calendrier by rememberSaveable { mutableStateOf(false) }
    var favoris by rememberSaveable { mutableStateOf(false) }
    var recherche by rememberSaveable { mutableStateOf(false) }
    var demande by rememberSaveable { mutableStateOf("") }
    /** L'article ouvert depuis les favoris ou la recherche. */
    var ouvert by remember { mutableStateOf<Article?>(null) }
    // Garde la place dans chaque liste pendant la lecture d'une fiche.
    val listes = rememberSaveableStateHolder()
    val journal = etat.journal
    val place = etat.jours.indexOf(journal?.jour)
    val article = ouvert ?: journal?.liste(rubrique)?.getOrNull(rang)?.let { Article(journal.jour, rubrique, it) }

    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            when {
                reglages -> {
                    BackHandler { reglages = false }
                    EcranReglages(modele::changerLien) { reglages = false }
                }
                article != null -> {
                    val fermer = { if (ouvert != null) ouvert = null else { rang = -1; modele.finirFiche() } }
                    BackHandler(onBack = fermer)
                    EcranFiche(
                        article.fiche, article.rubrique, LocalDate.parse(article.jour),
                        favori = etat.favoris.any(article::estLeMeme), onFavori = { modele.basculerFavori(article) }, onRetour = fermer,
                    )
                }
                recherche -> {
                    val fermer = { recherche = false; demande = ""; modele.finirRecherche() }
                    BackHandler(onBack = fermer)
                    EcranRecherche(demande, etat.resultats, listes, onTexte = { demande = it }, onChercher = modele::chercher, onArticle = { ouvert = it }, onRetour = fermer)
                }
                else -> EcranListe(
                    etat, journal, rubrique, favoris, nouvelleVersion, listes,
                    onRubrique = { rubrique = it; favoris = false }, onFavoris = { favoris = true }, onRecherche = { recherche = true }, onArticle = { ouvert = it },
                    onAvant = etat.jours.getOrNull(place + 1)?.let { { modele.choisir(it) } },
                    onApres = etat.jours.getOrNull(place - 1)?.let { { modele.choisir(it) } },
                    onCalendrier = { calendrier = true },
                    onFiche = { modele.commencerFiche(); rang = it }, onActualiser = modele::actualiser, onReglages = { reglages = true },
                )
            }
        }
    }
    if (calendrier && journal != null) Calendrier(etat.jours, journal.jour, onJour = { calendrier = false; modele.choisir(it) }) { calendrier = false }
}

// --- Liste du jour ----------------------------------------------------------

@Composable
fun EcranListe(
    etat: Etat, journal: Journal?, rubrique: Rubrique, favoris: Boolean, nouvelleVersion: String?, listes: SaveableStateHolder,
    onRubrique: (Rubrique) -> Unit, onFavoris: () -> Unit, onRecherche: () -> Unit, onArticle: (Article) -> Unit,
    onAvant: (() -> Unit)?, onApres: (() -> Unit)?, onCalendrier: () -> Unit, onFiche: (Int) -> Unit, onActualiser: () -> Unit, onReglages: () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().padding(start = MARGE, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (favoris) Text(
            "Mes favoris", Modifier.weight(1f).semantics { heading() },
            fontSize = 23.sp, lineHeight = 28.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        ) else Text(
            journal?.let { "${dateLongue(it.jour)} ▾" } ?: "Sentinelle",
            Modifier.weight(1f).then(if (journal == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Ouvrir le calendrier", onClick = onCalendrier))
                .semantics { heading(); if (journal != null) contentDescription = dateLongue(journal.jour) },
            autoSize = TextAutoSize.StepBased(15.sp, 23.sp, 0.5.sp), maxLines = 1,
            lineHeight = 28.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        )
        BoutonLoupe(onRecherche)
        if (etat.chargement) CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp), strokeWidth = 2.dp)
        else if (!etat.exemple) BoutonSigne("↻", "Actualiser", onActualiser)
        BoutonSigne("⚙", "Réglages", onReglages)
    }
    Row(Modifier.fillMaxWidth().padding(start = MARGE, end = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (r in Rubrique.entries) Onglet(r.nom, !favoris && r == rubrique) { onRubrique(r) }
            Onglet("Favoris", favoris, onFavoris)
        }
        if (!favoris && (onAvant != null || onApres != null)) {
            BoutonSigne("‹", "Jour précédent", onAvant)
            BoutonSigne("›", "Jour suivant", onApres)
        }
    }
    if (nouvelleVersion != null) BandeauVersion(nouvelleVersion)
    val message = etat.message ?: if (etat.exemple) "Journal d’exemple. Ajoutez le lien de votre dossier pCloud dans les réglages." else null
    for (texte in listOfNotNull(etat.alerte, message)) Text(
        texte, Modifier.padding(horizontal = MARGE, vertical = 6.dp).fillMaxWidth().panneau().padding(16.dp, 12.dp),
        style = MaterialTheme.typography.bodyMedium, color = AMBRE,
    )
    if (favoris) Box(Modifier.weight(1f).fillMaxWidth()) {
        if (etat.favoris.isEmpty()) Text(
            "Touchez l’étoile d’un article pour le retrouver ici.", Modifier.align(Alignment.Center).padding(MARGE), color = MaterialTheme.colorScheme.onSurfaceVariant,
        ) else listes.SaveableStateProvider("favoris") { ListeArticles(etat.favoris, onArticle) }
    } else Box(Modifier.weight(1f)) {
        val fiches = journal?.liste(rubrique).orEmpty()
        if (journal == null && !etat.chargement) Text(
            if (etat.jours.isEmpty()) "Aucun journal pour l’instant." else "Ce journal est illisible. Touchez ↻ pour le reprendre.", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (journal != null && fiches.isEmpty()) Text(
            "Aucun sujet ce jour-là.", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Une position par jour et par rubrique : on retrouve sa place en revenant d'une fiche.
        if (fiches.isNotEmpty()) listes.SaveableStateProvider("${journal?.jour} $rubrique") {
            LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp)) {
                itemsIndexed(fiches) { i, fiche ->
                    val grande = i % RYTHME == 0
                    val marque = journal?.let { marque(it, rubrique, i) }
                    if (grande) GrandeCarte(fiche, rubrique, marque) { onFiche(i) } else Ligne(fiche, rubrique, marque) { onFiche(i) }
                    if (!grande && (i + 1) % RYTHME != 0 && i < fiches.lastIndex) HorizontalDivider(Modifier.padding(horizontal = MARGE))
                }
            }
        }
    }
}

@Composable
private fun GrandeCarte(fiche: Fiche, rubrique: Rubrique, marque: Marque?, onClic: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(onClick = onClic).semantics(mergeDescendants = true) {}.padding(MARGE, 12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Box(Modifier.padding(bottom = 4.dp)) {
        Photo(fiche, Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(FORME), 52.dp)
        if (marque != null) Pastille(marque, Modifier.align(Alignment.TopEnd).padding(12.dp), 17)
    }
    Repere(fiche, rubrique)
    Text(fiche.titre, fontSize = 25.sp, lineHeight = 31.sp, letterSpacing = (-0.4).sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
}

/** Un article hors de son journal : sa date et sa liste remplacent la pastille. */
@Composable
internal fun LigneDatee(article: Article, onClic: () -> Unit) =
    Ligne(article.fiche, article.rubrique, null, "${dateAnnee(article.jour)} · ${article.rubrique.nom}", onClic)

@Composable
private fun Ligne(fiche: Fiche, rubrique: Rubrique, marque: Marque?, date: String? = null, onClic: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClic).semantics(mergeDescendants = true) {}.padding(MARGE, 16.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (date != null) Text(date, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Repere(fiche, rubrique)
        Text(fiche.titre, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    }
    Box {
        Photo(fiche, Modifier.size(104.dp).clip(FORME_VIGNETTE), 32.dp)
        if (marque != null) Pastille(marque, Modifier.align(Alignment.TopEnd).padding(6.dp), 13)
    }
}

private class Marque(val signe: String, val couleur: Color, val description: String)

/** « New » en bleu pour un nouveau sujet ; sinon « +2 » en vert, « −1 » en rouge, « = » en gris à la même place que la veille. */
private fun marque(journal: Journal, rubrique: Rubrique, i: Int): Marque? {
    val evolution = journal.evolution(rubrique, i) ?: return if (journal.nouveau(rubrique, i)) Marque("New", NOUVEAU, "nouveau sujet") else null
    val nombre = abs(evolution)
    val places = if (nombre > 1) "$nombre places" else "1 place"
    return when {
        evolution > 0 -> Marque("+$nombre", HAUSSE, "$places de mieux qu’hier")
        evolution < 0 -> Marque("−$nombre", BAISSE, "$places de moins qu’hier")
        else -> Marque("=", STABLE, "même place qu’hier")
    }
}

@Composable
private fun Pastille(marque: Marque, modifier: Modifier, taille: Int) = Text(
    marque.signe,
    modifier.clip(CircleShape).background(marque.couleur).padding((taille * 0.6f).dp, (taille * 0.2f).dp)
        .semantics { contentDescription = marque.description },
    fontSize = taille.sp, lineHeight = (taille * 1.3f).sp, fontWeight = FontWeight.Bold, color = Color.White,
)

/** Genre et chiffre de Google en France ; pour le monde, où l'événement se passe, puis en dessous les recherches par habitant. */
@Composable
private fun Repere(fiche: Fiche, rubrique: Rubrique) {
    val genre = genre(fiche.categorie)
    val monde = rubrique == Rubrique.MONDE
    val precision = if (monde) fiche.lieux.joinToString(", ", transform = ::nomPays) else fiche.chiffres(rubrique)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(genre.nom, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = genre.couleur)
            if (precision.isNotEmpty()) Text(precision, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val ratio = if (monde) fiche.ratio() else ""
        if (ratio.isNotEmpty()) Text(ratio, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** La photo du sujet. Sans photo ou sans réseau, un fond à la couleur du genre ; un ▶ annonce une vidéo. */
@Composable
private fun Photo(fiche: Fiche, modifier: Modifier, lecture: Dp?) = Box(
    modifier.background(genre(fiche.categorie).couleur.copy(alpha = 0.22f).compositeOver(MaterialTheme.colorScheme.surfaceContainer)),
    contentAlignment = Alignment.Center,
) {
    if (fiche.image != null) AsyncImage(fiche.image.url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = CADRAGE)
    if (fiche.video != null && lecture != null) Lecture(lecture)
}

@Composable
private fun Lecture(taille: Dp) = Canvas(Modifier.size(taille)) {
    drawCircle(Color.Black.copy(alpha = 0.62f))
    val (l, h) = size
    drawPath(Path().apply { moveTo(l * 0.40f, h * 0.30f); lineTo(l * 0.72f, h * 0.50f); lineTo(l * 0.40f, h * 0.70f); close() }, Color.White)
}

// --- Fiche ------------------------------------------------------------------

@Composable
fun EcranFiche(fiche: Fiche, rubrique: Rubrique, jour: LocalDate, favori: Boolean = false, onFavori: () -> Unit = {}, onRetour: () -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 40.dp)) {
        Box(Modifier.fillMaxWidth()) {
            if (fiche.image != null) Photo(fiche, Modifier.fillMaxWidth().aspectRatio(4f / 3f), null)
            BoutonRond("←", "Retour", Color.White, Modifier, onRetour)
            BoutonRond(
                if (favori) "★" else "☆", if (favori) "Retirer des favoris" else "Ajouter aux favoris", if (favori) AMBRE else Color.White,
                Modifier.align(Alignment.TopEnd), onFavori,
            )
        }
        Column(Modifier.padding(horizontal = MARGE), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (fiche.image != null) Text(
                "Photo : ${fiche.image.site}", Modifier.padding(top = 8.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Repere(fiche, rubrique)
                Text(
                    fiche.titre, Modifier.semantics { heading() },
                    fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.6).sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(fiche.enBref, fontSize = 20.sp, lineHeight = 29.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.fillMaxWidth().panneau().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Pourquoi on en parle", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = genre(fiche.categorie).couleur)
                Text(fiche.pourquoi, fontSize = 17.sp, lineHeight = 25.sp)
            }
            fiche.courbe(rubrique)?.let { CarteGraphique(it, jour, Modifier.fillMaxWidth().panneau()) }
            fiche.article.forEachIndexed { i, paragraphe ->
                TexteFiche(paragraphe)
                if (i == 0 && fiche.video != null) CarteVideo(fiche.video)
            }
            Sources(fiche)
            Volet("Recherches et pays") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(fiche.recherches.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Recherché dans : " + fiche.pays.joinToString(", ", transform = ::nomPays),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val total = fiche.chiffres(Rubrique.MONDE)
                    if (total.isNotEmpty()) Text("Tous pays confondus · $total", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(
                "Texte écrit par une intelligence artificielle à partir des articles cités. Une erreur reste possible.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

/** Posé sur la photo de la fiche. */
@Composable
private fun BoutonRond(signe: String, description: String, couleur: Color, modifier: Modifier, onClic: () -> Unit) = Box(
    modifier.padding(12.dp).size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
        .clickable(role = Role.Button, onClick = onClic).semantics { contentDescription = description },
    contentAlignment = Alignment.Center,
) { Text(signe, Modifier.clearAndSetSemantics {}, fontSize = 22.sp, color = couleur) }

/** La vignette de la vidéo ; un appui la remplace par le lecteur. Le titre ouvre YouTube. */
@Composable
private fun CarteVideo(video: Video) {
    val ouvrir = ouvrirLien(video.url)
    val lecteur = remember(video.url) { lecteurIntegre(video.url) }
    var lecture by rememberSaveable(video.url) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().panneau()) {
        // Une vidéo verticale reste centrée, assez étroite pour tenir en entier à l'écran.
        val cadre = Modifier.align(Alignment.CenterHorizontally).fillMaxWidth(if (video.verticale) 0.72f else 1f)
            .aspectRatio(if (video.verticale) 9f / 16f else 16f / 9f).background(Color.Black)
        if (lecture && lecteur != null) LecteurVideo(lecteur, video.verticale, cadre)
        else Box(
            cadre.clickable(role = Role.Button) { if (lecteur == null) ouvrir() else lecture = true }.semantics { contentDescription = "Lire la vidéo" },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(video.vignette, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Lecture(60.dp)
        }
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Ouvrir dans ${video.site}", onClick = ouvrir).padding(16.dp, 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(video.titre, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text((if (video.duree > 0) "${video.duree} s · " else "") + "Ouvrir dans ${video.site} ↗", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Sources(fiche: Fiche) = Column {
    Text(
        if (fiche.sources.size == 1) "Une seule source" else "Sources", Modifier.padding(top = 8.dp, bottom = 4.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold,
        color = if (fiche.sources.size == 1) AMBRE else MaterialTheme.colorScheme.primary,
    )
    fiche.sources.forEachIndexed { i, source ->
        if (i > 0) HorizontalDivider()
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Ouvrir l’article", onClick = ouvrirLien(source.url))
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(source.site, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(source.titre, fontSize = 16.sp, lineHeight = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ouvrirLien(url: String): () -> Unit {
    val liens = LocalUriHandler.current
    return { if (url.startsWith("https://") || url.startsWith("http://")) runCatching { liens.openUri(url) } }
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
            Credits()
        }
    }
}

private const val LIEN_GITHUB = "https://github.com/masktell"
private const val LIEN_CAFE = "https://buymeacoffee.com/masktell"
private val SOUTIEN = listOf(
    "Sentinelle est gratuite et sans publicité. Mais il faut bien que quelqu’un regarde ce que toute la planète tape sur Google, lise la presse dans toutes les langues et vous raconte l’essentiel !",
    "Ce quelqu’un, c’est une intelligence artificielle. Elle lit toute la nuit sans jamais se plaindre, mais elle se fait payer : environ 5 centimes par journal, de ma poche.",
    "Avec 1 € par mois, moins qu’un café au comptoir, vous lui offrez une vingtaine de journaux. Franchement, c’est une affaire. Merci ! ☕",
)

@Composable
private fun Credits() {
    val discret = MaterialTheme.colorScheme.onSurfaceVariant
    Text("Crédits", Modifier.padding(top = 24.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Text("Fait par masktell", style = MaterialTheme.typography.titleMedium)
    OutlinedButton(ouvrirLien(LIEN_GITHUB), Modifier.fillMaxWidth()) { Text("github.com/masktell") }
    for (paragraphe in SOUTIEN) Text(paragraphe, style = MaterialTheme.typography.bodyMedium, color = discret)
    Button(ouvrirLien(LIEN_CAFE), Modifier.fillMaxWidth()) { Text("M’offrir un café avec Buy Me a Coffee") }
    Text(
        "Recherches : Google Trends et Baidu. Les articles, photos et vidéos appartiennent aux médias cités dans chaque fiche.",
        style = MaterialTheme.typography.bodySmall, color = discret,
    )
}

// --- Éléments communs -------------------------------------------------------

@Composable
internal fun Modifier.panneau(): Modifier = clip(FORME).background(MaterialTheme.colorScheme.surfaceContainer)

@Composable
internal fun BoutonSigne(signe: String, description: String, onClic: (() -> Unit)?) = IconButton(
    { onClic?.invoke() }, Modifier.semantics { contentDescription = description }, enabled = onClic != null,
) { Text(signe, Modifier.clearAndSetSemantics {}, fontSize = 22.sp) }

@Composable
private fun Onglet(nom: String, choisi: Boolean, onClic: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).selectable(choisi, role = Role.Tab, onClick = onClic),
    contentAlignment = Alignment.Center,
) {
    Text(
        nom, Modifier.clip(CircleShape).background(if (choisi) MaterialTheme.colorScheme.primary else Color.Transparent).padding(14.dp, 7.dp),
        fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        color = if (choisi) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Menu déroulant, fermé au départ. */
@Composable
private fun Volet(titre: String, contenu: @Composable () -> Unit) {
    var ouvert by rememberSaveable(titre) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth().panneau().heightIn(min = 48.dp).clickable(role = Role.Button) { ouvert = !ouvert }
                .semantics(mergeDescendants = true) { stateDescription = if (ouvert) "Ouvert" else "Fermé" }
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(titre, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(if (ouvert) "⌃" else "⌄", Modifier.clearAndSetSemantics {}, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ouvert) contenu()
    }
}
