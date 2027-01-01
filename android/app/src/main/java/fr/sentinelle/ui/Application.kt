package fr.sentinelle.ui

import kotlinx.coroutines.launch
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
private val HAUSSE = Color(0xFF1B8743)
private val BAISSE = Color(0xFFC93434)
private val STABLE = Color(0xFF55555E)
private val NOUVEAU = Color(0xFF2563EB)
/** Les visages sont plutôt en haut d'une photo : on coupe surtout le bas. */
private val CADRAGE = BiasAlignment(0f, -0.4f)

@Composable
fun Application(modele: JournalViewModel, nouvelleVersion: String? = null, carteDefaut: Boolean = true) {
    val etat by modele.etat.collectAsStateWithLifecycle()
    var rubrique by rememberSaveable { mutableStateOf(Rubrique.FRANCE) }
    /** Le globe ou la liste ; `rubrique` filtre l'un comme l'autre. */
    var carte by rememberSaveable { mutableStateOf(carteDefaut) }
    var rang by rememberSaveable { mutableIntStateOf(-1) }
    var reglages by rememberSaveable { mutableStateOf(false) }
    var calendrier by rememberSaveable { mutableStateOf(false) }
    var favoris by rememberSaveable { mutableStateOf(false) }
    var recherche by rememberSaveable { mutableStateOf(false) }
    var iss by rememberSaveable { mutableStateOf(false) }
    var demande by rememberSaveable { mutableStateOf("") }
    /** L'article atteint par « Article suivant » : la liste s'ouvrira sur lui ; −1 pour la laisser où elle était. */
    var repere by rememberSaveable { mutableIntStateOf(-1) }
    /** L'article ouvert depuis les favoris ou la recherche. */
    var ouvert by remember { mutableStateOf<Article?>(null) }
    // Garde la place dans chaque liste pendant la lecture d'une fiche.
    val listes = rememberSaveableStateHolder()
    val journal = etat.journal
    val place = etat.jours.indexOf(journal?.jour)
    val article = ouvert ?: journal?.liste(rubrique)?.getOrNull(rang)?.let { Article(journal.jour, rubrique, it) }

    val voyage = remember { Voyage() }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            when {
                reglages -> {
                    BackHandler { reglages = false }
                    EcranReglages(etat.apparence, etat.taille, modele::changerApparence, modele::changerTaille, modele::changerLien) { reglages = false }
                }
                article != null -> {
                    val fermer = { if (ouvert != null) ouvert = null else { rang = -1; modele.finirFiche() } }
                    BackHandler(onBack = fermer)
                    LaunchedEffect(article.cle) { modele.marquerLu(article) }
                    // Une fiche neuve à chaque article : elle s'ouvre en haut, vidéo arrêtée.
                    key(article.cle) {
                        val fiches = if (ouvert == null) journal?.liste(rubrique).orEmpty() else emptyList()
                        // « Article suivant » suit l'ordre de l'écran d'où l'on vient.
                        val ordre = if (carte) fiches.indices.toList() else parCategorie(fiches).flatten()
                        val lecture = ordre.indexOf(rang)
                        EcranFiche(
                            article.fiche, article.rubrique, LocalDate.parse(article.jour),
                            place = if (fiches.isEmpty()) "${dateAnnee(article.jour)} · ${article.rubrique.nom}" else "${rubrique.nom} · ${lecture + 1} sur ${fiches.size}",
                            marque = journal?.takeIf { fiches.isNotEmpty() }?.let { marque(it, rubrique, rang) },
                            favori = etat.favoris.any(article::estLeMeme), onFavori = { modele.basculerFavori(article) },
                            suite = {
                                val suivant = ordre.getOrNull(lecture + 1)
                                if (suivant != null) ArticleSuivant(fiches[suivant], rubrique) { rang = suivant; repere = rang }
                                else if (fiches.isNotEmpty()) FinDeListe(rubrique) { fermer(); rubrique = rubrique.autre() }
                            },
                            onRetour = fermer,
                        )
                    }
                }
                recherche -> {
                    val fermer = { recherche = false; demande = ""; modele.finirRecherche() }
                    BackHandler(onBack = fermer)
                    EcranRecherche(demande, etat.resultats, etat.lus, listes, onTexte = { demande = it }, onChercher = modele::chercher, onArticle = { ouvert = it }, onRetour = fermer)
                }
                else -> EcranListe(
                    etat, journal, rubrique, carte, favoris, nouvelleVersion, listes, repere, onRepere = { repere = -1 },
                    onCarte = { carte = it; favoris = false }, onRubrique = { rubrique = it }, onFavoris = { favoris = true }, onRecherche = { recherche = true }, onArticle = { ouvert = it },
                    onAvant = etat.jours.getOrNull(place + 1)?.let { { modele.choisir(it) } },
                    onApres = etat.jours.getOrNull(place - 1)?.let { { modele.choisir(it) } },
                    onCalendrier = { calendrier = true },
                    onFiche = { modele.commencerFiche(); repere = -1; rang = it }, voyage = voyage, onIss = { voyage.depart = voyage.viser?.invoke(false); iss = true }, onActualiser = modele::actualiser, onReglages = { reglages = true },
                )
            }
        }
    }
    // Par-dessus la planète, que l'on quitte et que l'on retrouve.
    if (iss) EcranIss(voyage) { iss = false }
    if (calendrier && journal != null) Calendrier(etat.jours, journal.jour, onJour = { calendrier = false; modele.choisir(it) }) { calendrier = false }
}

