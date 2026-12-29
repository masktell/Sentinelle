package fr.sentinelle.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import fr.sentinelle.R
import fr.sentinelle.donnees.Endroit
import fr.sentinelle.donnees.Fiche
import fr.sentinelle.donnees.Point
import fr.sentinelle.donnees.Rubrique
import fr.sentinelle.donnees.endroit
import fr.sentinelle.donnees.lirePays
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Degrés par seconde : un tour en 72 secondes. */
private const val ROTATION = 5f
/** Millisecondes sans toucher le globe avant qu'il reparte seul. */
private const val PAUSE = 3_000L
/** Par rapport à la France entière : au-delà, l'image se brouille. La même limite partout. */
private const val ZOOM_MAX = 2.2f
/** Millisecondes sans toucher la carte de France avant que la vue suive de nouveau les sujets. */
private const val RETOUR = 10_000L
/** Secondes que dure un trajet. */
private const val VOL = 1.8f
/** Plus près du bord du globe, un point se lit mal. */
private const val FACE = 0.25f
private val FORME_BULLE = RoundedCornerShape(16.dp)

/** Où en est la carte ; retrouvé au retour d'une fiche. `x`, `y` : longitude et latitude de face. */
internal class Regard(x: Float, y: Float, zoom: Float = 1f, montre: Int = -1) {
    var x by mutableFloatStateOf(x)
    var y by mutableFloatStateOf(y)
    var zoom by mutableFloatStateOf(zoom)
    /** Le sujet dont la pop-up est affichée ; −1 : aucun. */
    var montre by mutableIntStateOf(montre)

    companion object {
        val Garde = Saver<Regard, List<Float>>({ listOf(it.x, it.y, it.zoom, it.montre.toFloat()) }, { Regard(it[0], it[1], it[2], it[3].toInt()) })
    }
}

/** `debord` : pixels dont le globe dépasse en haut et en bas, derrière les bandeaux. Les sujets et les pop-ups restent entre les bandeaux.
 *
 * Les sujets sur le globe, avec une pop-up à la fois. « Monde » : la Terre entière, qui tourne. « France » : la vue reste sur la France et ne s'en éloigne que pour un sujet qui se passe ailleurs. */
