package fr.sentinelle.ui

import android.opengl.GLES30
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import fr.sentinelle.donnees.Point
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Inclinaisons et durées d'un tour réelles, passées en accéléré (`ACCELERE`). `distance` : au centre de la Terre, rayon de la Terre 1 ;
 * l'écart est grossi pour les orbites basses et réduit pour les hautes, qui sortiraient de l'écran (en vrai : 1,07, 1,09, 4,2, 6,6 et 1,13).
 * `minutes` : la durée d'un tour. `noeud` : la longitude où l'orbite coupe l'équateur, choisie pour les séparer.
 * `taille` : rayon du modèle à l'écran, en dp, globe vu en entier ; l'ISS est la plus grande, comme en vrai.
 */
internal enum class Satellite(val inclinaison: Double, val minutes: Double, val distance: Float, val noeud: Double, val taille: Float) {
    ISS(51.6, 92.9, 1.24f, -40.0, 40f),
    STARLINK(53.0, 95.5, 1.15f, 150.0, 20f),
    GPS(55.0, 718.0, 1.42f, 60.0, 14f),
    /** Géostationnaire : il tourne avec la Terre, toujours au-dessus du même point de l'équateur (longitude approchée). */
    SYRACUSE(0.0, Double.POSITIVE_INFINITY, 1.5f, 25.0, 21f),
    CSO(98.6, 100.9, 1.19f, -130.0, 13f);

    /** Le point de la Terre qu'il survole. `temps` : secondes d'affichage ; `avance` : radians de plus sur son orbite. */
    fun survole(temps: Float, avance: Double = 0.0): Point {
        val tour = avance + if (minutes.isInfinite()) 0.0 else 2 * PI * temps * ACCELERE / (minutes * 60) + ordinal * 2.1
        val i = Math.toRadians(inclinaison)
        return Point(Math.toDegrees(asin(sin(i) * sin(tour))), tour((noeud + Math.toDegrees(atan2(cos(i) * sin(tour), cos(tour)))).mod(360.0).toFloat()).toDouble())
    }
}

/** L'ISS fait le tour de la Terre en 46 secondes. */
private const val ACCELERE = 120

/** Des antennes au sol, réparties sur toute la planète ; la plupart suivent vraiment des satellites. */
private val ANTENNES = listOf(
    Point(32.5, -106.6), Point(43.4, 1.5), Point(5.3, -52.8), Point(-35.4, 149.0), Point(21.6, -158.3), Point(-33.1, -70.7), Point(-25.9, 27.7), Point(13.3, 144.7),
    Point(64.8, -147.7), Point(78.2, 15.4), Point(-49.4, 70.2), Point(-17.6, -149.6), Point(-7.9, -14.4), Point(-7.3, 72.4), Point(36.0, 140.1), Point(13.0, 77.5),
    Point(37.9, -75.5), Point(45.9, 63.3), Point(1.4, 103.8), Point(-2.9, 40.2), Point(-29.0, 115.3), Point(-66.7, 140.0), Point(-77.8, 166.7), Point(27.8, -15.6),
)
/** Degrés entre le point survolé et l'antenne : au-delà, la liaison est coupée. */
private const val PORTEE = 38.0
private const val PORTEE_HAUTE = 58.0
/** Agrandissement à partir duquel les satellites s'effacent, puis celui où ils ont disparu. */
private const val PRES = 1.8f
private const val TROP_PRES = 3f

/** Un satellite à dessiner. `x`, `y`, `z` : sa position vue de face, rayon de la Terre 1 ; `axes` : ses trois axes, l'un après l'autre ; `rayon` en pixels. */
internal class Pose(val satellite: Satellite, val x: Float, val y: Float, val z: Float, val axes: FloatArray, val rayon: Float, val force: Float)

/** La distance au centre de la Terre : assez haut pour qu'aucune partie du satellite ne touche la planète. `rayon` : celui de la planète entière, en pixels. */
internal fun Satellite.altitude(rayon: Float, densite: Float) = max(distance, 1 + taille * densite / rayon)

private fun presence(zoom: Float) = ((TROP_PRES - zoom) / (TROP_PRES - PRES)).coerceIn(0f, 1f)

/** En dp. Les satellites grandissent avec la planète, un peu moins vite qu'elle. */
private fun grosseur(s: Satellite, zoom: Float) = s.taille * zoom.pow(0.7f)

/** 0 sous la pop-up, pour qu'elle reste lisible ; 1 à `marge` pixels d'elle. */
internal fun decouvert(ou: Offset, bulle: Rect?, marge: Float): Float {
    if (bulle == null) return 1f
    val x = maxOf(bulle.left - ou.x, ou.x - bulle.right, 0f)
    val y = maxOf(bulle.top - ou.y, ou.y - bulle.bottom, 0f)
    return (hypot(x, y) / marge).coerceIn(0f, 1f)
}

