package fr.sentinelle.ui

import android.graphics.Matrix
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FloatExponentialDecaySpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Les directs filmés depuis l'ISS, sur la chaîne de la NASA. */
internal val DIRECTS = listOf("https://www.youtube.com/watch?v=-7rurBIgjgw", "https://www.youtube.com/watch?v=1NnJYU17ulc")

/** La hauteur de `station_face.webp`, pour une largeur de 1. */
private const val HAUTEUR_DECOR = 2.4f
/** Un hublot sur `station_face.webp` : gauche, haut, droite et bas, en parts de l'image, donnés par `outils/station.py`. */
internal class Trou(val gauche: Float, val haut: Float, val droite: Float, val bas: Float)

internal val TROUS = listOf(Trou(0.1269f, 0.2427f, 0.8731f, 0.4807f), Trou(0.1176f, 0.5579f, 0.8824f, 0.7438f))

/** Une image presque carrée, diffusée entre deux bandes noires : la part utile de la largeur, et son milieu. */
private const val PART_UTILE = 0.73f
private const val MILIEU_UTILE = 0.495f

/**
 * La largeur à donner à une vidéo en 16 sur 9 pour qu'elle remplisse un hublot de `l` sur `h`. `etroite` : ses bandes noires restent cachées derrière le cadre.
 * Une image large se montre entière dans un hublot presque carré.
 */
internal fun largeurVideo(l: Float, h: Float, etroite: Boolean): Float = when {
    etroite -> maxOf(l / PART_UTILE, h * 16 / 9 / 0.98f)
    l / h > 1.5f -> maxOf(l, h * 16 / 9)
    else -> l
}

/** La vitre des hublots, un peu derrière la paroi : c'est là que sont les vidéos. */
private const val VITRE = -0.2f
/** Au plus près du haut et du bas, en radians. */
private const val TANGAGE = 1.05f
/** La part de la vitesse du doigt que la pièce garde quand il se lève. */
private const val ELAN = 1f
/** En millisecondes. */
private const val APPROCHE = 1900
private const val TRAVERSEE = 2100

/** Ce que l'on regarde dans la pièce, tourné du doigt. En radians, 0 face aux hublots. */
private class Tete {
    var lacet by mutableFloatStateOf(0f)
    var tangage by mutableFloatStateOf(0f)

    fun tourner(dx: Float, dy: Float) {
        lacet = (lacet + dx).let { it - 2 * PI.toFloat() * floor(it / (2 * PI.toFloat()) + 0.5f) }
        tangage = (tangage + dy).coerceIn(-TANGAGE, TANGAGE)
    }
}

/**
 * Les directs de l'ISS, vus par deux hublots de Columbus. On y arrive en volant jusqu'à la station, puis par son écoutille ; en partant, on refait le chemin à l'envers.
 * Le doigt fait tourner la pièce ; deux touches de suite ramènent devant les hublots. Le décor couvre tout l'écran, barres du téléphone comprises. Seul le premier direct a le son.
 */
