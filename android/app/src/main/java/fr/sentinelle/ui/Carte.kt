package fr.sentinelle.ui

import android.graphics.BitmapFactory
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import fr.sentinelle.R
import fr.sentinelle.donnees.CadreFrance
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Degrés par seconde : un tour en 72 secondes. */
private const val ROTATION = 5f
/** Millisecondes sans toucher le globe avant qu'il reparte seul. */
private const val PAUSE = 3_000L
private const val ZOOM_MAX = 4f
/** Plus près du bord du globe, un point se lit mal. */
private const val FACE = 0.25f
private val FORME_BULLE = RoundedCornerShape(16.dp)

/** Où en est la carte ; retrouvé au retour d'une fiche. Globe : `x`, `y` = longitude et latitude de face. France : décalage du centre, en largeurs d'image. */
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

/** Les sujets sur le globe (« Monde ») ou sur la carte de France, avec une pop-up à la fois. */
@Composable
internal fun Carte(fiches: List<Fiche>, rubrique: Rubrique, onFiche: (Int) -> Unit) {
    val contexte = LocalContext.current
    val pays = remember { lirePays(contexte.assets.open("pays.json").bufferedReader().use { it.readText() }) }
    val endroits = remember(fiches, rubrique) { fiches.map { endroit(it, rubrique, pays) } }
    if (rubrique == Rubrique.MONDE) CarteMonde(fiches, endroits, onFiche) else CarteFrance(fiches, endroits, onFiche)
}

