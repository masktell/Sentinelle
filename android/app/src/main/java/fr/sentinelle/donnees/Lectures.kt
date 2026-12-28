package fr.sentinelle.donnees

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.SerializationException

/** Les articles déjà ouverts. Seuls les `LIMITE` derniers sont retenus. */
class Lectures(private val fichier: File) {
    @Synchronized
    fun lire(): Set<String> = try {
        if (fichier.exists()) FORMAT.decodeFromString<LinkedHashSet<String>>(fichier.readText()) else emptySet()
    } catch (_: SerializationException) {
        emptySet() // un repère perdu, pas un article : on repart de zéro
    }

    /** Rend la nouvelle liste. */
    @Synchronized
    fun ajouter(article: Article): Set<String> {
        val avant = lire()
        if (article.cle in avant) return avant
        val apres = (avant + article.cle).toList().takeLast(LIMITE).toSet()
        fichier.absoluteFile.parentFile?.mkdirs()
        val provisoire = File(fichier.path + ".tmp")
        provisoire.writeText(FORMAT.encodeToString(apres))
        Files.move(provisoire.toPath(), fichier.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return apres
    }

    companion object {
        const val LIMITE = 3000 // environ cinq mois de journaux lus en entier
    }
}