/**
 * La place et l'attitude des satellites. Chacun avance le long de son orbite, le dos vers le ciel ; il est penché et se balance lentement,
 * sans quoi, vu de dessus, il ne montrerait jamais ses ailes. `rayon` : celui de la planète, en pixels.
 */
internal fun poses(regard: Regard, rayon: Float, largeur: Float, hauteur: Float, densite: Float): List<Pose> {
    val force = presence(regard.zoom)
    if (force == 0f) return emptyList()
    val r = rayon * regard.zoom
    return Satellite.entries.map { s ->
        fun vu(avance: Double) = projeter(s.survole(regard.temps, avance), regard.x, regard.y).let { floatArrayOf(it.x, it.y, it.z) }
        val haut = vu(0.0)
        val suite = vu(0.01)
        val monte = (0..2).map { haut[it] * suite[it] }.sum()
        val avant = norme(FloatArray(3) { suite[it] - haut[it] * monte })
        val cote = croix(avant, haut)
        val penche = Math.toRadians(52 + 14 * sin(regard.temps * 0.35 + s.ordinal)).toFloat()
        val lacet = Math.toRadians(28 + 22 * sin(regard.temps * 0.22 + 2 * s.ordinal)).toFloat()
        // D'abord un quart de tour autour de la verticale, puis l'inclinaison autour de la route suivie.
        val y = FloatArray(3) { haut[it] * cos(penche) + cote[it] * sin(penche) }
        val travers = FloatArray(3) { cote[it] * cos(penche) - haut[it] * sin(penche) }
        val x = FloatArray(3) { avant[it] * cos(lacet) - travers[it] * sin(lacet) }
        val z = FloatArray(3) { avant[it] * sin(lacet) + travers[it] * cos(lacet) }
        val (px, py, pz) = s.altitude(rayon, densite).let { d -> haut.map { it * d } }
        val ou = Offset(largeur / 2 + px * r, hauteur / 2 - py * r)
        val taille = grosseur(s, regard.zoom) * densite
        Pose(s, px, py, pz, x + y + z, taille, force * (0.15f + 0.85f * decouvert(ou, regard.bulle, taille)))
    }
}

private fun norme(v: FloatArray) = hypot(hypot(v[0], v[1]), v[2]).coerceAtLeast(1e-9f).let { n -> FloatArray(3) { v[it] / n } }
private fun croix(a: FloatArray, b: FloatArray) = floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

private val DESCEND = Color(0xFF43D9E8)
private val MONTE = Color(0xFF6FE3A5)

/** Les données échangées entre les satellites et le sol ; les satellites eux-mêmes sont dessinés par `DessinSatellites`. `temps` : secondes d'affichage ; `mouvement` : faux si les animations sont coupées. */
internal fun DrawScope.satellites(regard: Regard, rayon: Float, temps: Float, mouvement: Boolean) {
    val force = presence(regard.zoom)
    if (force == 0f) return
    val r = rayon * regard.zoom
    fun aEcran(p: Point, distance: Float): Pair<Offset, Float> {
        val v = projeter(p, regard.x, regard.y)
        return Offset(center.x + v.x * r * distance, center.y - v.y * r * distance) to v.z
    }
    for (s in Satellite.entries) {
        val dessous = s.survole(temps)
        val (ou, profondeur) = aEcran(dessous, s.altitude(rayon, density))
        // Pas de liaison depuis l'autre côté de la Terre.
        val vu = (profondeur / 0.2f).coerceIn(0f, 1f)
        if (vu == 0f) continue
        val portee = if (s == Satellite.GPS || s == Satellite.SYRACUSE) PORTEE_HAUTE else PORTEE
        for ((n, antenne) in ANTENNES.withIndex()) {
            val lien = ((portee - ecart(dessous, antenne)) / (portee * 0.3)).coerceIn(0.0, 1.0).toFloat()
            val (sol, face) = aEcran(antenne, 1f)
            val visible = force * vu * lien * (face / 0.2f).coerceIn(0f, 1f)
            if (visible <= 0.02f) continue
            drawLine(DESCEND, ou, sol, 0.6.dp.toPx(), alpha = 0.1f * visible)
            drawCircle(DESCEND, 1.2.dp.toPx(), sol, alpha = 0.3f * visible)
            if (!mouvement) continue
            val vague = (temps * 0.7f + n * 0.37f) % 1f
            drawCircle(DESCEND, (1.5f + 5 * vague).dp.toPx(), sol, alpha = 0.18f * (1 - vague) * visible, style = androidx.compose.ui.graphics.drawscope.Stroke(0.6.dp.toPx()))
            for (k in 0 until 2) {
                val avance = (temps * 0.3f + k / 2f + n * 0.21f) % 1f
                // Les données descendent, et des ordres montent.
                for ((couleur, part) in listOf(DESCEND to avance, MONTE to 1 - (avance + 0.17f) % 1f)) {
                    val p = Offset(ou.x + (sol.x - ou.x) * part, ou.y + (sol.y - ou.y) * part)
                    drawCircle(couleur, 0.9.dp.toPx(), p, alpha = 0.55f * visible)
                }
            }
        }
    }
}

