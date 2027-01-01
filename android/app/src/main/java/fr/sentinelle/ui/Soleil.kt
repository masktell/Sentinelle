package fr.sentinelle.ui

import fr.sentinelle.donnees.Point
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * L'endroit de la Terre où le Soleil est au zénith à cet instant (millisecondes depuis 1970, heure universelle).
 * L'heure donne la longitude et la saison la latitude, à un centième de degré environ (formules de l'Astronomical Almanac).
 */
internal fun soleil(instant: Long): Point {
    val jours = instant / 86_400_000.0 - 10_957.5 // depuis le 1er janvier 2000 à midi
    val anomalie = Math.toRadians((357.529 + 0.98560028 * jours).mod(360.0))
    val longitude = Math.toRadians((280.459 + 0.98564736 * jours + 1.915 * sin(anomalie) + 0.020 * sin(2 * anomalie)).mod(360.0))
    val inclinaison = Math.toRadians(23.439 - 0.00000036 * jours)
    val ascension = Math.toDegrees(atan2(cos(inclinaison) * sin(longitude), cos(longitude)))
    val rotation = (18.697374558 + 24.06570982441908 * jours).mod(24.0) * 15 // de la Terre, en degrés
    return Point(Math.toDegrees(asin(sin(inclinaison) * sin(longitude))), (ascension - rotation + 180).mod(360.0) - 180)
}

/** Sinus de la hauteur du Soleil : en dessous du premier il fait nuit (fin du crépuscule civil), au-dessus du second il fait jour. */
internal const val NUIT_TOMBEE = -0.11
internal const val JOUR_LEVE = 0.09
