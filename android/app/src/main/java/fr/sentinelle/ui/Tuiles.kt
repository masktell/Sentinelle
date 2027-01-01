package fr.sentinelle.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import fr.sentinelle.donnees.Point
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.ln

/** Les images fines de la planète, découpées par `outils/images-terre.py`. Une tuile est désignée par son rang dans le fichier. */
internal object Tuiles {
    /** Tuiles d'un pôle à l'autre, du niveau le plus grossier au plus fin ; deux fois plus autour de la Terre. */
    val LIGNES = intArrayOf(8, 16, 32)
    const val COTE = 512
    /** Avec un pixel de chaque côté, repris à la voisine. */
    const val COTE_ENTIER = COTE + 2
    private val DEBUTS = LIGNES.runningFold(0) { somme, l -> somme + 2 * l * l }
    val NOMBRE = DEBUTS.last()

    fun rang(niveau: Int, ligne: Int, colonne: Int) = DEBUTS[niveau] + ligne * 2 * LIGNES[niveau] + colonne

    fun niveau(rang: Int) = LIGNES.indices.last { rang >= DEBUTS[it] }

    /** Les images utiles sous ce Soleil : celle de jour (même rang), celle de nuit (rang + `NOMBRE`), ou les deux là où le jour se lève ou se couche. */
    fun eclairees(rang: Int, soleil: Point): List<Int> {
        val degres = 180.0 / LIGNES[niveau(rang)]
        val place = rang - DEBUTS[niveau(rang)]
        val (ligne, colonne) = place / (2 * LIGNES[niveau(rang)]) to place % (2 * LIGNES[niveau(rang)])
        val hauteur = cos(Math.toRadians(ecart(Point(90 - (ligne + 0.5) * degres, (colonne + 0.5) * degres - 180), soleil)))
        val marge = Math.toRadians(degres * 0.71)
        return listOfNotNull(rang.takeIf { hauteur + marge > NUIT_TOMBEE }, (rang + NOMBRE).takeIf { hauteur - marge < JOUR_LEVE })
    }

    /** La tuile de ce niveau où se trouve ce point. */
    fun sous(p: Point, niveau: Int): Int {
        val lignes = LIGNES[niveau]
        val ligne = ((90 - p.latitude) / 180 * lignes).toInt().coerceIn(0, lignes - 1)
        val colonne = ((p.longitude + 180) / 360 * 2 * lignes).toInt().coerceIn(0, 2 * lignes - 1)
        return rang(niveau, ligne, colonne)
    }

    /** Le niveau assez fin pour cet agrandissement ; −1 si l'image du globe entier suffit. `rayon` : celui du globe, en pixels. */
    fun niveauPour(rayon: Float): Int {
        val voulus = Math.toRadians(1.0) * rayon // pixels de l'écran par degré
        val base = LIGNES[0] * COTE / 180.0 // ceux du premier niveau
        if (voulus <= base / 2 * TOLERANCE) return -1
        return kotlin.math.ceil(ln(voulus / base / TOLERANCE) / ln(2.0)).toInt().coerceIn(0, LIGNES.lastIndex)
    }

    /** Un léger agrandissement ne se voit pas. */
    private const val TOLERANCE = 1.3

    /** Les tuiles à l'écran, les plus proches du centre d'abord, `maximum` au plus. */
    fun visibles(longitude: Float, latitude: Float, rayon: Float, largeur: Int, hauteur: Int, maximum: Int): List<Int> {
        val niveau = niveauPour(rayon)
        if (niveau < 0) return emptyList()
        // Une tuile fait au moins 200 pixels à l'écran, sauf près des pôles.
        val (colonnes, lignes) = largeur / PAS + 2 to hauteur / PAS + 2
        val points = (0 until colonnes * lignes).map { n ->
            Pair((n % colonnes / (colonnes - 1f) - 0.5f) * largeur, (n / colonnes / (lignes - 1f) - 0.5f) * hauteur)
        }.sortedBy { (x, y) -> x * x + y * y }
        return (listOf(0f to 0f) + points).mapNotNullTo(LinkedHashSet()) { (x, y) -> deprojeter(x / rayon, y / rayon, longitude, latitude)?.let { sous(it, niveau) } }.take(maximum)
    }

    private const val PAS = 90

    /** Les cases du niveau le plus fin que couvre une tuile : lignes, puis colonnes. */
    fun cases(rang: Int): Pair<IntRange, IntRange> {
        val niveau = niveau(rang)
        val taille = LIGNES.last() / LIGNES[niveau]
        val place = rang - DEBUTS[niveau]
        val (ligne, colonne) = place / (2 * LIGNES[niveau]) * taille to place % (2 * LIGNES[niveau]) * taille
        return ligne until ligne + taille to (colonne until colonne + taille)
    }
}

/** Lit les tuiles une à une dans le fichier embarqué, sans le charger en entier. */
internal class FichierTuiles(contexte: Context, nom: String) : Closeable {
    private val descripteur = contexte.assets.openFd(nom)
    private val canal = FileInputStream(descripteur.fileDescriptor).channel
    private val places = lire(0, 4 * (Tuiles.NOMBRE + 1)).asIntBuffer()

    fun image(rang: Int): Bitmap? {
        val octets = lire(places[rang], places[rang + 1] - places[rang])
        return BitmapFactory.decodeByteArray(octets.array(), 0, octets.capacity())
    }

    private fun lire(debut: Int, taille: Int): ByteBuffer {
        val tampon = ByteBuffer.allocate(taille)
        while (tampon.hasRemaining()) if (canal.read(tampon, descripteur.startOffset + debut + tampon.position()) < 0) break
        tampon.rewind()
        return tampon
    }

    override fun close() {
        canal.close()
        descripteur.close()
    }
}
