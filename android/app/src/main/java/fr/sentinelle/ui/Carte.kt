package fr.sentinelle.ui

import fr.sentinelle.donnees.Point
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import fr.sentinelle.R
import fr.sentinelle.donnees.Endroit
import fr.sentinelle.donnees.Fiche
import fr.sentinelle.donnees.Rubrique
import fr.sentinelle.donnees.endroit
import fr.sentinelle.donnees.lirePays
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Degrés par seconde : un tour en 72 secondes. */
private const val ROTATION = 5f
/** Millisecondes sans toucher le globe avant qu'il reparte seul. */
private const val PAUSE = 3_000L
/** Au-delà, l'image se brouille. */
private const val ZOOM_MAX = 24f
/** La vue peut reculer, pour montrer la Lune et le Soleil autour de la Terre. */
private const val ZOOM_MIN = 0.4f
/** Le rayon du globe vu en entier, en largeurs d'écran : il laisse voir le ciel de chaque côté. */
internal const val PART_GLOBE = 0.4f
/** Plus près du bord du globe, un point se lit mal. */
private const val FACE = 0.25f
/** En dp : deux sujets plus proches que cela partagent un point et une pop-up. */
private const val PROCHES = 20f
/** Radians par seconde, globe vu en entier. */
private const val VITESSE_CABLES = 0.16f
private val FORME_BULLE = RoundedCornerShape(16.dp)

/** Où en est le globe ; retrouvé au retour d'une fiche et d'un filtre à l'autre. `x`, `y` : longitude et latitude de face. */
internal class Regard(x: Float, y: Float, zoom: Float = 1f, montre: Int = -1, var liste: String = "", masque: Boolean = false) {
    var x by mutableFloatStateOf(x)
    var y by mutableFloatStateOf(y)
    var zoom by mutableFloatStateOf(zoom)
    /** Le premier sujet de la pop-up affichée, dans la liste `liste` ; −1 : aucun. */
    var montre by mutableIntStateOf(montre)
    /** Un toucher dans le vide masque les pop-up, jusqu'à ce qu'un point soit touché. */
    var masque by mutableStateOf(masque)
    /** L'heure, en millisecondes depuis 1970 : elle donne la place des satellites. */
    var instant = System.currentTimeMillis()
    /** Secondes d'affichage : balancent les satellites et font avancer les données qu'ils échangent. */
    var temps by mutableFloatStateOf(0f)
    /** Le chemin fait par les lumières des câbles, en radians. */
    var avance = 0f
    /** Où sont le Soleil et la Lune en ce moment. */
    var ciel by mutableStateOf(Ciel(heure()))
    /** La place de la pop-up à l'écran. */
    var bulle: Rect? = null

    companion object {
        val Garde = listSaver<Regard, Any>({ listOf(it.x, it.y, it.zoom, it.montre, it.liste, it.masque) }, { Regard(it[0] as Float, it[1] as Float, it[2] as Float, it[3] as Int, it[4] as String, it[5] as Boolean) })
    }
}

/**
 * Le globe et ses sujets, avec une pop-up à la fois. « France » et « Monde » partagent la même vue : le filtre ne change que les sujets
 * et, pour « France », ajoute une bordure autour de ses territoires. `liste` : ce qui distingue une liste de sujets d'une autre.
 */
