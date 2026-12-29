package fr.sentinelle.ui

import fr.sentinelle.donnees.Point
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Un point du globe vu de face. Rayon 1 ; x vers la droite, y vers le haut, z vers le lecteur (négatif : face cachée). */
internal class Projete(val x: Float, val y: Float, val z: Float)

/** `longitude` et `latitude` : le point du globe qui fait face au lecteur, en degrés. `zoom` : 1 pour le globe entier. */
internal data class Vue(val longitude: Float, val latitude: Float, val zoom: Float)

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

/** Le point situé à cette part du plus court chemin de `a` (0) à `b` (1). */
internal fun entre(a: Point, b: Point, part: Double): Point {
    val angle = Math.toRadians(ecart(a, b))
    if (sin(angle) < 1e-4) return if (part < 0.5) a else b // confondus, ou aux antipodes : aucun chemin plus court qu'un autre
    val (pa, pb) = sin((1 - part) * angle) / sin(angle) to sin(part * angle) / sin(angle)
    fun axe(f: (Double, Double) -> Double) =
        pa * f(Math.toRadians(a.latitude), Math.toRadians(a.longitude)) + pb * f(Math.toRadians(b.latitude), Math.toRadians(b.longitude))
    val x = axe { phi, lambda -> cos(phi) * cos(lambda) }
    val y = axe { phi, lambda -> cos(phi) * sin(lambda) }
    return Point(Math.toDegrees(asin(axe { phi, _ -> sin(phi) }.coerceIn(-1.0, 1.0))), Math.toDegrees(atan2(y, x)))
}

/** Le recul qu'il faut pour voir ce point et, tant qu'il n'est pas de l'autre côté de la Terre, le point de départ. */
internal fun reculer(depart: Point, but: Point, zoomMax: Float): Vue {
    val angle = ecart(depart, but)
    // À 50° du centre, le but reste bien lisible, loin du bord du globe.
    val milieu = entre(depart, but, if (angle <= 100) 0.5 else 1 - 50 / angle)
    val demi = Math.toRadians(min(angle, 100.0) / 2)
    return Vue(milieu.longitude.toFloat(), milieu.latitude.toFloat(), (0.8 / sin(demi).coerceAtLeast(1e-3)).toFloat().coerceIn(1f, zoomMax))
}

/** Une étape du trajet, de 0 à 1. La vue s'éloigne avant de se déplacer, et se déplace avant de se rapprocher. */
internal fun trajet(depart: Vue, but: Vue, avance: Float): Vue {
    fun doux(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    val eloigne = but.zoom < depart.zoom
    val zoom = doux(if (eloigne) avance / 0.7f else (avance - 0.3f) / 0.7f)
    val place = doux(if (eloigne) (avance - 0.3f) / 0.7f else avance / 0.7f)
    val p = entre(depart.point(), but.point(), place.toDouble())
    return Vue(p.longitude.toFloat(), p.latitude.toFloat(), exp(ln(depart.zoom) + (ln(but.zoom) - ln(depart.zoom)) * zoom))
}

private fun Vue.point() = Point(latitude.toDouble(), longitude.toDouble())
