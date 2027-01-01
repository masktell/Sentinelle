package fr.sentinelle.ui

import android.graphics.Bitmap
import android.opengl.GLES30
import fr.sentinelle.donnees.Point
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Le Soleil et la Lune à un instant : l'endroit de la Terre où chacun est au zénith. `eloignement` : de la Lune, et `eloignementSoleil`, en rayons de la Terre. `pole` : sous le pôle nord de l'écliptique, vers lequel pointe à peu près le nord de la Lune. */
internal class Ciel(val soleil: Point, val lune: Point, val eloignement: Double, val eloignementSoleil: Double, val pole: Point) {
    constructor(instant: Long) : this(soleil(instant), lune(instant), eloignement(instant), eloignementSoleil(instant), Point(90 - INCLINAISON, (270 - rotation(instant) + 180).mod(360.0) - 180))
}

/** L'heure du ciel, en millisecondes depuis 1970. */
internal var heure: () -> Long = System::currentTimeMillis

/** En rayons de la Terre. */
private const val DISTANCE_SOLEIL = 23_454.8
private const val DISTANCE_LUNE = 60.3
/** De l'axe de la Terre, en degrés. */
private const val INCLINAISON = 23.439

private fun siecles(instant: Long) = (instant / 86_400_000.0 - 10_957.5) / 36_525
/** L'angle dont la Terre a tourné sous les étoiles, en degrés. */
private fun rotation(instant: Long) = (280.46061837 + 360.98564736629 * (instant / 86_400_000.0 - 10_957.5)).mod(360.0)
private fun sinus(degres: Double) = sin(Math.toRadians(degres))
private fun cosinus(degres: Double) = cos(Math.toRadians(degres))

/**
 * Les principales oscillations de la Lune (Jean Meeus, Astronomical Algorithms, chapitre 47) : quatre multiplicateurs, pour l'écart avec le Soleil,
 * l'anomalie du Soleil, celle de la Lune et sa distance au nœud, puis l'effet sur la longitude, en millionièmes de degré, et sur la distance, en mètres.
 */
private val LONGITUDES = intArrayOf(
    0, 0, 1, 0, 6288774, -20905355, 2, 0, -1, 0, 1274027, -3699111, 2, 0, 0, 0, 658314, -2955968, 0, 0, 2, 0, 213618, -569925,
    0, 1, 0, 0, -185116, 48888, 0, 0, 0, 2, -114332, -3149, 2, 0, -2, 0, 58793, 246158, 2, -1, -1, 0, 57066, -152138, 2, 0, 1, 0, 53322, -170733,
    2, -1, 0, 0, 45758, -204586, 0, 1, -1, 0, -40923, -129620, 1, 0, 0, 0, -34720, 108743, 0, 1, 1, 0, -30383, 104755, 2, 0, 0, -2, 15327, 10321,
    0, 0, 1, 2, -12528, 0, 0, 0, 1, -2, 10980, 79661, 4, 0, -1, 0, 10675, -34782, 0, 0, 3, 0, 10034, -23210, 4, 0, -2, 0, 8548, -21636,
    2, 1, -1, 0, -7888, 24208, 2, 1, 0, 0, -6766, 30824, 1, 0, -1, 0, -5163, -8379, 1, 1, 0, 0, 4987, -16675, 2, -1, 1, 0, 4036, -12831,
    2, 0, 2, 0, 3994, -10445, 4, 0, 0, 0, 3861, -11650, 2, 0, -3, 0, 3665, 14403, 0, 1, -2, 0, -2689, -7003, 2, 0, -1, 2, -2602, 0,
    2, -1, -2, 0, 2390, 10056, 1, 0, 1, 0, -2348, 6322, 2, -2, 0, 0, 2236, -9884, 0, 1, 2, 0, -2120, 5751, 0, 2, 0, 0, -2069, 0,
    2, -2, -1, 0, 2048, -4950, 2, 0, 1, -2, -1773, 4130, 2, 0, 0, 2, -1595, 0,
)
/** De même pour la latitude. */
private val LATITUDES = intArrayOf(
    0, 0, 0, 1, 5128122, 0, 0, 1, 1, 280602, 0, 0, 1, -1, 277693, 2, 0, 0, -1, 173237, 2, 0, -1, 1, 55413, 2, 0, -1, -1, 46271, 2, 0, 0, 1, 32573,
    0, 0, 2, 1, 17198, 2, 0, 1, -1, 9266, 0, 0, 2, -1, 8822, 2, -1, 0, -1, 8216, 2, 0, -2, -1, 4324, 2, 0, 1, 1, 4200, 2, 1, 0, -1, -3359,
    2, -1, -1, 1, 2463, 2, -1, 0, 1, 2211, 2, -1, -1, -1, 2065,
)
/** L'horloge des astronomes avance sur l'heure universelle, car la Terre tourne un peu moins vite que prévu. */
private const val AVANCE = 70_000L // millisecondes
private const val RAYON_TERRE = 6378.137 // km

