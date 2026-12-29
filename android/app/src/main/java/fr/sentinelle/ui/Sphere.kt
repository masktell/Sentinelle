package fr.sentinelle.ui

import fr.sentinelle.donnees.Point
import kotlin.math.cos
import kotlin.math.sin

/** Un point du globe vu de face. Rayon 1 ; x vers la droite, y vers le haut, z vers le lecteur (négatif : face cachée). */
internal class Projete(val x: Float, val y: Float, val z: Float)

/** `longitude` et `latitude` : le point du globe qui fait face au lecteur, en degrés. */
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

/** Ramène une longitude entre −180 et 180. */
internal fun tour(longitude: Float): Float = (longitude + 180f).mod(360f) - 180f
