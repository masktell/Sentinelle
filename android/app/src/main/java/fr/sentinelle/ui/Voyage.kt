package fr.sentinelle.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/** L'ISS telle qu'elle se voit au-dessus de la planète : son centre et son rayon en pixels de l'écran, ses axes, la direction du Soleil. */
internal class Approche(val x: Float, val y: Float, val rayon: Float, val axes: FloatArray, val lumiere: FloatArray)

/** Le voyage de la planète aux hublots, et le retour. */
internal class Voyage {
    /** De 0, au-dessus de la planète, à 1, contre la porte de l'ISS. */
    var vol by mutableFloatStateOf(0f)
    /** De 0, dans le couloir de l'entrée, à 1, devant les hublots. */
    var dedans by mutableFloatStateOf(0f)
    /** L'ISS du voyage est dessinée : celle du globe s'efface. */
    var parti by mutableStateOf(false)
    var depart: Approche? = null
    /** Donné par le globe : où est l'ISS à l'écran. `retour` : tourne d'abord la planète pour qu'elle soit devant nous. */
    var viser: ((retour: Boolean) -> Approche?)? = null
    /** Le haut et le bas de la carte à l'écran, en pixels. */
    var bords by mutableStateOf(0f to 0f)
}

internal fun adoucir(a: Float, b: Float, x: Float): Float = ((x - a) / (b - a)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
private fun entre(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Une place et une orientation devant l'œil : `tourne`, trois axes l'un après l'autre ; `place`, avec z vers nous. */
internal class Cadrage(val tourne: FloatArray, val place: FloatArray)

/** La porte d'amarrage avant de l'ISS (IDA-2), dans `iss.bin` : donnée par `outils/satellites.py`. Elle s'ouvre vers −x. */
internal val PORTE = floatArrayOf(-0.2591f, 0.0284f, 0.0016f)
/** Face à la porte, la tête vers le ciel. */
private val FACE_PORTE = floatArrayOf(0f, 0f, -1f, 0f, 1f, 0f, 1f, 0f, 0f)
/** À partir d'ici, la porte couvre l'écran et s'ouvre : la pièce apparaît par l'ouverture, sans passage au noir. */
internal const val OUVERTURE = 0.8f
/** L'ISS a un rayon de 1. */
private const val CONTRE_LA_PORTE = 0.004f

internal fun appliquer(m: FloatArray, v: FloatArray) = FloatArray(3) { m[it] * v[0] + m[3 + it] * v[1] + m[6 + it] * v[2] }

/**
 * Où est l'ISS devant l'œil pendant l'approche. Au départ, elle est exactement là où le globe la montrait ; elle pivote pour présenter sa porte,
 * et la distance diminue d'une même proportion à chaque instant. `focale`, `largeur` et `hauteur` en pixels.
 */
internal fun approcher(vol: Float, a: Approche, focale: Float, largeur: Float, hauteur: Float): Cadrage {
    val loin = focale / a.rayon
    val depart = floatArrayOf((a.x - largeur / 2) * loin / focale, -(a.y - hauteur / 2) * loin / focale, -loin)
    val porte = appliquer(a.axes, PORTE).let { p -> FloatArray(3) { p[it] + depart[it] } }
    val t = adoucir(0f, 1f, vol) * 0.6f + vol * 0.4f
    val tourne = pivoter(a.axes, FACE_PORTE, adoucir(0f, 0.55f, t))
    val z = exp(entre(ln(-porte[2]), ln(CONTRE_LA_PORTE), t))
    val reste = 1 - adoucir(0f, 0.6f, t)
    val ici = floatArrayOf(porte[0] / -porte[2] * reste * z, porte[1] / -porte[2] * reste * z, -z)
    val p = appliquer(tourne, PORTE)
    return Cadrage(tourne, FloatArray(3) { ici[it] - p[it] })
}

/** D'une orientation à l'autre par le chemin le plus court. */
internal fun pivoter(a: FloatArray, b: FloatArray, t: Float): FloatArray {
    val (p, q) = quaternion(a) to quaternion(b)
    var c = (0..3).map { p[it] * q[it] }.sum()
    val s = if (c < 0) -1f else 1f
    c = abs(c).coerceAtMost(1f)
    val angle = acos(c)
    val (u, v) = if (angle < 1e-3f) 1 - t to t else sin((1 - t) * angle) / sin(angle) to sin(t * angle) / sin(angle)
    val r = FloatArray(4) { u * p[it] + v * s * q[it] }
    val n = sqrt(r.map { it * it }.sum())
    val (w, x, y, z) = r.map { it / n }
    return floatArrayOf(
        1 - 2 * (y * y + z * z), 2 * (x * y + w * z), 2 * (x * z - w * y),
        2 * (x * y - w * z), 1 - 2 * (x * x + z * z), 2 * (y * z + w * x),
        2 * (x * z + w * y), 2 * (y * z - w * x), 1 - 2 * (x * x + y * y),
    )
}

/** `m` : trois colonnes l'une après l'autre. */
private fun quaternion(m: FloatArray): FloatArray {
    fun e(ligne: Int, colonne: Int) = m[3 * colonne + ligne]
    val trace = e(0, 0) + e(1, 1) + e(2, 2)
    if (trace > 0) {
        val s = 2 * sqrt(trace + 1)
        return floatArrayOf(s / 4, (e(2, 1) - e(1, 2)) / s, (e(0, 2) - e(2, 0)) / s, (e(1, 0) - e(0, 1)) / s)
    }
    val i = (0..2).maxBy { e(it, it) }
    val (j, k) = (i + 1) % 3 to (i + 2) % 3
    val s = 2 * sqrt((1 + e(i, i) - e(j, j) - e(k, k)).coerceAtLeast(1e-9f))
    val q = FloatArray(4)
    q[0] = (e(k, j) - e(j, k)) / s
    q[1 + i] = s / 4
    q[1 + j] = (e(j, i) + e(i, j)) / s
    q[1 + k] = (e(k, i) + e(i, k)) / s
    return q
}

/** L'endroit d'où l'on regarde les hublots, et celui par où l'on entre (`outils/station.py`) ; l'unité vaut à peu près un mètre. */
internal const val OEIL_Y = 0.05f
internal const val OEIL_Z = 1.75f
internal const val ENTREE_Z = 5.35f

/** L'œil dans la pièce. `lacet` et `tangage` en radians, 0 face aux hublots ; `focale` en largeurs d'écran. */
internal class Oeil(val z: Float, val lacet: Float, val tangage: Float, val focale: Float) {
    val devant = floatArrayOf(sin(lacet) * cos(tangage), sin(tangage), -cos(lacet) * cos(tangage))
    val droite = floatArrayOf(cos(lacet), 0f, sin(lacet))
    val haut = croix(droite, devant)

    /** Un point de la pièce à l'écran : en largeurs d'écran depuis le centre (y vers le bas), puis sa profondeur, négative derrière nous. */
    fun voir(x: Float, y: Float, z: Float): FloatArray {
        val d = floatArrayOf(x, y - OEIL_Y, z - this.z)
        fun selon(axe: FloatArray) = d[0] * axe[0] + d[1] * axe[1] + d[2] * axe[2]
        val p = selon(devant)
        return floatArrayOf(focale * selon(droite) / p, -focale * selon(haut) / p, p)
    }
}

/** Devant les hublots, puis en regardant autour de soi : la vue s'élargit pour montrer la pièce. */
internal const val FOCALE_HUBLOTS = 1.85f
private const val FOCALE_PIECE = 1.12f
/** À l'entrée, tout l'écran tient dans la photo prise de là. */
private const val FOCALE_ENTREE = 1.2f

internal fun oeil(dedans: Float, lacet: Float, tangage: Float): Oeil {
    // Vif au passage de l'écoutille, puis de plus en plus lent.
    val t = 1 - (1 - dedans).let { it * it * it }
    val autour = adoucir(0.02f, 0.55f, sqrt(sin(lacet / 2) * sin(lacet / 2) * 4 + tangage * tangage))
    return Oeil(entre(ENTREE_Z, OEIL_Z, t), lacet, tangage, entre(FOCALE_ENTREE, entre(FOCALE_HUBLOTS, FOCALE_PIECE, autour), adoucir(0.1f, 1f, dedans)))
}