/** Longitude et latitude de la Lune sur l'écliptique, en degrés, et sa distance en rayons de la Terre. */
private fun orbiteLune(instant: Long): Triple<Double, Double, Double> {
    val t = siecles(instant + AVANCE)
    val moyenne = 218.3164477 + 481_267.88123421 * t
    val angles = doubleArrayOf(297.8501921 + 445_267.1114034 * t, 357.5291092 + 35_999.0502909 * t, 134.9633964 + 477_198.8675055 * t, 93.2720950 + 483_202.0175233 * t)
    fun angle(table: IntArray, i: Int) = (0..3).sumOf { table[i + it] * angles[it] }
    val longitudes = LONGITUDES.indices step 6
    val longitude = moyenne + (longitudes.sumOf { LONGITUDES[it + 4] * sinus(angle(LONGITUDES, it)) } + 3958 * sinus(119.75 + 131.849 * t) + 1962 * sinus(moyenne - angles[3])) / 1e6
    val latitude = ((LATITUDES.indices step 5).sumOf { LATITUDES[it + 4] * sinus(angle(LATITUDES, it)) } - 2235 * sinus(moyenne)) / 1e6
    return Triple(longitude, latitude, (385_000.56 + longitudes.sumOf { LONGITUDES[it + 5] * cosinus(angle(LONGITUDES, it)) } / 1e3) / RAYON_TERRE)
}

/** L'endroit de la Terre où la Lune est au zénith, à deux centièmes de degré près : l'ombre d'une éclipse tombe ainsi au bon endroit. */
internal fun lune(instant: Long): Point {
    val (longitude, latitude) = orbiteLune(instant)
    val (x, y, z) = Triple(cosinus(latitude) * cosinus(longitude), cosinus(latitude) * sinus(longitude), sinus(latitude))
    val (est, nord) = (y * cosinus(INCLINAISON) - z * sinus(INCLINAISON)) to (y * sinus(INCLINAISON) + z * cosinus(INCLINAISON))
    return Point(Math.toDegrees(asin(nord)), (Math.toDegrees(atan2(est, x)) - rotation(instant) + 180).mod(360.0) - 180)
}

/** Du centre de la Terre à celui de la Lune, en rayons de la Terre. */
internal fun eloignement(instant: Long) = orbiteLune(instant).third

/** Du centre de la Terre à celui du Soleil, en rayons de la Terre : il est plus proche en janvier qu'en juillet. */
internal fun eloignementSoleil(instant: Long): Double {
    val anomalie = 357.529 + 35_999.05 * siecles(instant)
    return DISTANCE_SOLEIL * (1.00014 - 0.01671 * cosinus(anomalie) - 0.00014 * cosinus(2 * anomalie))
}

/** Un astre à l'écran : sa place depuis le centre de la Terre (y vers le haut) et son rayon, en pixels. `vers` : la direction de l'astre à l'œil. */
internal class Astre(val x: Float, val y: Float, val rayon: Float, val vers: FloatArray)

/** La focale de l'appareil qui voit le ciel, en largeurs d'écran : environ 80 degrés d'un bord à l'autre. */
private const val FOCALE = 0.6f
/** Le rayon de la Lune et du Soleil à l'écran, en dp : égaux, comme vus de la Terre, mais agrandis une douzaine de fois pour qu'on les reconnaisse. */
private const val TAILLE_ASTRE = 12f