@Composable
internal fun Carte(fiches: List<Fiche>, rubrique: Rubrique, liste: String, voyage: Voyage, onIss: () -> Unit, onFiche: (Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
    val contexte = LocalContext.current
    val densite = LocalDensity.current.density
    val pays = remember { lirePays(contexte.assets.open("pays.json").bufferedReader().use { it.readText() }) }
    val endroits = remember(fiches, rubrique) { fiches.map { endroit(it, rubrique, pays) } }
    val points = remember(endroits) { endroits.map { it.point } }
    val taille = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    val rayon = min(taille.width, taille.height) * PART_GLOBE
    val regard = rememberSaveable(saver = Regard.Garde) { Regard(points.firstOrNull()?.longitude?.toFloat() ?: 0f, 18f) }
    val anime = remember { Settings.Global.getFloat(contexte.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }
    val palier by remember { derivedStateOf { floor(log2(regard.zoom) * 2) } }
    val groupes = remember(points, palier, rayon) { reunir(points, Math.toDegrees((PROCHES * densite / (rayon * 2f.pow(palier / 2))).toDouble())) }
    /** Le point à l'écran, s'il est sur la face visible. */
    fun aEcran(i: Int): Offset? {
        val p = projeter(points[i], regard.x, regard.y)
        val r = rayon * regard.zoom
        return Offset(taille.width / 2 + p.x * r, taille.height / 2 - p.y * r).takeIf { p.z > FACE && it.dans(taille) }
    }
    fun tourner(dx: Float, dy: Float) {
        val degres = 57.3f / (rayon * regard.zoom)
        regard.x = tour(regard.x - dx * degres)
        regard.y = (regard.y + dy * degres).coerceIn(-85f, 85f)
    }
    fun distance(ou: Offset?) = ou?.let { (it - Offset(taille.width / 2, taille.height / 2)).getDistance() / densite }
    fun place(groupe: Int) = groupes.getOrNull(groupe)?.let { aEcran(it[0]) }

    val doigt = remember { Doigt() }
    val eclipse = remember(regard.ciel) { eclipse(regard.ciel) }
    val tour = remember(groupes, liste) {
        if (regard.liste != liste) { regard.liste = liste; regard.montre = -1 }
        Tour(groupes.size, groupes.indexOfFirst { regard.montre in it }).also { t ->
            doigt.horloge = 0
            doigt.dernier = if (doigt.dernier < 0) -1 else 0
            val centre = t.centrer(0) { distance(place(it)) }
            regard.montre = if (regard.masque) -1 else groupes.getOrNull(centre)?.first() ?: -1
        }
    }
    val image by rememberUpdatedState { secondes: Float, repos: Long ->
        if (!doigt.pose && doigt.elan != Offset.Zero) {
            tourner(doigt.elan.x * secondes, doigt.elan.y * secondes)
            doigt.elan *= exp(-3f * secondes)
            if (doigt.elan.getDistance() < 20f) doigt.elan = Offset.Zero
        }
        // Le Soleil avance d'un degré en quatre minutes : le recalculer toutes les dix secondes suffit.
        if (doigt.horloge / 10_000 != doigt.soleil) { doigt.soleil = doigt.horloge / 10_000; regard.ciel = Ciel(heure()) }
        regard.instant = System.currentTimeMillis()
        if (anime) {
            regard.avance = (regard.avance + VITESSE_CABLES / max(1f, regard.zoom) * secondes) % ONDE
            regard.temps += secondes
            // La Terre tourne vers l'est : les pays défilent de gauche à droite. Elle s'arrête le temps de lire une pop-up touchée.
            if (!doigt.pose && repos > PAUSE && !tour.tient(doigt.horloge)) regard.x = tour(regard.x - ROTATION / max(1f, regard.zoom) * secondes)
        }
        regard.montre = if (regard.masque) -1 else groupes.getOrNull(tour.centrer(doigt.horloge) { distance(place(it)) })?.first() ?: -1
    }
    LaunchedEffect(tour, taille) {
        var avant = -1L
        while (true) withInfiniteAnimationFrameMillis { maintenant ->
            // Le temps ne compte que globe affiché ; un long arrêt ne le fait pas sauter.
            val ecoule = if (avant < 0) 0 else (maintenant - avant).coerceAtMost(100)
            avant = maintenant
            // Pendant le voyage vers l'ISS, la planète attend.
            if (voyage.parti) return@withInfiniteAnimationFrameMillis
            doigt.horloge += ecoule
            if (doigt.pose) doigt.dernier = doigt.horloge
            image(ecoule / 1000f, if (doigt.dernier < 0) Long.MAX_VALUE else doigt.horloge - doigt.dernier)
        }
    }
    val portee = 28 * densite
    val directs by rememberUpdatedState(onIss)
    // Les points se réunissent ou se séparent pendant un zoom : les gestes suivent ces changements sans être interrompus.
    val glisser by rememberUpdatedState { deplacement: Offset, zoom: Float ->
        tour.liberer()
        regard.zoom = (regard.zoom * zoom).coerceIn(ZOOM_MIN, ZOOM_MAX)
        tourner(deplacement.x, deplacement.y)
    }
    val toucher by rememberUpdatedState { ou: Offset ->
        val choisi = groupes.indices.filter { place(it)?.let { p -> (p - ou).getDistance() < portee } == true }.minByOrNull { (place(it)!! - ou).getDistance() }
        val milieu = Offset(taille.width / 2, taille.height / 2)
        val station = poses(regard, rayon, taille.width, taille.height, densite).any { it.satellite == Satellite.ISS && it.touche(ou - milieu, rayon * regard.zoom, portee) }
        when {
            choisi != null -> { regard.masque = false; regard.montre = groupes[tour.choisir(choisi, doigt.horloge)].first() }
            // Un point d'actualité sous le doigt passe avant la station.
            station -> directs()
            else -> { regard.masque = true; regard.montre = -1; tour.liberer() }
        }
    }
    var coin by remember { mutableStateOf(Offset.Zero) }
    val viser by rememberUpdatedState { retour: Boolean ->
        fun station() = poses(regard, rayon, taille.width, taille.height, densite).firstOrNull { it.satellite == Satellite.ISS }
        if (retour) {
            regard.instant = System.currentTimeMillis()
            regard.zoom = regard.zoom.coerceAtMost(1.5f)
            regard.masque = true
            regard.montre = -1
            doigt.elan = Offset.Zero
            doigt.dernier = doigt.horloge
            if ((station()?.z ?: -1f) < 0.35f) {
                val dessous = Satellite.ISS.survole(regard.instant)
                regard.x = tour(dessous.longitude.toFloat() - 24)
                regard.y = (dessous.latitude.toFloat() - 14).coerceIn(-85f, 85f)
            }
        }
        val r = rayon * regard.zoom
        station()?.let { Approche(coin.x + taille.width / 2 + it.x * r, coin.y + taille.height / 2 - it.y * r, it.rayon, it.axes, projeter(regard.ciel.soleil, regard.x, regard.y).let { s -> floatArrayOf(s.x, s.y, s.z) }) }
    }
    DisposableEffect(voyage) {
        voyage.viser = { viser(it) }
        onDispose { voyage.viser = null }
    }
    Box(
        Modifier.onGloballyPositioned { coin = it.positionInRoot(); voyage.bords = coin.y to coin.y + it.size.height }.fillMaxSize(),
    )
    Box(
        // Deux doigts zooment partout, même posés sur une pop-up ; celui qui reste ensuite déplace encore le globe.
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var pince = false
                do {
                    val geste = awaitPointerEvent(PointerEventPass.Initial)
                    if (geste.changes.count { it.pressed } > 1) pince = true
                    if (pince) {
                        glisser(geste.calculatePan(), geste.calculateZoom())
                        doigt.elan = Offset.Zero
                        doigt.dernier = doigt.horloge
                        geste.changes.forEach { it.consume() }
                    }
                } while (geste.changes.any { it.pressed })
            }
        },
    ) {
        Box(
            Modifier.fillMaxSize().semantics { contentDescription = "Globe des actualités"; customActions = listOf(CustomAccessibilityAction("Voir les directs de l’ISS") { directs(); true }) }
                .pointerInput(Unit) {
                    awaitPointerEventScope { while (true) doigt.pose = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
                }
                .pointerInput(Unit) {
                    var avant = 0L
                    detectTransformGestures { _, deplacement, zoom, _ ->
                        val instant = System.nanoTime()
                        val secondes = (instant - avant) / 1e9f
                        avant = instant
                        glisser(deplacement, zoom)
                        doigt.elan = if (zoom == 1f && secondes in 0.001f..0.1f) deplacement / secondes else Offset.Zero
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { ou -> toucher(ou) }
                },
        ) {
            val fond = MaterialTheme.colorScheme.background
            val encre = MaterialTheme.colorScheme.primary
            val couleurs = fiches.map { genre(it.categorie).surClair }
            AndroidView(::VueGlobe, Modifier.fillMaxSize()) { vue ->
                regard.temps // chaque image fait avancer les lumières des câbles
                val vol = voyage.vol
                // On s'approche : la planète grandit un peu, et ses points s'effacent.
                val r = rayon * regard.zoom * (1 + 0.9f * vol * vol)
                val reperes = if (vol > 0) emptyList() else groupes.map { groupe ->
                    val i = groupe[0]
                    val p = projeter(points[i], regard.x, regard.y)
                    val grosseur = (if (i == regard.montre) 10 else 7) + if (groupe.size > 1) 3 else 0
                    Repere3D(p.x * r, p.y * r, p.z, couleurs[i].red, couleurs[i].green, couleurs[i].blue, densite * grosseur, groupe.size)
                }
                vue.montrer(Scene(regard.x, regard.y, r, regard.zoom, reperes, rubrique == Rubrique.FRANCE, regard.avance, poses(regard, rayon, taille.width, taille.height, densite).filter { vol == 0f && !(voyage.parti && it.satellite == Satellite.ISS) }, regard.ciel, (1 - adoucir(0f, 0.25f, vol)).let { floatArrayOf(fond.red * it, fond.green * it, fond.blue * it) }))
            }
            val mesure = rememberTextMeasurer()
            Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - adoucir(0f, 0.15f, voyage.vol) }) {
                eclipse?.let { e ->
                    lignes(e, mesure) { ou ->
                        val p = projeter(ou, regard.x, regard.y)
                        val r = rayon * regard.zoom
                        Offset(taille.width / 2 + p.x * r, taille.height / 2 - p.y * r).takeIf { p.z > 0.05f }
                    }
                }
                satellites(regard, rayon, regard.temps, anime)
            }
        }
        val groupe = groupes.firstOrNull { it[0] == regard.montre }
        if (groupe != null) key(liste, groupe) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - adoucir(0f, 0.15f, voyage.vol) }) {
                Bulle(groupe.map { fiches[it] to endroits[it] }, taille, { aEcran(groupe[0]) }, { regard.bulle = it }, onTouche = { doigt.dernier = doigt.horloge; tour.tenir(doigt.horloge) }) { onFiche(groupe[it]) }
            }
        }
        if (eclipse != null) BandeauEclipse(eclipse, Modifier.align(Alignment.TopCenter).graphicsLayer { alpha = 1 - adoucir(0f, 0.15f, voyage.vol) }.padding(12.dp)) {
            // L'ombre de face ; pour la Lune, la vue recule et la montre à côté de la Terre.
            val vers = eclipse.centre ?: Point(-regard.ciel.lune.latitude, regard.ciel.lune.longitude + 180 + 30)
            if (eclipse.centre == null) regard.zoom = 0.6f
            regard.x = tour(vers.longitude.toFloat())
            regard.y = vers.latitude.toFloat().coerceIn(-85f, 85f)
            doigt.elan = Offset.Zero
            doigt.dernier = doigt.horloge
            regard.masque = true
            regard.montre = -1
        }
    }
}