@Composable
private fun CarteMonde(fiches: List<Fiche>, endroits: List<Endroit>, onFiche: (Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
    val premier = endroits.firstNotNullOfOrNull { it.point }
    val regard = rememberSaveable(saver = Regard.Garde) { Regard(premier?.longitude?.toFloat() ?: 0f, 18f) }
    val contexte = LocalContext.current
    val anime = remember { Settings.Global.getFloat(contexte.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    val taille = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    val rayon = min(taille.width, taille.height) * 0.46f
    val points = endroits.map { it.point }
    /** Le point à l'écran, s'il est sur la face visible. */
    fun aEcran(i: Int): Offset? {
        val p = projeter(points[i] ?: return null, regard.x, regard.y)
        val r = rayon * regard.zoom
        return Offset(taille.width / 2 + p.x * r, taille.height / 2 - p.y * r).takeIf { p.z > FACE && it.dans(taille) }
    }
    fun tourner(dx: Float, dy: Float) {
        val degres = 57.3f / (rayon * regard.zoom)
        regard.x = tour(regard.x - dx * degres)
        regard.y = (regard.y + dy * degres).coerceIn(-80f, 80f)
    }
    var elan by remember { mutableStateOf(Offset.Zero) }
    CarteAnimee(
        fiches, endroits, regard, taille, "Globe des actualités", ::aEcran, onFiche,
        onGeste = { deplacement, zoom, vitesse ->
            regard.zoom = (regard.zoom * zoom).coerceIn(1f, ZOOM_MAX)
            tourner(deplacement.x, deplacement.y)
            elan = vitesse
        },
        onImage = { secondes, repos, enMain ->
            if (!enMain && elan != Offset.Zero) {
                tourner(elan.x * secondes, elan.y * secondes)
                elan *= exp(-3f * secondes)
                if (elan.getDistance() < 20f) elan = Offset.Zero
            }
            // La Terre tourne vers l'est : les pays défilent de gauche à droite.
            if (anime && !enMain && repos > PAUSE) regard.x = tour(regard.x - ROTATION / regard.zoom * secondes)
        },
    ) {
        val sombre = LocalSombre.current
        val fond = MaterialTheme.colorScheme.background
        val couleurs = fiches.map { genre(it.categorie).surClair }
        val dp = LocalDensity.current.density
        key(sombre) {
            AndroidView(
                { VueGlobe(it, if (sombre) R.drawable.terre_nuit else R.drawable.terre_jour, floatArrayOf(fond.red, fond.green, fond.blue), sombre) },
                Modifier.fillMaxSize(),
            ) { vue ->
                val r = rayon * regard.zoom
                vue.montrer(Scene(regard.x, regard.y, r, points.mapIndexedNotNull { i, point ->
                    val p = projeter(point ?: return@mapIndexedNotNull null, regard.x, regard.y)
                    Repere3D(p.x * r, p.y * r, p.z, couleurs[i].red, couleurs[i].green, couleurs[i].blue, dp * if (i == regard.montre) 10 else 7)
                }))
            }
        }
    }
}

@Composable
private fun CarteFrance(fiches: List<Fiche>, endroits: List<Endroit>, onFiche: (Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
    val regard = rememberSaveable(saver = Regard.Garde) { Regard(0f, 0f) }
    val taille = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    // La France entière tient à l'écran, et l'image le couvre toujours.
    val base = remember(taille) {
        max(min(taille.width * 0.94f / LARGEUR_FRANCE, taille.height * 0.94f / (HAUTEUR_FRANCE * PROPORTION)), max(taille.width, taille.height / PROPORTION))
    }
    fun image() = Size(base * regard.zoom, base * regard.zoom * PROPORTION)
    /** Le coin de l'image, qui ne laisse jamais de vide autour d'elle. */
    fun coin(): Offset {
        val i = image()
        return Offset(
            (taille.width / 2 - (CENTRE_FRANCE.x + regard.x) * i.width).coerceIn(taille.width - i.width, 0f),
            (taille.height / 2 - (CENTRE_FRANCE.y + regard.y) * i.height).coerceIn(taille.height - i.height, 0f),
        )
    }
    fun aEcran(i: Int): Offset? {
        val p = surFrance(endroits[i].point ?: return null)
        val image = image()
        return (coin() + Offset(p.x * image.width, p.y * image.height)).takeIf { it.dans(taille) }
    }
    CarteAnimee(
        fiches, endroits, regard, taille, "Carte de France des actualités", ::aEcran, onFiche,
        onGeste = { deplacement, zoom, _ ->
            regard.zoom = (regard.zoom * zoom).coerceIn(1f, ZOOM_MAX)
            val i = image()
            val c = coin() + deplacement
            // Le bord atteint, le regard s'arrête avec l'image.
            regard.x = (taille.width / 2 - c.x.coerceIn(taille.width - i.width, 0f)) / i.width - CENTRE_FRANCE.x
            regard.y = (taille.height / 2 - c.y.coerceIn(taille.height - i.height, 0f)) / i.height - CENTRE_FRANCE.y
        },
        onImage = { _, _, _ -> },
    ) {
        val image = imageFrance(LocalSombre.current)
        val couleurs = fiches.map { genre(it.categorie).surClair }
        Canvas(Modifier.fillMaxSize()) {
            val c = coin()
            val i = image()
            if (image != null) drawImage(image, dstOffset = IntOffset(c.x.roundToInt(), c.y.roundToInt()), dstSize = IntSize(i.width.roundToInt(), i.height.roundToInt()))
            for (n in fiches.indices.sortedBy { it == regard.montre }) {
                val p = aEcran(n) ?: continue
                val r = (if (n == regard.montre) 10 else 7).dp.toPx()
                drawCircle(Color.Black.copy(alpha = 0.3f), r * 1.3f, p)
                drawCircle(Color.White, r, p)
                drawCircle(couleurs[n], r * 0.72f, p)
            }
        }
    }
}

/** L'image de la France, en largeurs et hauteurs d'image. */
private const val PROPORTION = 3607f / 2600
private val CENTRE_FRANCE = surFrance(Point(46.4, 2.2))
private val LARGEUR_FRANCE = surFrance(Point(46.0, 9.7)).x - surFrance(Point(46.0, -5.3)).x
private val HAUTEUR_FRANCE = surFrance(Point(41.2, 2.0)).y - surFrance(Point(51.3, 2.0)).y

private fun surFrance(p: Point) = Offset(
    ((p.longitude - CadreFrance.OUEST) / (CadreFrance.EST - CadreFrance.OUEST)).toFloat(),
    ((CadreFrance.NORD - p.latitude) / (CadreFrance.NORD - CadreFrance.SUD)).toFloat(),
)

@Composable
private fun imageFrance(sombre: Boolean): ImageBitmap? {
    val ressources = LocalResources.current
    val image by produceState<ImageBitmap?>(null, sombre) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeResource(ressources, if (sombre) R.drawable.france_nuit else R.drawable.france_jour, BitmapFactory.Options().apply { inScaled = false }).asImageBitmap()
        }
    }
    return image
}

private fun Offset.dans(taille: Size) = x in 0f..taille.width && y in 0f..taille.height

/**
 * Les gestes, le défilement des sujets et la pop-up, communs aux deux cartes.
 *
 * `aEcran` : la place d'un sujet, ou rien s'il est hors de vue. `onGeste` : déplacement, agrandissement, vitesse en pixels par seconde.
 * `onImage`, à chaque image : secondes écoulées, millisecondes depuis le dernier toucher, doigt posé ou non.
 */
@Composable
private fun CarteAnimee(
    fiches: List<Fiche>, endroits: List<Endroit>, regard: Regard, taille: Size, description: String, aEcran: (Int) -> Offset?, onFiche: (Int) -> Unit,
    onGeste: (Offset, Float, Offset) -> Unit, onImage: (Float, Long, Boolean) -> Unit, dessin: @Composable () -> Unit,
) {
    val tour = remember(endroits) { Tour(endroits.map { it.point != null }, regard.montre).also { t -> regard.montre = t.avancer(0) { aEcran(it) != null } } }
    val doigt = remember { Doigt() }
    val place by rememberUpdatedState(aEcran)
    val geste by rememberUpdatedState(onGeste)
    val image by rememberUpdatedState(onImage)
    LaunchedEffect(tour) {
        var avant = -1L
        while (true) withInfiniteAnimationFrameMillis { maintenant ->
            // Le temps ne compte que carte affichée ; un long arrêt ne fait pas sauter le globe.
            val ecoule = if (avant < 0) 0 else (maintenant - avant).coerceAtMost(100)
            avant = maintenant
            doigt.horloge += ecoule
            if (doigt.pose) doigt.dernier = doigt.horloge
            image(ecoule / 1000f, if (doigt.dernier < 0) Long.MAX_VALUE else doigt.horloge - doigt.dernier, doigt.pose)
            regard.montre = tour.avancer(doigt.horloge) { place(it) != null }
        }
    }
    val portee = with(LocalDensity.current) { 28.dp.toPx() }
    Box(
        Modifier.fillMaxSize().semantics { contentDescription = description }
            .pointerInput(Unit) {
                awaitPointerEventScope { while (true) doigt.pose = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
            }
            .pointerInput(Unit) {
                var avant = 0L
                detectTransformGestures { _, deplacement, zoom, _ ->
                    val instant = System.nanoTime()
                    val secondes = (instant - avant) / 1e9f
                    avant = instant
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
    /** Millisecondes d'affichage de la carte. */
    var horloge = 0L
    /** Dernier instant où un doigt touchait la carte ; −1 : jamais. */
    var dernier = -1L
}

/** La pop-up d'un sujet, au-dessus de son point, ou au-dessous s'il est trop haut ; en bas de l'écran sans point. */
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