/**
 * L'astre tel que le voit un appareil photo tourné vers le centre de la Terre, à l'endroit d'où elle aurait la taille affichée.
 * La Lune et le Soleil sont à leur vraie distance : ils restent loin derrière la Terre, qui les cache souvent. Nul s'il est derrière l'appareil.
 * `terre` : le rayon de la Terre, `focale` et `rayon` en pixels.
 */
internal fun placer(sous: Point, distance: Double, longitude: Float, latitude: Float, terre: Float, focale: Float, rayon: Float): Astre? {
    val p = projeter(sous, longitude, latitude)
    val recul = hypot(focale, terre) / terre // en rayons de la Terre
    val (x, y, z) = Triple((p.x * distance).toFloat(), (p.y * distance).toFloat(), recul - (p.z * distance).toFloat())
    if (z <= 0) return null
    val loin = sqrt(x * x + y * y + z * z)
    return Astre(focale * x / z, focale * y / z, rayon, floatArrayOf(-x / loin, -y / loin, z / loin)).takeIf { z > 0.2f * loin }
}

/** Le Soleil et la Lune dans le ciel, derrière la Terre. À créer et à utiliser par la puce graphique seulement. */
internal class DessinCiel(image: Bitmap) {
    private val programme = programme(SOMMETS, PIXELS_CIEL)
    private val carte = envoyer(image)

    fun dessiner(s: Scene, largeur: Int, hauteur: Int, densite: Float) {
        if (programme == 0) return
        val focale = FOCALE * minOf(largeur, hauteur)
        val rayon = TAILLE_ASTRE * densite
        fun voir(sous: Point, distance: Double, taille: Float, autour: Float) = placer(sous, distance, s.longitude, s.latitude, s.rayon, focale, taille)
            ?.takeIf { it.x in -largeur / 2f - autour..largeur / 2f + autour && it.y in -hauteur / 2f - autour..hauteur / 2f + autour }
        val soleil = voir(s.ciel.soleil, s.ciel.eloignementSoleil, rayon, HALO * rayon)
        val lune = voir(s.ciel.lune, s.ciel.eloignement, rayon * (DISTANCE_LUNE / s.ciel.eloignement).toFloat(), rayon)
        if (soleil == null && lune == null) return
        fun place(nom: String) = GLES30.glGetUniformLocation(programme, nom)
        GLES30.glUseProgram(programme)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, carte)
        GLES30.glUniform1i(place("carte"), 0)
        GLES30.glUniform2f(place("centre"), largeur / 2f, hauteur / 2f)
        GLES30.glUniform1f(place("terre"), s.rayon)
        GLES30.glUniform3fv(place("lumiere"), 1, s.lumiere, 0)
        GLES30.glUniform3fv(place("place"), 1, s.lune, 0)
        GLES30.glUniform1f(place("loinSoleil"), s.ciel.eloignementSoleil.toFloat())
        GLES30.glUniform3f(place("soleil"), soleil?.x ?: 0f, soleil?.y ?: 0f, soleil?.rayon ?: 0f)
        GLES30.glUniform3f(place("lune"), lune?.x ?: 0f, lune?.y ?: 0f, lune?.rayon ?: 0f)
        if (lune != null) {
            val droite = norme(croix(floatArrayOf(0f, 1f, 0f), lune.vers))
            GLES30.glUniformMatrix3fv(place("vue"), 1, false, droite + croix(lune.vers, droite) + lune.vers, 0)
            GLES30.glUniformMatrix3fv(place("axes"), 1, false, axesLune(s.ciel, s.longitude, s.latitude), 0)
        }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
    }
}

/** Les axes de la Lune vus de face : vers la Terre, à qui elle montre toujours le même côté ; vers son est ; vers son nord. */
internal fun axesLune(ciel: Ciel, longitude: Float, latitude: Float): FloatArray {
    fun vu(p: Point) = projeter(p, longitude, latitude).let { floatArrayOf(it.x, it.y, it.z) }
    val face = vu(ciel.lune).let { v -> FloatArray(3) { -v[it] } }
    val est = norme(croix(vu(ciel.pole), face))
    return face + est + croix(face, est)
}

/** Jusqu'où porte la lueur du Soleil, en rayons du Soleil. */
private const val HALO = 14