private fun Offset.dans(taille: Size) = x in 0f..taille.width && y in 0f..taille.height

private class Doigt {
    var pose = false
    /** Millisecondes d'affichage du globe. */
    var horloge = 0L
    /** La dernière dizaine de secondes où la place du Soleil a été calculée. */
    var soleil = -1L
    /** Dernier instant où un doigt touchait le globe ; −1 : jamais. */
    var dernier = -1L
    /** En pixels par seconde, une fois le doigt levé. */
    var elan = Offset.Zero
}

/** La pop-up d'un endroit, au-dessus de son point, ou au-dessous s'il est trop haut. Un seul sujet : son résumé ; plusieurs : leur liste. Invisible tant que le point n'est pas en vue. */
@Composable
private fun Bulle(sujets: List<Pair<Fiche, Endroit>>, taille: Size, point: () -> Offset?, onPlace: (Rect?) -> Unit, onTouche: () -> Unit, onFiche: (Int) -> Unit) {
    val apparition = remember { Animatable(0f) }
    LaunchedEffect(Unit) { apparition.animateTo(1f, tween(250)) }
    val fond = MaterialTheme.colorScheme.background
    val encre = MaterialTheme.colorScheme.primary
    val texte = LocalTextStyle.current.copy(color = encre, shadow = Shadow(fond, blurRadius = 12f))
    DisposableEffect(Unit) { onDispose { onPlace(null) } }
    var haut by remember { mutableFloatStateOf(0f) }
    var hauteur by remember { mutableFloatStateOf(0f) }
    Canvas(Modifier.fillMaxSize()) {
        val p = point() ?: Offset.Unspecified
        if (p.isSpecified && hauteur > 0) {
            val attache = Offset(p.x, if (haut > p.y) haut else haut + hauteur)
            val rayon = 12.dp.toPx()
            val depart = if (haut > p.y) p.y + rayon else p.y - rayon
            drawLine(Color.White, Offset(p.x, depart), attache, 2.dp.toPx(), alpha = apparition.value)
        }
    }
    val touche by rememberUpdatedState(onTouche)
    Box(
        Modifier
            .layout { mesurable, contraintes ->
                val marge = 12.dp.roundToPx()
                val ecart = 26.dp.toPx()
                val bulle = mesurable.measure(contraintes.copy(minWidth = 0, minHeight = 0, maxWidth = min(contraintes.maxWidth - 2 * marge, 300.dp.roundToPx())))
                layout(taille.width.roundToInt(), taille.height.roundToInt()) {
                    val p = point() ?: return@layout onPlace(null)
                    val bas = taille.height - bulle.height - marge
                    val x = (p.x - bulle.width / 2f).coerceIn(marge.toFloat(), max(marge.toFloat(), taille.width - bulle.width - marge))
                    val y = if (p.y - ecart - bulle.height >= marge) p.y - ecart - bulle.height else min(p.y + ecart, bas)
                    haut = y
                    hauteur = bulle.height.toFloat()
                    onPlace(Rect(Offset(x, y), Size(bulle.width.toFloat(), bulle.height.toFloat())))
                    bulle.place(x.roundToInt(), y.roundToInt())
                }
            }
            .graphicsLayer { alpha = apparition.value }
            .clip(FORME_BULLE).background(fond.copy(alpha = voile(LocalSombre.current))).border(1.dp, encre.copy(alpha = 0.25f), FORME_BULLE)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); touche() } } }
            .widthIn(min = 200.dp),
    ) {
        if (sujets.size == 1) SeulSujet(sujets[0].first, sujets[0].second.nom, texte) { onFiche(0) } else ListeSujets(sujets, texte, onFiche)
    }
}

