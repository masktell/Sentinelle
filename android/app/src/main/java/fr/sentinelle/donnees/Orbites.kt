package fr.sentinelle.donnees

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * L'orbite d'un satellite, mesurée à l'instant `releve` (millisecondes depuis 1970). Angles en radians, `tours` par jour ;
 * `freinage` : ce que `tours` gagne par jour à cause de l'air.
 */
class Orbite(val releve: Long, val inclinaison: Double, private val noeud: Double, private val excentricite: Double, private val perigee: Double, private val anomalie: Double, val tours: Double, private val freinage: Double) {
    /**
     * Le point de la Terre survolé à cet instant ; `avance` : radians de plus sur l'orbite. Mouvement de Kepler, corrigé du renflement
     * de la Terre (J2) et du freinage de l'air : moins d'un demi-degré d'écart avec le calcul complet (SGP4) pour un relevé de quelques jours.
     */
    fun survole(instant: Long, avance: Double = 0.0): Point {
        val jours = (instant - releve) / 86_400_000.0
        val vitesse = tours * 2 * PI
        val demiAxe = (GRAVITE / (vitesse / 86_400).pow(2)).pow(1 / 3.0)
        val derive = 1.5 * J2 * (RAYON / (demiAxe * (1 - excentricite * excentricite))).pow(2) * vitesse
        val plan = noeud - derive * cos(inclinaison) * jours
        val axe = perigee + derive * (2 - 2.5 * sin(inclinaison).pow(2)) * jours
        val m = (anomalie + vitesse * jours + 2 * PI * freinage * jours * jours / 2).mod(2 * PI)
        var e = m
        repeat(6) { e -= (e - excentricite * sin(e) - m) / (1 - excentricite * cos(e)) }
        val u = axe + avance + atan2(sqrt(1 - excentricite * excentricite) * sin(e), cos(e) - excentricite)
        val rotation = 280.46061837 + 360.98564736629 * (instant / 86_400_000.0 - 10_957.5) // de la Terre, en degrés
        val longitude = Math.toDegrees(plan + atan2(cos(inclinaison) * sin(u), cos(u))) - rotation
        return Point(Math.toDegrees(asin(sin(inclinaison) * sin(u))), (longitude + 180).mod(360.0) - 180)
    }

    private companion object {
        const val GRAVITE = 398_600.4418 // km³/s²
        const val RAYON = 6_378.137 // km
        const val J2 = 0.00108262998
    }
}

/** Les deux lignes qui décrivent l'orbite du satellite `numero`, trouvées dans `texte` ; nul si elles manquent ou sont abîmées. */
fun lireOrbite(texte: String, numero: Int): Orbite? {
    fun ligne(n: Int) = Regex("""(?m)^$n $numero.{62}""").find(texte)?.value?.takeIf { l ->
        l.dropLast(1).sumOf { if (it.isDigit()) it.digitToInt() else if (it == '-') 1 else 0 } % 10 == l.last().digitToIntOrNull()
    }
    val (a, b) = (ligne(1) ?: return null) to (ligne(2) ?: return null)
    return try {
        fun angle(debut: Int, fin: Int) = Math.toRadians(b.substring(debut, fin).trim().toDouble())
        val jour = a.substring(20, 32).trim().toDouble()
        val annee = LocalDate.of(2000 + a.substring(18, 20).toInt(), 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        Orbite(
            releve = annee + ((jour - 1) * 86_400_000).toLong(), inclinaison = angle(8, 16), noeud = angle(17, 25), excentricite = "0.${b.substring(26, 33).trim()}".toDouble(),
            perigee = angle(34, 42), anomalie = angle(43, 51), tours = b.substring(52, 63).trim().toDouble(), freinage = 2 * a.substring(33, 43).trim().toDouble(),
        ).takeIf { it.tours in 0.5..17.0 }
    } catch (_: NumberFormatException) {
        null
    }
}

/** Les orbites relevées, gardées sur le téléphone : une par satellite, reprise toutes les deux heures, le rythme de CelesTrak, et chaque jour pour celles que suivent des observateurs bénévoles. */
class Releves(private val dossier: File, private val http: Http = HttpReel, private val fil: CoroutineDispatcher = Dispatchers.IO) {
    /** Les orbites connues, par numéro de satellite ; sans réseau, les dernières reçues. */
    suspend fun lire(numeros: List<Int>, maintenant: Long = System.currentTimeMillis()): Map<Int, Orbite> = withContext(fil) {
        // Une seule archive décrit tous les satellites suivis par les bénévoles : elle n'est demandée qu'une fois.
        val archive = lazy { try { http.lire(OBSERVATEURS) } catch (_: IOException) { null } }
        numeros.mapNotNull { numero ->
            val fichier = File(dossier, "$numero.txt")
            val benevoles = numero in BENEVOLES
            if (maintenant - fichier.lastModified() > (if (benevoles) 24 else 2) * 3_600_000L) try {
                val recu = if (benevoles) archive.value ?: throw IOException("archive absente") else http.lire("$CELESTRAK$numero")
                val lignes = (if (benevoles) deballer(recu) else ByteArrayInputStream(recu)).bufferedReader().useLines { toutes ->
                    toutes.filter { it.startsWith("1 $numero") || it.startsWith("2 $numero") }.take(2).joinToString("\n")
                }
                if (lireOrbite(lignes, numero) != null) { dossier.mkdirs(); fichier.writeText(lignes); fichier.setLastModified(maintenant) }
            } catch (_: IOException) {
                // Sans réseau ou service en panne : le relevé précédent sert encore.
            }
            (if (fichier.exists()) lireOrbite(fichier.readText(), numero) else null)?.let { numero to it }
        }.toMap()
    }

    private fun deballer(archive: ByteArray) = ZipInputStream(ByteArrayInputStream(archive)).also { if (it.nextEntry == null) throw IOException("archive vide") }

    companion object {
        const val CELESTRAK = "https://celestrak.org/NORAD/elements/gp.php?FORMAT=TLE&CATNR="
        /** Les satellites militaires absents de CelesTrak, suivis à l'œil par des observateurs amateurs. */
        const val OBSERVATEURS = "https://www.mmccants.org/tles/classfd.zip"
        private val BENEVOLES = setOf(43866, 47305, 63156)
    }
}
