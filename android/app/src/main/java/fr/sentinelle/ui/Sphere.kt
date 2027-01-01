package fr.sentinelle.ui

import fr.sentinelle.donnees.Point
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Un point du globe vu de face. Rayon 1 ; x vers la droite, y vers le haut, z vers le lecteur (négatif : face cachée). */
internal class Projete(val x: Float, val y: Float, val z: Float)

internal fun projeter(p: Point, longitude: Float, latitude: Float): Projete {
    val phi = Math.toRadians(p.latitude)
    val ecart = Math.toRadians(p.longitude - longitude)
    val phi0 = Math.toRadians(latitude.toDouble())
    return Projete(
        (cos(phi) * sin(ecart)).toFloat(),
        (cos(phi0) * sin(phi) - sin(phi0) * cos(phi) * cos(ecart)).toFloat(),
        (sin(phi0) * sin(phi) + cos(phi0) * cos(phi) * cos(ecart)).toFloat(),
    )
}

/** L'inverse de `projeter` : le point du globe à cet endroit du disque, ou rien en dehors. */
internal fun deprojeter(x: Float, y: Float, longitude: Float, latitude: Float): Point? {
    val reste = 1.0 - x * x - y * y
    if (reste < 0) return null
    val z = sqrt(reste)
    val phi0 = Math.toRadians(latitude.toDouble())
    val haut = (y * cos(phi0) + z * sin(phi0)).coerceIn(-1.0, 1.0)
    val lambda = Math.toDegrees(atan2(x.toDouble(), z * cos(phi0) - y * sin(phi0))).toFloat()
    return Point(Math.toDegrees(asin(haut)), tour(longitude + lambda).toDouble())
}

/** Ramène une longitude entre −180 et 180. */
internal fun tour(longitude: Float): Float = (longitude + 180f).mod(360f) - 180f

/** L'angle entre deux points, vu du centre de la Terre, en degrés. */
internal fun ecart(a: Point, b: Point): Double =
    Math.toDegrees(acos(projeter(b, a.longitude.toFloat(), a.latitude.toFloat()).z.toDouble().coerceIn(-1.0, 1.0)))

/**
 * Réunit les points trop proches pour être distingués à l'écran : des places dans `points`, le premier sujet de chaque groupe en tête.
 * `seuil` : en degrés.
 */
internal fun reunir(points: List<Point>, seuil: Double): List<List<Int>> {
    val groupes = mutableListOf<MutableList<Int>>()
    for ((i, p) in points.withIndex()) (groupes.firstOrNull { ecart(points[it[0]], p) <= seuil } ?: mutableListOf<Int>().also(groupes::add)) += i
    return groupes
}