@Composable
private fun SeulSujet(fiche: Fiche, lieu: String, texte: TextStyle, onClic: () -> Unit) = Row(
    Modifier.clickable(onClickLabel = "Lire l’article", onClick = onClic).semantics(mergeDescendants = true) {}.padding(12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Photo(fiche, Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)), null)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(lieu, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, style = texte, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(fiche.titre, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, style = texte, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(fiche.enBref, fontSize = 13.sp, lineHeight = 17.sp, style = texte, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Une ligne par sujet ; au-delà de trois environ, la liste défile. */
@Composable
private fun ListeSujets(sujets: List<Pair<Fiche, Endroit>>, texte: TextStyle, onFiche: (Int) -> Unit) = Column(Modifier.fillMaxWidth()) {
    val lieux = sujets.map { it.second.nom }.distinct()
    Text(
        (if (lieux.size == 1) lieux[0] else "${lieux[0]} et alentours") + " · ${sujets.size} actualités", Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
        fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, style = texte, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    Column(Modifier.heightIn(max = 210.dp).verticalScroll(rememberScrollState())) {
        sujets.forEachIndexed { i, (fiche, endroit) ->
            HorizontalDivider(color = texte.color.copy(alpha = 0.2f))
            Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "Lire l’article") { onFiche(i) }.semantics(mergeDescendants = true) {}.heightIn(min = 56.dp).padding(12.dp, 7.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Photo(fiche, Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)), null)
                Column {
                    if (lieux.size > 1) Text(endroit.nom, fontSize = 11.sp, lineHeight = 14.sp, style = texte, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(fiche.titre, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, style = texte, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
