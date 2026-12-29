package fr.sentinelle.donnees

import kotlinx.serialization.Serializable

/** Le lieu précis d'un sujet, le plus souvent une ville. */
@Serializable
data class Position(val nom: String, val latitude: Double, val longitude: Double)

data class Point(val latitude: Double, val longitude: Double)

/** Un pays : où placer un sujet qui le concerne en entier, et le rectangle qui le contient (au-delà de 180° s’il franchit ce méridien). */
class Zone(valeurs: List<Double>) {
    val centre = Point(valeurs[1], valeurs[0])
    private val longitudes = valeurs[2] - MARGE_ZONE..valeurs[4] + MARGE_ZONE
    private val latitudes = valeurs[3] - MARGE_ZONE..valeurs[5] + MARGE_ZONE

    operator fun contains(p: Position) = p.latitude in latitudes && (p.longitude in longitudes || p.longitude + 360 in longitudes)
}

/** En degrés : une île ou un port peut dépasser un peu du contour. */
private const val MARGE_ZONE = 1.0

/** `assets/pays.json`, fabriqué par `outils/images-terre.py`. */
fun lirePays(texte: String): Map<String, Zone> = FORMAT.decodeFromString<Map<String, List<Double>>>(texte).mapValues { Zone(it.value) }

/** Les bornes de l'image de la France ; les mêmes que dans `outils/images-terre.py`. */
object CadreFrance {
    const val OUEST = -9.0
    const val SUD = 36.0
    const val EST = 13.0
    const val NORD = 57.0

    operator fun contains(p: Point) = p.latitude in SUD..NORD && p.longitude in OUEST..EST
}

/** Ce que la carte dit d'un sujet. Sans `point`, la pop-up s'affiche seule. */
data class Endroit(val nom: String, val point: Point?)

fun endroit(fiche: Fiche, rubrique: Rubrique, pays: Map<String, Zone>): Endroit {
    val code = fiche.lieux.firstOrNull()
    val zone = pays[code]
    val ville = fiche.position?.takeIf { zone == null || it in zone }
    val france = rubrique == Rubrique.FRANCE
    val nom = when {
        ville != null -> if (code == null || france && code == "FR") ville.nom else listOf(ville.nom, nomPays(code)).distinct().joinToString(", ")
        code == null -> "Sans lieu précis"
        else -> nomPays(code)
    }
    val point = ville?.let { Point(it.latitude, it.longitude) }
    return Endroit(nom, if (france) point?.takeIf { it in CadreFrance } else point ?: zone?.centre)
}