/** `assets/satellites.bin`, fabriqué par `outils/satellites.py` : pour chaque satellite, le nombre de sommets, puis `SOMMET` octets par sommet. */
internal class Modeles(octets: ByteArray) {
    val tampon: ByteBuffer = ByteBuffer.allocateDirect(octets.size).order(ByteOrder.nativeOrder()).put(octets).also { it.rewind() }
    /** Pour chaque satellite : où commencent ses sommets, et combien il en a. */
    val places: List<Pair<Int, Int>>

    init {
        val lecture = ByteBuffer.wrap(octets).order(ByteOrder.LITTLE_ENDIAN)
        var place = 0
        places = Satellite.entries.map {
            val nombre = lecture.getInt(place)
            (place + 4 to nombre).also { place += 4 + nombre * SOMMET }
        }
        require(place == octets.size) { "satellites.bin : taille inattendue" }
    }

    companion object { const val SOMMET = 16 }
}

/** Les satellites en trois dimensions, éclairés, cachés par la Terre quand ils passent derrière. À créer et à utiliser par la puce graphique seulement. */
internal class DessinSatellites(modeles: Modeles) {
    private val programme = programme(SOMMETS_SATELLITES, PIXELS_SATELLITES)
    private val objets = IntArray(Satellite.entries.size).also { GLES30.glGenVertexArrays(it.size, it, 0) }
    private val nombres = modeles.places.map { it.second }

    init {
        val tampon = IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, tampon)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, modeles.tampon.capacity(), modeles.tampon, GLES30.GL_STATIC_DRAW)
        for ((i, place) in modeles.places.withIndex()) {
            GLES30.glBindVertexArray(objets[i])
            for (n in 0..2) GLES30.glEnableVertexAttribArray(n)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_SHORT, true, Modeles.SOMMET, place.first)
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_BYTE, true, Modeles.SOMMET, place.first + 8)
            GLES30.glVertexAttribPointer(2, 3, GLES30.GL_UNSIGNED_BYTE, true, Modeles.SOMMET, place.first + 12)
        }
        GLES30.glBindVertexArray(0)
    }

    fun dessiner(s: Scene, largeur: Int, hauteur: Int) {
        if (programme == 0 || s.satellites.isEmpty()) return
        fun place(nom: String) = GLES30.glGetUniformLocation(programme, nom)
        GLES30.glUseProgram(programme)
        GLES30.glUniform2f(place("ecran"), largeur.toFloat(), hauteur.toFloat())
        GLES30.glUniform1f(place("terre"), s.rayon)
        GLES30.glUniform3fv(place("soleil"), 1, s.lumiere, 0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        for (pose in s.satellites.sortedBy { it.z }) {
            GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
            GLES30.glUniform4f(place("lieu"), pose.x * s.rayon, pose.y * s.rayon, pose.z, pose.rayon)
            GLES30.glUniformMatrix3fv(place("axes"), 1, false, pose.axes, 0)
            GLES30.glUniform1f(place("force"), pose.force)
            GLES30.glBindVertexArray(objets[pose.satellite.ordinal])
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, nombres[pose.satellite.ordinal])
        }
        GLES30.glBindVertexArray(0)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
    }
}

private const val SOMMETS_SATELLITES = """#version 300 es
precision highp float;
layout(location = 0) in vec3 position;
layout(location = 1) in vec3 normale;
layout(location = 2) in vec3 teinte;
uniform vec2 ecran;
uniform vec4 lieu;
uniform mat3 axes;
out vec3 n, c;
out vec2 p;
void main() {
    vec3 v = axes * position;
    n = axes * normale;
    c = teinte;
    p = lieu.xy + v.xy * lieu.w;
    gl_Position = vec4(p / ecran * 2., -v.z * .9, 1.);
}
"""

private const val PIXELS_SATELLITES = """#version 300 es
precision highp float;
in vec3 n, c;
in vec2 p;
uniform vec4 lieu;
uniform vec3 soleil;
uniform float terre, force;
out vec4 sortie;
void main() {
    // Derrière la Terre, tout ce qu'elle couvre est caché ; devant, rien.
    float vu = lieu.z < 0. ? clamp(length(p) - terre + .5, 0., 1.) : 1.;
    if (vu == 0.) discard;
    vec3 m = normalize(n);
    float jour = max(0., dot(m, soleil));
    float reflet = pow(max(0., dot(m, normalize(soleil + vec3(0., 0., 1.001)))), 24.);
    // Du côté de la nuit, une lumière douce garde le satellite visible.
    float douce = max(0., dot(m, normalize(vec3(-.5, .6, .65))));
    vec3 t = c * (.9 * jour + .75 * douce + vec3(.42, .46, .54) + .12 * max(0., -m.y)) + .5 * reflet * c * c;
    sortie = vec4(min(t, 1.), 1.) * force * vu;
}
"""
