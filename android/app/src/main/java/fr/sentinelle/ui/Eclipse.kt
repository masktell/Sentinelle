package fr.sentinelle.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.sentinelle.donnees.Point
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Une éclipse en cours. `part` : la part du Soleil cachée là où elle est la plus forte, ou la part de la Lune dans l'ombre.
 * `centre` : cet endroit de la Terre, pour une éclipse de Soleil. `lignes` : autour de lui, les endroits où 75, 50 et 25 % du Soleil sont cachés ;
 * nul là où la ligne s'interrompt, au lever ou au coucher du Soleil.
 */
internal class Eclipse(val nom: String, val detail: String, val part: Double, val centre: Point?, val lignes: Map<Int, List<Point?>>) {
    /** Arrondi vers le bas : « 100 % » n'est dit que si tout est caché. */
    val pourcentage get() = floor(part * 100 + 1e-6).toInt()
}

/** En rayons de la Terre, comme dans les programmes de la puce graphique (`ECLIPSE`, dans `Ciel.kt`). */
private const val LUNE = 0.2725
private const val SOLEIL = 109.1
private const val TERRE_ET_AIR = 1.01

private class Vecteur(val x: Double, val y: Double, val z: Double) {
    operator fun plus(v: Vecteur) = Vecteur(x + v.x, y + v.y, z + v.z)
    operator fun minus(v: Vecteur) = Vecteur(x - v.x, y - v.y, z - v.z)
    operator fun times(k: Double) = Vecteur(x * k, y * k, z * k)
    fun fois(v: Vecteur) = x * v.x + y * v.y + z * v.z
    fun croix(v: Vecteur) = Vecteur(y * v.z - z * v.y, z * v.x - x * v.z, x * v.y - y * v.x)
    fun longueur() = sqrt(fois(this))
    fun unite() = this * (1 / longueur())
    fun point() = Point(Math.toDegrees(asin(y.coerceIn(-1.0, 1.0))), Math.toDegrees(atan2(x, z)))
}

private fun vecteur(p: Point, distance: Double): Vecteur {
    val (phi, lambda) = Math.toRadians(p.latitude) to Math.toRadians(p.longitude)
    return Vecteur(cos(phi) * sin(lambda), sin(phi), cos(phi) * cos(lambda)) * distance
}

/** La part d'un disque de rayon 1 que couvre un disque de rayon `k` dont le centre est à la distance `d`. */
internal fun couverte(d: Double, k: Double): Double {
    if (k <= 0 || d >= 1 + k) return 0.0
    if (d <= abs(1 - k)) return minOf(1.0, k * k)
    val s = acos(((d * d + 1 - k * k) / (2 * d)).coerceIn(-1.0, 1.0))
    val t = acos(((d * d + k * k - 1) / (2 * d * k)).coerceIn(-1.0, 1.0))
    return ((s + k * k * t - 0.5 * sqrt(((1 + k - d) * (d + k - 1) * (d + 1 - k) * (d + k + 1)).coerceAtLeast(0.0))) / PI).coerceIn(0.0, 1.0)
}

/** L'éclipse visible en ce moment quelque part sur la Terre ; nul s'il n'y en a pas. */
internal fun eclipse(ciel: Ciel): Eclipse? {
    val lune = vecteur(ciel.lune, ciel.eloignement)
    val soleil = vecteur(ciel.soleil, ciel.eloignementSoleil)
    val alignement = lune.unite().fois(soleil.unite())
    return if (alignement > 0.999) deSoleil(lune, soleil) else if (alignement < -0.999) deLune(lune, soleil, ciel.eloignement / ciel.eloignementSoleil) else null
}

private fun deSoleil(lune: Vecteur, soleil: Vecteur): Eclipse? {
    /** La part du Soleil cachée vue d'ici, et le rayon de la Lune rapporté à celui du Soleil. */
    fun vue(ou: Vecteur): Pair<Double, Double> {
        val (a, b) = (lune - ou) to (soleil - ou)
        val disque = SOLEIL / b.longueur()
        val k = LUNE / a.longueur() / disque
        return couverte(a.unite().croix(b.unite()).longueur() / disque, k) to k
    }
    val axe = (lune - soleil).unite()
    val pied = lune - axe * lune.fois(axe) // le point de l'axe de l'ombre le plus proche du centre de la Terre
    val touche = pied.longueur() < 1
    val centre = if (touche) pied - axe * sqrt(1 - pied.fois(pied)) else pied.unite()
    val (part, k) = vue(centre)
    if (part < 0.005) return null
    val est = centre.croix(if (abs(centre.y) < 0.9) Vecteur(0.0, 1.0, 0.0) else Vecteur(1.0, 0.0, 0.0)).unite()
    val nord = centre.croix(est)
    fun ici(angle: Double, loin: Double) = centre * cos(loin) + (est * cos(angle) + nord * sin(angle)) * sin(loin)
    fun jour(ou: Vecteur) = ou.fois(soleil.unite()) >= 0
    val lignes = listOf(75, 50, 25).filter { part * 100 > it + 1 }.associateWith { seuil ->
        (0..90).map { n ->
            val angle = 2 * PI * n / 90
            var (dedans, dehors) = 0.0 to PI / 2
            repeat(16) {
                val milieu = (dedans + dehors) / 2
                val ou = ici(angle, milieu)
                if (jour(ou) && vue(ou).first * 100 > seuil) dedans = milieu else dehors = milieu
            }
            ici(angle, dehors).takeIf { jour(it) }?.point()
        }
    }
    val nom = "Éclipse de Soleil " + if (!touche) "partielle" else if (k >= 1) "totale" else "annulaire"
    return Eclipse(nom, "du Soleil caché au cœur de l’ombre", part, centre.point(), lignes)
}