/**
 * Les éclipses, communes à la Terre et à la Lune, d'après les vraies tailles et distances, en rayons de la Terre.
 * `cachee` : la part du Soleil que cache un astre de rayon `rayon` placé en `astre`, vu du point `ou`. Elle donne la pénombre, l'ombre et l'éclipse en anneau.
 */
internal const val ECLIPSE = """
float cachee(vec3 ou, vec3 astre, float rayon, vec3 soleil) {
    vec3 a = astre - ou, b = soleil - ou;
    if (dot(a, b) <= 0.) return 0.;
    float disque = 109.1 / length(b); // le rayon du Soleil dans le ciel
    float d = length(cross(normalize(a), normalize(b))) / disque, k = rayon / length(a) / disque;
    if (d >= 1. + k) return 0.;
    if (d <= abs(1. - k)) return min(1., k * k);
    float s = acos(clamp((d * d + 1. - k * k) / (2. * d), -1., 1.)), t = acos(clamp((d * d + k * k - 1.) / (2. * d * k), -1., 1.));
    return clamp((s + k * k * t - .5 * sqrt(max(0., (1. + k - d) * (d + k - 1.) * (d + 1. - k) * (d + k + 1.)))) / 3.14159265, 0., 1.);
}
"""

private const val PIXELS_CIEL = """#version 300 es
precision highp float;
uniform sampler2D carte;
uniform vec2 centre;
uniform float terre;
uniform vec3 lumiere, soleil, lune, place;
uniform float loinSoleil;
uniform mat3 vue, axes;
out vec4 sortie;
const float PI = 3.14159265;
$ECLIPSE
void main() {
    vec2 p = gl_FragCoord.xy - centre;
    float libre = clamp(length(p) - terre + .5, 0., 1.); // la Terre cache le ciel
    vec4 c = vec4(0.);
    if (soleil.z > 0.) {
        float d = distance(p, soleil.xy) / soleil.z;
        float e = max(0., d - 1.);
        float lueur = (.75 * exp(-e * 1.5) + .3 * exp(-e * .38)) * (1. - smoothstep(${HALO * 0.6}, ${HALO}., d));
        float disque = clamp((1. - d) * soleil.z + .5, 0., 1.);
        vec3 teinte = mix(vec3(1., .72, .36), vec3(1., .93, .74), exp(-e * .9));
        c = vec4(teinte * lueur, lueur);
        c = mix(c, vec4(mix(vec3(1.), vec3(1., .95, .80), d * d), 1.), disque);
    }
    if (lune.z > 0.) {
        vec2 q = (p - lune.xy) / lune.z;
        float d = length(q);
        float disque = clamp((1. - d) * lune.z + .5, 0., 1.);
        if (disque > 0.) {
            q /= max(1., d);
            float haut = sqrt(max(0., 1. - dot(q, q)));
            vec3 n = vue * vec3(q, haut);
            vec3 m = n * axes;
            vec2 uv = vec2(atan(m.y, m.x) / (2. * PI) + .5, .5 - asin(clamp(m.z, -1., 1.)) / PI);
            vec3 sol = textureLod(carte, uv, log2(max(1., float(textureSize(carte, 0).x) / (2. * PI * lune.z) / max(haut, .35)))).rgb;
            // Le sol poudreux de la Lune renvoie la lumière presque également jusqu'au bord : pas de dégradé comme sur une balle.
            float jour = max(0., dot(n, lumiere));
            float eclat = mix(jour, 2. * jour / (jour + haut + .001), .6);
            // Le côté nuit garde la faible lueur renvoyée par la Terre.
            vec3 t = sol * (1.2 * eclat + vec3(.05, .06, .08));
            // L'ombre de la Terre ; au fond, l'air de la Terre laisse encore passer une lueur cuivrée.
            if (dot(normalize(place), lumiere) < -.999) {
                float f = cachee(place + .2725 * n, vec3(0.), 1.01, lumiere * loinSoleil);
                float bord = length(cross(place + .2725 * n, lumiere)); // de l'axe de l'ombre, en rayons de la Terre
                t = t * (1. - f) + sol * eclat * vec3(.62, .17, .06) * smoothstep(.9, 1., f) * mix(.5, 1., smoothstep(0., .75, bord));
            }
            c = mix(c, vec4(min(t, 1.), 1.), disque);
        }
    }
    sortie = c * libre;
}
"""