@Composable
internal fun Carte(fiches: List<Fiche>, rubrique: Rubrique, debord: Int, onFiche: (Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val contexte = LocalContext.current
    val pays = remember { lirePays(contexte.assets.open("pays.json").bufferedReader().use { it.readText() }) }
    val endroits = remember(fiches, rubrique) { fiches.map { endroit(it, rubrique, pays) } }
    val points = remember(endroits) { endroits.map { it.point } }
    val france = rubrique == Rubrique.FRANCE
    val taille = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    val rayon = min(taille.width, taille.height) * 0.46f
    /** L'agrandissement où la France tient juste à l'écran. */
    val zoomFrance = min(taille.width / LARGEUR_FRANCE, taille.height / HAUTEUR_FRANCE) * 0.94f / rayon
    /** Là où la carte s'ouvre. */
    val accueil = remember(taille, endroits) {
        if (france) Vue(FRANCE.longitude.toFloat(), FRANCE.latitude.toFloat(), zoomFrance)
        else Vue(points.firstNotNullOfOrNull { it }?.longitude?.toFloat() ?: 0f, 18f, 1f)
    }
    val regard = rememberSaveable(saver = Regard.Garde) { Regard(accueil.longitude, accueil.latitude, accueil.zoom) }
    val anime = remember { Settings.Global.getFloat(contexte.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    /** Le point à l'écran, s'il est sur la face visible. */
    fun aEcran(i: Int, longitude: Float = regard.x, latitude: Float = regard.y, zoom: Float = regard.zoom): Offset? {
        val p = projeter(points[i] ?: return null, longitude, latitude)
        val r = rayon * zoom
        return Offset(taille.width / 2 + p.x * r, taille.height / 2 - p.y * r).takeIf { p.z > FACE && it.dans(taille) }
    }
    fun tourner(dx: Float, dy: Float) {
        val degres = 57.3f / (rayon * regard.zoom)
        regard.x = tour(regard.x - dx * degres)
        regard.y = (regard.y + dy * degres).coerceIn(-80f, 80f)
    }
    /** En France, d'où regarder chaque sujet ; ceux qui se passent ailleurs viennent en dernier, pour ne quitter la France qu'une fois par tour. */
    val vues = remember(accueil, points) {
        points.indices.map { i ->
            if (points[i] == null || aEcran(i, accueil.longitude, accueil.latitude, accueil.zoom) != null) accueil else reculer(FRANCE, points[i]!!, accueil.zoom)
        }
    }
    val groupes = points.indices.map { i -> if (points[i] == null) 1 else if (france && vues[i] != accueil) 2 else 0 }
    val zoomMax = zoomFrance * ZOOM_MAX
    val elan = remember { mutableStateOf(Offset.Zero) }
    val vol = remember(vues) { Vol() }
    CarteAnimee(
        fiches, endroits, groupes, !france, regard, taille, if (france) "Carte de France des actualités" else "Globe des actualités", { aEcran(it) },
        // En France, la vue va chercher le sujet ; une fois déplacée par le lecteur, elle ne montre que ce qui est à l'écran.
        montrable = { i, repos -> france && repos > RETOUR || aEcran(i) != null }, onFiche,
        onGeste = { deplacement, zoom, vitesse ->
            regard.zoom = (regard.zoom * zoom).coerceIn(1f, zoomMax)
            tourner(deplacement.x, deplacement.y)
            elan.value = vitesse
        },
        onImage = { secondes, repos, enMain ->
            if (!enMain && elan.value != Offset.Zero) {
                tourner(elan.value.x * secondes, elan.value.y * secondes)
                elan.value *= exp(-3f * secondes)
                if (elan.value.getDistance() < 20f) elan.value = Offset.Zero
            }
            if (france) {
                if (repos <= RETOUR) vol.but = null
                else vues.getOrNull(regard.montre)?.let { vol.avancer(regard, it, if (anime) secondes else VOL) }
            } else if (anime && !enMain && repos > PAUSE) {
                // La Terre tourne vers l'est : les pays défilent de gauche à droite.
                regard.x = tour(regard.x - ROTATION / regard.zoom * secondes)
            }
        },
    ) {
        val sombre = LocalSombre.current
        val fond = MaterialTheme.colorScheme.background
        val couleurs = fiches.map { genre(it.categorie).surClair }
        val dp = LocalDensity.current.density
        val terre = if (sombre) R.drawable.terre_nuit else R.drawable.terre_jour
        val tuiles = if (sombre) "terre_nuit.tuiles" else "terre_jour.tuiles"
        key(sombre) {
            AndroidView({ VueGlobe(it, terre, tuiles, R.drawable.france.takeIf { france }, floatArrayOf(fond.red, fond.green, fond.blue), sombre) }, Modifier.layout { mesurable, contraintes ->
                // Autant en haut qu'en bas : le centre du globe reste celui de la carte.
                val hauteur = contraintes.maxHeight + 2 * debord
                val vue = mesurable.measure(Constraints.fixed(contraintes.maxWidth, hauteur))
                layout(contraintes.maxWidth, contraintes.maxHeight) { vue.place(0, -debord) }
            }) { vue ->
                val r = rayon * regard.zoom
                vue.montrer(Scene(regard.x, regard.y, r, regard.zoom, points.mapIndexedNotNull { i, point ->
                    val p = projeter(point ?: return@mapIndexedNotNull null, regard.x, regard.y)
                    Repere3D(p.x * r, p.y * r, p.z, couleurs[i].red, couleurs[i].green, couleurs[i].blue, dp * if (i == regard.montre) 10 else 7)
                }))
            }
        }
    }
}

/** Le centre de la France, puis sa largeur et sa hauteur quand le rayon du globe vaut 1. */
private val FRANCE = Point(46.4, 2.2)
private const val LARGEUR_FRANCE = 0.182f
private const val HAUTEUR_FRANCE = 0.178f

/** Le trajet de la vue d'un sujet à l'autre. */
private class Vol {
    var but: Vue? = null
    private var depart = Vue(0f, 0f, 1f)
    private var avance = 1f

    fun avancer(regard: Regard, vers: Vue, secondes: Float) {
        if (but != vers) {
            depart = Vue(regard.x, regard.y, regard.zoom)
            but = vers
            avance = if (depart == vers) 1f else 0f
        }
        if (avance >= 1f) return
        avance = min(1f, avance + secondes / VOL)
        val v = if (avance == 1f) vers else trajet(depart, vers, avance)
        regard.x = v.longitude
        regard.y = v.latitude
        regard.zoom = v.zoom
    }
}

private fun Offset.dans(taille: Size) = x in 0f..taille.width && y in 0f..taille.height

/**
 * Les gestes, le défilement des sujets et la pop-up, communs à « France » et à « Monde ».
 *
 * `groupes` : l'ordre de passage des sujets. `centre` : toujours montrer le sujet le plus au centre ; sinon, seulement après un déplacement par le lecteur.
 * `aEcran` : la place d'un sujet, ou rien s'il est hors de vue. `montrable` : s'il peut être montré,
 * selon les millisecondes depuis le dernier toucher. `onGeste` : déplacement, agrandissement, vitesse en pixels par seconde.
 * `onImage`, à chaque image : secondes écoulées, millisecondes depuis le dernier toucher, doigt posé ou non.
 */
@Composable
private fun CarteAnimee(
    fiches: List<Fiche>, endroits: List<Endroit>, groupes: List<Int>, centre: Boolean, regard: Regard, taille: Size, description: String, aEcran: (Int) -> Offset?,
    montrable: (Int, Long) -> Boolean, onFiche: (Int) -> Unit,
    onGeste: (Offset, Float, Offset) -> Unit, onImage: (Float, Long, Boolean) -> Unit, dessin: @Composable () -> Unit,
) {
    val densite = LocalDensity.current.density
    fun distance(ou: Offset?) = ou?.let { (it - Offset(taille.width / 2, taille.height / 2)).getDistance() / densite }
    val tour = remember(endroits) {
        Tour(endroits.map { it.point != null }, regard.montre, groupes).also { t ->
            regard.montre = if (centre) t.centrer(0) { distance(aEcran(it)) } else t.avancer(0) { montrable(it, Long.MAX_VALUE) }
        }
    }
    val doigt = remember { Doigt() }
    val place by rememberUpdatedState(aEcran)
    val peut by rememberUpdatedState(montrable)
    val geste by rememberUpdatedState(onGeste)
    val image by rememberUpdatedState(onImage)
    LaunchedEffect(tour, taille) {
        var avant = -1L
        while (true) withInfiniteAnimationFrameMillis { maintenant ->
            // Le temps ne compte que carte affichée ; un long arrêt ne fait pas sauter le globe.
            val ecoule = if (avant < 0) 0 else (maintenant - avant).coerceAtMost(100)
            avant = maintenant
            doigt.horloge += ecoule
            if (doigt.pose) doigt.dernier = doigt.horloge
            val repos = if (doigt.dernier < 0) Long.MAX_VALUE else doigt.horloge - doigt.dernier
            image(ecoule / 1000f, repos, doigt.pose)
            if (repos > RETOUR) doigt.deplace = false
            regard.montre = if (centre || doigt.deplace) tour.centrer(doigt.horloge) { distance(place(it)) } else tour.avancer(doigt.horloge) { peut(it, repos) }
        }
    }
    val portee = with(LocalDensity.current) { 28.dp.toPx() }
    Box(
        Modifier.fillMaxSize().semantics { contentDescription = description }
            .pointerInput(Unit) {
                awaitPointerEventScope { while (true) doigt.pose = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
            }
            .pointerInput(tour) {
                var avant = 0L
                detectTransformGestures { _, deplacement, zoom, _ ->
                    val instant = System.nanoTime()
                    val secondes = (instant - avant) / 1e9f
                    avant = instant
                    doigt.deplace = true
                    tour.liberer()
                    geste(deplacement, zoom, if (zoom == 1f && secondes in 0.001f..0.1f) deplacement / secondes else Offset.Zero)
                }
            }
            .pointerInput(tour) {
                detectTapGestures { ou ->
                    val proches = endroits.indices.filter { i -> place(i)?.let { (it - ou).getDistance() < portee } == true }
                    // Points superposés : chaque toucher montre le suivant.
                    val choisi = if (regard.montre in proches) proches[(proches.indexOf(regard.montre) + 1) % proches.size]
                    else proches.minByOrNull { (place(it)!! - ou).getDistance() }
                    if (choisi != null) regard.montre = tour.choisir(choisi, doigt.horloge)
                }
            },
    ) { dessin() }
    val i = regard.montre
    if (i in fiches.indices) key(i) { Bulle(fiches[i], endroits[i], taille, { aEcran(i) }) { onFiche(i) } }
}

private class Doigt {
    var pose = false
    /** Le lecteur a déplacé la carte, et l'a touchée il y a peu. */
    var deplace = false
    /** Millisecondes d'affichage de la carte. */
    var horloge = 0L
    /** Dernier instant où un doigt touchait la carte ; −1 : jamais. */
    var dernier = -1L
}

/** La pop-up d'un sujet, au-dessus de son point, ou au-dessous s'il est trop haut ; en bas de l'écran sans point. Invisible tant que la vue n'a pas rejoint son point. */
@Composable
private fun Bulle(fiche: Fiche, endroit: Endroit, taille: Size, point: () -> Offset?, onClic: () -> Unit) {
    val apparition = remember { Animatable(0f) }
    LaunchedEffect(Unit) { apparition.animateTo(1f, tween(250)) }
    val fond = MaterialTheme.colorScheme.surfaceContainer
    var haut by remember { mutableFloatStateOf(0f) }
    var hauteur by remember { mutableFloatStateOf(0f) }
    Canvas(Modifier.fillMaxSize()) {
        val p = point() ?: Offset.Unspecified
        if (p.isSpecified && hauteur > 0) {
            val attache = Offset(p.x, if (haut > p.y) haut else haut + hauteur)
            val rayon = 10.dp.toPx()
            val depart = if (haut > p.y) p.y + rayon else p.y - rayon
            drawLine(Color.White, Offset(p.x, depart), attache, 2.dp.toPx(), alpha = apparition.value)
        }
    }
    Row(
        Modifier
            .layout { mesurable, contraintes ->
                val marge = 12.dp.roundToPx()
                val ecart = 26.dp.toPx()
                val bulle = mesurable.measure(contraintes.copy(minWidth = 0, minHeight = 0, maxWidth = min(contraintes.maxWidth - 2 * marge, 300.dp.roundToPx())))
                layout(taille.width.roundToInt(), taille.height.roundToInt()) {
                    val p = point()
                    if (p == null && endroit.point != null) return@layout
                    val bas = taille.height - bulle.height - marge
                    val x = ((p?.x ?: (taille.width / 2)) - bulle.width / 2f).coerceIn(marge.toFloat(), max(marge.toFloat(), taille.width - bulle.width - marge))
                    val y = when {
                        p == null -> bas
                        p.y - ecart - bulle.height >= marge -> p.y - ecart - bulle.height
                        else -> min(p.y + ecart, bas)
                    }
                    haut = y
                    hauteur = bulle.height.toFloat()
                    bulle.place(x.roundToInt(), y.roundToInt())
                }
            }
            .graphicsLayer { alpha = apparition.value }
            .shadow(8.dp, FORME_BULLE).clip(FORME_BULLE).background(fond)
            .clickable(onClickLabel = "Lire l’article", onClick = onClic).semantics(mergeDescendants = true) {}
            .widthIn(min = 200.dp).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Photo(fiche, Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)), null)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(endroit.nom, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = genre(fiche.categorie).couleur, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(fiche.titre, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(fiche.enBref, fontSize = 13.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