@Composable
internal fun EcranIss(voyage: Voyage = remember { Voyage() }, onRetour: () -> Unit) {
    val activite = LocalActivity.current
    val contexte = LocalContext.current
    val barres = remember(activite) { activite?.let { WindowCompat.getInsetsController(it.window, it.window.decorView) } }
    val anime = remember { Settings.Global.getFloat(contexte.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    val tete = remember { Tete() }
    val portee = rememberCoroutineScope()
    var elan by remember { mutableStateOf<Job?>(null) }
    var touche by remember { mutableLongStateOf(0L) }
    var partir by remember { mutableStateOf(false) }
    var issPrete by remember { mutableStateOf(false) }
    var piecePrete by remember { mutableStateOf(false) }
    var lecteurs by remember { mutableStateOf(false) }
    val fin by rememberUpdatedState(onRetour)
    BackHandler { partir = true }
    DisposableEffect(barres) { onDispose { barres?.show(WindowInsetsCompat.Type.systemBars()) } }
    LaunchedEffect(partir) {
        /** Va d'une valeur à l'autre, d'autant plus vite qu'il reste peu de chemin. */
        suspend fun aller(de: Float, vers: Float, duree: Int, allure: Easing, suivre: (Float) -> Unit) =
            animate(de, vers, animationSpec = tween((duree * abs(vers - de)).toInt(), easing = allure)) { v, _ -> suivre(v) }
        if (!partir) {
            // Les lecteurs se préparent avant le départ, tant que rien ne bouge ; les directs ont ainsi le temps d'arriver.
            lecteurs = true
            if (anime && voyage.depart != null) {
                // L'ISS du globe ne s'efface que lorsque celle du voyage peut prendre sa place.
                if (withTimeoutOrNull(2000) { snapshotFlow { issPrete }.first { it } } != null) {
                    voyage.parti = true
                    aller(voyage.vol, OUVERTURE, APPROCHE, LinearEasing) { voyage.vol = it }
                    // La pièce est prête avant la porte ; sinon, on attend devant elle plutôt que dans le noir.
                    withTimeoutOrNull(4000) { snapshotFlow { piecePrete }.first { it } }
                    aller(voyage.vol, 1f, APPROCHE, LinearEasing) { voyage.vol = it }
                }
                voyage.parti = true
                voyage.vol = 1f
                aller(voyage.dedans, 1f, TRAVERSEE, LinearEasing) { voyage.dedans = it }
            }
            barres?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            barres?.hide(WindowInsetsCompat.Type.systemBars())
            voyage.parti = true
            voyage.vol = 1f
            voyage.dedans = 1f
        } else {
            elan?.cancel()
            barres?.show(WindowInsetsCompat.Type.systemBars())
            if (anime && issPrete && voyage.viser != null) {
                val (lacet, tangage) = tete.lacet to tete.tangage
                if (voyage.dedans > 0) {
                    val tourne = hypot(lacet, tangage)
                    if (tourne > 0.05f) animate(1f, 0f, animationSpec = tween((250 + 250 * tourne).toInt())) { v, _ -> tete.lacet = lacet * v; tete.tangage = tangage * v }
                    aller(voyage.dedans, 0f, TRAVERSEE, LinearEasing) { voyage.dedans = it }
                    voyage.viser?.invoke(true)?.let { voyage.depart = it }
                }
                aller(voyage.vol, 0f, APPROCHE, LinearEasing) { voyage.vol = it }
            }
            voyage.vol = 0f
            voyage.dedans = 0f
            voyage.parti = false
            fin()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val densite = LocalDensity.current.density
        val (l, h) = constraints.maxWidth.toFloat() to constraints.maxHeight.toFloat()
        val decor = largeurDecor(l, h)
        fun regard() = oeil(voyage.dedans, tete.lacet, tete.tangage)
        // Autour du globe, le reste de l'application s'efface d'abord ; la planète, à la fin seulement.
        Canvas(Modifier.fillMaxSize()) {
            val vol = voyage.vol
            val (haut, bas) = voyage.bords
            val autour = adoucir(0f, 0.25f, vol)
            val planete = if (voyage.dedans > 0) 1f else adoucir(0.55f, OUVERTURE, vol)
            drawRect(Color.Black, size = Size(size.width, haut), alpha = autour)
            drawRect(Color.Black, Offset(0f, bas), Size(size.width, size.height - bas), alpha = autour)
            drawRect(Color.Black, alpha = planete)
        }
        if (lecteurs) Box(
            Modifier.fillMaxSize().drawWithContent {
                if (voyage.vol < OUVERTURE) return@drawWithContent
                val coins = coinsVitre(regard(), decor, l, h) ?: return@drawWithContent
                val repos = coinsVitre(oeil(1f, 0f, 0f), decor, l, h)!!
                val vers = Matrix().apply { setPolyToPoly(repos, 0, coins, 0, 4) }
                val toile = drawContext.canvas.nativeCanvas
                toile.save()
                toile.concat(vers)
                drawContent()
                toile.restore()
            },
        ) {
            DIRECTS.zip(TROUS).forEachIndexed { i, (url, trou) ->
                // Le trou, mesuré sur la photo des hublots, tel qu'on le voit de sa place ; un peu plus grand, pour qu'aucun jour ne se voie au bord.
                val echelle = FOCALE_HUBLOTS / OEIL_Z * decor
                val gauche = l / 2 + (trou.gauche - 0.5f) * echelle
                val haut = h / 2 + (trou.haut - 0.5f) * HAUTEUR_DECOR * echelle
                val (large, grand) = (trou.droite - trou.gauche) * echelle to (trou.bas - trou.haut) * HAUTEUR_DECOR * echelle
                Hublot(
                    url, muet = i > 0, etroiteAuDepart = i == 0, (large / densite).dp + 3.dp, (grand / densite).dp + 3.dp,
                    Modifier.offset((gauche / densite).dp - 1.5.dp, (haut / densite).dp - 1.5.dp),
                )
            }
        }
        AndroidView({ VueStation(it, { issPrete = true }, { piecePrete = true }) }, Modifier.fillMaxSize()) { vue ->
            val (vol, dedans) = voyage.vol to voyage.dedans
            vue.montrer(Instant(vol, dedans, voyage.depart, regard(), voyage.parti))
        }
        Box(
            Modifier.fillMaxSize().semantics { contentDescription = "Deux hublots de la station spatiale, ouverts sur les directs de la NASA" }
                .pointerInput(decor) {
                    // La pièce reste sous le doigt.
                    fun angle(d: Float) = d / (regard().focale * decor)
                    awaitEachGesture {
                        val doigt = awaitFirstDown()
                        elan?.cancel()
                        val vitesse = VelocityTracker()
                        var bouge = false
                        drag(doigt.id) { geste ->
                            val d = geste.positionChange()
                            if ((geste.position - doigt.position).getDistance() > viewConfiguration.touchSlop) bouge = true
                            if (bouge && voyage.dedans >= 1f && !partir) tete.tourner(-angle(d.x), angle(d.y))
                            vitesse.addPosition(geste.uptimeMillis, geste.position)
                            geste.consume()
                        }
                        val deux = !bouge && doigt.uptimeMillis - touche < viewConfiguration.doubleTapTimeoutMillis
                        touche = if (bouge || deux) 0L else doigt.uptimeMillis
                        val v = vitesse.calculateVelocity()
                        if (!partir) elan = portee.launch {
                            if (bouge && anime) {
                                var avant = 0f
                                animateDecay(0f, 1f, FloatExponentialDecaySpec(0.6f)) { x, _ -> val pas = (x - avant) * ELAN; avant = x; tete.tourner(-angle(v.x) * pas, angle(v.y) * pas) }
                            }
                            // Presque en face, ou deux touches de suite : la pièce se remet droite.
                            if (deux || hypot(tete.lacet, tete.tangage) < 0.14f) {
                                val (lacet, tangage) = tete.lacet to tete.tangage
                                animate(1f, 0f, animationSpec = tween(if (deux) 600 else 300)) { x, _ -> tete.lacet = lacet * x; tete.tangage = tangage * x }
                            }
                        }
                    }
                },
        )
        Box(
            Modifier.align(Alignment.TopStart).displayCutoutPadding().padding(12.dp).background(Color.Black.copy(alpha = 0.72f), CircleShape).border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape),
        ) { BoutonIcone(Icones.Retour, "Retour", { partir = true }, Color.White) }
    }
}

/** Les quatre coins de la vitre à l'écran, en pixels : x, y, l'un après l'autre. Rien si elle est sur le côté ou derrière nous. */
internal fun coinsVitre(oeil: Oeil, decor: Float, largeur: Float, hauteur: Float): FloatArray? {
    val coins = listOf(-0.5f to 0.8f, 0.5f to 0.8f, 0.5f to -0.8f, -0.5f to -0.8f).map { (x, y) -> oeil.voir(x, y, VITRE) }
    if (coins.any { it[2] < 0.15f }) return null
    return coins.flatMap { listOf(largeur / 2 + it[0] * decor, hauteur / 2 + it[1] * decor) }.toFloatArray()
}

@Composable
private fun Hublot(url: String, muet: Boolean, etroiteAuDepart: Boolean, l: Dp, h: Dp, modifier: Modifier) {
    var etroite by remember { mutableStateOf(etroiteAuDepart) }
    // La page garde sa taille, pour ne pas réveiller les commandes de YouTube : seule l'image est agrandie ou réduite.
    val base = max(largeurVideo(l.value, h.value, true).dp, largeurVideo(l.value, h.value, false).dp)
    val echelle by animateFloatAsState(largeurVideo(l.value, h.value, etroite) / base.value, label = "cadrage")
    Box(modifier.size(l, h).clipToBounds().background(Color.Black), Alignment.Center) {
        val adresse = lecteurNu(url, muet) ?: return@Box
        LecteurVideo(
            adresse, false,
            Modifier.requiredSize(base, base * 9f / 16f).graphicsLayer {
                scaleX = echelle
                scaleY = echelle
                translationX = if (etroite) (0.5f - MILIEU_UTILE) * size.width * echelle else 0f
            },
            nu = true, onBandes = { etroite = it },
        )
    }
}
