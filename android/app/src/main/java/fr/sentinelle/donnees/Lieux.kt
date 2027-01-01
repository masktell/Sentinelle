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

/** Ce que le globe dit d'un sujet. */
data class Endroit(val nom: String, val point: Point)

private val PARIS = Point(48.857, 2.352)
/** L'endroit de l'océan le plus éloigné de toute terre : les sujets qui ne se passent nulle part. */
internal val POINT_NEMO = Point(-48.877, -123.393)

fun endroit(fiche: Fiche, rubrique: Rubrique, pays: Map<String, Zone>): Endroit {
    val code = fiche.lieux.firstOrNull()
    val zone = pays[code]
    val ville = fiche.position?.takeIf { zone == null || it in zone }
    val france = rubrique == Rubrique.FRANCE
    if (ville != null) {
        val nom = if (code == null || france && code == "FR") ville.nom else listOf(ville.nom, nomPays(code)).distinct().joinToString(", ")
        return Endroit(nom, Point(ville.latitude, ville.longitude))
    }
    return when {
        code == "FR" -> Endroit("France", PARIS)
        zone != null -> Endroit(nomPays(code!!), zone.centre)
        else -> Endroit("Sans lieu précis (point Nemo)", POINT_NEMO)
    }
}