// --- Liste du jour ----------------------------------------------------------

@Composable
internal fun EcranListe(
    etat: Etat, journal: Journal?, rubrique: Rubrique, carte: Boolean, favoris: Boolean, nouvelleVersion: String?, listes: SaveableStateHolder,
    repere: Int, onRepere: () -> Unit, onCarte: (Boolean) -> Unit, onRubrique: (Rubrique) -> Unit, onFavoris: () -> Unit, onRecherche: () -> Unit, onArticle: (Article) -> Unit,
    onAvant: (() -> Unit)?, onApres: (() -> Unit)?, onCalendrier: () -> Unit, onFiche: (Int) -> Unit, voyage: Voyage, onIss: () -> Unit, onActualiser: () -> Unit, onReglages: () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().padding(start = MARGE, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (favoris) Text(
            "Mes favoris", Modifier.weight(1f).semantics { heading() },
            fontSize = 23.sp, lineHeight = 28.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        ) else Text(
            journal?.let { "${dateLongue(it.jour)} ▾" } ?: "Sentinelle",
            Modifier.weight(1f).then(if (journal == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = "Ouvrir le calendrier", onClick = onCalendrier))
                .heightIn(min = 48.dp).wrapContentHeight().semantics { heading(); if (journal != null) contentDescription = dateLongue(journal.jour) },
            autoSize = TextAutoSize.StepBased(15.sp, 23.sp, 0.5.sp), maxLines = 1,
            lineHeight = 28.sp, letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        )
        BoutonIcone(Icones.Rechercher, "Rechercher", onRecherche)
        if (etat.chargement) CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp), strokeWidth = 2.dp)
        else if (!etat.exemple) BoutonIcone(Icones.Actualiser, "Actualiser", onActualiser)
        BoutonIcone(Icones.Reglages, "Réglages", onReglages)
    }
    val fiches = journal?.liste(rubrique).orEmpty()
    if (!favoris && journal != null) Row(Modifier.fillMaxWidth().padding(start = MARGE, end = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        SingleChoiceSegmentedButtonRow(Modifier.weight(1f).padding(end = 8.dp)) {
            Rubrique.entries.forEachIndexed { i, r ->
                SegmentedButton(r == rubrique, { onRubrique(r) }, SegmentedButtonDefaults.itemShape(i, Rubrique.entries.size), Modifier.heightIn(min = 48.dp), icon = {}) {
                    Text(r.nom, maxLines = 1)
                }
            }
        }
        if (onAvant != null || onApres != null) {
            BoutonIcone(Icones.Precedent, "Jour précédent", onAvant)
            BoutonIcone(Icones.Suivant, "Jour suivant", onApres)
        }
    }
    if (!favoris && !carte && journal != null && fiches.isNotEmpty()) {
        val lus = fiches.count { Article(journal.jour, rubrique, it).cle in etat.lus }
        Text(
            when {
                lus == fiches.size -> "Tout est lu"
                else -> (if (fiches.size == 1) "1 article" else "${fiches.size} articles") + if (lus == 0) "" else " · $lus lu" + if (lus > 1) "s" else ""
            },
            Modifier.padding(start = MARGE, end = MARGE, top = 4.dp, bottom = 4.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (nouvelleVersion != null) BandeauVersion(nouvelleVersion)
    val message = etat.message ?: if (etat.exemple) "Journal d’exemple. Ajoutez le lien de votre dossier pCloud dans les réglages." else null
    for (texte in listOfNotNull(etat.alerte, message)) Text(
        texte, Modifier.padding(horizontal = MARGE, vertical = 6.dp).fillMaxWidth().panneau().padding(16.dp, 12.dp),
        style = MaterialTheme.typography.bodyMedium, color = ambre(),
    )
    if (favoris) Box(Modifier.weight(1f).fillMaxWidth()) {
        if (etat.favoris.isEmpty()) Text(
            "Touchez l’étoile d’un article pour le retrouver ici.", Modifier.align(Alignment.Center).padding(MARGE), color = MaterialTheme.colorScheme.onSurfaceVariant,
        ) else listes.SaveableStateProvider("favoris") { ListeArticles(etat.favoris, etat.lus, onArticle) }
    } else Box(Modifier.weight(1f)) {
        if (journal == null) Text(
            when {
                etat.chargement -> "Le journal arrive…"
                etat.jours.isEmpty() -> "Aucun journal pour l’instant."
                else -> "Ce journal est illisible. Touchez « Actualiser », en haut de l’écran, pour le reprendre."
            },
            Modifier.align(Alignment.Center).padding(MARGE), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (journal != null && fiches.isEmpty()) Text(
            "Aucun sujet ce jour-là.", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Une position par jour et par rubrique : on retrouve sa place en revenant d'une fiche.
        if (fiches.isNotEmpty() && carte) listes.SaveableStateProvider("globe") {
            Carte(fiches, rubrique, "${journal?.jour} $rubrique", voyage, onIss, onFiche)
        } else if (fiches.isNotEmpty()) listes.SaveableStateProvider("${journal?.jour} $rubrique") {
            val position = rememberLazyListState()
            val categories = remember(fiches) { parCategorie(fiches) }
            LaunchedEffect(Unit) {
                // Chaque catégorie a son titre, qui compte pour une ligne.
                if (repere >= 0) { position.scrollToItem(categories.flatMap { listOf(-1) + it }.indexOf(repere).coerceAtLeast(0)); onRepere() }
            }
            LazyColumn(Modifier.fillMaxSize(), position, contentPadding = PaddingValues(bottom = 32.dp)) {
                for ((n, rangs) in categories.withIndex()) {
                    item { TitreCategorie(genre(fiches[rangs[0]].categorie)) }
                    itemsIndexed(rangs) { k, i ->
                        val fiche = fiches[i]
                        // Une grande photo en tête du journal et des catégories qui ont plusieurs sujets.
                        val grande = k == 0 && (n == 0 || rangs.size > 1)
                        val marque = journal?.let { marque(it, rubrique, i) }
                        val lu = journal != null && Article(journal.jour, rubrique, fiche).cle in etat.lus
                        if (grande) GrandeCarte(fiche, rubrique, marque, lu) { onFiche(i) } else Ligne(fiche, rubrique, marque, lu, avecGenre = false) { onFiche(i) }
                        if (!grande && k < rangs.lastIndex) HorizontalDivider(Modifier.padding(horizontal = MARGE))
                    }
                }
                item { FinDeListe(rubrique) { onRubrique(rubrique.autre()) } }
            }
        }
    }
    HorizontalDivider()
    // Les marges de l'écran sont déjà posées par `Application`.
    NavigationBar(containerColor = MaterialTheme.colorScheme.background, windowInsets = WindowInsets(0)) {
        Destination("Planète", Icones.Globe, !favoris && carte) { onCarte(true) }
        Destination("Liste", Icones.Liste, !favoris && !carte) { onCarte(false) }
        Destination("Favoris", if (favoris) Icones.EtoilePleine else Icones.EtoileVide, favoris, onFavoris)
    }
}

@Composable
private fun RowScope.Destination(nom: String, icone: ImageVector, choisie: Boolean, onClic: () -> Unit) =
    NavigationBarItem(choisie, onClic, { Icon(icone, null) }, label = { Text(nom, maxLines = 1) })

private fun Rubrique.autre() = if (this == Rubrique.FRANCE) Rubrique.MONDE else Rubrique.FRANCE

/** Le journal a une fin : on le dit, et on propose l'autre liste. */
@Composable
private fun FinDeListe(rubrique: Rubrique, onAutre: () -> Unit) = Column(
    Modifier.fillMaxWidth().padding(MARGE, 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text("C’est tout pour « ${rubrique.nom} » ce jour-là.", fontSize = 15.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FilledTonalButton(onAutre, Modifier.heightIn(min = 48.dp)) { Text("Voir « ${rubrique.autre().nom} »") }
}

/** Les rangs des sujets, réunis par catégorie : d'abord celle du sujet le plus repris, et dans chacune, du plus repris au moins repris. */
internal fun parCategorie(fiches: List<Fiche>): List<List<Int>> = fiches.indices.groupBy { genre(fiches[it].categorie) }.values.toList()

@Composable
private fun TitreCategorie(genre: Genre) = Text(
    genre.nom, Modifier.padding(start = MARGE, end = MARGE, top = 24.dp, bottom = 4.dp).semantics { heading() },
    fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = genre.couleur,
)

@Composable
private fun ArticleSuivant(fiche: Fiche, rubrique: Rubrique, onClic: () -> Unit) = Column(Modifier.padding(top = 28.dp)) {
    HorizontalDivider()
    Text(
        "Article suivant", Modifier.padding(start = MARGE, end = MARGE, top = 20.dp).semantics { heading() },
        fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
    )
    Ligne(fiche, rubrique, null, false, onClic = onClic)
}

/** Un article ouvert se reconnaît à son titre plus pâle et au mot « Lu ». */
@Composable
private fun couleurTitre(lu: Boolean) = if (lu) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary

@Composable
private fun GrandeCarte(fiche: Fiche, rubrique: Rubrique, marque: Marque?, lu: Boolean, onClic: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(onClick = onClic).semantics(mergeDescendants = true) {}.padding(MARGE, 12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Box(Modifier.padding(bottom = 4.dp)) {
        Photo(fiche, Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(FORME), 52.dp)
        if (marque != null) Pastille(marque, Modifier.align(Alignment.BottomEnd).padding(12.dp), 17)
    }
    Repere(fiche, rubrique, lu, avecGenre = false)
    Text(fiche.titre, fontSize = 25.sp, lineHeight = 31.sp, letterSpacing = (-0.4).sp, fontWeight = FontWeight.Bold, color = couleurTitre(lu))
}

/** Un article hors de son journal : sa date et sa liste remplacent la pastille. */
@Composable
internal fun LigneDatee(article: Article, lu: Boolean, onClic: () -> Unit) =
    Ligne(article.fiche, article.rubrique, null, lu, "${dateAnnee(article.jour)} · ${article.rubrique.nom}", onClic = onClic)

@Composable
private fun Ligne(fiche: Fiche, rubrique: Rubrique, marque: Marque?, lu: Boolean, date: String? = null, avecGenre: Boolean = true, onClic: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClic).semantics(mergeDescendants = true) {}.padding(MARGE, 16.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (date != null) Text(date, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Repere(fiche, rubrique, lu, avecGenre)
        Text(fiche.titre, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, color = couleurTitre(lu))
    }
    Box {
        Photo(fiche, Modifier.size(104.dp).clip(FORME_VIGNETTE), 32.dp)
        if (marque != null) Pastille(marque, Modifier.align(Alignment.BottomEnd).padding(6.dp), 13)
    }
}

class Marque(val signe: String, val couleur: Color, val description: String)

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

/** Genre et nombre de journaux en France ; pour le monde, où l'événement se passe, puis en dessous le nombre de pays qui en parlent. */
@Composable
private fun Repere(fiche: Fiche, rubrique: Rubrique, lu: Boolean = false, avecGenre: Boolean = true) {
    val genre = genre(fiche.categorie)
    val monde = rubrique == Rubrique.MONDE
    val precision = if (monde) fiche.lieux.joinToString(", ", transform = ::nomPays) else fiche.chiffres(rubrique)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (lu) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icones.Lu, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Lu", Modifier.padding(start = 2.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (avecGenre) Text(genre.nom, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = genre.couleur)
            if (precision.isNotEmpty()) Text(precision, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val ampleur = if (monde) fiche.ampleur() else ""
        if (ampleur.isNotEmpty()) Text(ampleur, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** La photo du sujet. Sans photo ou sans réseau, un fond à la couleur du genre ; un ▶ annonce une vidéo. */
@Composable
internal fun Photo(fiche: Fiche, modifier: Modifier, lecture: Dp?) = Box(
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

/** `place` : où l'on est dans le journal. `suite` : ce qui suit l'article, sur toute la largeur. */
@Composable
fun EcranFiche(
    fiche: Fiche, rubrique: Rubrique, jour: LocalDate, place: String = "", marque: Marque? = null,
    favori: Boolean = false, onFavori: () -> Unit = {}, suite: @Composable () -> Unit = {}, onRetour: () -> Unit,
) = Column(Modifier.fillMaxSize()) {
    // Toujours à l'écran, même au milieu de l'article.
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        BoutonIcone(Icones.Retour, "Retour", onRetour)
        Text(place, Modifier.weight(1f), fontSize = 15.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BoutonIcone(
            if (favori) Icones.EtoilePleine else Icones.EtoileVide, if (favori) "Retirer des favoris" else "Ajouter aux favoris", onFavori,
            if (favori) ambre() else MaterialTheme.colorScheme.primary,
        )
    }
    HorizontalDivider()
    val defilement = rememberScrollState()
    val portee = rememberCoroutineScope()
    /** Où commencent le graphique et la partie qui défile, à l'écran. */
    var graphique by remember { mutableFloatStateOf(0f) }
    var hautPage by remember { mutableFloatStateOf(0f) }
    var hauteurGraphique by remember { mutableIntStateOf(0) }
    Column(Modifier.weight(1f).onGloballyPositioned { hautPage = it.positionInRoot().y }.verticalScroll(defilement).padding(bottom = 32.dp)) {
        if (fiche.image != null) Photo(fiche, Modifier.fillMaxWidth().aspectRatio(16f / 10f), null)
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
                val sources = if (fiche.sources.size == 1) "1 source" else "${fiche.sources.size} sources"
                Text("${fiche.minutes()} min de lecture · $sources", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (marque != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pastille(marque, Modifier.clearAndSetSemantics {}, 13)
                    Text(marque.description.replaceFirstChar(Char::uppercase), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(fiche.enBref, fontSize = 20.sp, lineHeight = 29.sp, fontWeight = FontWeight.Medium)
            Column {
                Column(Modifier.fillMaxWidth().panneau().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Pourquoi on en parle", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = genre(fiche.categorie).couleur)
                    Text(fiche.pourquoi, fontSize = 17.sp, lineHeight = 25.sp)
                }
                // Le graphique arrive après le texte : si on lit déjà plus bas, la lecture ne doit pas sauter.
                Box(Modifier.onGloballyPositioned { graphique = it.positionInRoot().y }.onSizeChanged { taille ->
                    val ajout = taille.height - hauteurGraphique
                    hauteurGraphique = taille.height
                    if (ajout != 0 && graphique < hautPage) portee.launch { withFrameNanos {}; defilement.scrollBy(ajout.toFloat()) }
                }) {
                    CarteGraphique(remember(fiche, rubrique) { fiche.courbes(rubrique) }, jour, Modifier.padding(top = 20.dp).fillMaxWidth().panneau())
                }
            }
            fiche.article.forEachIndexed { i, paragraphe ->
                TexteFiche(paragraphe)
                if (i == 0 && fiche.video != null) CarteVideo(fiche.video)
            }
            Sources(fiche)
            if (fiche.recherches.isNotEmpty()) Volet("Recherches et pays") {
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
        suite()
    }
}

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
        color = if (fiche.sources.size == 1) ambre() else MaterialTheme.colorScheme.primary,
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
fun EcranReglages(
    apparence: Apparence, taille: TailleTexte, onApparence: (Apparence) -> Unit, onTaille: (TailleTexte) -> Unit, onLien: (String) -> String?, onRetour: () -> Unit,
) {
    var texte by rememberSaveable { mutableStateOf("") }
    var erreur by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BoutonIcone(Icones.Retour, "Retour", onRetour)
            Text("Réglages", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Choix("Apparence", Apparence.entries, apparence, Apparence::nom, onApparence)
            Choix("Taille du texte", TailleTexte.entries, taille, TailleTexte::nom, onTaille)
            Text("Journaux", Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Collez le lien de lecture du dossier pCloud où le robot dépose les journaux. Il reste sur ce téléphone.")
            OutlinedTextField(
                texte, { texte = it; erreur = null }, Modifier.fillMaxWidth(), label = { Text("Lien de lecture pCloud") }, singleLine = true,
                isError = erreur != null, supportingText = erreur?.let { { Text(it) } },
            )
            Button({ erreur = onLien(texte); if (erreur == null) onRetour() }, enabled = texte.isNotBlank()) { Text("Enregistrer") }
            Text("Comment les sujets sont choisis", Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Volet("Le tri « France »") { Explication(TRI_FRANCE) }
            Volet("Le tri « Monde »") { Explication(TRI_MONDE) }
            Volet("Les plateformes utilisées") { Explication(PLATEFORMES) }
            Credits()
        }
    }
}

/** Le choix s'applique tout de suite : l'écran lui-même sert d'aperçu. */
@Composable
private fun <T> Choix(titre: String, valeurs: List<T>, choisie: T, nom: (T) -> String, onChoix: (T) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(titre, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        valeurs.forEachIndexed { i, valeur ->
            SegmentedButton(valeur == choisie, { onChoix(valeur) }, SegmentedButtonDefaults.itemShape(i, valeurs.size), Modifier.heightIn(min = 48.dp), icon = {}) {
                Text(nom(valeur), maxLines = 1)
            }
        }
    }
}

/** (titre, texte) de chaque étape du tri fait par le robot (preparateur/sentinelle : presse_france.py, monde.py, tri.py). */
private val TRI_FRANCE = listOf(
    "En bref" to "Les 10 sujets dont parlent le plus de journaux français.",
    "1. Réunir les titres" to "Chaque nuit, le robot relève les titres parus la veille dans la presse française : plusieurs milliers. Ils viennent de trois plateformes :\n" +
        "• Media Cloud, une base ouverte qui archive la presse, pour les journaux nationaux ;\n" +
        "• les flux RSS que les journaux publient eux-mêmes ;\n" +
        "• GDELT, qui relève la presse du monde tous les quarts d’heure.",
    "2. Regrouper" to "Les titres qui racontent le même fait forment un seul sujet. Le calcul est fait par le robot, avec un modèle de langue libre, MiniLM.",
    "3. Compter les journaux" to "Un journal compte une fois, même s’il publie dix articles. Les journaux d’un même groupe de presse partagent leurs articles : ils comptent pour un seul.",
    "4. Écarter" to "Une intelligence artificielle, Claude, réunit les doublons restants et retire ce qui n’est pas une actualité : horoscope, recette, programme télé, bilan de l’année, anecdote sans portée.",
    "5. Classer" to "Le sujet repris par le plus de journaux est premier, et ainsi de suite jusqu’à 10. Un sujet sans article lisible est remplacé par le suivant.",
    "Ce que ce tri ne dit pas" to "Il mesure ce dont la presse parle le plus, pas ce qui est le plus important. Le regroupement est automatique : le nombre de journaux est une estimation.",
)
private val TRI_MONDE = listOf(
    "En bref" to "Les 10 événements les plus marquants, un seul par pays. Un petit pays a sa chance face à un grand.",
    "1. Réunir les titres" to "Le robot relève les titres de la presse du monde entier sur une seule plateforme, GDELT, qui la parcourt tous les quarts d’heure. Il garde au plus 30 journaux par pays, pour que les grands pays ne prennent pas toute la place.",
    "2. Regrouper" to "Les titres qui racontent le même fait sont réunis, même écrits dans des langues différentes. Le calcul est fait par le robot, avec un modèle de langue libre, MiniLM.",
    "3. Noter sur 100" to "Chaque événement reçoit trois notes, additionnées :\n" +
        "• Chez lui, 30 points : la part des journaux du pays qui en parlent.\n" +
        "• À l’étranger, 30 points : le nombre d’autres pays qui en parlent. Chaque pays a une seule voix, qu’il ait 2 journaux ou 30.\n" +
        "• Le bond, 40 points : parle-t-on de ce pays bien plus que d’habitude ? L’habitude est mesurée sur les 28 derniers jours connus.\n" +
        "Les trois notes sont calculées avec les titres de GDELT, et rien d’autre.",
    "Un exemple inventé" to "26 pays parlent d’un événement.\n" +
        "• Dans un petit pays, dont on parle d’habitude dans 3 autres pays : 15 + 19 + 40 = 74 points.\n" +
        "• Dans un grand pays, dont on parle d’habitude dans 50 autres pays : 14 + 19 + 0 = 33 points.\n" +
        "Le petit pays passe devant : pour lui, c’est exceptionnel.",
    "4. Écarter" to "Une intelligence artificielle, Claude, note l’importance de 1 à 5. Il faut au moins 3 : les anecdotes et la politique ordinaire sont retirées.",
    "5. Classer" to "Les meilleures notes d’abord, un sujet par pays, jusqu’à 10. La France peut y figurer, mais un sujet déjà dans la liste France n’est pas répété.",
    "Ce que ce tri ne dit pas" to "Certains pays ont très peu de journaux en ligne : un événement peut passer inaperçu. L’importance est jugée par une intelligence artificielle, qui peut se tromper.",
)

/** Les services où le robot et l'application prennent des données, après le choix des sujets compris. */
private val PLATEFORMES = listOf(
    "Pour choisir et classer les sujets" to "• France : Media Cloud, les flux RSS des journaux et GDELT.\n• Monde : GDELT.\n• Regroupement des titres : MiniLM. Doublons et anecdotes : Claude, d’Anthropic.",
    "Pour lire les articles" to "Bing Actualités, quand les liens déjà trouvés ne suffisent pas. Pour « Monde », il cherche d’abord dans la presse du pays concerné. Claude écrit ensuite la fiche.",
    "Pour la courbe des recherches" to "Google Trends. Elle est ajoutée une fois les sujets choisis : elle ne compte pas dans le classement.",
    "Pour les images et les lieux" to "• Vidéos : YouTube.\n• Photos : les articles eux-mêmes, sinon YouTube ou Wikimedia Commons.\n• Position des villes françaises : geo.api.gouv.fr, un service public.\n• Position des satellites en temps réel : CelesTrak. Les trois CSO sont militaires : leur position est estimée d’après les relevés d’observateurs amateurs (mmccants.org).",
)

@Composable
private fun Explication(etapes: List<Pair<String, String>>) = Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    for ((titre, texte) in etapes) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(titre, Modifier.semantics { heading() }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Text(texte, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val LIEN_GITHUB = "https://github.com/masktell"
private const val LIEN_CAFE = "https://buymeacoffee.com/masktell"
private val SOUTIEN = listOf(
    "Sentinelle est gratuite et sans publicité. Mais il faut bien que quelqu’un lise la presse de toute la planète, dans toutes les langues, et vous raconte l’essentiel !",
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
        "Titres de presse : Media Cloud, GDELT et flux RSS des journaux. Les articles, photos et vidéos appartiennent aux médias cités dans chaque fiche. " +
            "Courbes des recherches : source des données, Google Trends (https://www.google.com/trends). " +
            "Images de la Terre et de la Lune, modèle et vidéos en direct de l’ISS : NASA. Orbites des satellites : CelesTrak et Mike McCants. Frontières : Natural Earth. Câbles sous-marins : © les contributeurs d’OpenStreetMap (licence ODbL), complétés par des tracés simplifiés.",
        style = MaterialTheme.typography.bodySmall, color = discret,
    )
}

// --- Éléments communs -------------------------------------------------------

@Composable
internal fun Modifier.panneau(): Modifier = clip(FORME).background(MaterialTheme.colorScheme.surfaceContainer)

@Composable
internal fun BoutonIcone(icone: ImageVector, description: String, onClic: (() -> Unit)?, couleur: Color = LocalContentColor.current) = IconButton(
    { onClic?.invoke() }, enabled = onClic != null, colors = IconButtonDefaults.iconButtonColors(contentColor = couleur),
) { Icon(icone, description) }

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
            Icon(if (ouvert) Icones.Replier else Icones.Derouler, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ouvert) contenu()
    }
}
