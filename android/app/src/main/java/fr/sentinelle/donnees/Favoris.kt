package fr.sentinelle.donnees

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** Une fiche sortie de son journal : elle garde son jour et sa liste. */
@Serializable
data class Article(val jour: String, val rubrique: Rubrique, val fiche: Fiche) {
    /** Le même article dans « France », dans « Monde », dans les favoris ou dans la recherche a la même clé. */
    val cle: String get() = "$jour ${fiche.titre}"

    fun estLeMeme(autre: Article) = cle == autre.cle
}

/** Les articles gardés en entier sur le téléphone : ils restent même si leur journal disparaît. */
class Favoris(private val fichier: File) {
    /** Le dernier ajouté d'abord. */
    @Synchronized
    fun lire(): List<Article> = try {
        if (fichier.exists()) FORMAT.decodeFromString(fichier.readText()) else emptyList()
    } catch (_: SerializationException) {
        fichier.renameTo(File(fichier.path + ".abime")) // mis de côté, pour ne pas être écrasé
        emptyList()
    }

    /** Ajoute l'article, ou le retire s'il y est déjà. Rend la nouvelle liste. */
    @Synchronized
    fun basculer(article: Article): List<Article> {
        val avant = lire()
        val apres = avant.filterNot(article::estLeMeme).let { if (it.size < avant.size) it else listOf(article) + it }
        fichier.absoluteFile.parentFile?.mkdirs()
        val provisoire = File(fichier.path + ".tmp")
        provisoire.writeText(FORMAT.encodeToString(apres))
        Files.move(provisoire.toPath(), fichier.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return apres
    }
}