private fun deLune(lune: Vecteur, soleil: Vecteur, rapport: Double): Eclipse? {
    val ecart = lune.croix(soleil.unite()).longueur() / LUNE
    val ombre = couverte(ecart, (TERRE_ET_AIR - (SOLEIL - TERRE_ET_AIR) * rapport) / LUNE)
    if (ombre >= 0.005) return Eclipse("Éclipse de Lune " + if (ombre > 0.9999) "totale" else "partielle", "de la Lune dans l’ombre de la Terre", ombre, null, emptyMap())
    val penombre = couverte(ecart, (TERRE_ET_AIR + (SOLEIL + TERRE_ET_AIR) * rapport) / LUNE)
    return if (penombre < 0.005) null else Eclipse("Éclipse de Lune par la pénombre", "de la Lune à peine voilés", penombre, null, emptyMap())
}

private val OR = Color(0xFFFFD27A)

/** Les lignes de 25, 50 et 75 % autour de l'ombre, avec leur pourcentage, et celui du centre. `place` : d'un point de la Terre à l'écran, nul s'il est caché. */
internal fun DrawScope.lignes(eclipse: Eclipse, mesure: TextMeasurer, place: (Point) -> Offset?) {
    val style = TextStyle(color = OR, fontSize = 11.sp, fontWeight = FontWeight.Bold, shadow = Shadow(Color.Black, blurRadius = 8f))
    fun ecrire(texte: String, ou: Offset) {
        val mot = mesure.measure(texte, style)
        drawText(mot, topLeft = Offset(ou.x - mot.size.width / 2f, ou.y - mot.size.height / 2f))
    }
    for ((seuil, points) in eclipse.lignes) {
        val places = points.map { p -> p?.let(place) }
        val trace = Path()
        var suite = false
        for (ou in places) {
            if (ou != null) if (suite) trace.lineTo(ou.x, ou.y) else trace.moveTo(ou.x, ou.y)
            suite = ou != null
        }
        drawPath(trace, OR, alpha = 0.7f, style = Stroke(1.dp.toPx()))
        places.filterNotNull().filter { it.x in 0f..size.width && it.y in 0f..size.height }.maxByOrNull { it.y }?.let { ecrire("$seuil %", it + Offset(0f, 8.dp.toPx())) }
    }
    eclipse.centre?.let(place)?.let { ecrire("${eclipse.pourcentage} %", it) }
}

/** L'éclipse en cours : son nom, son pourcentage et l'astre entamé d'autant. Un toucher tourne la vue vers elle. */
@Composable
internal fun BandeauEclipse(eclipse: Eclipse, modifier: Modifier = Modifier, onClic: () -> Unit) {
    val forme = RoundedCornerShape(16.dp)
    Row(
        modifier.clip(forme).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)).border(1.dp, OR.copy(alpha = 0.45f), forme)
            .clickable(onClickLabel = "Voir l’éclipse", onClick = onClic).semantics(mergeDescendants = true) {}.padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(30.dp)) {
            val r = size.minDimension / 2
            val deSoleil = eclipse.centre != null
            val disque = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, r)) }
            drawPath(disque, if (deSoleil) Color(0xFFFFC94D) else Color(0xFFD9DADF))
            // Le disque qui cache est placé pour couvrir la bonne part ; en anneau, il est un peu plus petit.
            val anneau = eclipse.nom.endsWith("annulaire")
            val k = if (anneau) sqrt(eclipse.part) else 1.0
            var (pres, loin) = 0.0 to 2.0
            repeat(20) { val d = (pres + loin) / 2; if (couverte(d, k) > eclipse.part) pres = d else loin = d }
            val decalage = if (anneau) 0f else loin.toFloat() * r
            clipPath(disque) { drawCircle(if (deSoleil) Color(0xFF14151A) else Color(0xFF8A3A1E), r * k.toFloat(), center + Offset(decalage * 0.8f, -decalage * 0.6f)) }
            drawCircle(OR, r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()), alpha = 0.8f)
        }
        Column {
            Text(eclipse.nom, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
            Text("${eclipse.pourcentage} % ${eclipse.detail}", fontSize = 13.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
